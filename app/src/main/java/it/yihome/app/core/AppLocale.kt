package it.yihome.app.core

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale

/** Gestisce la lingua scelta dall'utente all'interno dell'app. */
object AppLocale {
    const val ITALIAN = "it"
    const val ENGLISH = "en"

    val supportedTags: List<String> = listOf(ITALIAN, ENGLISH)

    private const val PREFS = "yi_home_prefs"
    private const val KEY_LANGUAGE = "language.v1"

    fun storedTag(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, null)
            ?.takeIf { it in supportedTags }

    fun currentTag(context: Context): String {
        storedTag(context)?.let { return it }
        val systemLanguage = Locale.getDefault().language
        return if (systemLanguage == ENGLISH) ENGLISH else ITALIAN
    }

    fun label(tag: String): String = when (tag) {
        ENGLISH -> "English"
        else -> "Italiano"
    }

    fun wrap(base: Context): Context {
        val tag = storedTag(base) ?: return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    fun apply(context: Context, tag: String) {
        val normalized = tag.takeIf { it in supportedTags } ?: ITALIAN
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, normalized)
            .apply()
        val locale = Locale.forLanguageTag(normalized)
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        AppStrings.init(context.createConfigurationContext(config))
    }
}
