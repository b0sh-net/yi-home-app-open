package it.yihome.app.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.card.MaterialCardView
import it.yihome.app.R
import it.yihome.app.core.AlertItem
import it.yihome.app.core.Device
import it.yihome.app.core.Formatters
import kotlinx.coroutines.CoroutineScope

fun alertIconRes(alert: AlertItem): Int = when (Formatters.alertKind(alert)) {
    Formatters.AlertKind.PERSON, Formatters.AlertKind.FACE -> R.drawable.ic_person
    Formatters.AlertKind.PACKAGE, Formatters.AlertKind.VEHICLE -> R.drawable.ic_film
    Formatters.AlertKind.SOUND, Formatters.AlertKind.ALARM, Formatters.AlertKind.BABY -> R.drawable.ic_alert
    else -> R.drawable.ic_bell
}

/** Scheda telecamera con anteprima, stato e azioni Dettagli / Live. */
fun Context.deviceCard(
    device: Device,
    scope: CoroutineScope,
    thumbUrl: String? = null,
    thumbKey: String? = null,
    onOpen: () -> Unit,
    onLive: () -> Unit,
): MaterialCardView {
    val card = card(14, 16)
    val body = vbox()
    val top = hbox()

    val thumbFrame = FrameLayout(this).apply {
        background = roundedBg(color(R.color.surface_variant), 12)
        clipToOutline = true
    }
    val placeholder = ImageView(this).apply {
        setImageResource(R.drawable.ic_camera)
        setColorFilter(color(R.color.text_tertiary))
        layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
    }
    thumbFrame.addView(placeholder)
    if (!thumbUrl.isNullOrBlank()) {
        val photo = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        thumbFrame.addView(photo)
        photo.loadMedia(thumbUrl, thumbKey, maxSize = 384, scope = scope)
    }

    val info = vbox()
    info.add(
        txt(Formatters.deviceName(device), 15.5f, R.color.text_primary, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        },
    )
    val statusRow = hbox()
    val onlineColor = if (device.online) R.color.online else R.color.offline
    statusRow.addView(txt("●", 11f, onlineColor).apply { setPadding(0, 0, dp(5), 0) })
    statusRow.addView(txt(getString(if (device.online) R.string.status_online else R.string.status_offline), 12f, onlineColor, bold = true))
    info.add(statusRow, top = 4)

    val ownership = if (device.isShare) Formatters.sharedLabel(device) else Formatters.deviceModel(device)
    info.add(txt(ownership, 12f, R.color.text_secondary).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }, top = 2)
    if (device.isShare) {
        info.add(txt(Formatters.deviceModel(device), 12f, R.color.text_secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
    }
    val extra = listOf(Formatters.deviceWifi(device), Formatters.deviceBattery(device))
        .filter { it.isNotBlank() }
        .joinToString(" • ")
    if (extra.isNotBlank()) {
        info.add(txt(extra, 12f, R.color.text_secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
    }

    top.addView(thumbFrame, LinearLayout.LayoutParams(dp(86), dp(68)))
    top.addView(android.view.View(this), LinearLayout.LayoutParams(dp(12), 1))
    top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    body.add(top)

    val actions = hbox()
    val details = button(getString(R.string.action_details), primary = false).apply { textSize = 13f; minimumHeight = dp(40) }
    details.setOnClickListener { onOpen() }
    val live = button(getString(R.string.action_live), primary = true).apply { textSize = 13f; minimumHeight = dp(40) }
    live.setOnClickListener { onLive() }
    actions.add(details, width = 0, weight = 1f, end = 4)
    actions.add(live, width = 0, weight = 1f, start = 4)
    body.add(actions, top = 12)
    card.addView(body)
    return card
}

/** Riga evento con miniatura, etichetta, telecamera, orario e azione di apertura. */
fun Context.alertCard(
    alert: AlertItem,
    cameraName: String,
    scope: CoroutineScope,
    onOpen: () -> Unit,
    onCamera: (() -> Unit)? = null,
): MaterialCardView {
    val card = card(12, 14)
    val row = hbox()

    val thumbFrame = FrameLayout(this).apply {
        background = roundedBg(color(R.color.surface_variant), 12)
        clipToOutline = true
    }
    val placeholder = ImageView(this).apply {
        setImageResource(alertIconRes(alert))
        setColorFilter(color(R.color.text_tertiary))
        layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
    }
    thumbFrame.addView(placeholder)
    val pic = alert.picUrls.firstOrNull { it.isNotBlank() }
    if (pic != null) {
        val photo = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        thumbFrame.addView(photo)
        photo.loadMedia(pic, alert.picPwd, maxSize = 320, scope = scope)
    }
    val hasVideo = alert.videoUrls.any { it.isNotBlank() }
    if (hasVideo) {
        val playBadge = ImageView(this).apply {
            setImageResource(R.drawable.ic_play_arrow)
            setColorFilter(color(R.color.surface_white))
            background = roundedBg(color(R.color.brand_primary), 18)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.END or Gravity.BOTTOM).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        thumbFrame.addView(playBadge)
    }

    val info = vbox()
    info.add(
        txt(Formatters.alertLabel(alert), 14f, R.color.text_primary, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        },
    )
    val meta = hbox()
    val cameraText = txt(
        cameraName,
        12f,
        if (onCamera != null) R.color.brand_primary else R.color.text_secondary,
        bold = onCamera != null,
    )
    if (onCamera != null) {
        cameraText.isClickable = true
        cameraText.setOnClickListener { onCamera() }
    }
    meta.addView(cameraText)
    meta.addView(
        txt(" • ${Formatters.clockLabel(alert.time)}", 12f, R.color.text_secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
    )
    info.add(meta, top = 3)
    val tertiary = alert.message.ifBlank { Formatters.timeAgo(alert.time) }
    if (tertiary.isNotBlank()) {
        info.add(txt(tertiary, 12f, R.color.text_secondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, top = 1)
    }

    row.addView(thumbFrame, LinearLayout.LayoutParams(dp(64), dp(64)))
    row.add(info, width = 0, top = 0, start = 12, weight = 1f)
    val openIcon = when {
        hasVideo -> R.drawable.ic_play_arrow
        pic != null -> R.drawable.ic_visibility
        else -> R.drawable.ic_chevron_right
    }
    val openButton = iconButton(openIcon, getString(R.string.desc_open_event), R.color.brand_primary)
    openButton.setOnClickListener { onOpen() }
    row.add(openButton, width = dp(44), height = dp(44), top = 0, start = 4, weight = 0f)
    card.addView(row)
    return card
}

/** Apre il video dell'evento se presente, altrimenti l'immagine. */
fun Context.openAlertMedia(alert: AlertItem, cameraName: String) {
    val video = alert.videoUrls.firstOrNull { it.isNotBlank() }
    if (video != null) {
        startActivity(
            PlayerActivity.intentRemote(
                context = this,
                url = video,
                key = alert.videoPwd,
                title = Formatters.alertLabel(alert),
                meta = "$cameraName • ${Formatters.fullDate(alert.time)}",
            ),
        )
        return
    }
    openAlertImage(alert, cameraName)
}

/** Apre la galleria fotografica dell'evento. */
fun Context.openAlertImage(alert: AlertItem, cameraName: String) {
    val pics = alert.picUrls.filter { it.isNotBlank() }
    if (pics.isEmpty()) {
        toast(getString(R.string.error_alert_no_media))
        return
    }
    startActivity(
        ImageViewerActivity.intent(
            context = this,
            urls = pics,
            key = alert.picPwd,
            title = "$cameraName • ${Formatters.fullDate(alert.time)}",
        ),
    )
}

fun Context.infoRow(label: String, value: String): LinearLayout {
    val row = hbox(gravity = Gravity.TOP)
    row.addView(
        txt(label, 13f, R.color.text_secondary),
        LinearLayout.LayoutParams(dp(118), ViewGroup.LayoutParams.WRAP_CONTENT),
    )
    row.addView(
        txt(value, 13.5f, R.color.text_primary, bold = true),
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
    )
    row.setPadding(0, dp(4), 0, dp(4))
    return row
}
