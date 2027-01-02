package it.yihome.app

import android.app.Application
import android.content.Context
import it.yihome.app.core.AppGraph
import it.yihome.app.core.AppLocale
import it.yihome.app.notifications.EventNotifications

/** Applicazione YI Home: inizializza sessione, API e cache condivise. */
class YiApp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        EventNotifications.ensureChannel(this)
    }
}
