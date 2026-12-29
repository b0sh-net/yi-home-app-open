package it.yihome.app.notifications

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Pianifica il controllo periodico degli eventi cloud tramite WorkManager. */
object EventNotificationScheduler {
    private const val WORK_NAME = "yi_event_notifications_periodic"

    fun isEnabled(context: Context): Boolean = EventNotifications.isEnabled(context)

    fun enable(context: Context) {
        EventNotifications.setEnabled(context, true)
        schedule(context)
    }

    fun disable(context: Context) {
        EventNotifications.setEnabled(context, false)
        cancel(context)
        EventNotifications.cancelNotification(context)
        EventNotifications.clearState(context)
    }

    fun schedule(context: Context) {
        val app = context.applicationContext
        if (!EventNotifications.isEnabled(app) || !EventNotifications.canPost(app)) return
        EventNotifications.ensureChannel(app)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<EventNotificationWorker>(
            15,
            TimeUnit.MINUTES,
        )
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    /** All'uscita dall'account: ferma i controlli e azzera lo stato, mantenendo la preferenza. */
    fun stopForLogout(context: Context) {
        cancel(context)
        EventNotifications.cancelNotification(context)
        EventNotifications.clearState(context)
    }
}
