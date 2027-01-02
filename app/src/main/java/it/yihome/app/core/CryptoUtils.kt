package it.yihome.app.core

import it.yihome.app.R
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object CryptoUtils {
    private const val BASE64_FLAGS = Base64.NO_WRAP

    fun hmacBase64(algorithm: String, secret: String, message: String): String {
        val mac = Mac.getInstance(algorithm)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), algorithm))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, BASE64_FLAGS)
    }

    fun hmacSha1Base64(secret: String, message: String): String =
        hmacBase64("HmacSHA1", secret, message)

    fun hmacSha256Base64(secret: String, message: String): String =
        hmacBase64("HmacSHA256", secret, message)

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { AppStrings.get(R.string.error_invalid_hex) }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun aesKey(secret: String): ByteArray {
        val raw = secret.toByteArray(Charsets.US_ASCII)
        require(raw.isNotEmpty()) { AppStrings.get(R.string.error_empty_aes_key) }
        return if (raw.size >= 16) raw.copyOfRange(0, 16) else raw.copyOf(16)
    }

    /** AES-128-ECB senza padding (i media YITAR e i blocchi I-frame usano blocchi da 16 byte). */
    fun aesEcbDecryptNoPadding(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun aesEcbDecryptPkcs5(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    /**
     * Password di visione della camera: il cloud la restituisce cifrata (hex) con
     * chiave AES-128-ECB = primi 16 caratteri ASCII dell'UID.
     */
    fun decryptDeviceViewPassword(uid: String, hex: String): String {
        if (hex.isBlank()) return ""
        val keyText = uid.take(16)
        if (keyText.length < 16) return ""
        val key = keyText.toByteArray(Charsets.US_ASCII)
        val encrypted = runCatching { hexToBytes(hex) }.getOrNull() ?: return ""
        if (encrypted.isEmpty()) return ""
        val clear = runCatching { aesEcbDecryptPkcs5(key, encrypted) }.getOrNull()
            ?: runCatching { aesEcbDecryptNoPadding(key, encrypted.copyOf(encrypted.size - encrypted.size % 16)) }.getOrNull()
            ?: return ""
        return clear.toString(Charsets.UTF_8).trimEnd('\u0000')
    }

    /**
     * Media cifrati degli eventi: 4 byte little-endian (lunghezza) + AES-128-ECB/NoPadding
     * con chiave = primi 16 caratteri ASCII di `pic_pwd`/`video_pwd`.
     */
    fun decryptYitar(buffer: ByteArray, keyText: String): ByteArray {
        require(buffer.size > 4) { AppStrings.get(R.string.error_encrypted_media_too_short) }
        require(keyText.length >= 16) { AppStrings.get(R.string.error_invalid_media_key) }
        val declared = ByteBuffer.wrap(buffer, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val key = keyText.take(16).toByteArray(Charsets.US_ASCII)
        val payload = buffer.copyOfRange(4, buffer.size)
        val usable = payload.size - (payload.size % 16)
        if (usable <= 0) return ByteArray(0)
        val clear = aesEcbDecryptNoPadding(key, payload.copyOf(usable))
        return if (declared > 0 && declared <= clear.size) clear.copyOf(declared.toInt()) else clear
    }

    fun isYitarEncrypted(url: String, key: String): Boolean = key.isNotBlank()
}
