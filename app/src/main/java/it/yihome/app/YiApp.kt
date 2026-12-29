package it.yihome.app

import android.app.Application
import it.yihome.app.core.AppGraph
import it.yihome.app.notifications.EventNotifications

/** Applicazione YI Home: inizializza sessione, API e cache condivise. */
class YiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        EventNotifications.ensureChannel(this)
    }
}
