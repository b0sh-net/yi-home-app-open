package it.yihome.app.core

import it.yihome.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {
    private val locale: Locale get() = Locale.getDefault()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val serverModelNames = mapOf(
        "2" to "HTWO1", "3" to "H19", "4" to "MJ1", "5" to "H20", "6" to "Y20",
        "7" to "H30", "12" to "Y30", "13" to "Y31", "14" to "Y19", "15" to "Y25",
        "17" to "Y32", "19" to "W10", "20" to "N10", "21" to "N20", "22" to "N30",
        "34" to "Y501C", "35" to "H31", "36" to "W102", "38" to "Y20GA", "39" to "Y25GA",
        "40" to "Y30GA", "41" to "R30GB", "43" to "Y32GC", "46" to "Y29GA", "47" to "H50GA",
        "50" to "Y30GC", "51" to "Y21GA", "52" to "H51GA", "55" to "Y28GA", "56" to "H52GA",
        "57" to "Y502C", "60" to "H53GA", "61" to "D201", "62" to "H30GA", "63" to "H31GA",
        "64" to "W102", "65" to "W102", "66" to "Y281GA", "67" to "Y211GA", "68" to "H60GA",
        "69" to "H32GA", "70" to "R40GA", "71" to "R35GB", "72" to "Y26GA", "76" to "B621",
        "78" to "Y621", "83" to "Y291GA", "84" to "Y311GA", "85" to "R36GA", "89" to "Y623",
        "90" to "R37GB", "92" to "Y624", "93" to "Y625", "96" to "R44A", "10000" to "IOTV3",
    )

    fun deviceName(device: Device?): String =
        device?.name?.trim()?.takeIf { it.isNotEmpty() } ?: AppStrings.get(R.string.default_camera_name)

    fun deviceModel(device: Device?): String {
        val model = device?.serverModel?.ifBlank { device.model } ?: ""
        if (model.isBlank() || model == "1") return AppStrings.get(R.string.default_camera_name)
        return "YI ${serverModelNames[model] ?: model}"
    }

    fun deviceBattery(device: Device?): String {
        val value = device?.battery?.trim().orEmpty()
        if (value.isEmpty() || value == "0") return ""
        return if (value.endsWith("%")) value else "$value%"
    }

    fun deviceWifi(device: Device?): String {
        if (device == null) return ""
        if (device.signalQuality.isNotBlank()) return device.signalQuality
        if (device.rssi != 0) return "${device.rssi} dBm"
        return ""
    }

    fun sharedLabel(device: Device): String =
        if (device.isShare) {
            AppStrings.get(
                R.string.shared_from_format,
                device.fromUser.ifBlank { AppStrings.get(R.string.shared_from_unknown) },
            )
        } else {
            AppStrings.get(R.string.owned_by_you)
        }

    fun initials(name: String?): String {
        val clean = (name ?: "").trim()
        if (clean.isEmpty()) return "YI"
        val parts = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> (parts[0].take(1) + parts[1].take(1)).uppercase(locale)
            else -> clean.take(2).uppercase(locale)
        }
    }

    fun greeting(): String = when (java.time.LocalTime.now().hour) {
        in 0..4 -> AppStrings.get(R.string.greeting_night)
        in 5..11 -> AppStrings.get(R.string.greeting_morning)
        in 12..17 -> AppStrings.get(R.string.greeting_afternoon)
        else -> AppStrings.get(R.string.greeting_evening)
    }

    fun greetingName(session: Session?): String {
        val name = session?.name?.trim().orEmpty()
        if (name.isNotEmpty()) return name
        val email = session?.email?.trim().orEmpty()
        if (email.isNotEmpty()) return email.substringBefore('@')
        return session?.account?.takeIf { it.isNotBlank() } ?: AppStrings.get(R.string.default_user)
    }

    fun toMillis(value: Long): Long = Normalizers.toMillis(value)

    fun fullDate(value: Long): String {
        val millis = toMillis(value)
        if (millis <= 0L) return AppStrings.get(R.string.value_none)
        return DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", locale)
            .format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    fun clockLabel(value: Long): String {
        val millis = toMillis(value)
        if (millis <= 0L) return ""
        return DateTimeFormatter.ofPattern("HH:mm", locale)
            .format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    fun timeAgo(value: Long): String {
        val millis = toMillis(value)
        if (millis <= 0L) return ""
        val diff = (System.currentTimeMillis() - millis).coerceAtLeast(0) / 1000
        return when {
            diff < 60 -> AppStrings.get(R.string.time_now)
            diff < 3600 -> AppStrings.get(R.string.time_minutes_ago, diff / 60)
            diff < 86_400 -> AppStrings.get(R.string.time_hours_ago, diff / 3600)
            diff < 172_800 -> AppStrings.get(R.string.time_yesterday)
            diff < 7 * 86_400 -> AppStrings.get(R.string.time_days_ago, diff / 86_400)
            else -> DateTimeFormatter.ofPattern("dd/MM/yy", locale)
                .format(Instant.ofEpochMilli(millis).atZone(zone))
        }
    }

    fun dayKey(value: Long): String {
        val millis = toMillis(value)
        return DateTimeFormatter.ofPattern("yyyy-MM-dd", locale)
            .format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    fun dayLabel(value: Long): String {
        val date = Instant.ofEpochMilli(toMillis(value)).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when (date) {
            today -> AppStrings.get(R.string.day_today)
            today.minusDays(1) -> AppStrings.get(R.string.time_yesterday)
            else -> {
                val text = DateTimeFormatter.ofPattern("EEEE d MMMM", locale).format(date)
                text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
            }
        }
    }

    /** Converte l'orario UTC riportato dalla telecamera nel fuso orario locale del telefono. */
    fun sdStartLocal(start: String): String {
        return try {
            val utc = LocalDateTime.parse(start.trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            val local = utc.atOffset(java.time.ZoneOffset.UTC).atZoneSameInstant(zone)
            DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", locale).format(local)
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        } catch (_: Exception) {
            start
        }
    }

    fun formatDuration(seconds: Long): String {
        val total = seconds.coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, s)
        else String.format(locale, "%d:%02d", m, s)
    }

    fun decodeDurationSeconds(value: Long): Long {
        // Alcuni campi durata sono in secondi, altri (rari) in millisecondi.
        return if (value > 86_400_000L) value / 1000 else value
    }

    enum class AlertKind(val labelRes: Int) {
        MOTION(R.string.alert_motion),
        PERSON(R.string.alert_person),
        FACE(R.string.alert_face),
        BABY(R.string.alert_baby),
        PET(R.string.alert_pet),
        VEHICLE(R.string.alert_vehicle),
        PACKAGE(R.string.alert_package),
        DOORBELL(R.string.alert_doorbell),
        SOUND(R.string.alert_sound),
        ALARM(R.string.alert_alarm),
        OTHER(R.string.alert_other);

        val label: String get() = AppStrings.get(labelRes)
    }

    fun alertKind(alert: AlertItem): AlertKind {
        val text = "${alert.name} ${alert.eventDesc}".lowercase(locale)
        if (Regex("\\b(pet|dog|cat)\\b").containsMatchIn(text)) return AlertKind.PET
        if (Regex("\\b(vehicle|car)\\b").containsMatchIn(text)) return AlertKind.VEHICLE
        if (Regex("\\b(package|parcel|delivery)\\b").containsMatchIn(text)) return AlertKind.PACKAGE
        if (Regex("\\b(baby|cry|crying)\\b").containsMatchIn(text)) return AlertKind.BABY
        if (Regex("\\b(face)\\b").containsMatchIn(text)) return AlertKind.FACE
        if (Regex("\\b(person|human|people)\\b").containsMatchIn(text)) return AlertKind.PERSON
        if (Regex("\\b(doorbell|ring)\\b").containsMatchIn(text)) return AlertKind.DOORBELL
        if (Regex("\\b(sound|noise|audio)\\b").containsMatchIn(text)) return AlertKind.SOUND
        if (Regex("\\b(alarm|siren)\\b").containsMatchIn(text)) return AlertKind.ALARM
        return when (alert.type) {
            2, 3 -> AlertKind.PERSON
            4 -> AlertKind.FACE
            5 -> AlertKind.BABY
            6 -> AlertKind.PET
            7 -> AlertKind.VEHICLE
            8 -> AlertKind.PACKAGE
            9 -> AlertKind.DOORBELL
            10 -> AlertKind.SOUND
            11 -> AlertKind.ALARM
            else -> if (alert.type == 0 || alert.type == 1) AlertKind.MOTION else AlertKind.OTHER
        }
    }

    fun alertLabel(alert: AlertItem): String {
        val generic = setOf(
            "alert", "alert event", "event", "motion", "motion detected", "person", "face",
            "baby", "pet", "vehicle", "package", "sound", "alarm", "doorbell", "other",
            "evento", "movimento", "rilevato", "allarme", "movimento rilevato",
        )
        val name = alert.name.trim()
        if (name.isNotEmpty() && name.lowercase(locale) !in generic) return titleCase(name)
        val description = alert.eventDesc.trim().replace('_', ' ')
        if (description.length > 8 && description.lowercase(locale) !in generic) return titleCase(description)
        return alertKind(alert).label
    }

    fun typeFilterMatches(alert: AlertItem, filter: String): Boolean {
        if (filter == "all") return true
        val kind = alertKind(alert)
        return when (filter) {
            "motion" -> kind == AlertKind.MOTION
            "person" -> kind == AlertKind.PERSON || kind == AlertKind.FACE
            "sound" -> kind == AlertKind.SOUND || kind == AlertKind.ALARM || kind == AlertKind.BABY
            "other" -> kind !in setOf(
                AlertKind.MOTION, AlertKind.PERSON, AlertKind.FACE,
                AlertKind.SOUND, AlertKind.ALARM, AlertKind.BABY,
            )
            else -> true
        }
    }

    fun shareStateLabel(state: Int): String = when (state) {
        1 -> AppStrings.get(R.string.share_pending)
        2 -> AppStrings.get(R.string.share_accepted)
        3 -> AppStrings.get(R.string.share_rejected)
        else -> AppStrings.get(R.string.share_shared)
    }

    fun cloudClipTypeLabel(type: Int): String =
        AppStrings.get(if (type == 2) R.string.cloud_clip_type_event else R.string.cloud_clip_type_smart)

    private fun titleCase(value: String): String {
        val text = value.trim()
        if (text.isEmpty()) return ""
        return text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }
}
