package it.yihome.app.core

import it.yihome.app.R
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor

/** Helper difensivi per il JSON delle API YI (tipi misti, null, stringhe numeriche). */
object Jsons {
    fun asObject(value: Any?): JSONObject = value as? JSONObject ?: JSONObject()

    fun asArray(value: Any?): JSONArray {
        if (value is JSONArray) return value
        val record = value as? JSONObject ?: return JSONArray()
        for (key in listOf("list", "records", "items", "data", "devices", "events")) {
            val candidate = record.opt(key)
            if (candidate is JSONArray) return candidate
        }
        return JSONArray()
    }

    fun asString(value: Any?, fallback: String = ""): String = when (value) {
        null, JSONObject.NULL -> fallback
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> fallback
    }

    fun asNumber(value: Any?, fallback: Double = 0.0): Double = when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull() ?: fallback
        is Boolean -> if (value) 1.0 else 0.0
        else -> fallback
    }

    fun asLong(value: Any?, fallback: Long = 0L): Long = asNumber(value, fallback.toDouble()).toLong()

    fun asBoolean(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> value == "true" || value == "1"
        else -> false
    }

    fun parseJsonMaybe(value: Any?): JSONObject {
        if (value is JSONObject) return value
        if (value is String && value.trim().startsWith("{")) {
            return runCatching { JSONObject(value) }.getOrDefault(JSONObject())
        }
        return JSONObject()
    }

    fun splitUrls(value: Any?): List<String> {
        if (value is JSONArray) {
            return (0 until value.length()).mapNotNull { index ->
                asString(value.opt(index)).takeIf { it.isNotBlank() }
            }
        }
        val text = asString(value).trim()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("data:")) return listOf(text)
        if (text.startsWith("[")) {
            val parsed = runCatching { JSONArray(text) }.getOrNull()
            if (parsed != null) {
                return (0 until parsed.length()).mapNotNull { index ->
                    asString(parsed.opt(index)).takeIf { it.isNotBlank() }
                }
            }
        }
        return text.split(Regex("[,;\\n]")).map { it.trim() }.filter { it.isNotEmpty() }
    }
}

object Normalizers {
    fun normaliseDevice(value: Any?): Device {
        val raw = Jsons.asObject(value)
        val ipc = Jsons.parseJsonMaybe(raw.opt("ipcParam"))
        val uid = Jsons.asString(raw.opt("uid")).ifBlank { Jsons.asString(raw.opt("UID")) }
            .ifBlank { Jsons.asString(raw.opt("did")) }
        val encryptValue = ipc.opt("p2p_encrypt")
        val encrypted = if (encryptValue == null || encryptValue == JSONObject.NULL) {
            true
        } else {
            Jsons.asBoolean(encryptValue)
        }

        return Device(
            uid = uid,
            did = Jsons.asString(raw.opt("did")).ifBlank { uid },
            name = Jsons.asString(raw.opt("name")).ifBlank { AppStrings.get(R.string.default_camera_name) },
            message = Jsons.asString(raw.opt("message")),
            model = Jsons.asString(raw.opt("model")),
            serverModel = Jsons.asString(raw.opt("model")),
            online = Jsons.asBoolean(raw.opt("online")),
            state = Jsons.asLong(raw.opt("state")).toInt(),
            isPublic = Jsons.asBoolean(raw.opt("flag")),
            isShare = Jsons.asBoolean(raw.opt("share")),
            shareType = Jsons.asLong(raw.opt("category")).toInt(),
            shareCount = Jsons.asLong(raw.opt("count")).toInt(),
            fromUser = Jsons.asString(raw.opt("nickname")),
            hasPincode = Jsons.asBoolean(raw.opt("hasPincode")),
            accessRight = Jsons.asLong(raw.opt("accessRight")).toInt(),
            category = Jsons.asLong(raw.opt("category")).toInt(),
            type = Jsons.asLong(raw.opt("type")).toInt(),
            currentVersion = Jsons.asString(raw.opt("interVersion")),
            lastAccessTime = Jsons.asLong(raw.opt("lastAccessTime")),
            sharedTime = Jsons.asLong(raw.opt("sharedTime")),
            groupBindable = Jsons.asLong(raw.opt("groupBindable")).toInt() == 1,
            webPairStatus = Jsons.asLong(raw.opt("webPairStatus")).toInt(),
            forceRelay = Jsons.asLong(raw.opt("relayFlag")).toInt() == 1,
            ssid = Jsons.asString(ipc.opt("ssid")),
            mac = Jsons.asString(ipc.opt("mac")),
            localIp = Jsons.asString(ipc.opt("ip")),
            rssi = Jsons.asLong(ipc.opt("rssi")).toInt(),
            battery = Jsons.asString(ipc.opt("battery")).ifBlank { Jsons.asString(ipc.opt("batteryLevel")) },
            batteryCharging = Jsons.asString(ipc.opt("battery_chg")),
            signalQuality = Jsons.asString(ipc.opt("signal_quality")).ifBlank { Jsons.asString(ipc.opt("signalQuality")) },
            smartService = Jsons.asBoolean(ipc.opt("smartservice")),
            wakeup = Jsons.asBoolean(ipc.opt("wakeup")),
            timeZone = Jsons.asString(raw.opt("timeZone")),
            language = Jsons.asString(raw.opt("language")),
            p2pPassword = Jsons.asString(raw.opt("password")),
            p2pEncrypt = encrypted,
            raw = raw,
        )
    }

