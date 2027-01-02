package it.yihome.app.notifications

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import it.yihome.app.R
import it.yihome.app.core.AlertItem
import it.yihome.app.core.AppGraph
import it.yihome.app.core.AppStrings
import it.yihome.app.core.Formatters
import it.yihome.app.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class EventCheckResult {
    DISABLED,
    NO_PERMISSION,
    NO_SESSION,
    BASELINE,
    NO_NEW_EVENTS,
    NOTIFIED,
    ERROR,
}

/**
 * Controlla gli eventi cloud YI e invia una notifica locale quando compaiono
 * nuovi eventi (movimento, persone, suoni, ...).
 *
 * Il cloud YI non offre notifiche push pubbliche: il controllo viene eseguito
 * periodicamente in background (WorkManager) e piu spesso mentre l'app e aperta.
 */
object EventNotifications {
    private const val TAG = "YiNotify"
    private const val PREFS = "yi_event_notifications"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INITIALIZED = "initialized"
    private const val KEY_SEEN_IDS = "seen_ids"
    private const val KEY_PERMISSION_ASKED = "permission_asked"

    private const val CHANNEL_ID = "yi_events"
    private const val NOTIFICATION_ID = 1001
    private const val LOOKBACK_SECONDS = 48L * 3600L
    private const val MAX_ALERTS = 100

    private val mutex = Mutex()

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun wasPermissionAsked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PERMISSION_ASKED, false)

    fun markPermissionAsked(context: Context) {
        prefs(context).edit().putBoolean(KEY_PERMISSION_ASKED, true).apply()
    }

    fun canPost(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            AppStrings.get(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = AppStrings.get(R.string.notification_channel_description)
            enableVibration(true)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun clearState(context: Context) {
        prefs(context).edit()
            .remove(KEY_INITIALIZED)
            .remove(KEY_SEEN_IDS)
            .apply()
    }

    fun cancelNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /**
     * Esegue un controllo degli eventi recenti. Al primo controllo (dopo login o
     * attivazione) registra gli eventi gia presenti senza notificarli, cosi l'utente
     * non riceve un mucchio di notifiche per eventi vecchi.
     */
    suspend fun checkForNewEvents(context: Context): EventCheckResult = mutex.withLock {
        val app = context.applicationContext
        if (!isEnabled(app)) return@withLock EventCheckResult.DISABLED
        if (!canPost(app)) return@withLock EventCheckResult.NO_PERMISSION
        AppGraph.init(app)
        if (AppGraph.store.currentSession == null) return@withLock EventCheckResult.NO_SESSION

        val now = System.currentTimeMillis() / 1000
        val alerts = try {
            AppGraph.api.getAlertsRange(now - LOOKBACK_SECONDS, now, MAX_ALERTS)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Controllo eventi non riuscito: ${error.message}")
            return@withLock EventCheckResult.ERROR
        }

        val p = prefs(app)
        val seen = p.getStringSet(KEY_SEEN_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val currentIds = alerts.map { it.id }.toSet()

        if (!p.getBoolean(KEY_INITIALIZED, false)) {
            p.edit()
                .putBoolean(KEY_INITIALIZED, true)
                .putStringSet(KEY_SEEN_IDS, currentIds)
                .apply()
            Log.d(TAG, "Baseline eventi: ${currentIds.size} eventi gia presenti")
            return@withLock EventCheckResult.BASELINE
        }

        val fresh = alerts
            .filter { it.id !in seen }
            .sortedByDescending { it.time }
        p.edit()
            .putStringSet(KEY_SEEN_IDS, currentIds)
            .apply()

        if (fresh.isEmpty()) {
            Log.d(TAG, "Nessun nuovo evento (${currentIds.size} eventi recenti)")
            return@withLock EventCheckResult.NO_NEW_EVENTS
        }

        val deviceNames = try {
            AppGraph.api.getDevices().associate { it.uid to Formatters.deviceName(it) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyMap()
        }
        postNewEvents(app, fresh, deviceNames)
        Log.d(TAG, "Notificati ${fresh.size} nuovi eventi")
        EventCheckResult.NOTIFIED
    }

    @SuppressLint("MissingPermission")
    internal fun postNewEvents(
        context: Context,
        alerts: List<AlertItem>,
        deviceNames: Map<String, String> = emptyMap(),
    ) {
        if (alerts.isEmpty() || !canPost(context)) return
        ensureChannel(context)
        val sorted = alerts.sortedByDescending { it.time }
        val lines = sorted.map { alert ->
            val camera = deviceNames[alert.uid]?.takeIf { it.isNotBlank() }
                ?: AppStrings.get(R.string.notification_camera_fallback)
            AppStrings.get(R.string.notification_line_format, camera, Formatters.alertLabel(alert))
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setWhen(Formatters.toMillis(sorted.first().time))
            .setShowWhen(true)
            .setContentIntent(eventsPendingIntent(context))

        if (sorted.size == 1) {
            val first = sorted.first()
            builder
                .setContentTitle(Formatters.alertLabel(first))
                .setContentText(lines.first())
                .setStyle(NotificationCompat.BigTextStyle().bigText(lines.first()))
        } else {
            val title = AppStrings.get(R.string.notification_multi_title, sorted.size)
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
            lines.take(6).forEach { inbox.addLine(it) }
            if (lines.size > 6) inbox.setSummaryText(AppStrings.get(R.string.notification_multi_summary, lines.size - 6))
            builder
                .setContentTitle(title)
                .setContentText(AppStrings.get(R.string.notification_multi_body, lines.first(), sorted.size - 1))
                .setStyle(inbox)
        }
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    private fun eventsPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_EVENTS)
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
