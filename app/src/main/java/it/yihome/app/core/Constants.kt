package it.yihome.app.core

import it.yihome.app.R
import java.util.Locale

object Constants {
    const val APP_VERSION = "6.9.9_20260921102458"
    const val APP_CHANNEL = "RELEASE"
    const val PASSWORD_HMAC_KEY = "KXLiUdAsO81ycDyEJAeETC\$KklXdz3AC"

    fun regionBase(region: ServerRegion): String = when (region) {
        ServerRegion.US -> "https://gw-us.xiaoyi.com"
        ServerRegion.EU -> "https://gw-eu.xiaoyi.com"
        ServerRegion.SEA -> "https://gw-sg.xiaoyi.com"
        ServerRegion.CN -> "https://api.xiaoyi.com"
    }

    fun regionHost(region: ServerRegion): String = when (region) {
        ServerRegion.US -> "gw-us.xiaoyi.com"
        ServerRegion.EU -> "gw-eu.xiaoyi.com"
        ServerRegion.SEA -> "gw-sg.xiaoyi.com"
        ServerRegion.CN -> "api.xiaoyi.com"
    }

    fun regionLabel(region: ServerRegion): String = when (region) {
        ServerRegion.US -> AppStrings.get(R.string.region_americas)
        ServerRegion.EU -> AppStrings.get(R.string.region_europe)
        ServerRegion.SEA -> AppStrings.get(R.string.region_asia_pacific)
        ServerRegion.CN -> AppStrings.get(R.string.region_china)
    }

    fun defaultLanguage(): String = Locale.getDefault().toLanguageTag().ifBlank { "it-IT" }
}
