package it.yihome.app.core

import java.util.Locale

enum class ServerRegion { US, EU, SEA, CN }

data class RegionInfo(
    val country: String,
    val countryName: String,
    val server: ServerRegion,
    val dialCode: String,
)

object Regions {
    private fun c(code: String, server: ServerRegion, dial: String): RegionInfo {
        val name = runCatching {
            Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.getDefault())
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: code
        return RegionInfo(code, name, server, dial)
    }

    /** Stessa tabella di paesi/regioni usata dall'app originale e dalla web app. */
    val countries: List<RegionInfo> = listOf(
        c("US", ServerRegion.US, "+1"),
        c("CA", ServerRegion.US, "+1"),
        c("MX", ServerRegion.US, "+52"),
        c("BR", ServerRegion.US, "+55"),
        c("AR", ServerRegion.US, "+54"),
        c("CL", ServerRegion.US, "+56"),
        c("CO", ServerRegion.US, "+57"),
        c("GB", ServerRegion.EU, "+44"),
        c("IE", ServerRegion.EU, "+353"),
        c("DE", ServerRegion.EU, "+49"),
        c("FR", ServerRegion.EU, "+33"),
        c("IT", ServerRegion.EU, "+39"),
        c("ES", ServerRegion.EU, "+34"),
        c("PT", ServerRegion.EU, "+351"),
        c("NL", ServerRegion.EU, "+31"),
        c("BE", ServerRegion.EU, "+32"),
        c("LU", ServerRegion.EU, "+352"),
        c("CH", ServerRegion.EU, "+41"),
        c("AT", ServerRegion.EU, "+43"),
        c("SE", ServerRegion.EU, "+46"),
        c("NO", ServerRegion.EU, "+47"),
        c("DK", ServerRegion.EU, "+45"),
        c("FI", ServerRegion.EU, "+358"),
        c("PL", ServerRegion.EU, "+48"),
        c("CZ", ServerRegion.EU, "+420"),
        c("SK", ServerRegion.EU, "+421"),
        c("HU", ServerRegion.EU, "+36"),
        c("RO", ServerRegion.EU, "+40"),
        c("BG", ServerRegion.EU, "+359"),
        c("GR", ServerRegion.EU, "+30"),
        c("HR", ServerRegion.EU, "+385"),
        c("SI", ServerRegion.EU, "+386"),
        c("EE", ServerRegion.EU, "+372"),
        c("LV", ServerRegion.EU, "+371"),
        c("LT", ServerRegion.EU, "+370"),
        c("IS", ServerRegion.EU, "+354"),
        c("TR", ServerRegion.EU, "+90"),
        c("RU", ServerRegion.EU, "+7"),
        c("UA", ServerRegion.EU, "+380"),
        c("SG", ServerRegion.SEA, "+65"),
        c("MY", ServerRegion.SEA, "+60"),
        c("TH", ServerRegion.SEA, "+66"),
        c("VN", ServerRegion.SEA, "+84"),
        c("PH", ServerRegion.SEA, "+63"),
        c("ID", ServerRegion.SEA, "+62"),
        c("IN", ServerRegion.SEA, "+91"),
        c("AU", ServerRegion.SEA, "+61"),
        c("NZ", ServerRegion.SEA, "+64"),
        c("JP", ServerRegion.SEA, "+81"),
        c("KR", ServerRegion.SEA, "+82"),
        c("TW", ServerRegion.SEA, "+886"),
        c("HK", ServerRegion.SEA, "+852"),
        c("MO", ServerRegion.SEA, "+853"),
        c("CN", ServerRegion.CN, "+86"),
    ).sortedBy { it.countryName.lowercase(Locale.getDefault()) }

    fun findCountry(code: String?): RegionInfo {
        val normalized = (code ?: "").uppercase(Locale.ROOT)
        return countries.firstOrNull { it.country == normalized } ?: countries.firstOrNull { it.country == "US" }!!
    }

    fun detectDefaultCountry(): RegionInfo {
        val locale = Locale.getDefault()
        val region = locale.country.uppercase(Locale.ROOT)
        if (region.isNotEmpty()) {
            countries.firstOrNull { it.country == region }?.let { return it }
        }
        return findCountry("US")
    }
}
