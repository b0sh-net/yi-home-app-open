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
    private fun c(code: String, name: String, server: ServerRegion, dial: String) =
        RegionInfo(code, name, server, dial)

    /** Stessa tabella di paesi/regioni usata dall'app originale e dalla web app. */
    val countries: List<RegionInfo> = listOf(
        c("US", "Stati Uniti", ServerRegion.US, "+1"),
        c("CA", "Canada", ServerRegion.US, "+1"),
        c("MX", "Messico", ServerRegion.US, "+52"),
        c("BR", "Brasile", ServerRegion.US, "+55"),
        c("AR", "Argentina", ServerRegion.US, "+54"),
        c("CL", "Cile", ServerRegion.US, "+56"),
        c("CO", "Colombia", ServerRegion.US, "+57"),
        c("GB", "Regno Unito", ServerRegion.EU, "+44"),
        c("IE", "Irlanda", ServerRegion.EU, "+353"),
        c("DE", "Germania", ServerRegion.EU, "+49"),
        c("FR", "Francia", ServerRegion.EU, "+33"),
        c("IT", "Italia", ServerRegion.EU, "+39"),
        c("ES", "Spagna", ServerRegion.EU, "+34"),
        c("PT", "Portogallo", ServerRegion.EU, "+351"),
        c("NL", "Paesi Bassi", ServerRegion.EU, "+31"),
        c("BE", "Belgio", ServerRegion.EU, "+32"),
        c("LU", "Lussemburgo", ServerRegion.EU, "+352"),
        c("CH", "Svizzera", ServerRegion.EU, "+41"),
        c("AT", "Austria", ServerRegion.EU, "+43"),
        c("SE", "Svezia", ServerRegion.EU, "+46"),
        c("NO", "Norvegia", ServerRegion.EU, "+47"),
        c("DK", "Danimarca", ServerRegion.EU, "+45"),
        c("FI", "Finlandia", ServerRegion.EU, "+358"),
        c("PL", "Polonia", ServerRegion.EU, "+48"),
        c("CZ", "Cechia", ServerRegion.EU, "+420"),
        c("SK", "Slovacchia", ServerRegion.EU, "+421"),
        c("HU", "Ungheria", ServerRegion.EU, "+36"),
        c("RO", "Romania", ServerRegion.EU, "+40"),
        c("BG", "Bulgaria", ServerRegion.EU, "+359"),
        c("GR", "Grecia", ServerRegion.EU, "+30"),
        c("HR", "Croazia", ServerRegion.EU, "+385"),
        c("SI", "Slovenia", ServerRegion.EU, "+386"),
        c("EE", "Estonia", ServerRegion.EU, "+372"),
        c("LV", "Lettonia", ServerRegion.EU, "+371"),
        c("LT", "Lituania", ServerRegion.EU, "+370"),
        c("IS", "Islanda", ServerRegion.EU, "+354"),
        c("TR", "Turchia", ServerRegion.EU, "+90"),
        c("RU", "Russia", ServerRegion.EU, "+7"),
        c("UA", "Ucraina", ServerRegion.EU, "+380"),
        c("SG", "Singapore", ServerRegion.SEA, "+65"),
        c("MY", "Malaysia", ServerRegion.SEA, "+60"),
        c("TH", "Thailandia", ServerRegion.SEA, "+66"),
        c("VN", "Vietnam", ServerRegion.SEA, "+84"),
        c("PH", "Filippine", ServerRegion.SEA, "+63"),
        c("ID", "Indonesia", ServerRegion.SEA, "+62"),
        c("IN", "India", ServerRegion.SEA, "+91"),
        c("AU", "Australia", ServerRegion.SEA, "+61"),
        c("NZ", "Nuova Zelanda", ServerRegion.SEA, "+64"),
        c("JP", "Giappone", ServerRegion.SEA, "+81"),
        c("KR", "Corea del Sud", ServerRegion.SEA, "+82"),
        c("TW", "Taiwan", ServerRegion.SEA, "+886"),
        c("HK", "Hong Kong", ServerRegion.SEA, "+852"),
        c("MO", "Macao", ServerRegion.SEA, "+853"),
        c("CN", "Cina", ServerRegion.CN, "+86"),
    ).sortedBy { it.countryName.lowercase(Locale.ITALIAN) }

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
