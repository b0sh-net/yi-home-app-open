package it.yihome.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Sessione YI e paese/regione selezionato, persistiti nelle SharedPreferences
 * private dell'app. Non vengono mai salvate password dell'utente.
 */
class SessionStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("yi_home_prefs", Context.MODE_PRIVATE)

    private val _session = MutableStateFlow(readSession())
    val session: StateFlow<Session?> = _session.asStateFlow()

    private val _country = MutableStateFlow(readCountry())
    val country: StateFlow<RegionInfo> = _country.asStateFlow()

    val currentSession: Session? get() = _session.value
    val currentCountry: RegionInfo get() = _country.value
    val isAuthenticated: Boolean get() = _session.value?.token?.isNotBlank() == true

    private fun readSession(): Session? {
        val raw = prefs.getString(KEY_SESSION, null) ?: return null
        return runCatching { Session.fromPersistJson(JSONObject(raw)) }.getOrNull()
    }

    private fun readCountry(): RegionInfo {
        val code = prefs.getString(KEY_COUNTRY, null) ?: return Regions.detectDefaultCountry()
        return Regions.findCountry(code)
    }

    fun setCountry(country: RegionInfo) {
        _country.value = country
        prefs.edit().putString(KEY_COUNTRY, country.country).apply()
    }

    fun setCountryCode(code: String) = setCountry(Regions.findCountry(code))

    fun setSession(session: Session) {
        _session.value = session
        prefs.edit().putString(KEY_SESSION, session.toPersistJson().toString()).apply()
    }

    fun patchSession(patch: (Session) -> Session) {
        val current = _session.value ?: return
        setSession(patch(current))
    }

    fun clear() {
        _session.value = null
        prefs.edit().remove(KEY_SESSION).apply()
    }

    companion object {
        private const val KEY_SESSION = "session.v1"
        private const val KEY_COUNTRY = "country.v1"
    }
}