    fun normaliseAlert(value: Any?): AlertItem {
        val raw = Jsons.asObject(value)
        val id = Jsons.asString(raw.opt("id")).ifBlank {
            "${Jsons.asString(raw.opt("uid"))}-${Jsons.asLong(raw.opt("time"))}"
        }
        return AlertItem(
            id = id,
            uid = Jsons.asString(raw.opt("uid")),
            time = Jsons.asLong(raw.opt("time")),
            type = Jsons.asLong(raw.opt("type")).toInt(),
            subType = Jsons.asLong(raw.opt("sub_type")).toInt(),
            picUrls = Jsons.splitUrls(raw.opt("pic_urls")),
            videoUrls = Jsons.splitUrls(
                if (raw.opt("video_urls") != null && raw.opt("video_urls") != JSONObject.NULL) {
                    raw.opt("video_urls")
                } else {
                    raw.opt("video02_urls")
                },
            ),
            picPwd = Jsons.asString(raw.opt("pic_pwd")),
            videoPwd = Jsons.asString(raw.opt("video_pwd")),
            category = Jsons.asLong(raw.opt("category")).toInt(),
            name = Jsons.asString(raw.opt("name")).ifBlank { Jsons.asString(raw.opt("content")) }
                .ifBlank { AppStrings.get(R.string.alert_motion) },
            message = Jsons.asString(raw.opt("message")),
            fileType = Jsons.asString(raw.opt("file_type")),
            eventDesc = Jsons.asString(raw.opt("event_desc")),
            eventSource = Jsons.asLong(raw.opt("event_source")).toInt(),
            aiAlertLevel = Jsons.asString(raw.opt("ai_alert_level")),
            playTime = Jsons.asLong(raw.opt("play_time")).toInt(),
            raw = raw,
        )
    }

    fun normaliseCloudClip(value: Any?): CloudClip {
        val raw = Jsons.asObject(value)
        val videoUrl = Jsons.asString(raw.opt("videoPlayUrl")).ifBlank { Jsons.asString(raw.opt("videoUrl")) }
            .ifBlank { Jsons.asString(raw.opt("video_url")) }
            .ifBlank { Jsons.asString(raw.opt("playUrl")) }
        val id = Jsons.asString(raw.opt("id")).ifBlank {
            "${Jsons.asString(raw.opt("devUid"))}-${Jsons.asLong(raw.opt("createTime"))}"
        }
        return CloudClip(
            id = id,
            uid = Jsons.asString(raw.opt("devUid")).ifBlank { Jsons.asString(raw.opt("uid")) },
            startTime = Jsons.asLong(raw.opt("startTime")),
            endTime = Jsons.asLong(raw.opt("endTime")),
            createTime = Jsons.asLong(raw.opt("createTime")),
            updateTime = Jsons.asLong(raw.opt("updateTime")),
            duration = Jsons.asLong(raw.opt("duration")),
            state = Jsons.asLong(raw.opt("state")).toInt(),
            type = Jsons.asLong(raw.opt("type")).toInt(),
            videoUrl = videoUrl,
            userId = Jsons.asString(raw.opt("userId")),
            enable = Jsons.asLong(raw.opt("enable"), 1).toInt(),
            raw = raw,
        )
    }

    fun normaliseProfile(value: Any?): UserProfile {
        val raw = Jsons.asObject(value)
        return UserProfile(
            userId = Jsons.asString(raw.opt("userid")).ifBlank { Jsons.asString(raw.opt("user_id")) }
                .ifBlank { Jsons.asString(raw.opt("id")) },
            name = Jsons.asString(raw.opt("name")),
            email = Jsons.asString(raw.opt("email")),
            mobile = Jsons.asString(raw.opt("mobile")),
            firstName = Jsons.asString(raw.opt("first_name")),
            lastName = Jsons.asString(raw.opt("last_name")),
            avatar = Jsons.asString(raw.opt("img")).ifBlank { Jsons.asString(raw.opt("avatar")) },
            mobileRegion = Jsons.asString(raw.opt("user_mobile_region"))
                .ifBlank { Jsons.asString(raw.opt("userMobileRegion")) },
            birthday = Jsons.asString(raw.opt("birthday")),
            openId = Jsons.asString(raw.opt("openId")),
            aiOptionFlag = Jsons.asLong(raw.opt("aiOptionFlag")).toInt(),
            personalizedAds = Jsons.asLong(raw.opt("personalizedAds")).toInt(),
        )
    }

    fun normaliseShare(value: Any?): ShareInvite {
        val raw = Jsons.asObject(value)
        return ShareInvite(
            id = Jsons.asString(raw.opt("id")).ifBlank { Jsons.asString(raw.opt("invitationid")) }
                .ifBlank { Jsons.asString(raw.opt("shareId")) },
            uid = Jsons.asString(raw.opt("uid")).ifBlank { Jsons.asString(raw.opt("did")) },
            name = Jsons.asString(raw.opt("name")).ifBlank { Jsons.asString(raw.opt("nickname")) },
            email = Jsons.asString(raw.opt("email")),
            mobile = Jsons.asString(raw.opt("mobile")),
            state = Jsons.asLong(raw.opt("state"), Jsons.asLong(raw.opt("status"), 0L)).toInt(),
        )
    }

    /** I timestamp YI sono di solito in millisecondi, ma alcuni endpoint li danno in secondi. */
    fun toMillis(value: Long): Long =
        if (value <= 0L) 0L else if (value < 1_000_000_000_000L) value * 1000L else value

    fun toSeconds(value: Long): Long =
        if (value <= 0L) 0L else if (value > 1_000_000_000_000L) floor(value / 1000.0).toLong() else value
}
