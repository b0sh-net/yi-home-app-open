package it.yihome.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import it.yihome.app.R
import it.yihome.app.core.AlertsState
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Constants
import it.yihome.app.core.DevicesState
import it.yihome.app.core.Formatters
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {
    private lateinit var container: FrameLayout

    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = FrameLayout(requireContext())

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        container = view as FrameLayout
        viewLifecycleOwner.collectFlow(AppGraph.devices.state) { render() }
        viewLifecycleOwner.collectFlow(AppGraph.alerts.state) { render() }
    }

    override fun onResume() {
        super.onResume()
        viewLifecycleOwner.lifecycleScope.launch {
            launch { AppGraph.devices.refresh() }
            launch { AppGraph.alerts.refresh() }
        }
    }

    private fun render() {
        if (!isAdded) return
        val context = requireContext()
        val devices = AppGraph.devices.state.value
        val alerts = AppGraph.alerts.state.value
        val (scroll, content) = context.pageScroll()
        container.removeAllViews()
        container.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val session = AppGraph.store.currentSession
        val header = context.hbox(android.view.Gravity.CENTER)
        val greeting = context.vbox()
        greeting.add(
            context.txt(
                context.getString(R.string.home_greeting_format, Formatters.greeting(), Formatters.greetingName(session)),
                23f,
                R.color.text_primary,
                bold = true,
            ),
        )
        greeting.add(
            context.txt(
                context.getString(R.string.home_subtitle),
                13.5f,
                R.color.text_secondary,
            ),
            top = 3,
        )
        header.addView(greeting, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.iconButton(R.drawable.ic_refresh, context.getString(R.string.action_refresh))
        refresh.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                launch { AppGraph.devices.refresh(force = true) }
                launch { AppGraph.alerts.refresh(force = true) }
            }
        }
        header.addView(refresh)
        content.addView(header)

        content.add(statsRow(context, devices, alerts), top = 16, bottom = 6)

        val today = Formatters.dayKey(System.currentTimeMillis())
        val todayAlerts = alerts.alerts.count { Formatters.dayKey(it.time) == today }
        val summary = context.card(14)
        val summaryBody = context.vbox()
        summaryBody.add(
            context.txt(
                context.getString(
                    R.string.home_summary_format,
                    devices.devices.size,
                    devices.devices.count { it.online },
                    todayAlerts,
                ),
                13f,
                R.color.text_secondary,
            ),
        )
        summaryBody.add(
            context.txt(
                if (session != null) {
                    context.getString(
                        R.string.home_gateway_format,
                        Constants.regionHost(session.server),
                        Formatters.greetingName(session),
                    )
                } else "",
                12.5f,
                R.color.text_tertiary,
            ),
            top = 4,
        )
        summary.addView(summaryBody)
        content.add(summary, top = 8, bottom = 6)

        // Sezione telecamere
        val devicesHeader = context.hbox()
        val devTitle = context.sectionTitle(context.getString(R.string.home_your_cameras))
        devicesHeader.addView(
            devTitle,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val allDevices = context.txt(context.getString(R.string.action_show_all), 13f, R.color.brand_primary, bold = true).apply {
            isClickable = true
            background = context.rippleDrawable(true)
            setPadding(context.dp(8), context.dp(6), context.dp(4), context.dp(6))
            setOnClickListener {
                (activity as? MainActivity)?.openTab(MainActivity.TAB_CAMERAS)
            }
        }
        devicesHeader.addView(allDevices)
        content.add(devicesHeader, top = 14, bottom = 4)

        if (devices.loading && devices.devices.isEmpty()) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView(context.getString(R.string.loading_cameras)))
            content.add(loadingCard, bottom = 10)
        }
        if (devices.error.isNotBlank()) {
            content.add(
                context.errorCard(devices.error) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.devices.refresh(force = true) }
                },
                bottom = 10,
            )
        }
        if (!devices.loading && devices.error.isBlank() && devices.devices.isEmpty()) {
            val emptyCard = context.card(8)
            emptyCard.addView(
                context.emptyState(
                    R.drawable.ic_camera,
                    context.getString(R.string.empty_no_cameras),
                    context.getString(R.string.home_no_cameras_message),
                    context.getString(R.string.action_refresh),
                ) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.devices.refresh(force = true) }
                },
            )
            content.add(emptyCard, bottom = 10)
        }
        for (device in devices.devices.take(4)) {
            val thumbAlert = alerts.alerts.firstOrNull {
                it.uid == device.uid && it.picUrls.any { url -> url.isNotBlank() }
            }
            val card = context.deviceCard(
                device = device,
                scope = viewLifecycleOwner.lifecycleScope,
                thumbUrl = thumbAlert?.picUrls?.firstOrNull { it.isNotBlank() },
                thumbKey = thumbAlert?.picPwd,
                onOpen = { CameraDetailActivity.start(context, device.uid) },
                onLive = {
                    startActivity(PlayerActivity.intentLive(context, device.uid, Formatters.deviceName(device)))
                },
            )
            content.add(card, bottom = 10)
        }

        // Sezione eventi recenti
        val eventsHeader = context.hbox()
        eventsHeader.addView(
            context.sectionTitle(context.getString(R.string.home_recent_events)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val allEvents = context.txt(context.getString(R.string.action_see_all), 13f, R.color.brand_primary, bold = true).apply {
            isClickable = true
            background = context.rippleDrawable(true)
            setPadding(context.dp(8), context.dp(6), context.dp(4), context.dp(6))
            setOnClickListener {
                (activity as? MainActivity)?.openTab(MainActivity.TAB_EVENTS)
            }
        }
        eventsHeader.addView(allEvents)
        content.add(eventsHeader, top = 12, bottom = 4)

        if (alerts.loading && alerts.alerts.isEmpty()) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView(context.getString(R.string.loading_events)))
            content.add(loadingCard, bottom = 10)
        }
        if (alerts.error.isNotBlank()) {
            content.add(
                context.errorCard(alerts.error) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.alerts.refresh(force = true) }
                },
                bottom = 10,
            )
        }
        if (!alerts.loading && alerts.error.isBlank() && alerts.alerts.isEmpty()) {
            val emptyCard = context.card(8)
            emptyCard.addView(
                context.emptyState(
                    R.drawable.ic_bell,
                    context.getString(R.string.home_no_recent_events),
                    context.getString(R.string.home_no_events_message),
                ),
            )
            content.add(emptyCard, bottom = 10)
        }
        for (alert in alerts.alerts.take(6)) {
            val cameraName = Formatters.deviceName(
                devices.devices.firstOrNull { it.uid == alert.uid },
            )
            val card = context.alertCard(
                alert = alert,
                cameraName = cameraName,
                scope = viewLifecycleOwner.lifecycleScope,
                onOpen = { context.openAlertMedia(alert, cameraName) },
                onCamera = { CameraDetailActivity.start(context, alert.uid) },
            )
            content.add(card, bottom = 10)
        }
    }

    private fun statsRow(
        context: android.content.Context,
        devices: DevicesState,
        alerts: AlertsState,
    ): LinearLayout {
        val row = context.hbox(android.view.Gravity.TOP)
        val online = devices.devices.count { it.online }
        val today = Formatters.dayKey(System.currentTimeMillis())
        val todayAlerts = alerts.alerts.count { Formatters.dayKey(it.time) == today }
        val stats = listOf(
            Triple(context.getString(R.string.stat_cameras), devices.devices.size.toString(), R.color.brand_primary),
            Triple(context.getString(R.string.status_online), online.toString(), R.color.online),
            Triple(context.getString(R.string.stat_events_today), todayAlerts.toString(), R.color.brand_secondary),
        )
        stats.forEachIndexed { index, (label, value, accent) ->
            val card = context.card(12, 14)
            val box = context.vbox()
            box.add(context.txt(value, 23f, accent, bold = true))
            box.add(context.txt(label, 11.5f, R.color.text_secondary), top = 2)
            card.addView(box)
            row.add(
                card,
                width = 0,
                height = ViewGroup.LayoutParams.WRAP_CONTENT,
                start = if (index == 0) 0 else 4,
                end = if (index == stats.lastIndex) 0 else 4,
                weight = 1f,
            )
        }
        return row
    }
}
