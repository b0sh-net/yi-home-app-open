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
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Formatters
import kotlinx.coroutines.launch

class CamerasFragment : Fragment() {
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
        val state = AppGraph.devices.state.value
        val alerts = AppGraph.alerts.state.value.alerts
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
        titleBox.add(context.txt("Telecamere", 23f, R.color.text_primary, bold = true))
        titleBox.add(
            context.txt(
                "Le telecamere associate a questo account.",
                13.5f,
                R.color.text_secondary,
            ),
            top = 3,
        )
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.iconButton(R.drawable.ic_refresh, "Aggiorna telecamere")
        refresh.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                AppGraph.devices.refresh(force = true)
                AppGraph.alerts.refresh(force = true)
            }
        }
        header.addView(refresh)
        content.addView(header)

        if (state.devices.isNotEmpty()) {
            val row = context.hbox()
            val count = context.badge(
                "${state.devices.size} telecamere • ${state.devices.count { it.online }} online",
                context.color(R.color.brand_primary_light),
                context.color(R.color.brand_primary_dark),
            )
            row.addView(count)
            if (state.loading) {
                row.addView(
                    context.txt("  Aggiornamento...", 12f, R.color.text_secondary),
                )
            }
            content.add(row, top = 12, bottom = 6)
        }

        if (state.error.isNotBlank()) {
            content.add(
                context.errorCard(state.error) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.devices.refresh(force = true) }
                },
                top = 12,
                bottom = 8,
            )
        }
        if (state.loading && state.devices.isEmpty()) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView("Caricamento telecamere..."))
            content.add(loadingCard, top = 12)
            return
        }
        if (state.devices.isEmpty()) {
            if (state.error.isBlank()) {
                val emptyCard = context.card(8)
                emptyCard.addView(
                    context.emptyState(
                        R.drawable.ic_camera,
                        "Nessuna telecamera",
                        "Associa le telecamere al tuo account YI Home oppure accetta una condivisione: compariranno qui.",
                        "Aggiorna",
                    ) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            AppGraph.devices.refresh(force = true)
                        }
                    },
                )
                content.add(emptyCard, top = 12)
            }
            return
        }

        content.add(
            context.txt(
                "Tocca «Guarda live» per aprire il flusso P2P diretto; «Dettagli» mostra informazioni, registrazioni SD e gestione.",
                12.5f,
                R.color.text_tertiary,
            ),
            top = 4,
            bottom = 8,
        )

        for (device in state.devices) {
            val thumbAlert = alerts.firstOrNull {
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
    }
}
