package it.yihome.app.p2p

import it.yihome.app.core.AppStrings
import it.yihome.app.R
import it.yihome.app.core.CryptoUtils
import it.yihome.app.core.P2pCameraParams
import it.yihome.app.core.SdEvent
import it.yihome.app.p2p.pppp.Cs2PpppSession
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class P2pException(message: String) : Exception(message)

data class VideoFrame(
    val channel: Int,
    val codec: Int,
    val flags: Int,
    val width: Int,
    val height: Int,
    val seq: Int,
    val useCount: Int,
    val timestamp: Int,
    val timestampMs: Int,
    val presentationTimeUs: Long,
    val data: ByteArray,
)

/**
 * TNP sopra PPPP CS2 (implementazione Kotlin in [Cs2PpppSession]).
 * Il gate serializza le sessioni PPPP verso le telecamere.
 */
class TnpSession(private val params: P2pCameraParams) : Closeable {
    private val closed = AtomicBoolean(false)
    private val commandCounter = AtomicInteger(0)
    private val sendLock = Any()
    private val threads = CopyOnWriteArrayList<Thread>()
    private val commandQueues = ConcurrentHashMap<Int, LinkedBlockingQueue<ByteArray>>()

    @Volatile
    private var transport: Cs2PpppSession? = null
    private var gateHeld = false

    private val aesKey: ByteArray = ByteArray(16).also { key ->
        val password = params.viewPassword.toByteArray(Charsets.US_ASCII)
        val length = minOf(password.size, 15)
        System.arraycopy(password, 0, key, 0, length)
        key[15] = '0'.code.toByte()
    }

    fun connect() {
        if (closed.get()) throw P2pException(AppStrings.get(R.string.p2p_session_closed))
        if (params.viewPassword.isBlank()) {
            throw P2pException(AppStrings.get(R.string.p2p_view_password_missing))
        }
        try {
            P2pGate.semaphore.acquire()
            gateHeld = true
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw P2pException(AppStrings.get(R.string.p2p_connect_interrupted))
        }
        try {
            if (closed.get()) throw P2pException(AppStrings.get(R.string.p2p_session_cancelled))
            val session = Cs2PpppSession(
                did = params.p2pId,
                initString = params.serverString,
                connectKey = params.licenseKey,
                preferRelay = true,
            )
            transport = session
            session.connect()
        } catch (error: Throwable) {
            runCatching { transport?.close() }
            transport = null
            closed.set(true)
            releaseGate()
            if (error is P2pException) throw error
            throw P2pException(AppStrings.get(R.string.p2p_connect_failed_format, error.message ?: AppStrings.get(R.string.p2p_error_network)))
        }
    }

    private fun releaseGate() {
        if (gateHeld) {
            gateHeld = false
            P2pGate.semaphore.release()
        }
    }

    private fun makeAuth(): ByteArray {
        val out = ByteArray(32)
        if (!params.encrypted) {
            val text = "${params.account},${params.viewPassword}".toByteArray(Charsets.US_ASCII)
            System.arraycopy(text, 0, out, 0, minOf(text.size, 32))
            return out
        }
        val nonce = buildString {
            repeat(15) { append(NONCE_CHARS[Random.nextInt(NONCE_CHARS.length)]) }
        }
        val signature = CryptoUtils.hmacSha1Base64(
            params.viewPassword,
            "user=xiaoyiuser&nonce=$nonce",
        ).take(15)
        val auth = "$nonce,$signature".toByteArray(Charsets.US_ASCII)
        System.arraycopy(auth, 0, out, 0, minOf(auth.size, 32))
        return out
    }

