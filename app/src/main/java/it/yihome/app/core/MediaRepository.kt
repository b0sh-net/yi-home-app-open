package it.yihome.app.core

import it.yihome.app.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class MediaException(message: String) : Exception(message)

/**
 * Scarica e decodifica i media YI senza passare da un server locale:
 * immagini/video degli eventi possono essere cifrati nel formato YITAR
 * (4 byte di lunghezza + AES-128-ECB), mentre HLS/MP4 cloud sono pubblici.
 */
object MediaRepository {
    private const val MAX_BYTES = 80 * 1024 * 1024
    private const val UA = "Mozilla/5.0 YIHomeWeb/1.0"

    private lateinit var appContext: Context

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(80, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val bitmapCache: LruCache<String, Bitmap> by lazy {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 6)
            .coerceAtLeast(8 * 1024L)
            .coerceAtMost(48 * 1024L)
            .toInt()
        object : LruCache<String, Bitmap>(maxKb) {
            override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isHls(url: String?): Boolean {
        val clean = (url ?: "").trim()
        return Regex("\\.m3u8(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(clean)
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    suspend fun loadBitmap(
        url: String,
        key: String = "",
        maxSize: Int = 512,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return@withContext null
        val cacheKey = "$cleanUrl|$key|$maxSize"
        bitmapCache.get(cacheKey)?.let { return@withContext it }
        val bytes = fetchClear(cleanUrl, key)
        val bitmap = decodeBitmap(bytes, maxSize) ?: return@withContext null
        bitmapCache.put(cacheKey, bitmap)
        bitmap
    }

    suspend fun loadBytes(url: String, key: String = ""): ByteArray = withContext(Dispatchers.IO) {
        fetchClear(url.trim(), key.trim())
    }

    /** File locale (nella cache dell'app) con il media scaricato e decifrato. */
    suspend fun localFile(url: String, key: String): File = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        val cleanKey = key.trim()
        val ext = extensionFor(cleanUrl, cleanKey)
        val dir = File(appContext.cacheDir, "yi_media").apply { mkdirs() }
        val target = File(dir, sha256Hex("$cleanUrl|$cleanKey").take(32) + ext)
        if (target.exists() && target.length() > 0L) return@withContext target
        val clear = fetchClear(cleanUrl, cleanKey)
        val tmp = File(dir, target.name + ".part")
        tmp.writeBytes(clear)
        if (!tmp.renameTo(target)) {
            target.writeBytes(clear)
            tmp.delete()
        }
        target
    }

    private fun extensionFor(url: String, key: String): String {
        if (key.isNotBlank()) return ".mp4"
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val candidate = path.substringAfterLast('.', "")
        return when (candidate) {
            "mp4", "m4v", "mov" -> ".mp4"
            "webm" -> ".webm"
            "mkv" -> ".mkv"
            "ts" -> ".ts"
            "mp3" -> ".mp3"
            "m4a", "aac" -> ".m4a"
            "jpg", "jpeg" -> ".jpg"
            "png" -> ".png"
            else -> ".mp4"
        }
    }

    private fun decodeBitmap(bytes: ByteArray, maxSize: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxSize * 2 || bounds.outHeight / sample > maxSize * 2) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun fetchClear(url: String, key: String): ByteArray {
        if (url.startsWith("data:", ignoreCase = true)) {
            return decodeDataUrl(url)
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept", "*/*")
            .build()
        val bytes = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw MediaException(AppStrings.get(R.string.error_media_http, response.code))
                }
                val body = response.body ?: throw MediaException(AppStrings.get(R.string.error_media_empty))
                if (body.contentLength() > MAX_BYTES) {
                    throw MediaException(AppStrings.get(R.string.error_media_too_large))
                }
                val input = body.byteStream()
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BYTES) {
                        throw MediaException(AppStrings.get(R.string.error_media_too_large))
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (error: MediaException) {
            throw error
        } catch (error: IOException) {
            throw MediaException(AppStrings.get(R.string.error_media_download, error.message ?: AppStrings.get(R.string.error_network_unknown)))
        } catch (error: IllegalArgumentException) {
            throw MediaException(AppStrings.get(R.string.error_media_url_invalid))
        }

        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return bytes
        return try {
            CryptoUtils.decryptYitar(bytes, cleanKey)
        } catch (_: Exception) {
            throw MediaException(AppStrings.get(R.string.error_media_decrypt))
        }
    }

    private fun decodeDataUrl(url: String): ByteArray {
        val comma = url.indexOf(',')
        if (comma < 0) throw MediaException(AppStrings.get(R.string.error_media_data_url_invalid))
        val meta = url.substring(0, comma)
        val payload = url.substring(comma + 1)
        return try {
            if (meta.contains(";base64", ignoreCase = true)) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
            }
        } catch (_: Exception) {
            throw MediaException(AppStrings.get(R.string.error_media_data_url_invalid))
        }
    }
}
