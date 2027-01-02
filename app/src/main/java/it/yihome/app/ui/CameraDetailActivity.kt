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

class CameraDetailActivity : BaseActivity() {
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
        val back = iconButton(R.drawable.ic_arrow_back, getString(R.string.action_back))
        back.setOnClickListener { finish() }
        topBar.addView(back)
        val titleBox = vbox()
        val title = txt(
            if (device != null) Formatters.deviceName(device) else getString(R.string.title_camera_detail),
            20f,
            R.color.text_primary,
            bold = true,
        ).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleBox.addView(title)
        titleBox.addView(txt(getString(R.string.title_camera_detail), 12.5f, R.color.text_secondary))
        topBar.addView(
            titleBox,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            },
        )
        val refresh = iconButton(R.drawable.ic_refresh, getString(R.string.action_refresh))
        refresh.setOnClickListener { refreshAll() }
        topBar.addView(refresh)
        content.addView(topBar)

        if (device == null) {
            if (devicesState.loading) {
                val loadingCard = card(14)
                loadingCard.addView(loadingView(getString(R.string.loading_camera)))
                content.add(loadingCard, top = 16)
            } else {
                content.add(
                    errorCard(
                        devicesState.error.ifBlank {
                            getString(R.string.camera_not_found)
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
            getString(if (device.online) R.string.status_online_dot else R.string.status_offline_dot),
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

        val liveButton = button(getString(R.string.action_live_p2p), primary = true)
        liveButton.setOnClickListener {
            startActivity(PlayerActivity.intentLive(this, device.uid, deviceName))
        }
        liveBody.add(liveButton, top = 14)
        liveBody.add(
            txt(
                getString(R.string.camera_live_note),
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
        infoBody.add(sectionTitle(getString(R.string.camera_info_title)))
        infoBody.add(dividerLine(), top = 8, bottom = 4)
        infoBody.add(infoRow(getString(R.string.camera_info_model), Formatters.deviceModel(device)))
        infoBody.add(infoRow(getString(R.string.camera_info_status), getString(if (device.online) R.string.status_online else R.string.status_offline)))
        infoBody.add(infoRow(getString(R.string.camera_info_wifi), Formatters.deviceWifi(device).ifBlank { getString(R.string.value_none) }))
        infoBody.add(infoRow(getString(R.string.camera_info_battery), Formatters.deviceBattery(device).ifBlank { getString(R.string.value_none) }))
        infoBody.add(infoRow(getString(R.string.camera_info_firmware), device.currentVersion.ifBlank { getString(R.string.value_none) }))
        infoBody.add(
            infoRow(
                getString(R.string.camera_info_last_access),
                if (device.lastAccessTime > 0L) Formatters.fullDate(device.lastAccessTime) else getString(R.string.value_none),
            ),
        )
        infoBody.add(infoRow(getString(R.string.camera_info_ownership), Formatters.sharedLabel(device)))
        infoBody.add(
            infoRow(
                getString(R.string.camera_info_connection),
                getString(if (device.forceRelay) R.string.connection_relay else R.string.connection_direct_fallback),
            ),
        )
        infoBody.add(infoRow(getString(R.string.camera_info_encryption), getString(if (device.p2pEncrypt) R.string.encryption_on else R.string.encryption_off)))
        infoBody.add(infoRow(getString(R.string.camera_info_uid), device.uid))
        if (device.did.isNotBlank() && device.did != device.uid) {
            infoBody.add(infoRow(getString(R.string.camera_info_did), device.did))
        }
        infoCard.addView(infoBody)
        content.add(infoCard, bottom = 12)

        // Scheda SD
        val sdCard = card(16, 18)
        val sdBody = vbox()
        val sdHeader = hbox()
        sdHeader.addView(
            sectionTitle(getString(R.string.camera_sd_title)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        sdHeader.addView(
            badge(
                getString(R.string.sd_last_7_days),
                color(R.color.surface_variant),
                color(R.color.text_secondary),
            ),
        )
        sdBody.addView(sdHeader)
        sdBody.add(
            txt(
                getString(R.string.camera_sd_note),
                12.5f,
                R.color.text_secondary,
            ),
            top = 4,
        )

        if (sdLoading) {
            sdBody.add(loadingView(getString(R.string.sd_loading)), top = 10)
        } else if (sdError.isNotBlank()) {
            sdBody.add(txt(sdError, 13f, R.color.error), top = 10)
            val retrySd = button(getString(R.string.action_retry), primary = false)
            retrySd.setOnClickListener { loadSd() }
            sdBody.add(retrySd, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8)
        } else if (!sdLoaded) {
            val loadButton = button(getString(R.string.action_load_sd), primary = false)
            loadButton.setOnClickListener { loadSd() }
            sdBody.add(loadButton, top = 12)
        } else {
            val summaryRow = hbox()
            summaryRow.addView(
                badge(
                    getString(R.string.sd_clip_count_format, sdEvents.size),
                    color(R.color.brand_secondary_light),
                    color(R.color.brand_secondary),
                ),
            )
            summaryRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            val reload = button(getString(R.string.action_reload), primary = false).apply {
                textSize = 12.5f
                minimumHeight = dp(36)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            reload.setOnClickListener { loadSd() }
            summaryRow.addView(reload)
            sdBody.add(summaryRow, top = 10)

            if (sdEvents.isEmpty()) {
                sdBody.add(
                    txt(getString(R.string.sd_empty_message), 13f, R.color.text_secondary),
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
                            getString(R.string.cloud_duration_format, Formatters.formatDuration(event.duration.toLong())),
                            12f,
                            R.color.text_secondary,
                        ),
                        top = 2,
                    )
                    row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    val play = iconButton(R.drawable.ic_play_arrow, getString(R.string.desc_play_recording), R.color.brand_primary)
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
            sectionTitle(getString(R.string.camera_recent_events)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val allEvents = txt(getString(R.string.camera_all_events), 13f, R.color.brand_primary, bold = true).apply {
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
            loadingCard.addView(loadingView(getString(R.string.loading_events)))
            content.add(loadingCard, bottom = 10)
        } else if (deviceAlerts.isEmpty()) {
            val emptyCard = card(8)
            emptyCard.addView(
                txt(getString(R.string.camera_no_recent_events), 13f, R.color.text_secondary).apply {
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
        manageBody.add(sectionTitle(getString(R.string.camera_manage_title)))
        manageBody.add(
            txt(
                getString(R.string.camera_manage_note),
                12.5f,
                R.color.text_secondary,
            ),
            top = 4,
        )
        val manageRow = hbox()
        val rename = button(getString(R.string.action_rename), primary = false)
        rename.setOnClickListener { showRenameDialog(device) }
        val delete = button(getString(R.string.action_delete), primary = false).apply {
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
        val nameField = field(getString(R.string.rename_camera_name))
        nameField.setValue(device.name)
        val messageField = field(getString(R.string.rename_message_optional))
        messageField.setValue(device.message)
        box.add(nameField)
        box.add(messageField, top = 10)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.rename_title)
            .setView(box)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save, null)
            .create()
        dialog.setOnShowListener {
            val positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            positive.setOnClickListener {
                if (dialogBusy) return@setOnClickListener
                val newName = nameField.value()
                val message = messageField.value()
                if (newName.isBlank()) {
                    toast(getString(R.string.rename_error_name_empty))
                    return@setOnClickListener
                }
                dialogBusy = true
                positive.isEnabled = false
                positive.text = getString(R.string.action_saving)
                lifecycleScope.launch {
                    try {
                        AppGraph.api.renameDevice(device.uid, newName, message)
                        AppGraph.devices.patch(device.uid) {
                            it.copy(name = newName, message = message)
                        }
                        toast(getString(R.string.camera_updated))
                        dialog.dismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        toast(error.friendlyMessage())
                        positive.isEnabled = true
                        positive.text = getString(R.string.action_save)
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
            .setTitle(R.string.delete_camera_title)
            .setMessage(getString(R.string.delete_camera_message, Formatters.deviceName(device)))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ -> deleteDevice(device) }
            .show()
    }

    private fun deleteDevice(device: Device) {
        if (deleting) return
        deleting = true
        lifecycleScope.launch {
            try {
                AppGraph.api.deleteDevice(device.uid)
                AppGraph.devices.remove(device.uid)
                toast(getString(R.string.camera_deleted))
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
