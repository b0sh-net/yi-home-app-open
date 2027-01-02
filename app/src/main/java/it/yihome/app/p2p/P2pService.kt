package it.yihome.app.p2p

import it.yihome.app.core.AppStrings
import it.yihome.app.R
import it.yihome.app.core.SdEvent
import it.yihome.app.core.YiApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Operazioni P2P di alto livello verso una telecamera. */
object P2pService {
    /**
     * Elenca le registrazioni sulla microSD. I parametri P2P e la password di
     * visione vengono sempre risolti al momento (la password è monouso).
     */
    suspend fun listEvents(api: YiApi, uid: String, days: Int = 7): List<SdEvent> =
        withContext(Dispatchers.IO) {
            val params = api.resolveP2p(uid)
            val session = TnpSession(params)
            try {
                session.connect()
                session.startCommandReader()
                val now = System.currentTimeMillis() / 1000
                val from = now - days.coerceAtLeast(1) * 86_400L
                session.sendCommand(Tnp.COMMAND_EVENT_LIST, TnpCommands.listEventsPayload(from, now))
                val response = session.waitForCommand(Tnp.COMMAND_EVENT_LIST_RESP, 15_000)
                    ?: throw P2pException(
                        AppStrings.get(R.string.p2p_list_events_timeout),
                    )
                TnpCommands.parseEventList(response).sortedByDescending { it.start }
            } finally {
                session.close()
            }
        }
}

internal object Tnp {
    const val COMMAND_LIVE = 9029
    const val COMMAND_PLAYBACK = 9030
    const val COMMAND_EVENT_LIST = 9031
    const val COMMAND_EVENT_LIST_RESP = 9032
}
