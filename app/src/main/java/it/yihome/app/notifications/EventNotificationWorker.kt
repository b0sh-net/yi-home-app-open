package it.yihome.app.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lavoro periodico in background: controlla il cloud YI e notifica i nuovi eventi. */
class EventNotificationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            withContext(Dispatchers.IO) {
                EventNotifications.checkForNewEvents(applicationContext)
            }
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            Result.success()
        }
    }
}
