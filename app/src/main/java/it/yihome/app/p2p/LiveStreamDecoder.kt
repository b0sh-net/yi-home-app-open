package it.yihome.app.p2p

import it.yihome.app.core.AppStrings
import it.yihome.app.R
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decodifica H.264 Annex-B in arrivo dal P2P e lo disegna direttamente su una
 * Surface. I primi frame vengono accumulati finché non compaiono SPS e PPS,
 * usati come csd-0/csd-1 per configurare MediaCodec.
 */
class LiveStreamDecoder(
    private val surface: Surface,
    private val onFirstFrame: () -> Unit,
    private val onError: (String) -> Unit,
) {
    private val queue = LinkedBlockingQueue<VideoFrame>()
    private val running = AtomicBoolean(true)
    private var firstFrameNotified = false

    // Riordino come nel client originale: l'I-frame apre il GOP e i P-frame
    // vengono consegnati solo in sequenza continua, accumulando eventuali
    // frame in anticipo (es. P arrivati prima dell'I a causa della banda P2P).
    private val reorderLock = Any()
    private val reorderQueue = java.util.TreeMap<Int, VideoFrame>()
    private var haveIFrame = false
    private var lastSeq = 0

    private val thread = Thread({ loop() }, "yi-h264-decoder").apply { isDaemon = true }

    fun start() {
        thread.start()
    }

    fun submit(frame: VideoFrame) {
        if (!running.get()) return
        synchronized(reorderLock) {
            val seq = frame.seq and 0xFFFF
            val isIFrame = (frame.flags and 1) != 0
            if (isIFrame) {
                haveIFrame = true
                lastSeq = seq
                // Scarta eventuali P-frame rimasti in attesa di un I precedente.
                val iterator = reorderQueue.keys.iterator()
                while (iterator.hasNext()) {
                    val key = iterator.next()
                    val diff = (key - seq) and 0xFFFF
                    if (diff == 0 || diff > 0x8000) iterator.remove()
                }
                offer(frame)
                drainContiguous()
                return
            }
            if (!haveIFrame) {
                if (reorderQueue.size >= 150) reorderQueue.remove(reorderQueue.firstKey())
                reorderQueue[seq] = frame
                return
            }
            val diff = (seq - lastSeq) and 0xFFFF
            when {
                diff == 0 || diff > 0x8000 -> Unit // duplicato o vecchio
                diff == 1 -> {
                    lastSeq = seq
                    offer(frame)
                    drainContiguous()
                }
                else -> {
                    if (reorderQueue.size >= 150) reorderQueue.remove(reorderQueue.firstKey())
                    reorderQueue[seq] = frame
                }
            }
        }
    }

    private fun drainContiguous() {
        while (true) {
            val next = (lastSeq + 1) and 0xFFFF
            val frame = reorderQueue.remove(next) ?: return
            lastSeq = next
            offer(frame)
        }
    }

    private fun offer(frame: VideoFrame) {
        // Se il decoder è momentaneamente indietro teniamo solo i frame più recenti.
        while (queue.size > 120) queue.poll()
        queue.offer(frame)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        queue.clear()
        synchronized(reorderLock) { reorderQueue.clear() }
        thread.interrupt()
        try {
            thread.join(1500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun loop() {
        var codec: MediaCodec? = null
        val pending = ArrayDeque<VideoFrame>()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var firstPendingAt = 0L
        try {
            while (running.get()) {
                val active = codec
                if (active == null) {
                    val frame = queue.poll(50, TimeUnit.MILLISECONDS)
                    if (frame != null) {
                        if (pending.isEmpty()) firstPendingAt = System.currentTimeMillis()
                        pending.addLast(frame)
                        if (sps == null || pps == null) {
                            val found = scanParameterSets(frame.data, sps, pps)
                            sps = found.first
                            pps = found.second
                        }
                    }
                    if (pending.isEmpty()) continue
                    val haveCsd = sps != null && pps != null
                    val timedOut = System.currentTimeMillis() - firstPendingAt > 2500L
                    if (!haveCsd && !timedOut) continue
                    codec = createCodec(pending, sps, pps)
                    val buffered = pending.toList()
                    pending.clear()
                    for (item in buffered) {
                        if (!running.get()) break
                        feedAndDrain(codec, item)
                    }
                    continue
                }

                val frame = queue.poll(15, TimeUnit.MILLISECONDS)
                if (frame != null) {
                    feedAndDrain(active, frame)
                } else {
                    drainOutputs(active)
                }
            }
        } catch (error: Throwable) {
            if (running.get()) {
                val message = error.message?.takeIf { it.isNotBlank() }
                    ?: AppStrings.get(R.string.p2p_decoder_unavailable)
                onError(message)
            }
        } finally {
            val active = codec
            if (active != null) {
                runCatching { active.stop() }
                runCatching { active.release() }
            }
        }
    }

    private fun createCodec(
        pending: ArrayDeque<VideoFrame>,
        sps: ByteArray?,
        pps: ByteArray?,
    ): MediaCodec {
        val sizeFrame = pending.firstOrNull { it.width in 16..4096 && it.height in 16..4096 }
        val width = sizeFrame?.width ?: 1280
        val height = sizeFrame?.height ?: 720
        val maxInput = maxOf(2 * 1024 * 1024, pending.maxOf { it.data.size } + 4096)
        val withCsd = sps != null && pps != null
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInput)
            if (withCsd) {
                setByteBuffer("csd-0", ByteBuffer.wrap(sps))
                setByteBuffer("csd-1", ByteBuffer.wrap(pps))
            }
        }
        return try {
            createAndStart(format)
        } catch (firstError: Throwable) {
            if (!withCsd) throw firstError
            // Alcuni decoder rifiutano csd esterni: riprova lasciando SPS/PPS nel flusso.
            val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInput)
            }
            try {
                createAndStart(fallback)
            } catch (_: Throwable) {
                throw firstError
            }
        }
    }

    private fun createAndStart(format: MediaFormat): MediaCodec {
        val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            decoder.configure(format, surface, null, 0)
            decoder.start()
            return decoder
        } catch (error: Throwable) {
            runCatching { decoder.release() }
            throw error
        }
    }

    private fun feedAndDrain(codec: MediaCodec, frame: VideoFrame) {
        var tries = 0
        while (running.get()) {
            val inputIndex = codec.dequeueInputBuffer(10_000)
            if (inputIndex >= 0) {
                val buffer = codec.getInputBuffer(inputIndex)
                    ?: throw IllegalStateException(AppStrings.get(R.string.p2p_decoder_input_unavailable))
                if (frame.data.size > buffer.capacity()) {
                    throw IllegalStateException(AppStrings.get(R.string.p2p_frame_too_large))
                }
                buffer.clear()
                buffer.put(frame.data)
                val pts = frame.presentationTimeUs.takeIf { it > 0L } ?: (System.nanoTime() / 1000L)
                val flags = if ((frame.flags and 1) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                codec.queueInputBuffer(inputIndex, 0, frame.data.size, pts, flags)
                drainOutputs(codec)
                return
            }
            drainOutputs(codec)
            tries++
            if (tries > 600) {
                throw IllegalStateException(AppStrings.get(R.string.p2p_decoder_stuck))
            }
        }
    }

    private fun drainOutputs(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            val outputIndex = codec.dequeueOutputBuffer(info, 0)
            if (outputIndex >= 0) {
                codec.releaseOutputBuffer(outputIndex, true)
                if (!firstFrameNotified) {
                    firstFrameNotified = true
                    onFirstFrame()
                }
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
            } else {
                return
            }
        }
    }

    /** Cerca SPS (tipo 7) e PPS (tipo 8) nel frame e li restituisce con start code. */
    private fun scanParameterSets(
        data: ByteArray,
        currentSps: ByteArray?,
        currentPps: ByteArray?,
    ): Pair<ByteArray?, ByteArray?> {
        var sps = currentSps
        var pps = currentPps
        if (sps != null && pps != null) return sps to pps
        val starts = startCodes(data)
        for (index in starts.indices) {
            val start = starts[index].first
            val prefix = starts[index].second
            val nalHeader = start + prefix
            if (nalHeader >= data.size) continue
            val end = if (index + 1 < starts.size) starts[index + 1].first else data.size
            if (end <= nalHeader) continue
            val type = data[nalHeader].toInt() and 0x1F
            if ((type == 7 && sps == null) || (type == 8 && pps == null)) {
                val unit = ByteArray(4 + (end - nalHeader))
                unit[0] = 0
                unit[1] = 0
                unit[2] = 0
                unit[3] = 1
                System.arraycopy(data, nalHeader, unit, 4, end - nalHeader)
                if (type == 7) sps = unit else pps = unit
            }
        }
        return sps to pps
    }

    private fun startCodes(data: ByteArray): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i + 2 < data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) {
                    result.add(i to 3)
                    i += 3
                    continue
                }
                if (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) {
                    result.add(i to 4)
                    i += 4
                    continue
                }
            }
            i++
        }
        return result
    }
}
