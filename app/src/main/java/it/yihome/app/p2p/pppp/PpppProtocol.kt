package it.yihome.app.p2p.pppp

import it.yihome.app.core.AppStrings
import it.yihome.app.R
import java.net.InetAddress
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Costanti e helper del protocollo CS2 PPPP.
 *
 * Port Kotlin delle parti wire necessarie, basato su cs2-pppp (MIT,
 * Copyright (c) 2026 cs2pppp contributors) e sull'osservazione del protocollo
 * usato dalle telecamere YI TNP (handshake relay esteso 0x70/0x71/0x74/0x75).
 */
internal object PpppProtocol {
    const val MAGIC = 0xF1
    const val DEFAULT_DIR_PORT = 32100
    const val DRW_MAGIC = 0xD1

    const val MSG_HELLO = 0x00
    const val MSG_HELLO_ACK = 0x01
    const val MSG_P2P_REQ = 0x20
    const val MSG_P2P_REQ_ACK = 0x21
    const val MSG_PUNCH_TO = 0x40
    const val MSG_PUNCH_PKT = 0x41
    const val MSG_P2P_RDY = 0x42
    const val MSG_LIST_REQ1 = 0x67
    const val MSG_LIST_REQ = 0x68
    const val MSG_LIST_REQ_ACK = 0x69
    const val MSG_RLY_HELLO = 0x70
    const val MSG_RLY_HELLO_ACK = 0x71
    const val MSG_RLY_PORT_ACK = 0x73
    const val MSG_RLY_PORT_EX = 0x74
    const val MSG_RLY_PORT_EX_ACK = 0x75
    const val MSG_RLY_REQ = 0x80
    const val MSG_RLY_REQ_ACK = 0x81
    const val MSG_RLY_TO = 0x82
    const val MSG_RLY_PKT = 0x83
    const val MSG_RLY_RDY = 0x84
    const val MSG_DRW = 0xD0
    const val MSG_DRW_ACK = 0xD1
    const val MSG_DRW_REQ = 0xD2
    const val MSG_ALIVE = 0xE0
    const val MSG_ALIVE_ACK = 0xE1
    const val MSG_CLOSE = 0xF0
    const val MSG_REPORT_SESSION_RDY = 0xF9

    data class DidParts(
        val did: String,
        val prefix: String,
        val serial: Int,
        val check: String,
    )

    fun parseDid(did: String): DidParts {
        val clean = did.trim().uppercase()
        val parts = clean.split('-')
        require(parts.size == 3 && parts[0].isNotEmpty() && parts[1].isNotEmpty() && parts[2].isNotEmpty()) {
            AppStrings.get(R.string.pppp_invalid_did, did)
        }
        require(parts[0].length <= 7 && parts[2].length <= 7) {
            AppStrings.get(R.string.pppp_invalid_did, did)
        }
        val serial = parts[1].toIntOrNull()
            ?: throw IllegalArgumentException(AppStrings.get(R.string.pppp_invalid_did, did))
        require(serial >= 0) { AppStrings.get(R.string.pppp_invalid_did, did) }
        return DidParts(clean, parts[0], serial, parts[2])
    }

    fun packUid(parts: DidParts): ByteArray {
        val out = ByteArray(20)
        val prefix = parts.prefix.toByteArray(Charsets.US_ASCII)
        val check = parts.check.toByteArray(Charsets.US_ASCII)
        System.arraycopy(prefix, 0, out, 0, minOf(prefix.size, 8))
        putU32Be(out, 8, parts.serial)
        System.arraycopy(check, 0, out, 12, minOf(check.size, 8))
        return out
    }

    fun packSockaddr(address: InetAddress, port: Int): ByteArray {
        val out = ByteArray(16)
        putU16Be(out, 0, 2)
        putU16Le(out, 2, port and 0xFFFF)
        val raw = address.address
        // Quirk CS2: i quattro ottetti IPv4 sono in ordine inverso.
        out[4] = raw[3]
        out[5] = raw[2]
        out[6] = raw[1]
        out[7] = raw[0]
        return out
    }

    fun parseSockaddr(data: ByteArray, offset: Int): Pair<String, Int>? {
        if (offset + 8 > data.size) return null
        val port = u16Le(data, offset + 2)
        val ip = "${data[offset + 7].toInt() and 0xFF}." +
            "${data[offset + 6].toInt() and 0xFF}." +
            "${data[offset + 5].toInt() and 0xFF}." +
            "${data[offset + 4].toInt() and 0xFF}"
        return ip to port
    }

    fun header(msgType: Int, bodyLen: Int): ByteArray {
        val out = ByteArray(4)
        out[0] = MAGIC.toByte()
        out[1] = (msgType and 0xFF).toByte()
        putU16Be(out, 2, bodyLen)
        return out
    }

    fun packet(msgType: Int, body: ByteArray): ByteArray {
        val out = ByteArray(4 + body.size)
        out[0] = MAGIC.toByte()
        out[1] = (msgType and 0xFF).toByte()
        putU16Be(out, 2, body.size)
        System.arraycopy(body, 0, out, 4, body.size)
        return out
    }

    fun uidPacket(msgType: Int, uid: ByteArray): ByteArray = packet(msgType, uid)

