package it.yihome.app.p2p.pppp

import it.yihome.app.core.AppStrings
import it.yihome.app.R
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.min
import kotlin.math.max

/**
 * Trasporto CS2 PPPP in Kotlin puro su UDP.
 *
 * Supporta il dialogo con i server directory (HELLO, P2P_REQ, LIST_REQ), il
 * relay esteso usato dalle telecamere YI (0x70/0x71/0x74/0x75/0x80..0x84),
 * l'eventuale collegamento diretto e il multiplexing DRW sui canali 0..7.
 * Non usa la libreria nativa libPPPP_API.
 */
class Cs2PpppSession(
    private val did: String,
    initString: String,
    private val connectKey: String,
    private val preferRelay: Boolean = true,
    private val directTimeoutMs: Long = 4500L,
    private val relayTimeoutMs: Long = 14000L,
) : Closeable {
    private val parts = PpppProtocol.parseDid(did)
    private val uid = PpppProtocol.packUid(parts)
    private val serverAddresses: List<InetSocketAddress> =
        PpppProtocol.decodeInitString(initString).map {
            InetSocketAddress(InetAddress.getByName(it), PpppProtocol.DEFAULT_DIR_PORT)
        }
    private val keyBytes = connectKey.toByteArray(Charsets.US_ASCII)

    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile
    private var closeCode: Int = -3014
    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var peer: InetSocketAddress? = null
    @Volatile
    private var viaRelay: Boolean = false

    private val receiveLock = Any()
    private val sendLock = Any()
    private val pendingLock = Any()
    private val pending = HashMap<Long, PendingPacket>()
    private val sendIndexes = IntArray(8)
    private val channelBuffers = Array(8) { ChannelBuffer() }
    private val reorderStates = Array(8) { ReorderState() }
    private var rxThread: Thread? = null
    private var lastPunchReply = 0L

    private data class PendingPacket(
        val channel: Int,
        val index: Int,
        val packet: ByteArray,
        val address: InetSocketAddress,
        val createdAt: Long,
        var lastSentAt: Long,
        var attempts: Int,
    )

    private class ReorderState {
        var expected: Int = -1
        val buffered = TreeMap<Int, ByteArray>()
        var lastRequestAt: Long = 0L
    }

    fun connect() {
        if (!running.compareAndSet(false, true)) return
        val sock = DatagramSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(0))
            soTimeout = 150
        }
        socket = sock
        try {
            val wan = doHello(sock)
            Log.d(TAG, "server=${serverAddresses.map { it.address.hostAddress }} wan=${wan.address.hostAddress}:${wan.port}")
            var result: Pair<InetSocketAddress, Boolean>? = null
            if (preferRelay) {
                result = try {
                    openRelay(sock, wan, relayTimeoutMs) to true
                } catch (error: Exception) {
                    Log.w(TAG, "Relay PPPP non riuscito: ${error.message}; provo diretto")
                    null
                }
                if (result == null) {
                    result = try {
                        openDirect(sock, wan, directTimeoutMs) to false
                    } catch (error: Exception) {
                        throw IOException(AppStrings.get(R.string.pppp_connect_failed_relay_direct, error.message.orEmpty()))
                    }
                }
            } else {
                result = try {
                    openDirect(sock, wan, directTimeoutMs) to false
                } catch (error: Exception) {
                    Log.w(TAG, "Diretto PPPP non riuscito: ${error.message}; provo relay")
                    null
                }
                if (result == null) {
                    result = try {
                        openRelay(sock, wan, relayTimeoutMs) to true
                    } catch (error: Exception) {
                        throw IOException(AppStrings.get(R.string.pppp_connect_failed_direct_relay, error.message.orEmpty()))
                    }
                }
            }
            val target = result.first
            peer = target
            viaRelay = result.second
            Log.d(TAG, "PPP connected did=$did via=${if (viaRelay) "relay" else "direct"} peer=${target.address.hostAddress}:${target.port}")
            sendInitialBurst(sock, target)
            rxThread = Thread({ rxLoop() }, "yi-pppp-rx").apply {
                isDaemon = true
                start()
            }
        } catch (error: Throwable) {
            closeInternal(-3014)
            throw if (error is IOException) error else IOException(error.message ?: AppStrings.get(R.string.pppp_error))
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    private fun doHello(sock: DatagramSocket): InetSocketAddress {
        val hello = PpppProtocol.header(PpppProtocol.MSG_HELLO, 0)
        serverAddresses.forEach { sendPacket(sock, hello, it) }
        var wan: InetSocketAddress? = null
        pollPackets(sock, nowMs() + 1600L) { data, addr ->
            if (data.size >= 20 && data[0].toInt() and 0xFF == PpppProtocol.MAGIC &&
                (data[1].toInt() and 0xFF) == PpppProtocol.MSG_HELLO_ACK
            ) {
                val sa = PpppProtocol.parseSockaddr(data, 4)
                if (sa != null) {
                    wan = InetSocketAddress(InetAddress.getByName(sa.first), sa.second)
                    Log.d(TAG, "HELLO_ACK wan=${sa.first}:${sa.second} via ${addr.address.hostAddress}")
                    return@pollPackets true
                }
            }
            false
        }
        return wan ?: throw IOException(AppStrings.get(R.string.pppp_no_hello_ack))
    }

    private fun sendP2pReq(sock: DatagramSocket, wan: InetSocketAddress) {
        val sa = PpppProtocol.packSockaddr(wan.address, wan.port)
        val body = ByteArray(uid.size + sa.size)
        System.arraycopy(uid, 0, body, 0, uid.size)
        System.arraycopy(sa, 0, body, uid.size, sa.size)
        val pkt = PpppProtocol.packet(PpppProtocol.MSG_P2P_REQ, body)
        serverAddresses.forEach { sendPacket(sock, pkt, it) }
    }

    private fun openDirect(sock: DatagramSocket, wan: InetSocketAddress, timeoutMs: Long): InetSocketAddress {
        val deadline = nowMs() + timeoutMs
        val targets = LinkedHashSet<InetSocketAddress>()
        var peerAddress: InetSocketAddress? = null
        var lastReq = 0L
        var lastPunch = 0L
        sendP2pReq(sock, wan)
        lastReq = nowMs()
        pollPackets(sock, deadline, onTimeout = {
            val now = nowMs()
            if (now - lastReq > 1500L) {
                sendP2pReq(sock, wan)
                lastReq = now
            }
            if (targets.isNotEmpty() && now - lastPunch > 220L) {
                sendPunches(sock, targets)
                lastPunch = now
            }
            false
        }) { data, addr ->
            if (data.size < 2 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return@pollPackets false
            when (data[1].toInt() and 0xFF) {
                PpppProtocol.MSG_P2P_REQ_ACK -> {
                    if (data.size >= 5 && (data[4].toInt() and 0xFF) != 0) {
                        throw IOException(AppStrings.get(R.string.pppp_directory_result, "%02x".format(data[4].toInt() and 0xFF)))
                    }
                    false
                }
                PpppProtocol.MSG_PUNCH_TO -> {
                    PpppProtocol.parseSockaddr(data, 4)?.let { sa ->
                        targets.add(InetSocketAddress(InetAddress.getByName(sa.first), sa.second))
                        Log.d(TAG, "PUNCH_TO ${sa.first}:${sa.second}")
                    }
                    false
                }
                PpppProtocol.MSG_PUNCH_PKT,
                PpppProtocol.MSG_P2P_RDY,
                PpppProtocol.MSG_ALIVE,
                PpppProtocol.MSG_DRW,
                -> {
                    peerAddress = addr
                    true
                }
                else -> false
            }
        }
        return peerAddress ?: throw IOException(AppStrings.get(R.string.pppp_direct_timeout))
    }

    private fun sendPunches(sock: DatagramSocket, targets: Collection<InetSocketAddress>) {
        val pkt = PpppProtocol.uidPacket(PpppProtocol.MSG_PUNCH_PKT, uid)
        for (target in targets) {
            for (delta in -3..3) {
                val port = target.port + delta
                if (port in 1..65535) {
                    sendPacket(sock, pkt, InetSocketAddress(target.address, port))
                }
            }
        }
    }

    private fun wakeDevice(sock: DatagramSocket, wan: InetSocketAddress, waitMs: Long) {
        sendP2pReq(sock, wan)
        var acked = false
        pollPackets(sock, nowMs() + waitMs) { data, _ ->
            if (data.size < 2 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return@pollPackets false
            val type = data[1].toInt() and 0xFF
            if (type == PpppProtocol.MSG_P2P_REQ_ACK) {
                Log.d(TAG, "P2P_REQ_ACK 0x${"%02x".format(data.getOrElse(4) { 0 }.toInt() and 0xFF)}")
                acked = true
                true
            } else {
                false
            }
        }
        if (acked) {
            // Lascia un breve margine perché il device riceva la notifica di wake.
            try {
                Thread.sleep(120L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun openRelay(sock: DatagramSocket, wan: InetSocketAddress, timeoutMs: Long): InetSocketAddress {
        val overallDeadline = nowMs() + timeoutMs
        wakeDevice(sock, wan, 700L)

        val list1 = PpppProtocol.packet(PpppProtocol.MSG_LIST_REQ1, uid)
        val list = PpppProtocol.header(PpppProtocol.MSG_LIST_REQ, 0)
        serverAddresses.forEach {
            sendPacket(sock, list1, it)
            sendPacket(sock, list, it)
        }
        val relays = LinkedHashSet<InetSocketAddress>()
        var firstRelayAt = 0L
        pollPackets(sock, minOf(overallDeadline, nowMs() + 1100L)) { data, addr ->
            if (data.size < 2 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return@pollPackets false
            when (data[1].toInt() and 0xFF) {
                PpppProtocol.MSG_LIST_REQ_ACK -> {
                    if (data.size >= 8) {
                        val count = data[4].toInt() and 0xFF
                        var off = 8
                        repeat(count) {
                            if (off + 16 <= data.size) {
                                PpppProtocol.parseSockaddr(data, off)?.let { sa ->
                                    relays.add(InetSocketAddress(InetAddress.getByName(sa.first), sa.second))
                                }
                            }
                            off += 16
                        }
                    }
                }
                PpppProtocol.MSG_RLY_TO -> {
                    PpppProtocol.parseSockaddr(data, 4)?.let { sa ->
                        relays.add(InetSocketAddress(InetAddress.getByName(sa.first), sa.second))
                    }
                }
            }
            if (relays.isNotEmpty()) {
                val now = nowMs()
                if (firstRelayAt == 0L) firstRelayAt = now
                if (now - firstRelayAt >= 160L) return@pollPackets true
            }
            false
        }
        Log.d(TAG, "Relay disponibili: ${relays.map { "${it.address.hostAddress}:${it.port}" }}")
        if (relays.isEmpty()) throw IOException(AppStrings.get(R.string.pppp_no_relays))

        var lastError: String = AppStrings.get(R.string.pppp_no_relay_fallback)
        for (relay in relays) {
            if (nowMs() >= overallDeadline) break
            try {
                return tryOneRelay(sock, relay, overallDeadline)
            } catch (error: Exception) {
                lastError = "${relay.address.hostAddress}:${relay.port}: ${error.message}"
                Log.w(TAG, "Relay fallito: $lastError")
            }
        }
        throw IOException(AppStrings.get(R.string.pppp_relay_unavailable, lastError))
    }

    private fun tryOneRelay(
        sock: DatagramSocket,
        relay: InetSocketAddress,
        overallDeadline: Long,
    ): InetSocketAddress {
        val relayIp = relay.address
        val relayPort = relay.port

        sendPacket(sock, PpppProtocol.header(PpppProtocol.MSG_RLY_HELLO, 0), relay)
        var helloAck = false
        pollPackets(sock, minOf(overallDeadline, nowMs() + 1000L)) { data, addr ->
            if (addr.address == relayIp && data.size >= 4 &&
                data[0].toInt() and 0xFF == PpppProtocol.MAGIC &&
                (data[1].toInt() and 0xFF) == PpppProtocol.MSG_RLY_HELLO_ACK
            ) {
                helloAck = true
                true
            } else {
                false
            }
        }
        if (!helloAck) throw IOException(AppStrings.get(R.string.pppp_rly_hello_no_response))

        val nonce = PpppProtocol.makeRelayNonce()
        val signedText = nonce + ":".toByteArray(Charsets.US_ASCII) + did.toByteArray(Charsets.US_ASCII)
        val signature = PpppProtocol.hmacSha1HexUpper32(keyBytes, signedText)
        val body = ByteArray(uid.size + nonce.size + signature.size)
        System.arraycopy(uid, 0, body, 0, uid.size)
        System.arraycopy(nonce, 0, body, uid.size, nonce.size)
        System.arraycopy(signature, 0, body, uid.size + nonce.size, signature.size)
        if (body.size != 84) throw IOException(AppStrings.get(R.string.pppp_rly_port_body_invalid))
        sendPacket(sock, PpppProtocol.packet(PpppProtocol.MSG_RLY_PORT_EX, body), relay)

        var magic: ByteArray? = null
        var allocatedPort = 0
        pollPackets(sock, minOf(overallDeadline, nowMs() + 1200L)) { data, addr ->
            if (addr.address != relayIp || data.size < 12 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) {
                return@pollPackets false
            }
            val type = data[1].toInt() and 0xFF
            if (type == PpppProtocol.MSG_RLY_PORT_EX_ACK || type == PpppProtocol.MSG_RLY_PORT_ACK) {
                magic = data.copyOfRange(4, 8)
                allocatedPort = PpppProtocol.u16Be(data, 8)
                true
            } else {
                false
            }
        }
        val magicBytes = magic ?: throw IOException(AppStrings.get(R.string.pppp_rly_port_ack_missing))
        Log.d(TAG, "RLY_PORT_ACK relay=${relayIp.hostAddress}:$relayPort magic=${magicBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }} aport=$allocatedPort")

        fun rlyReq(port: Int): ByteArray {
            val sa = PpppProtocol.packSockaddr(relayIp, port)
            val reqBody = ByteArray(uid.size + sa.size + magicBytes.size)
            System.arraycopy(uid, 0, reqBody, 0, uid.size)
            System.arraycopy(sa, 0, reqBody, uid.size, sa.size)
            System.arraycopy(magicBytes, 0, reqBody, uid.size + sa.size, magicBytes.size)
            return PpppProtocol.packet(PpppProtocol.MSG_RLY_REQ, reqBody)
        }

        val reqMain = rlyReq(relayPort)
        val reqAlloc = if (allocatedPort in 1..65535) rlyReq(allocatedPort) else null
        serverAddresses.forEach {
            sendPacket(sock, reqMain, it)
            if (reqAlloc != null) sendPacket(sock, reqAlloc, it)
        }

        var earlyPeer: InetSocketAddress? = null
        var requestAck = false
        pollPackets(sock, minOf(overallDeadline, nowMs() + 900L)) { data, addr ->
            if (data.size < 2 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return@pollPackets false
            val type = data[1].toInt() and 0xFF
            if (type == PpppProtocol.MSG_RLY_REQ_ACK && data.size >= 5 && (data[4].toInt() and 0xFF) == 0) {
                requestAck = true
                true
            } else if (addr.address == relayIp && isPeerData(type)) {
                earlyPeer = addr
                true
            } else {
                false
            }
        }
        if (earlyPeer != null) return earlyPeer!!
        if (!requestAck) throw IOException(AppStrings.get(R.string.pppp_rly_req_no_ack))

        var peerAddress: InetSocketAddress? = null
        var lastKnock = 0L
        var lastReq = nowMs()
        val knockBody = ByteArray(4 + uid.size + 4)
        System.arraycopy(magicBytes, 0, knockBody, 0, 4)
        System.arraycopy(uid, 0, knockBody, 4, uid.size)
        val knockPacket = PpppProtocol.packet(PpppProtocol.MSG_RLY_PKT, knockBody)
        val relayAlloc = if (allocatedPort in 1..65535) InetSocketAddress(relayIp, allocatedPort) else null

        while (peerAddress == null) {
            val now = nowMs()
            if (now >= overallDeadline) throw IOException(AppStrings.get(R.string.pppp_rly_rdy_timeout))
            if (now - lastKnock > 250L) {
                sendPacket(sock, knockPacket, relay)
                if (relayAlloc != null) sendPacket(sock, knockPacket, relayAlloc)
                lastKnock = now
            }
            if (now - lastReq > 1500L) {
                serverAddresses.forEach {
                    sendPacket(sock, reqMain, it)
                    if (reqAlloc != null) sendPacket(sock, reqAlloc, it)
                }
                lastReq = now
            }
            pollPackets(sock, minOf(overallDeadline, now + 300L)) { data, addr ->
                if (data.size < 2 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return@pollPackets false
                val type = data[1].toInt() and 0xFF
                if (addr.address == relayIp && isPeerData(type)) {
                    if (type == PpppProtocol.MSG_RLY_RDY && data.size >= 24) {
                        val bodyUid = data.copyOfRange(4, 24)
                        if (!bodyUid.contentEquals(uid)) {
                            Log.d(TAG, "RLY_RDY per altro UID, ignorato")
                            return@pollPackets false
                        }
                    }
                    peerAddress = addr
                    Log.d(TAG, "RLY_RDY TYPE=0x${"%02x".format(type)} peer=${addr.address.hostAddress}:${addr.port}")
                    true
                } else {
                    false
                }
            }
        }
        return peerAddress!!
    }

    private fun isPeerData(type: Int): Boolean = when (type) {
        PpppProtocol.MSG_RLY_RDY,
        PpppProtocol.MSG_PUNCH_PKT,
        PpppProtocol.MSG_P2P_RDY,
        PpppProtocol.MSG_RLY_PKT,
        PpppProtocol.MSG_ALIVE,
        PpppProtocol.MSG_DRW,
        PpppProtocol.MSG_REPORT_SESSION_RDY,
        -> true
        else -> false
    }

    private fun sendInitialBurst(sock: DatagramSocket, target: InetSocketAddress) {
        sendPacket(sock, PpppProtocol.uidPacket(PpppProtocol.MSG_RLY_RDY, uid), target)
        sendPacket(sock, PpppProtocol.uidPacket(PpppProtocol.MSG_P2P_RDY, uid), target)
        sendPacket(sock, PpppProtocol.uidPacket(PpppProtocol.MSG_PUNCH_PKT, uid), target)
        val alive = PpppProtocol.header(PpppProtocol.MSG_ALIVE, 0)
        repeat(8) { sendPacket(sock, alive, target) }
    }

    private fun rxLoop() {
        val sock = socket ?: return
        val buffer = ByteArray(65535)
        var lastAlive = nowMs()
        while (running.get() && !closed.get()) {
            val now = nowMs()
            peer?.let { currentPeer ->
                if (now - lastAlive >= 1000L) {
                    sendPacket(sock, PpppProtocol.header(PpppProtocol.MSG_ALIVE, 0), currentPeer)
                    lastAlive = now
                }
                retransmitPending(sock, now)
                requestMissing(sock, currentPeer, now)
            }
            try {
                sock.soTimeout = 150
                val packet = DatagramPacket(buffer, buffer.size)
                sock.receive(packet)
                val addr = packet.socketAddress as? InetSocketAddress ?: continue
                val data = buffer.copyOf(packet.length)
                synchronized(receiveLock) { handleIncoming(sock, data, addr) }
            } catch (_: SocketTimeoutException) {
                // ciclo di manutenzione
            } catch (_: SocketException) {
                if (running.get() && !closed.get()) closeInternal(-3014)
                break
            } catch (error: Throwable) {
                if (running.get() && !closed.get()) {
                    Log.w(TAG, "Errore ricezione PPPP: ${error.message}")
                }
            }
        }
    }

    private fun handleIncoming(sock: DatagramSocket, data: ByteArray, addr: InetSocketAddress) {
        if (data.size < 4 || data[0].toInt() and 0xFF != PpppProtocol.MAGIC) return
        val type = data[1].toInt() and 0xFF
        val bodyLen = PpppProtocol.u16Be(data, 2)
        val end = minOf(data.size, 4 + bodyLen)
        when (type) {
            PpppProtocol.MSG_DRW -> {
                if (end < 8) return
                val payloadEnd = minOf(end, data.size)
                val payloadLen = payloadEnd - 8
                val sockaddr = addr
                val currentPeer = peer
                if (currentPeer != null && addr.address == currentPeer.address) {
                    peer = addr
                }
                if (payloadLen >= 0) {
                    val channel = data[5].toInt() and 0xFF
                    val index = PpppProtocol.u16Be(data, 6)
                    sendPacket(sock, PpppProtocol.packDrwAck(channel, index), sockaddr)
                    if (payloadLen > 0) {
                        deliver(channel, index, data.copyOfRange(8, payloadEnd))
                    }
                } else {
                    Log.w(TAG, "DRW troppo corto da ${addr.address.hostAddress}:${addr.port}")
                }
            }
            PpppProtocol.MSG_DRW_ACK -> {
                if (end >= 10) {
                    val channel = data[5].toInt() and 0xFF
                    val count = PpppProtocol.u16Be(data, 6)
                    for (i in 0 until count.coerceAtMost(64)) {
                        val off = 8 + i * 2
                        if (off + 2 <= end) {
                            acknowledgePending(channel, PpppProtocol.u16Be(data, off))
                        }
                    }
                }
            }
            PpppProtocol.MSG_DRW_REQ -> {
                if (end >= 8) {
                    val channel = data[5].toInt() and 0xFF
                    val index = PpppProtocol.u16Be(data, 6)
                    resendPending(sock, channel, index, addr)
                }
            }
            PpppProtocol.MSG_ALIVE -> {
                sendPacket(sock, PpppProtocol.header(PpppProtocol.MSG_ALIVE_ACK, 0), addr)
            }
            PpppProtocol.MSG_PUNCH_PKT -> {
                val now = nowMs()
                if (now - lastPunchReply > 400L) {
                    lastPunchReply = now
                    sendPacket(sock, PpppProtocol.uidPacket(PpppProtocol.MSG_P2P_RDY, uid), addr)
                }
            }
            PpppProtocol.MSG_RLY_RDY,
            PpppProtocol.MSG_P2P_RDY,
            PpppProtocol.MSG_ALIVE_ACK,
            PpppProtocol.MSG_RLY_PKT,
            -> Unit
            PpppProtocol.MSG_CLOSE -> {
                Log.d(TAG, "Ricevuto MSG_CLOSE da ${addr.address.hostAddress}:${addr.port}")
                closeInternal(-3012)
            }
            else -> Unit
        }
    }

    private fun deliver(channel: Int, index: Int, payload: ByteArray) {
        if (channel !in 0..7) return
        val st = reorderStates[channel]
        if (st.expected == -1) st.expected = index
        val delta = (index - st.expected) and 0xFFFF
        when {
            delta == 0 -> {
                channelBuffers[channel].append(payload)
                st.expected = (index + 1) and 0xFFFF
                while (true) {
                    val next = st.expected
                    val buffered = st.buffered.remove(next) ?: break
                    channelBuffers[channel].append(buffered)
                    st.expected = (next + 1) and 0xFFFF
                }
            }
            delta < 0x8000 -> {
                if (st.buffered.size < 512) {
                    st.buffered[index] = payload
                }
            }
            else -> {
                // duplicato o pacchetto precedente
            }
        }
    }

    private fun requestMissing(sock: DatagramSocket, target: InetSocketAddress, now: Long) {
        for (channel in 0..7) {
            val st = reorderStates[channel]
            if (st.buffered.isNotEmpty() && now - st.lastRequestAt > 300L) {
                st.lastRequestAt = now
                sendPacket(sock, PpppProtocol.packDrwReq(channel, st.expected), target)
            }
        }
    }

    private fun retransmitPending(sock: DatagramSocket, now: Long) {
        val sends = ArrayList<Pair<ByteArray, InetSocketAddress>>()
        synchronized(pendingLock) {
            val iterator = pending.entries.iterator()
            while (iterator.hasNext()) {
                val p = iterator.next().value
                if (now - p.lastSentAt >= 350L) {
                    if (p.attempts >= 10 || now - p.createdAt > 6000L) {
                        iterator.remove()
                    } else {
                        p.lastSentAt = now
                        p.attempts++
                        sends.add(p.packet to p.address)
                    }
                }
            }
        }
        for ((packet, address) in sends) sendPacket(sock, packet, address)
    }

    private fun acknowledgePending(channel: Int, index: Int) {
        synchronized(pendingLock) {
            pending.remove(pendingKey(channel, index))
        }
    }

    private fun resendPending(sock: DatagramSocket, channel: Int, index: Int, addr: InetSocketAddress) {
        val packet = synchronized(pendingLock) { pending[pendingKey(channel, index)]?.packet }
        if (packet != null) sendPacket(sock, packet, addr)
    }

    private fun pendingKey(channel: Int, index: Int): Long =
        ((channel.toLong() and 0xFF) shl 16) or (index.toLong() and 0xFFFF)

    /**
     * Scrive dati sul canale DRW richiesto (0..7). I payload superiori a 1200
     * byte vengono suddivisi in pacchetti con indice sequenziale.
     */
    fun write(channel: Int, data: ByteArray): Int {
        if (closed.get()) return -3014
        val target = peer ?: return -3014
        val sock = socket ?: return -3014
        var offset = 0
        while (offset < data.size) {
            val length = minOf(1200, data.size - offset)
            val payload = data.copyOfRange(offset, offset + length)
            val index: Int
            synchronized(sendLock) {
                index = sendIndexes[channel and 7] and 0xFFFF
                sendIndexes[channel and 7] = (index + 1) and 0xFFFF
            }
            val packet = PpppProtocol.packDrw(payload, channel, index)
            val now = nowMs()
            synchronized(pendingLock) {
                pending[pendingKey(channel, index)] = PendingPacket(
                    channel = channel,
                    index = index,
                    packet = packet,
                    address = target,
                    createdAt = now,
                    lastSentAt = now,
                    attempts = 1,
                )
            }
            sendPacket(sock, packet, target)
            offset += length
        }
        return data.size
    }

    /**
     * Legge dal buffer del canale. Restituisce il numero di byte copiati in
     * [out], oppure -3003 al timeout e un codice negativo se la sessione è chiusa.
     */
    fun read(channel: Int, out: ByteArray, offset: Int, maxLength: Int, timeoutMs: Int): Int {
        if (channel !in 0..7) return -3011
        if (maxLength <= 0) return 0
        return channelBuffers[channel].read(out, offset, maxLength, timeoutMs)
    }

    private fun sendPacket(sock: DatagramSocket, data: ByteArray, address: InetSocketAddress) {
        if (closed.get()) return
        try {
            synchronized(sendLock) {
                if (!sock.isClosed) {
                    sock.send(DatagramPacket(data, data.size, address))
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) Log.w(TAG, "Invio PPPP non riuscito (${address.address.hostAddress}:${address.port}): ${error.message}")
        }
    }

    private inline fun pollPackets(
        sock: DatagramSocket,
        deadlineMs: Long,
        noinline onTimeout: (() -> Boolean)? = null,
        onPacket: (ByteArray, InetSocketAddress) -> Boolean,
    ): Boolean {
        val buf = ByteArray(65535)
        while (true) {
            val left = deadlineMs - nowMs()
            if (left <= 0L) return false
            sock.soTimeout = max(1L, min(left, 150L)).toInt()
            val packet = DatagramPacket(buf, buf.size)
            try {
                sock.receive(packet)
                val addr = packet.socketAddress as? InetSocketAddress ?: continue
                val data = buf.copyOf(packet.length)
                if (onPacket(data, addr)) return true
            } catch (_: SocketTimeoutException) {
                if (onTimeout != null && onTimeout()) return true
            } catch (error: SocketException) {
                if (closed.get()) return false
                throw error
            }
        }
    }

    private fun closeInternal(code: Int) {
        if (!closed.compareAndSet(false, true)) return
        closeCode = code
        running.set(false)
        channelBuffers.forEach { it.close(code) }
        synchronized(pendingLock) { pending.clear() }
    }

    override fun close() {
        val target = peer
        val sock = socket
        if (!closed.get() && target != null && sock != null && !sock.isClosed) {
            runCatching { sendPacket(sock, PpppProtocol.header(PpppProtocol.MSG_CLOSE, 0), target) }
        }
        closeInternal(-3014)
        runCatching { sock?.close() }
        socket = null
        peer = null
        val thread = rxThread
        rxThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(500L) }
        }
    }

    private class ChannelBuffer {
        private val lock = ReentrantLock()
        private val condition = lock.newCondition()
        private val chunks = ArrayDeque<ByteArray>()
        private var headOffset = 0
        private var total = 0
        private var closedCode = 0

        fun append(data: ByteArray) {
            if (data.isEmpty()) return
            lock.withLock {
                if (closedCode != 0) return
                while (chunks.isNotEmpty() && total + data.size > MAX_BUFFER_BYTES) {
                    val first = chunks.removeFirst()
                    total -= (first.size - headOffset)
                    headOffset = 0
                }
                if (data.size > MAX_BUFFER_BYTES) return
                chunks.addLast(data)
                total += data.size
                condition.signalAll()
            }
        }

        fun read(out: ByteArray, offset: Int, maxLength: Int, timeoutMs: Int): Int = lock.withLock {
            val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(0) * 1_000_000L
            while (total == 0) {
                if (closedCode != 0) return closedCode
                if (timeoutMs < 0) {
                    condition.await()
                } else {
                    val remaining = deadlineNs - System.nanoTime()
                    if (remaining <= 0L) return -3003
                    condition.awaitNanos(remaining)
                }
                if (closedCode != 0 && total == 0) return closedCode
            }
            var written = 0
            while (written < maxLength && chunks.isNotEmpty()) {
                val first = chunks.first()
                val available = first.size - headOffset
                val take = min(available, maxLength - written)
                System.arraycopy(first, headOffset, out, offset + written, take)
                written += take
                headOffset += take
                total -= take
                if (headOffset >= first.size) {
                    chunks.removeFirst()
                    headOffset = 0
                }
            }
            written
        }

        fun close(code: Int) {
            lock.withLock {
                if (closedCode == 0) closedCode = code
                condition.signalAll()
            }
        }
    }

    companion object {
        private const val TAG = "YiPppp"
        private const val MAX_BUFFER_BYTES = 8 * 1024 * 1024
    }
}
