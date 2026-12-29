package it.yihome.app.ui

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Device
import it.yihome.app.core.Formatters
import it.yihome.app.core.SdEvent
import it.yihome.app.core.friendlyMessage
import it.yihome.app.p2p.P2pService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class CameraDetailActivity : AppCompatActivity() {
    private lateinit var root: FrameLayout
    private var uid: String = ""
    private var sdEvents: List<SdEvent> = emptyList()
    private var sdLoaded = false
    private var sdLoading = false
    private var sdError = ""
    private var dialogBusy = false
    private var deleting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        uid = intent.getStringExtra(EXTRA_UID).orEmpty()
        enableEdgeToEdge(lightSystemBars = true)
        root = FrameLayout(this).apply { setBackgroundColor(color(R.color.app_background)) }
        root.applySafeArea(true)
        setContentView(root)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AppGraph.store.session.collect { session ->
                        if (session == null) goToLogin()
                    }
                }
                launch { AppGraph.devices.state.collect { render() } }
                launch { AppGraph.alerts.state.collect { render() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            launch { AppGraph.devices.refresh() }
            launch { AppGraph.alerts.refresh() }
        }
    }

    private fun render() {
        if (isFinishing || isDestroyed) return
        val (scroll, content) = pageScroll()
        root.removeAllViews()
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        val devicesState = AppGraph.devices.state.value
        val alertsState = AppGraph.alerts.state.value
        val device: Device? = devicesState.devices.firstOrNull { it.uid == uid }

        // Barra superiore
        val topBar = hbox(android.view.Gravity.CENTER)
        val back = iconButton(R.drawable.ic_arrow_back, "Indietro")
        back.setOnClickListener { finish() }
        topBar.addView(back)
        val titleBox = vbox()
        val title = txt(
            if (device != null) Formatters.deviceName(device) else "Dettaglio telecamera",
            20f,
            R.color.text_primary,
            bold = true,
        ).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleBox.addView(title)
        titleBox.addView(txt("Dettaglio telecamera", 12.5f, R.color.text_secondary))
        topBar.addView(
            titleBox,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            },
        )
        val refresh = iconButton(R.drawable.ic_refresh, "Aggiorna")
        refresh.setOnClickListener { refreshAll() }
        topBar.addView(refresh)
        content.addView(topBar)

        if (device == null) {
            if (devicesState.loading) {
                val loadingCard = card(14)
                loadingCard.addView(loadingView("Caricamento telecamera..."))
                content.add(loadingCard, top = 16)
            } else {
                content.add(
                    errorCard(
                        devicesState.error.ifBlank {
                            "Telecamera non trovata. Potrebbe essere stata rimossa dall'account."
                        },
                    ) { refreshAll() },
                    top = 16,
                )
            }
            return
        }

        val deviceName = Formatters.deviceName(device)
        val deviceAlerts = alertsState.alerts.filter { it.uid == uid }
        val previewAlert = deviceAlerts.firstOrNull { it.picUrls.any { url -> url.isNotBlank() } }
            ?: alertsState.alerts.firstOrNull { it.uid == uid && it.picUrls.any { url -> url.isNotBlank() } }

        // Anteprima + live P2P
        val liveCard = card(14, 18)
        val liveBody = vbox()
        val previewFrame = FrameLayout(this).apply {
            background = roundedBg(color(R.color.surface_variant), 14)
            clipToOutline = true
        }
        val placeholder = ImageView(this).apply {
            setImageResource(R.drawable.ic_camera)
            setColorFilter(color(R.color.text_tertiary))
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER)
        }
        previewFrame.addView(placeholder)
        val previewPic = previewAlert?.picUrls?.firstOrNull { it.isNotBlank() }
        if (!previewPic.isNullOrBlank()) {
            val photo = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            previewFrame.addView(photo)
            photo.loadMedia(previewPic, previewAlert?.picPwd, maxSize = 900, scope = lifecycleScope)
        }
        val onlineBadge = badge(
            if (device.online) "● Online" else "● Offline",
            color(if (device.online) R.color.success_bg else R.color.surface_variant),
            color(if (device.online) R.color.success else R.color.offline),
        )
        previewFrame.addView(
            onlineBadge,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply { setMargins(dp(10), dp(10), dp(10), dp(10)) },
        )
        liveBody.add(previewFrame, height = dp(170))

        liveBody.add(txt(deviceName, 20f, R.color.text_primary, bold = true), top = 12)
        val ownershipLine = listOf(Formatters.deviceModel(device), Formatters.sharedLabel(device))
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        liveBody.add(txt(ownershipLine, 13f, R.color.text_secondary), top = 3)
        val wifiBattery = listOf(Formatters.deviceWifi(device), Formatters.deviceBattery(device))
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        if (wifiBattery.isNotBlank()) {
            liveBody.add(txt(wifiBattery, 12.5f, R.color.text_secondary), top = 2)
        }

        val liveButton = button("Guarda live P2P", primary = true)
        liveButton.setOnClickListener {
            startActivity(PlayerActivity.intentLive(this, device.uid, deviceName))
        }
        liveBody.add(liveButton, top = 14)
        liveBody.add(
            txt(
                "Il flusso video viaggia direttamente tra telefono e telecamera. La sessione viene chiusa uscendo dal player.",
                12f,
                R.color.text_tertiary,
            ),
            top = 6,
        )
        liveCard.addView(liveBody)
        content.add(liveCard, top = 14, bottom = 12)

        // Informazioni
        val infoCard = card(16, 18)
        val infoBody = vbox()
        infoBody.add(sectionTitle("Informazioni telecamera"))
        infoBody.add(dividerLine(), top = 8, bottom = 4)
        infoBody.add(infoRow("Modello", Formatters.deviceModel(device)))
        infoBody.add(infoRow("Stato", if (device.online) "Online" else "Offline"))
        infoBody.add(infoRow("Wi-Fi", Formatters.deviceWifi(device).ifBlank { "—" }))
        infoBody.add(infoRow("Batteria", Formatters.deviceBattery(device).ifBlank { "—" }))
        infoBody.add(infoRow("Firmware", device.currentVersion.ifBlank { "—" }))
        infoBody.add(
            infoRow(
                "Ultimo accesso",
                if (device.lastAccessTime > 0L) Formatters.fullDate(device.lastAccessTime) else "—",
            ),
        )
        infoBody.add(infoRow("Proprietà", Formatters.sharedLabel(device)))
        infoBody.add(
            infoRow(
                "Connessione",
                if (device.forceRelay) "Relay" else "Diretta (fallback relay)",
            ),
        )
        infoBody.add(infoRow("Cifratura", if (device.p2pEncrypt) "Attiva" else "Non attiva"))
        infoBody.add(infoRow("UID", device.uid))
        if (device.did.isNotBlank() && device.did != device.uid) {
            infoBody.add(infoRow("DID", device.did))
        }
        infoCard.addView(infoBody)
        content.add(infoCard, bottom = 12)

        // Scheda SD
        val sdCard = card(16, 18)
        val sdBody = vbox()
        val sdHeader = hbox()
        sdHeader.addView(
            sectionTitle("Registrazioni scheda SD"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        sdHeader.addView(
            badge(
                "Ultimi 7 giorni",
                color(R.color.surface_variant),
                color(R.color.text_secondary),
            ),
        )
        sdBody.addView(sdHeader)
        sdBody.add(
            txt(
                "L'elenco e la riproduzione usano la connessione P2P diretta alla telecamera.",
                12.5f,
                R.color.text_secondary,
            ),
            top = 4,
        )

        if (sdLoading) {
            sdBody.add(loadingView("Lettura elenco dalla telecamera..."), top = 10)
        } else if (sdError.isNotBlank()) {
            sdBody.add(txt(sdError, 13f, R.color.error), top = 10)
            val retrySd = button("Riprova", primary = false)
            retrySd.setOnClickListener { loadSd() }
            sdBody.add(retrySd, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8)
        } else if (!sdLoaded) {
            val loadButton = button("Carica registrazioni SD", primary = false)
            loadButton.setOnClickListener { loadSd() }
            sdBody.add(loadButton, top = 12)
        } else {
            val summaryRow = hbox()
            summaryRow.addView(
                badge(
                    "${sdEvents.size} clip",
                    color(R.color.brand_secondary_light),
                    color(R.color.brand_secondary),
                ),
            )
            summaryRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val reload = button("Ricarica", primary = false).apply {
                textSize = 12.5f
                minimumHeight = dp(36)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            reload.setOnClickListener { loadSd() }
            summaryRow.addView(reload)
            sdBody.add(summaryRow, top = 10)

            if (sdEvents.isEmpty()) {
                sdBody.add(
                    txt("Nessuna registrazione trovata negli ultimi 7 giorni.", 13f, R.color.text_secondary),
                    top = 10,
                )
            } else {
                sdEvents.forEachIndexed { index, event ->
                    val row = hbox()
                    val textCol = vbox()
                    textCol.add(
                        txt(Formatters.sdStartLocal(event.start), 13.5f, R.color.text_primary, bold = true),
                    )
                    textCol.add(
                        txt(
                            "Durata ${Formatters.formatDuration(event.duration.toLong())}",
                            12f,
                            R.color.text_secondary,
                        ),
                        top = 2,
                    )
                    row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val play = iconButton(R.drawable.ic_play_arrow, "Riproduci registrazione", R.color.brand_primary)
                    play.setOnClickListener {
                        startActivity(
                            PlayerActivity.intentSd(
                                context = this,
                                uid = device.uid,
                                name = deviceName,
                                start = event.start,
                                duration = event.duration,
                            ),
                        )
                    }
                    row.addView(play)
                    sdBody.add(row, top = 10)
                    if (index != sdEvents.lastIndex) {
                        sdBody.add(dividerLine(), top = 8)
                    }
                }
            }
        }
        sdCard.addView(sdBody)
        content.add(sdCard, bottom = 12)

        // Eventi recenti della telecamera
        val eventsHeader = hbox()
        eventsHeader.addView(
            sectionTitle("Ultimi eventi"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val allEvents = txt("Tutti gli eventi", 13f, R.color.brand_primary, bold = true).apply {
            isClickable = true
            background = rippleDrawable(true)
            setPadding(dp(8), dp(6), dp(4), dp(6))
            setOnClickListener { openEvents() }
        }
        eventsHeader.addView(allEvents)
        content.add(eventsHeader, top = 2, bottom = 6)

        if (alertsState.error.isNotBlank() && alertsState.alerts.isEmpty()) {
            content.add(
                errorCard(alertsState.error) {
                    lifecycleScope.launch { AppGraph.alerts.refresh(force = true) }
                },
                bottom = 10,
            )
        } else if (alertsState.loading && alertsState.alerts.isEmpty()) {
            val loadingCard = card(12)
            loadingCard.addView(loadingView("Caricamento eventi..."))
            content.add(loadingCard, bottom = 10)
        } else if (deviceAlerts.isEmpty()) {
            val emptyCard = card(8)
            emptyCard.addView(
                txt("Nessun evento recente per questa telecamera.", 13f, R.color.text_secondary).apply {
                    setPadding(dp(6), dp(10), dp(6), dp(10))
                },
            )
            content.add(emptyCard, bottom = 10)
        } else {
            for (alert in deviceAlerts.take(5)) {
                val card = alertCard(
                    alert = alert,
                    cameraName = deviceName,
                    scope = lifecycleScope,
                    onOpen = { openAlertMedia(alert, deviceName) },
                )
                content.add(card, bottom = 8)
            }
        }

        // Gestione
        val manageCard = card(16, 18)
        val manageBody = vbox()
        manageBody.add(sectionTitle("Gestione telecamera"))
        manageBody.add(
            txt(
                "Rinomina la telecamera o rimuovila dal tuo account. La rimozione non cancella le registrazioni cloud.",
                12.5f,
                R.color.text_secondary,
            ),
            top = 4,
        )
        val manageRow = hbox()
        val rename = button("Rinomina", primary = false)
        rename.setOnClickListener { showRenameDialog(device) }
        val delete = button("Elimina", primary = false).apply {
            setTextColor(color(R.color.error))
            strokeColor = ColorStateList.valueOf(color(R.color.error))
        }
        delete.setOnClickListener { showDeleteDialog(device) }
        manageRow.add(rename, width = 0, end = 5, weight = 1f)
        manageRow.add(delete, width = 0, start = 5, weight = 1f)
        manageBody.add(manageRow, top = 12)
        manageCard.addView(manageBody)
        content.add(manageCard, bottom = 12)
    }

    private fun refreshAll() {
        lifecycleScope.launch {
            launch { AppGraph.devices.refresh(force = true) }
            launch { AppGraph.alerts.refresh(force = true) }
            if (sdLoaded && !sdLoading) loadSd()
        }
    }

    private fun loadSd() {
        if (sdLoading) return
        sdLoading = true
        sdError = ""
        render()
        lifecycleScope.launch {
            try {
                val events = P2pService.listEvents(AppGraph.api, uid, 7)
                sdEvents = events
                sdLoaded = true
                sdError = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                sdEvents = emptyList()
                sdLoaded = false
                sdError = error.friendlyMessage()
            } finally {
                sdLoading = false
                if (!isFinishing && !isDestroyed) render()
            }
        }
    }

    private fun showRenameDialog(device: Device) {
        val box = vbox()
        box.setPadding(dp(22), dp(10), dp(22), 0)
        val nameField = field("Nome telecamera")
        nameField.setValue(device.name)
        val messageField = field("Messaggio (opzionale)")
        messageField.setValue(device.message)
        box.add(nameField)
        box.add(messageField, top = 10)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Rinomina telecamera")
            .setView(box)
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Salva", null)
            .create()
        dialog.setOnShowListener {
            val positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            positive.setOnClickListener {
                if (dialogBusy) return@setOnClickListener
                val newName = nameField.value()
                val message = messageField.value()
                if (newName.isBlank()) {
                    toast("Il nome della telecamera non può essere vuoto.")
                    return@setOnClickListener
                }
                dialogBusy = true
                positive.isEnabled = false
                positive.text = "Salvataggio..."
                lifecycleScope.launch {
                    try {
                        AppGraph.api.renameDevice(device.uid, newName, message)
                        AppGraph.devices.patch(device.uid) {
                            it.copy(name = newName, message = message)
                        }
                        toast("Telecamera aggiornata.")
                        dialog.dismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        toast(error.friendlyMessage())
                        positive.isEnabled = true
                        positive.text = "Salva"
                    } finally {
                        dialogBusy = false
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showDeleteDialog(device: Device) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Eliminare la telecamera?")
            .setMessage(
                "«${Formatters.deviceName(device)}» verrà rimossa dall'account. " +
                    "Le registrazioni già salvate nel cloud non saranno eliminate.",
            )
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Elimina") { _, _ -> deleteDevice(device) }
            .show()
    }

    private fun deleteDevice(device: Device) {
        if (deleting) return
        deleting = true
        lifecycleScope.launch {
            try {
                AppGraph.api.deleteDevice(device.uid)
                AppGraph.devices.remove(device.uid)
                toast("Telecamera rimossa dall'account.")
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toast(error.friendlyMessage())
            } finally {
                deleting = false
            }
        }
    }

    private fun openEvents() {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_EVENTS)
            putExtra(MainActivity.EXTRA_UID, uid)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
        finish()
    }

    private fun goToLogin() {
        val intent = Intent(this, LoginActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
    }

    companion object {
        private const val EXTRA_UID = "uid"

        fun start(context: Context, uid: String) {
            context.startActivity(
                Intent(context, CameraDetailActivity::class.java).putExtra(EXTRA_UID, uid),
            )
        }
    }
}
