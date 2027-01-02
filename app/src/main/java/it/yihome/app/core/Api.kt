package it.yihome.app.core

import it.yihome.app.R
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(
    val code: Int,
    message: String,
    val sessionExpired: Boolean = false,
) : Exception(message)

data class P2pCameraParams(
    val uid: String,
    val name: String,
    val p2pId: String,
    val serverString: String,
    val licenseKey: String,
    val viewPassword: String,
    val account: String = "admin",
    val encrypted: Boolean,
    val forceRelay: Boolean,
    val online: Boolean,
)

private typealias Param = Pair<String, String>

/**
 * Client HTTP per il cloud YI (stessi endpoint, intestazioni, firma HMAC-SHA1 e
 * hash password HMAC-SHA256 usati dall'app YI Home e dalla web app del progetto).
 */
class YiApi(private val store: SessionStore) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun regionForCall(useSessionRegion: Boolean): ServerRegion {
        val active = store.currentSession?.server
        return if (useSessionRegion && active != null) active else store.currentCountry.server
    }

    private fun headers(country: String): Map<String, String> = mapOf(
        "Accept" to "application/json, text/plain, */*",
        "User-Agent" to "okhttp/4.12.0",
        "x-kamihome-appType" to "ANDROID",
        "x-kamihome-packageType" to Constants.APP_CHANNEL,
        "x-xiaoyi-appCountryCode" to country,
        "x-xiaoyi-appVersion" to Constants.APP_VERSION,
        "x-kamihome-appVersion" to Constants.APP_VERSION,
    )

    private suspend fun call(
        method: String,
        path: String,
        pairs: List<Param>,
        region: ServerRegion? = null,
        useSessionRegion: Boolean = true,
        bodyPairs: List<Param>? = null,
        contentType: String? = null,
        allowEmpty: Boolean = false,
    ): Any? = withContext(Dispatchers.IO) {
        val chosenRegion = region ?: regionForCall(useSessionRegion)
        val country = store.currentCountry.country
        val base = Constants.regionBase(chosenRegion).toHttpUrlOrNull()
            ?: throw ApiException(0, AppStrings.get(R.string.error_invalid_gateway))
        val urlBuilder = base.newBuilder().addPathSegments(path.trimStart('/'))
        pairs.forEach { (key, value) -> urlBuilder.addQueryParameter(key, value) }
        val url = urlBuilder.build()

        val builder = Request.Builder().url(url)
        headers(country).forEach { (key, value) -> builder.header(key, value) }

        val requestMethod = method.uppercase()
        val requestBody = when {
            requestMethod == "GET" || requestMethod == "HEAD" -> null
            bodyPairs != null -> {
                val form = FormBody.Builder()
                bodyPairs.forEach { (key, value) -> form.add(key, value) }
                builder.header(
                    "Content-Type",
                    contentType ?: "application/x-www-form-urlencoded; charset=UTF-8",
                )
                form.build()
            }
            contentType != null -> {
                builder.header("Content-Type", contentType)
                ByteArray(0).toRequestBody(contentType.toMediaTypeOrNull())
            }
            else -> {
                builder.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                ByteArray(0).toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaTypeOrNull())
            }
        }
        builder.method(requestMethod, requestBody)

        val response = try {
            client.newCall(builder.build()).execute()
        } catch (error: IOException) {
            throw ApiException(
                0,
                AppStrings.get(
                    R.string.error_network_format,
                    error.message ?: AppStrings.get(R.string.error_network_unknown),
                ),
            )
        }

        response.use { res ->
            val text = res.body?.string().orEmpty()
            var parsed: Any? = null
            if (text.isNotBlank()) {
                parsed = try {
                    // Le risposte YI possono essere JSONObject oppure JSONArray.
                    if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
                } catch (_: Exception) {
                    throw ApiException(
                        res.code,
                        if (res.isSuccessful) {
                            AppStrings.get(R.string.error_invalid_response)
                        } else {
                            AppStrings.get(R.string.error_http_format, res.code)
                        },
                    )
                }
            }

            if (!res.isSuccessful) {
                val record = parsed as? JSONObject
                val fallback = AppStrings.get(R.string.error_http_format, res.code)
                val message = record?.let { envelopeMessage(it, fallback) } ?: fallback
                throw ApiException(res.code, message)
            }

            if (parsed !is JSONObject) {
                if (allowEmpty) return@withContext parsed
                throw ApiException(res.code, AppStrings.get(R.string.error_unexpected_response))
            }

            val rawCode = parsed.opt("code")
            val code = if (rawCode == null || rawCode == JSONObject.NULL) {
                Int.MIN_VALUE
            } else {
                Jsons.asLong(rawCode, Long.MIN_VALUE).toInt()
            }
            if (code == Int.MIN_VALUE && allowEmpty) return@withContext parsed

            if (code != 20000) {
                val expired = code == 20202 || code == 20253 || code == 40101
                if (expired) store.clear()
                throw ApiException(code, errorMessage(parsed, code), expired)
            }
            parsed.opt("data")
        }
    }

    private fun envelopeMessage(record: JSONObject, fallback: String): String {
        val message = Jsons.asString(record.opt("message"))
        if (message.isNotBlank()) return message
        val msg = Jsons.asString(record.opt("msg"))
        return msg.ifBlank { fallback }
    }

    private fun errorMessage(record: JSONObject, code: Int): String {
        val known = ERROR_MESSAGES[code]
        if (known != null) return AppStrings.get(known)
        val suffix = if (code != Int.MIN_VALUE) " ($code)" else ""
        return envelopeMessage(record, AppStrings.get(R.string.error_yi_service_format, suffix))
    }

    private fun rawString(pairs: List<Param>): String =
        pairs.joinToString("&") { (key, value) -> "$key=$value" }

    private suspend fun signed(extra: List<Param>, seq: String = "1"): List<Param> {
        val session = store.currentSession
            ?: throw ApiException(401, AppStrings.get(R.string.error_login_required), sessionExpired = true)
        val pairs = mutableListOf<Param>("seq" to seq, "userid" to session.userId)
        pairs.addAll(extra)
        val signature = CryptoUtils.hmacSha1Base64(
            "${session.token}&${session.tokenSecret}",
            rawString(pairs),
        )
        pairs.add("hmac" to signature)
        return pairs
    }

    suspend fun ping(region: ServerRegion = store.currentCountry.server): Boolean {
        call("GET", "/v2/ipc/sync_time", emptyList(), region = region, allowEmpty = true)
        return true
    }

    suspend fun login(account: String, password: String): LoginResult {
        val region = store.currentCountry.server
        val country = store.currentCountry.country
        val hashed = CryptoUtils.hmacSha256Base64(Constants.PASSWORD_HMAC_KEY, password)
        val pairs = mutableListOf<Param>("seq" to "1")
        if (region == ServerRegion.CN) {
            pairs.add((if (account.contains("@")) "email" else "mobile") to account)
        } else {
            pairs.add("account" to account)
        }
        pairs.add("password" to hashed)
        pairs.add("dev_name" to "Web")
        pairs.add("dev_type" to "Browser")
        pairs.add("dev_os_version" to "Web")

        val data = Jsons.asObject(call("GET", "/v4/users/login", pairs, region = region, useSessionRegion = false))
        val userId = Jsons.asString(data.opt("userid"))
            .ifBlank { Jsons.asString(data.opt("user_id")) }
            .ifBlank { Jsons.asString(data.opt("id")) }
        val token = Jsons.asString(data.opt("token"))
        val secret = Jsons.asString(data.opt("token_secret")).ifBlank {
            Jsons.asString(data.opt("tokenSecret"))
        }
        if (userId.isBlank() || token.isBlank()) {
            throw ApiException(0, AppStrings.get(R.string.error_login_session_invalid))
        }
        return LoginResult(
            userId = userId,
            token = token,
            tokenSecret = secret,
            account = account,
            name = Jsons.asString(data.opt("name")),
            email = Jsons.asString(data.opt("email")).ifBlank { if (account.contains("@")) account else "" },
            mobile = Jsons.asString(data.opt("mobile")),
            avatar = Jsons.asString(data.opt("img")).ifBlank { Jsons.asString(data.opt("avatar")) },
            aiOptionFlag = Jsons.asLong(data.opt("aiOptionFlag")).toInt(),
            raw = data,
        )
    }

    suspend fun appConfig(country: String, language: String): JSONObject {
        return try {
            Jsons.asObject(
                call(
                    "GET",
                    "/v5/app/config",
                    listOf("location" to country, "language" to language),
                    useSessionRegion = false,
                ),
            )
        } catch (_: Exception) {
            JSONObject()
        }
    }

    suspend fun register(payload: RegisterPayload) {
        val language = payload.language.ifBlank { Constants.defaultLanguage() }
        val config = appConfig(payload.country, language)
        val agreement = config.optJSONObject("userAgreement") ?: JSONObject()
        val agreementVersion = Jsons.asString(agreement.opt("userAgreementVersion"))
            .ifBlank { Jsons.asString(config.opt("userAgreementVersion")) }
            .ifBlank { "1.0" }
        val hashed = CryptoUtils.hmacSha256Base64(Constants.PASSWORD_HMAC_KEY, payload.password)
        val pairs = listOf(
            "seq" to "1",
            "first_name" to payload.firstName,
            "last_name" to payload.lastName,
            "name" to "${payload.firstName} ${payload.lastName}".trim(),
            "account" to payload.account,
            "user_mobile_region" to payload.mobileRegion,
            "mobile" to payload.mobile,
            "password" to hashed,
            "language" to language,
            "client_code_flag" to "1",
            "log_time" to System.currentTimeMillis().toString(),
            "country" to payload.country,
            "agreement_version" to agreementVersion,
            "appVersion" to Constants.APP_VERSION,
            "phone_model" to "Web",
            "validationCodeId" to "",
        )
        call("PUT", "/v4/users/register", pairs, useSessionRegion = false)
    }

    suspend fun requestPasswordReset(account: String) {
        val pairs = mutableListOf<Param>("seq" to "1")
        if (account.contains("@")) {
            pairs.add("email" to account)
        } else {
            pairs.add("mobile" to account)
        }
        pairs.add("client_code" to "")
        call("PUT", "/v4/users/request_reset_pwd", pairs, useSessionRegion = false)
    }

    suspend fun resetPassword(account: String, code: String, newPassword: String) {
        val hashed = CryptoUtils.hmacSha256Base64(Constants.PASSWORD_HMAC_KEY, newPassword)
        val pairs = mutableListOf<Param>("seq" to "1")
        if (account.contains("@")) {
            pairs.add("email" to account)
            pairs.add("email_code" to code)
        } else {
            pairs.add("mobile" to account)
            pairs.add("code" to code)
        }
        pairs.add("password" to hashed)
        call("PUT", "/v4/users/reset_pwd", pairs, useSessionRegion = false)
    }

    suspend fun getDevices(): List<Device> {
        val data = call("GET", "/v5/devices/list", signed(emptyList()))
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> Jsons.asArray(data)
            else -> JSONArray()
        }
        val out = ArrayList<Device>(array.length())
        for (index in 0 until array.length()) {
            val device = Normalizers.normaliseDevice(array.opt(index))
            if (device.uid.isNotBlank()) out.add(device)
        }
        return out
    }

    suspend fun getDeviceInfo(uids: List<String>): Map<String, JSONObject> {
        if (uids.isEmpty()) return emptyMap()
        val data = call(
            "GET",
            "/v5/devices/deviceinfo",
            signed(listOf("uids" to uids.joinToString(","))),
        )
        val result = LinkedHashMap<String, JSONObject>()
        if (data is JSONArray) {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val uid = Jsons.asString(item.opt("uid"))
                if (uid.isNotBlank()) result[uid] = item
            }
        } else if (data is JSONObject) {
            val keys = data.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = data.optJSONObject(key) ?: continue
                result[key] = item
            }
        }
        return result
    }

    suspend fun getAlerts(days: Int = 30, limit: Int = 100): List<AlertItem> {
        val now = System.currentTimeMillis() / 1000
        return getAlertsRange(now - days * 86_400L, now, limit)
    }

    suspend fun getAlertsRange(fromSeconds: Long, toSeconds: Long, limit: Int = 100): List<AlertItem> {
        val pairs = signed(
            listOf(
                "type" to "",
                "sub_type" to "",
                "from" to fromSeconds.toString(),
                "to" to toSeconds.toString(),
                "limit" to limit.toString(),
                "fromDB" to "true",
                "expires" to "10",
            ),
            seq = "0",
        )
        val data = call("GET", "/v2/alert/list", pairs)
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> Jsons.asArray(data)
            else -> JSONArray()
        }
        val out = ArrayList<AlertItem>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i) ?: continue
            out.add(Normalizers.normaliseAlert(item))
        }
        return out
    }

    suspend fun getCloudClips(uid: String, fromSeconds: Long, toSecondsValue: Long): List<CloudClip> {
        fun seconds(value: Long) = if (value > 1_000_000_000_000L) value / 1000 else value
        val pairs = signed(
            listOf(
                "uid" to uid,
                "start_time" to seconds(fromSeconds).toString(),
                "end_time" to seconds(toSecondsValue).toString(),
                "states" to "4,5",
                "start" to "0",
                "limit" to "100",
            ),
        )
        val data = call("GET", "/v5/cloud/memomotions", pairs)
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> Jsons.asArray(data)
            else -> JSONArray()
        }
        val out = ArrayList<CloudClip>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i) ?: continue
            val clip = Normalizers.normaliseCloudClip(item)
            if (clip.videoUrl.isNotBlank()) out.add(clip)
        }
        return out
    }

    suspend fun getProfile(): UserProfile {
        val data = call("GET", "/v4/users/prop", signed(emptyList()))
        return Normalizers.normaliseProfile(data)
    }

    suspend fun getShares(): List<ShareInvite> {
        val data = call(
            "GET",
            "/v8/usershare/invitee/list",
            signed(listOf("timestamp" to System.currentTimeMillis().toString())),
        )
        val record = data as? JSONObject
        val array = when (data) {
            is JSONArray -> data
            is JSONObject -> {
                val direct = Jsons.asArray(data)
                if (direct.length() > 0) direct
                else when (val candidate = record?.opt("inviteeList") ?: record?.opt("invitees") ?: record?.opt("users")) {
                    is JSONArray -> candidate
                    else -> JSONArray()
                }
            }
            else -> JSONArray()
        }
        val out = ArrayList<ShareInvite>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i) ?: continue
            out.add(Normalizers.normaliseShare(item))
        }
        return out
    }

    suspend fun renameDevice(uid: String, name: String, message: String) {
        val session = store.currentSession ?: throw ApiException(401, AppStrings.get(R.string.error_login_required), true)
        val pairs = signed(
            listOf(
                "token" to session.token,
                "uid" to uid,
                "name" to name,
                "message" to message,
            ),
        )
        call("GET", "/v2/devices/edit", pairs)
    }

    suspend fun deleteDevice(uid: String) {
        val session = store.currentSession ?: throw ApiException(401, AppStrings.get(R.string.error_login_required), true)
        val pairs = signed(
            listOf(
                "token" to session.token,
                "uid" to uid,
            ),
        )
        call("GET", "/v2/devices/del", pairs)
    }

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        val current = CryptoUtils.hmacSha256Base64(Constants.PASSWORD_HMAC_KEY, currentPassword)
        val next = CryptoUtils.hmacSha256Base64(Constants.PASSWORD_HMAC_KEY, newPassword)
        val pairs = signed(
            listOf(
                "password" to current,
                "new_password" to next,
            ),
        )
        call("PUT", "/v4/users/password", pairs)
    }

    suspend fun updateProfile(
        name: String,
        avatar: String,
        mobile: String,
        firstName: String,
        lastName: String,
        aiOptionFlag: Boolean,
    ) {
        val session = store.currentSession ?: throw ApiException(401, AppStrings.get(R.string.error_login_required), true)
        val base = listOf(
            "seq" to "1",
            "userid" to session.userId,
            "name" to name,
            "img" to avatar,
            "mobile" to mobile,
            "first_name" to firstName,
            "last_name" to lastName,
            "adpushflag" to "",
        )
        val signature = CryptoUtils.hmacSha1Base64(
            "${session.token}&${session.tokenSecret}",
            rawString(base),
        )
        val pairs = base + listOf(
            "hmac" to signature,
            "aiOptionFlag" to if (aiOptionFlag) "1" else "0",
        )
        call("PUT", "/v5/users/prop", pairs)
    }

    /**
     * Risolve i parametri P2P e la password di visione. La password è monouso e
     * viene ruotata dal cloud: va richiesta subito prima di ogni sessione P2P.
     */
    suspend fun resolveP2p(uid: String): P2pCameraParams {
        val devices = getDevices()
        val device = devices.firstOrNull { it.uid == uid }
            ?: throw ApiException(0, AppStrings.get(R.string.error_camera_not_in_account))
        val tnpRaw = call(
            "GET",
            "/v4/tnp/device_info",
            signed(listOf("uid" to uid)),
        )
        val info = Jsons.asObject(tnpRaw)
        val initString = Jsons.asString(info.opt("InitString")).ifBlank {
            Jsons.asString(info.opt("initString"))
        }
        val did = Jsons.asString(info.opt("DID")).ifBlank {
            Jsons.asString(info.opt("did"))
        }.ifBlank { uid }
        val license = Jsons.asString(info.opt("License")).ifBlank {
            Jsons.asString(info.opt("license"))
        }.substringBefore(":")
        if (initString.isBlank()) {
            throw ApiException(0, AppStrings.get(R.string.error_p2p_params_missing))
        }
        val viewPassword = CryptoUtils.decryptDeviceViewPassword(uid, device.p2pPassword)
        return P2pCameraParams(
            uid = uid,
            name = device.name,
            p2pId = did,
            serverString = initString,
            licenseKey = license,
            viewPassword = viewPassword,
            account = "admin",
            encrypted = device.p2pEncrypt,
            forceRelay = device.forceRelay,
            online = device.online,
        )
    }

    companion object {
        private val ERROR_MESSAGES = mapOf(
            40110 to R.string.err_code_40110,
            40101 to R.string.err_code_40101,
            20202 to R.string.err_code_20202,
            20253 to R.string.err_code_20202,
            30301 to R.string.err_code_30301,
            50004 to R.string.err_code_50004,
            51125 to R.string.err_code_51125,
            60001 to R.string.err_code_60001,
        )
    }
}
