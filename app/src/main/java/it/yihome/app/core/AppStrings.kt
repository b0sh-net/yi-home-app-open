package it.yihome.app.core

import android.content.Context
import androidx.annotation.StringRes

/** Accesso alle risorse stringa localizzate anche da classi senza Context. */
object AppStrings {
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context
    }

    fun get(@StringRes id: Int, vararg args: Any): String {
        val context = appContext ?: return ""
        return if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    }
}
