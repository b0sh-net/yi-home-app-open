package it.yihome.app.core

import it.yihome.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Messaggio leggibile per gli errori di API, media e P2P. */
fun Throwable.friendlyMessage(): String = when (this) {
    is ApiException -> message ?: AppStrings.get(R.string.error_yi_service)
    is MediaException -> message ?: AppStrings.get(R.string.error_media_load)
    is it.yihome.app.p2p.P2pException -> message ?: AppStrings.get(R.string.error_p2p_connection)
    else -> message?.takeIf { it.isNotBlank() } ?: AppStrings.get(R.string.error_generic)
}

data class DevicesState(
    val devices: List<Device> = emptyList(),
    val loading: Boolean = false,
    val error: String = "",
)

/** Elenco telecamere dell'account, condiviso tra tutte le schermate. */
class DevicesStore(private val api: YiApi) {
    private val _state = MutableStateFlow(DevicesState())
    val state: StateFlow<DevicesState> = _state.asStateFlow()

    private var lastUpdated = 0L

    suspend fun refresh(force: Boolean = false) {
        val current = _state.value
        if (current.loading) return
        if (!force && current.devices.isNotEmpty() &&
            System.currentTimeMillis() - lastUpdated < 15_000L
        ) return
        _state.value = current.copy(loading = true, error = "")
        try {
            val list = api.getDevices()
            _state.value = DevicesState(devices = list, loading = false, error = "")
            lastUpdated = System.currentTimeMillis()
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            _state.update { it.copy(loading = false, error = error.friendlyMessage()) }
        }
    }

    fun patch(uid: String, transform: (Device) -> Device) {
        _state.update { state ->
            state.copy(devices = state.devices.map { if (it.uid == uid) transform(it) else it })
        }
    }

    fun remove(uid: String) {
        _state.update { state -> state.copy(devices = state.devices.filterNot { it.uid == uid }) }
    }

    fun reset() {
        lastUpdated = 0L
        _state.value = DevicesState()
    }
}

data class AlertsState(
    val alerts: List<AlertItem> = emptyList(),
    val loading: Boolean = false,
    val error: String = "",
    val days: Int = 30,
    val lastUpdated: Long = 0L,
)

/** Eventi/notifiche cloud con paginazione a ritroso come nella web app. */
class AlertsStore(private val api: YiApi) {
    private val _state = MutableStateFlow(AlertsState())
    val state: StateFlow<AlertsState> = _state.asStateFlow()

    suspend fun refresh(force: Boolean = false) {
        val current = _state.value
        if (current.loading) return
        if (!force && current.alerts.isNotEmpty() &&
            System.currentTimeMillis() - current.lastUpdated < 20_000L
        ) return
        _state.value = current.copy(loading = true, error = "")
        try {
            val now = System.currentTimeMillis() / 1000
            val windowSeconds = current.days.coerceAtLeast(1) * 86_400L
            val first = api.getAlertsRange(now - windowSeconds, now, 100)
            var items = first
            if (first.size >= 100) {
                val oldest = first.minOfOrNull { it.time / 1000 } ?: (now - windowSeconds)
                val second = api.getAlertsRange(
                    now - windowSeconds * 2,
                    maxOf(1L, oldest - 1),
                    100,
                )
                items = first + second
            }
            val unique = LinkedHashMap<String, AlertItem>()
            for (item in items) unique.putIfAbsent(item.id, item)
            val sorted = unique.values.sortedByDescending { it.time }
            _state.value = AlertsState(
                alerts = sorted,
                loading = false,
                error = "",
                days = current.days,
                lastUpdated = System.currentTimeMillis(),
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            _state.update { it.copy(loading = false, error = error.friendlyMessage()) }
        }
    }

    /** Cambia la finestra temporale e ricarica gli eventi. */
    suspend fun setDays(days: Int) {
        _state.update { it.copy(days = days.coerceAtLeast(1)) }
        refresh(force = true)
    }

    fun reset() {
        _state.value = AlertsState()
    }
}
