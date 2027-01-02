package it.yihome.app.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Oggetti condivisi dell'applicazione (sessione, API, store). */
object AppGraph {
    lateinit var store: SessionStore
        private set
    lateinit var api: YiApi
        private set
    lateinit var devices: DevicesStore
        private set
    lateinit var alerts: AlertsStore
        private set

    @Volatile
    private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        AppStrings.init(app)
        store = SessionStore(app)
        api = YiApi(store)
        devices = DevicesStore(api)
        alerts = AlertsStore(api)
        MediaRepository.init(app)
        initialized = true
    }

    fun resetCaches() {
        if (!initialized) return
        devices.reset()
        alerts.reset()
    }
}
