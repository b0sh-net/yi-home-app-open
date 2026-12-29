package it.yihome.app.core

import org.json.JSONObject

data class Session(
    val userId: String,
    val token: String,
    val tokenSecret: String,
    val account: String,
    val name: String,
    val email: String,
    val mobile: String,
    val avatar: String,
    val country: String,
    val server: ServerRegion,
    val aiOptionFlag: Int = 0,
    val raw: JSONObject = JSONObject(),
) {
    fun toPersistJson(): JSONObject = JSONObject().apply {
        put("userId", userId)
        put("token", token)
        put("tokenSecret", tokenSecret)
        put("account", account)
        put("name", name)
        put("email", email)
        put("mobile", mobile)
        put("avatar", avatar)
        put("country", country)
        put("server", server.name)
        put("aiOptionFlag", aiOptionFlag)
    }

    companion object {
        fun fromPersistJson(json: JSONObject): Session? {
            val userId = json.optString("userId")
            val token = json.optString("token")
            if (userId.isBlank() || token.isBlank()) return null
            val server = runCatching { ServerRegion.valueOf(json.optString("server")) }
                .getOrDefault(ServerRegion.EU)
            return Session(
                userId = userId,
                token = token,
                tokenSecret = json.optString("tokenSecret"),
                account = json.optString("account"),
                name = json.optString("name"),
                email = json.optString("email"),
                mobile = json.optString("mobile"),
                avatar = json.optString("avatar"),
                country = json.optString("country"),
                server = server,
                aiOptionFlag = json.optInt("aiOptionFlag", 0),
            )
        }
    }
}

data class LoginResult(
    val userId: String,
    val token: String,
    val tokenSecret: String,
    val account: String,
    val name: String,
    val email: String,
    val mobile: String,
    val avatar: String,
    val aiOptionFlag: Int,
    val raw: JSONObject,
)

data class RegisterPayload(
    val firstName: String,
    val lastName: String,
    val account: String,
    val mobile: String,
    val mobileRegion: String,
    val password: String,
    val country: String,
    val language: String,
)

data class Device(
    val uid: String,
    val did: String,
    val name: String,
    val message: String,
    val model: String,
    val serverModel: String,
    val online: Boolean,
    val state: Int,
    val isPublic: Boolean,
    val isShare: Boolean,
    val shareType: Int,
    val shareCount: Int,
    val fromUser: String,
    val hasPincode: Boolean,
    val accessRight: Int,
    val category: Int,
    val type: Int,
    val currentVersion: String,
    val lastAccessTime: Long,
    val sharedTime: Long,
    val groupBindable: Boolean,
    val webPairStatus: Int,
    val forceRelay: Boolean,
    val ssid: String,
    val mac: String,
    val localIp: String,
    val rssi: Int,
    val battery: String,
    val batteryCharging: String,
    val signalQuality: String,
    val smartService: Boolean,
    val wakeup: Boolean,
    val timeZone: String,
    val language: String,
    val p2pPassword: String,
    val p2pEncrypt: Boolean,
    val raw: JSONObject,
)

data class AlertItem(
    val id: String,
    val uid: String,
    val time: Long,
    val type: Int,
    val subType: Int,
    val picUrls: List<String>,
    val videoUrls: List<String>,
    val picPwd: String,
    val videoPwd: String,
    val category: Int,
    val name: String,
    val message: String,
    val fileType: String,
    val eventDesc: String,
    val eventSource: Int,
    val aiAlertLevel: String,
    val playTime: Int,
    val raw: JSONObject,
)

data class CloudClip(
    val id: String,
    val uid: String,
    val startTime: Long,
    val endTime: Long,
    val createTime: Long,
    val updateTime: Long,
    val duration: Long,
    val state: Int,
    val type: Int,
    val videoUrl: String,
    val userId: String,
    val enable: Int,
    val raw: JSONObject,
)

data class UserProfile(
    val userId: String,
    val name: String,
    val email: String,
    val mobile: String,
    val firstName: String,
    val lastName: String,
    val avatar: String,
    val mobileRegion: String,
    val birthday: String,
    val openId: String,
    val aiOptionFlag: Int,
    val personalizedAds: Int,
)

data class ShareInvite(
    val id: String,
    val uid: String,
    val name: String,
    val email: String,
    val mobile: String,
    val state: Int,
)

data class SdEvent(
    /** Timestamp UTC riportato dalla telecamera: `YYYY-MM-DD HH:MM:SS`. */
    val start: String,
    /** Durata della clip in secondi. */
    val duration: Int,
)