    fun packDrw(payload: ByteArray, channel: Int, index: Int): ByteArray {
        val out = ByteArray(4 + 4 + payload.size)
        out[0] = MAGIC.toByte()
        out[1] = MSG_DRW.toByte()
        putU16Be(out, 2, 4 + payload.size)
        out[4] = DRW_MAGIC.toByte()
        out[5] = (channel and 0xFF).toByte()
        putU16Be(out, 6, index and 0xFFFF)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    fun packDrwAck(channel: Int, index: Int): ByteArray {
        val out = ByteArray(10)
        out[0] = MAGIC.toByte()
        out[1] = MSG_DRW_ACK.toByte()
        putU16Be(out, 2, 6)
        out[4] = DRW_MAGIC.toByte()
        out[5] = (channel and 0xFF).toByte()
        putU16Be(out, 6, 1) // numero di indici confermati
        putU16Be(out, 8, index and 0xFFFF)
        return out
    }

    fun packDrwReq(channel: Int, index: Int): ByteArray {
        val out = ByteArray(8)
        out[0] = MAGIC.toByte()
        out[1] = MSG_DRW_REQ.toByte()
        putU16Be(out, 2, 4)
        out[4] = MSG_DRW_REQ.toByte()
        out[5] = (channel and 0xFF).toByte()
        putU16Be(out, 6, index and 0xFFFF)
        return out
    }

    fun makeRelayNonce(): ByteArray {
        val charset = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val random = SecureRandom()
        val prefix = "${System.currentTimeMillis() / 1000}:"
        val out = StringBuilder(32)
        out.append(prefix)
        while (out.length < 32) {
            out.append(charset[random.nextInt(charset.length)])
        }
        return out.toString().toByteArray(Charsets.US_ASCII)
    }

    fun hmacSha1HexUpper32(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val digest = mac.doFinal(data)
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(String.format("%02X", b.toInt() and 0xFF))
        }
        return hex.substring(0, 32).toByteArray(Charsets.US_ASCII)
    }

    // Tabella di decodifica dell'InitString CS2 (54 byte).
    private val INIT_LUT = byteArrayOf(
        0xC1.toByte(), 0x6B, 0x8B.toByte(), 0x95.toByte(), 0x97.toByte(), 0x6D, 0xA3.toByte(), 0x47,
        0xE3.toByte(), 0x71, 0xE9.toByte(), 0x67, 0x7F, 0x11, 0x53, 0x4F,
        0x61, 0x65, 0xAD.toByte(), 0xB3.toByte(), 0x89.toByte(), 0x2B, 0x2F, 0x35,
        0xE5.toByte(), 0xA7.toByte(), 0x0D, 0xEF.toByte(), 0xF1.toByte(), 0x05, 0x07, 0x83.toByte(),
        0xFB.toByte(), 0x9D.toByte(), 0x3B, 0xC5.toByte(), 0xC7.toByte(), 0x13, 0x17, 0x1D,
        0x1F, 0x25, 0x29, 0xD3.toByte(), 0xDF.toByte(), 0x49, 0x59, 0x43,
        0x3D, 0xB5.toByte(), 0xBF.toByte(), 0x02, 0x03, 0x0B,
    )

    /** Decodifica l'InitString (lettere A-P) nell'elenco degli IP dei server directory. */
    fun decodeInitString(blob: String): List<String> {
        var raw = blob.trim()
        if (raw.startsWith("{")) {
            val match = Regex("\"(?:InitString|initString)\"\\s*:\\s*\"([^\"]+)\"").find(raw)
            if (match != null) raw = match.groupValues[1]
        }
        if (raw.contains(',') || raw.contains('.')) {
            return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        if (raw.contains(':')) raw = raw.substringBefore(':')
        raw = raw.uppercase()
        if (raw.length % 2 != 0) throw IllegalArgumentException(AppStrings.get(R.string.pppp_invalid_initstring_odd))
        val out = ByteArray(raw.length / 2)
        for (i in out.indices) {
            var running = 0x39
            for (j in 0 until i) running = (running xor (out[j].toInt() and 0xFF)) and 0xFF
            val hi = raw[i * 2].code
            val lo = raw[i * 2 + 1].code
            val rawN = (lo + (hi shl 4) + 0xAF) and 0xFF
            out[i] = (INIT_LUT[i % INIT_LUT.size].toInt() xor running xor rawN).toByte()
        }
        val text = String(out, Charsets.US_ASCII)
        val servers = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (servers.isEmpty()) throw IllegalArgumentException(AppStrings.get(R.string.pppp_invalid_initstring_no_servers))
        return servers
    }

    fun putU16Be(out: ByteArray, offset: Int, value: Int) {
        out[offset] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 1] = (value and 0xFF).toByte()
    }

    fun putU16Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    fun putU32Be(out: ByteArray, offset: Int, value: Int) {
        out[offset] = ((value ushr 24) and 0xFF).toByte()
        out[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 3] = (value and 0xFF).toByte()
    }

    fun u16Be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    fun u16Le(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    fun u32Be(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    fun toInet(ip: String): InetAddress = InetAddress.getByName(ip)
}
