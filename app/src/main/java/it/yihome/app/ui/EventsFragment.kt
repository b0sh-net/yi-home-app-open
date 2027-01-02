package it.yihome.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Formatters
import kotlinx.coroutines.launch

class EventsFragment : Fragment() {
    private lateinit var container: FrameLayout
    private var selectedUid: String = ""
    private var typeFilter: String = "all"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedUid = arguments?.getString(ARG_UID).orEmpty()
    }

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
        val devicesState = AppGraph.devices.state.value
        val alertState = AppGraph.alerts.state.value
        val devices = devicesState.devices
        val (scroll, content) = context.pageScroll()
        container.removeAllViews()
        container.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val header = context.hbox(android.view.Gravity.CENTER)
        val titleBox = context.vbox()
        titleBox.add(context.txt(context.getString(R.string.title_events), 23f, R.color.text_primary, bold = true))
        titleBox.add(
            context.txt(
                context.getString(R.string.events_subtitle),
                13.5f,
                R.color.text_secondary,
            ),
            top = 3,
        )
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.iconButton(R.drawable.ic_refresh, context.getString(R.string.desc_refresh_events))
        refresh.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                launch { AppGraph.devices.refresh(force = true) }
                launch { AppGraph.alerts.refresh(force = true) }
            }
        }
        header.addView(refresh)
        content.addView(header)

        // Filtri
        val filterCard = context.card(14)
        val filterBody = context.vbox()

        filterBody.add(context.txt(context.getString(R.string.label_camera), 12.5f, R.color.text_secondary))
        val labels = listOf(context.getString(R.string.filter_all_cameras)) + devices.map { Formatters.deviceName(it) }
        val selectedIndex = (devices.indexOfFirst { it.uid == selectedUid } + 1).coerceAtLeast(0)
        val deviceSpinner = context.spinner(labels, selectedIndex)
        deviceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val nextUid = devices.getOrNull(position - 1)?.uid.orEmpty()
                if (nextUid != selectedUid) {
                    selectedUid = nextUid
                    render()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        filterBody.add(deviceSpinner, top = 2)

        filterBody.add(context.txt(context.getString(R.string.events_type), 12.5f, R.color.text_secondary), top = 12)
        val chipsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val chips = context.hbox()
        val types = listOf(
            "all" to context.getString(R.string.filter_all),
            "motion" to context.getString(R.string.filter_motion),
            "person" to context.getString(R.string.filter_people),
            "sound" to context.getString(R.string.filter_sounds),
            "other" to context.getString(R.string.filter_other),
        )
        types.forEach { (value, label) ->
            val chip = context.button(label, primary = typeFilter == value).apply {
                textSize = 12.5f
                minimumHeight = context.dp(36)
                setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
            }
            chip.setOnClickListener {
                if (typeFilter != value) {
                    typeFilter = value
                    render()
                }
            }
            chips.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = context.dp(6) },
            )
        }
        chipsScroll.addView(
            chips,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        filterBody.add(chipsScroll, top = 6)

        val daysRow = context.hbox()
        daysRow.addView(
            context.txt(context.getString(R.string.label_period), 12.5f, R.color.text_secondary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        listOf(7, 30).forEach { days ->
            val active = alertState.days == days
            val dayButton = context.button(context.getString(R.string.format_days, days), primary = active).apply {
                textSize = 12.5f
                minimumHeight = context.dp(36)
                setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
            }
            dayButton.setOnClickListener {
                if (alertState.days != days) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.alerts.setDays(days) }
                }
            }
            daysRow.addView(
                dayButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = context.dp(6) },
            )
        }
        filterBody.add(daysRow, top = 10)
        filterCard.addView(filterBody)
        content.add(filterCard, top = 14, bottom = 8)

        val filtered = alertState.alerts.filter { alert ->
            (selectedUid.isBlank() || alert.uid == selectedUid) &&
                Formatters.typeFilterMatches(alert, typeFilter)
        }

        content.add(
            context.badge(
                context.getString(R.string.format_events_count, filtered.size),
                context.color(R.color.surface_variant),
                context.color(R.color.text_secondary),
            ),
            top = 4,
            bottom = 8,
        )

        if (alertState.error.isNotBlank()) {
            content.add(
                context.errorCard(alertState.error) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.alerts.refresh(force = true) }
                },
                bottom = 8,
            )
        }
        if (alertState.loading && alertState.alerts.isEmpty()) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView(context.getString(R.string.loading_events)))
            content.add(loadingCard, top = 6)
            return
        }
        if (!alertState.loading && alertState.error.isBlank() && alertState.alerts.isEmpty()) {
            val emptyCard = context.card(8)
            emptyCard.addView(
                context.emptyState(
                    R.drawable.ic_bell,
                    context.getString(R.string.events_empty_title),
                    context.getString(R.string.events_empty_message),
                    context.getString(R.string.action_refresh),
                ) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.alerts.refresh(force = true) }
                },
            )
            content.add(emptyCard, top = 6)
            return
        }
        if (alertState.alerts.isNotEmpty() && filtered.isEmpty()) {
            val emptyCard = context.card(8)
            emptyCard.addView(
                context.emptyState(
                    R.drawable.ic_bell,
                    context.getString(R.string.events_no_filter_title),
                    context.getString(R.string.events_no_filter_message),
                    context.getString(R.string.action_clear_filters),
                ) {
                    selectedUid = ""
                    typeFilter = "all"
                    render()
                },
            )
            content.add(emptyCard, top = 6)
            return
        }

        val grouped = filtered.sortedByDescending { it.time }.groupBy { Formatters.dayKey(it.time) }
        for ((_, items) in grouped) {
            val first = items.firstOrNull() ?: continue
            val dayHeader = context.hbox()
            dayHeader.addView(
                context.txt(Formatters.dayLabel(first.time), 15f, R.color.text_primary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            dayHeader.addView(
                context.badge(
                    items.size.toString(),
                    context.color(R.color.surface_variant),
                    context.color(R.color.text_secondary),
                ),
            )
            content.add(dayHeader, top = 10, bottom = 6)
            for (alert in items) {
                val cameraName = Formatters.deviceName(devices.firstOrNull { it.uid == alert.uid })
                val card = context.alertCard(
                    alert = alert,
                    cameraName = cameraName,
                    scope = viewLifecycleOwner.lifecycleScope,
                    onOpen = { context.openAlertMedia(alert, cameraName) },
                    onCamera = { CameraDetailActivity.start(context, alert.uid) },
                )
                content.add(card, bottom = 8)
            }
        }
    }

    companion object {
        private const val ARG_UID = "uid"

        fun newInstance(uid: String?): EventsFragment = EventsFragment().apply {
            arguments = Bundle().apply {
                if (!uid.isNullOrBlank()) putString(ARG_UID, uid)
            }
        }
    }
}