    fun sendCommand(command: Int, payload: ByteArray) {
        if (closed.get()) throw P2pException(AppStrings.get(R.string.p2p_session_closed_simple))
        val session = transport
        if (session == null) throw P2pException(AppStrings.get(R.string.p2p_not_connected))
        synchronized(sendLock) {
            val cmdNum = (commandCounter.incrementAndGet() and 0xFFFF).toInt()
            val auth = makeAuth()
            val packet = ByteArray(48 + payload.size)
            packet[0] = 2
            packet[1] = 3
            put32(packet, 4, 40 + payload.size)
            put16(packet, 8, command)
            put16(packet, 10, cmdNum)
            put16(packet, 12, 0)
            put16(packet, 14, payload.size)
            System.arraycopy(auth, 0, packet, 16, 32)
            System.arraycopy(payload, 0, packet, 48, payload.size)
            val written = session.write(0, packet)
            if (written < 0) {
                throw P2pException(AppStrings.get(R.string.p2p_command_send_failed, written))
            }
        }
    }

    fun startCommandReader() {
        startThread("tnp-cmd") {
            readLoop(0) { ioType, body ->
                if (ioType == 3) dispatchCommand(body)
            }
        }
        try {
            Thread.sleep(200)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun waitForCommand(command: Int, timeoutMs: Long): ByteArray? {
        val queue = commandQueues.computeIfAbsent(command) { LinkedBlockingQueue() }
        return try {
            queue.poll(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            null
        }
    }

    fun startVideoReaders(
        channels: IntArray,
        onFrame: (VideoFrame) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        channels.forEach { channel ->
            startThread("tnp-ch$channel") {
                try {
                    readLoop(channel) { ioType, body ->
                        if (ioType == 1) {
                            parseVideoFrame(channel, body)?.let(onFrame)
                        }
                    }
                } catch (error: Throwable) {
                    if (!closed.get()) onError(error)
                }
            }
        }
    }

    private fun startThread(name: String, block: () -> Unit) {
        val thread = Thread(block, name)
        thread.isDaemon = true
        threads.add(thread)
        thread.start()
    }

    private fun dispatchCommand(body: ByteArray) {
        if (body.size < 8) return
        val command = u16(body, 0)
        val exHeader = u16(body, 4)
        val offset = 40 + exHeader
        if (offset > body.size) return
        val data = body.copyOfRange(offset, body.size)
        commandQueues.getOrPut(command) { LinkedBlockingQueue() }.offer(data)
    }

    private fun readLoop(channel: Int, onBody: (Int, ByteArray) -> Unit) {
        while (!closed.get()) {
            val head = readExact(channel, 8) ?: return
            val ioType = head[1].toInt() and 0xFF
            val size = readU32(head, 4).toLong() and 0xFFFFFFFFL
            if (size <= 0L || size > MAX_BODY_BYTES) {
                if (!closed.get()) {
                    android.util.Log.w(
                        "YiP2p",
                        "ch$channel intestazione TNP non valida: " +
                            head.joinToString("") { "%02X".format(it) } +
                            " ver=${head[0].toInt() and 0xFF} io=$ioType size=$size",
                    )
                    throw P2pException(AppStrings.get(R.string.p2p_invalid_tnp_stream, size))
                }
                return
            }
            val body = readExact(channel, size.toInt()) ?: return
            onBody(ioType, body)
        }
    }

    private fun readExact(channel: Int, want: Int): ByteArray? {
        val out = ByteArray(want)
        var got = 0
        while (got < want) {
            if (closed.get()) return null
            val session = transport ?: return null
            val remaining = want - got
            val result = session.read(channel, out, got, remaining, 500)
            if (result > 0) {
                got += result
                continue
            }
            if (result == 0) continue
            if (closed.get()) return null
            when (result) {
                // Timeout: si riprova mantenendo i byte eventualmente letti.
                -3003 -> Unit
                // Buffer remoto pieno: errore temporaneo.
                -3015 -> {
                    try {
                        Thread.sleep(20)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return null
                    }
                }
                // Sessione chiusa (locale, remota o per timeout): fine del flusso.
                -3011, -3012, -3013, -3014 ->
                    throw P2pException(AppStrings.get(R.string.p2p_closed_by_camera))
                else -> throw P2pException(AppStrings.get(R.string.p2p_read_failed, result))
            }
        }
        return out
    }

    private val hdrLogSeen = ConcurrentHashMap<Int, Int>()

    private fun parseVideoFrame(channel: Int, body: ByteArray): VideoFrame? {
        if (body.size <= 24) return null
        val codec = u16(body, 0)
        val flags = body[2].toInt() and 0xFF
        val width = u16(body, 8)
        val height = u16(body, 10)
        val seen = hdrLogSeen.merge(channel, 1, Int::plus) ?: 1
        if (seen <= 6 || (flags and 1) != 0) {
            android.util.Log.d(
                "YiP2p",
                "hdr ch$channel codec=$codec flags=$flags seq=${u16(body, 6)} " +
                    "ts=${readU32(body, 12)} ms=${readU32(body, 20)} " +
                    "isday=${body[16].toInt() and 0xFF} ref=${body[17].toInt() and 0xFF} " +
                    "uc=${body[5].toInt() and 0xFF} " +
                    "outloss=${body[18].toInt() and 0xFF} inloss=${body[19].toInt() and 0xFF} " +
                    "len=${body.size - 24}",
            )
        }
        val payload = body.copyOfRange(24, body.size)
        if (params.encrypted && (flags and 1) != 0 && payload.size >= 36) {
            try {
                val first = CryptoUtils.aesEcbDecryptNoPadding(aesKey, payload.copyOfRange(4, 20))
                val second = CryptoUtils.aesEcbDecryptNoPadding(aesKey, payload.copyOfRange(20, 36))
                System.arraycopy(first, 0, payload, 4, 16)
                System.arraycopy(second, 0, payload, 20, 16)
            } catch (error: Exception) {
                throw P2pException(AppStrings.get(R.string.p2p_video_decrypt_failed))
            }
        }
        return VideoFrame(
            channel = channel,
            codec = codec,
            flags = flags,
            width = width,
            height = height,
            seq = u16(body, 6),
            useCount = body[5].toInt() and 0xFF,
            timestamp = readU32(body, 12),
            timestampMs = readU32(body, 20),
            presentationTimeUs = System.nanoTime() / 1000L,
            data = payload,
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val current = transport
        transport = null
        if (current != null) {
            runCatching { current.close() }
            val deadline = System.currentTimeMillis() + 1500
            for (thread in threads) {
                if (thread === Thread.currentThread()) continue
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) break
                try {
                    thread.join(left)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        commandQueues.clear()
        releaseGate()
    }

    companion object {
        private const val MAX_BODY_BYTES = 4L * 1024L * 1024L
        private const val NONCE_CHARS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

        private fun put16(buffer: ByteArray, offset: Int, value: Int) {
            buffer[offset] = ((value ushr 8) and 0xFF).toByte()
            buffer[offset + 1] = (value and 0xFF).toByte()
        }

        private fun put32(buffer: ByteArray, offset: Int, value: Int) {
            buffer[offset] = ((value ushr 24) and 0xFF).toByte()
            buffer[offset + 1] = ((value ushr 16) and 0xFF).toByte()
            buffer[offset + 2] = ((value ushr 8) and 0xFF).toByte()
            buffer[offset + 3] = (value and 0xFF).toByte()
        }

        private fun u16(buffer: ByteArray, offset: Int): Int =
            ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)

        private fun readU32(buffer: ByteArray, offset: Int): Int =
            ((buffer[offset].toInt() and 0xFF) shl 24) or
                ((buffer[offset + 1].toInt() and 0xFF) shl 16) or
                ((buffer[offset + 2].toInt() and 0xFF) shl 8) or
                (buffer[offset + 3].toInt() and 0xFF)
    }
}

private object P2pGate {
    val semaphore = Semaphore(1, true)
}

object TnpCommands {
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun livePayload(resolution: Int): ByteArray =
        byteArrayOf(1, resolution.coerceIn(0, 2).toByte(), 1, 0)

    fun playbackPayload(start: String, resolution: Int): ByteArray {
        val dateTime = try {
            LocalDateTime.parse(start.trim(), TIME_FORMAT)
        } catch (_: Exception) {
            throw P2pException(AppStrings.get(R.string.p2p_invalid_playback_time, start))
        }
        val payload = ByteArray(12)
        payload[0] = 1
        payload[1] = resolution.coerceIn(0, 2).toByte()
        payload[2] = 1
        payload[3] = 0
        writeSTimeDay(payload, 4, dateTime)
        return payload
    }

    fun listEventsPayload(fromEpochSeconds: Long, toEpochSeconds: Long): ByteArray {
        val payload = ByteArray(22)
        writeEventQueryTime(payload, 4, fromEpochSeconds)
        writeEventQueryTime(payload, 12, toEpochSeconds)
        payload[20] = 0
        payload[21] = 0
        return payload
    }

    private fun writeEventQueryTime(out: ByteArray, offset: Int, epochSeconds: Long) {
        val dateTime = Instant.ofEpochSecond(epochSeconds).atZone(ZoneOffset.UTC).toLocalDateTime()
            .withSecond(0)
        writeSTimeDay(out, offset, dateTime)
    }

    private fun writeSTimeDay(out: ByteArray, offset: Int, epochSeconds: Long) {
        val dateTime = Instant.ofEpochSecond(epochSeconds).atZone(ZoneOffset.UTC).toLocalDateTime()
        writeSTimeDay(out, offset, dateTime)
    }

    private fun writeSTimeDay(out: ByteArray, offset: Int, dateTime: LocalDateTime) {
        val year = dateTime.year
        out[offset] = ((year ushr 8) and 0xFF).toByte()
        out[offset + 1] = (year and 0xFF).toByte()
        out[offset + 2] = dateTime.monthValue.toByte()
        out[offset + 3] = dateTime.dayOfMonth.toByte()
        // wday: domenica = 1 ... sabato = 7 (come nel bridge C).
        out[offset + 4] = (dateTime.dayOfWeek.value % 7 + 1).toByte()
        out[offset + 5] = dateTime.hour.toByte()
        out[offset + 6] = dateTime.minute.toByte()
        out[offset + 7] = dateTime.second.toByte()
    }

    fun parseEventList(data: ByteArray): List<SdEvent> {
        if (data.size < 12) return emptyList()
        val count = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
        val safeCount = count.coerceAtMost(5000)
        val out = ArrayList<SdEvent>(safeCount)
        for (index in 0 until safeCount) {
            val offset = 12 + index * 12
            if (offset + 12 > data.size) break
            val year = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val month = data[offset + 2].toInt() and 0xFF
            val day = data[offset + 3].toInt() and 0xFF
            val hour = data[offset + 5].toInt() and 0xFF
            val minute = data[offset + 6].toInt() and 0xFF
            val second = data[offset + 7].toInt() and 0xFF
            val duration = ByteBuffer.wrap(data, offset + 8, 4).order(ByteOrder.BIG_ENDIAN).int
            if (year == 0 || month == 0 || day == 0) continue
            val start = String.format(
                java.util.Locale.ROOT,
                "%04d-%02d-%02d %02d:%02d:%02d",
                year, month, day, hour, minute, second,
            )
            out.add(SdEvent(start = start, duration = if (duration < 0) 0 else duration))
        }
        return out
    }

    /** Sposta avanti di [seconds] un orario camera `YYYY-MM-DD HH:MM:SS` (UTC). */
    fun shiftDeviceTime(start: String, seconds: Int): String {
        return try {
            val base = LocalDateTime.parse(start.trim(), TIME_FORMAT)
            TIME_FORMAT.format(base.plusSeconds(seconds.coerceAtLeast(0).toLong()))
        } catch (_: Exception) {
            start
        }
    }
}
