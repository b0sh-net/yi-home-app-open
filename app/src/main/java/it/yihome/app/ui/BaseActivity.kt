package it.yihome.app.ui

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import it.yihome.app.core.AppLocale

/** Activity base che applica la lingua scelta nelle impostazioni dell'app. */
abstract class BaseActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }
}
