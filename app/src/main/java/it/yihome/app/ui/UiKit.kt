package it.yihome.app.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import it.yihome.app.R
import it.yihome.app.core.MediaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun Context.color(@ColorRes id: Int): Int = ContextCompat.getColor(this, id)

fun Context.roundedBg(
    fillColor: Int,
    radiusDp: Int,
    strokeColor: Int? = null,
    strokeWidthDp: Int = 1,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    setColor(fillColor)
    cornerRadius = dp(radiusDp).toFloat()
    if (strokeColor != null) setStroke(dp(strokeWidthDp).coerceAtLeast(1), strokeColor)
}

fun Context.rippleDrawable(borderless: Boolean = false): Drawable? {
    val value = TypedValue()
    val attr = if (borderless) android.R.attr.selectableItemBackgroundBorderless
    else android.R.attr.selectableItemBackground
    if (!theme.resolveAttribute(attr, value, true)) return null
    return ContextCompat.getDrawable(this, value.resourceId)
}

/** Alias usato dalle Activity per attivare l'edge-to-edge con barre chiare/scure. */
fun Context.enableEdgeToEdge(lightSystemBars: Boolean) {
    edgeToEdge(lightSystemBars)
}

fun Context.edgeToEdge(lightSystemBars: Boolean) {
    val activity = this as? Activity ?: return
    WindowCompat.setDecorFitsSystemWindows(activity.window, false)
    @Suppress("DEPRECATION")
    activity.window.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    activity.window.navigationBarColor = Color.TRANSPARENT
    val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
    controller.isAppearanceLightStatusBars = lightSystemBars
    controller.isAppearanceLightNavigationBars = lightSystemBars
}

/** Applica i margini di sistema (barre, notch e tastiera) come padding del root. */
fun View.applySafeArea(includeIme: Boolean = true) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        val ime = if (includeIme) insets.getInsets(WindowInsetsCompat.Type.ime()) else null
        view.setPadding(
            bars.left,
            bars.top,
            bars.right,
            maxOf(bars.bottom, ime?.bottom ?: 0),
        )
        insets
    }
    requestApplyInsets()
}

fun Context.hideKeyboard() {
    val activity = this as? Activity ?: return
    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
    val token = activity.currentFocus?.windowToken ?: activity.window.decorView.windowToken
    imm.hideSoftInputFromWindow(token, 0)
    activity.currentFocus?.clearFocus()
}

fun Context.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

fun Context.txt(
    value: String,
    sizeSp: Float = 14f,
    colorRes: Int = R.color.text_primary,
    bold: Boolean = false,
): TextView = TextView(this).apply {
    text = value
    textSize = sizeSp
    setTextColor(color(colorRes))
    if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    setLineSpacing(0f, 1.12f)
}

fun Context.sectionTitle(value: String): TextView =
    txt(value, 16f, R.color.text_primary, bold = true)

fun Context.vbox(paddingDp: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    val pad = dp(paddingDp)
    setPadding(pad, pad, pad, pad)
}

fun Context.hbox(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    this.gravity = gravity
}

fun LinearLayout.add(
    child: View,
    width: Int = ViewGroup.LayoutParams.MATCH_PARENT,
    height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
    top: Int = 0,
    bottom: Int = 0,
    start: Int = 0,
    end: Int = 0,
    weight: Float = 0f,
): LinearLayout {
    val lp = LinearLayout.LayoutParams(width, height, weight)
    lp.setMargins(context.dp(start), context.dp(top), context.dp(end), context.dp(bottom))
    addView(child, lp)
    return this
}

fun Context.card(paddingDp: Int = 16, radiusDp: Int = 16): MaterialCardView =
    MaterialCardView(this).apply {
        radius = dp(radiusDp).toFloat()
        cardElevation = 0f
        strokeWidth = dp(1).coerceAtLeast(1)
        strokeColor = color(R.color.divider)
        setCardBackgroundColor(color(R.color.surface_white))
        val pad = dp(paddingDp)
        setContentPadding(pad, pad, pad, pad)
    }

fun Context.button(label: String, primary: Boolean = true): MaterialButton =
    MaterialButton(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        cornerRadius = dp(12)
        minimumHeight = dp(44)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        if (primary) {
            backgroundTintList = ColorStateList.valueOf(color(R.color.brand_primary))
            setTextColor(color(R.color.surface_white))
        } else {
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.brand_primary))
            strokeWidth = dp(1).coerceAtLeast(1)
            strokeColor = ColorStateList.valueOf(color(R.color.divider))
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

fun Context.iconButton(
    @DrawableRes iconRes: Int,
    description: String,
    tintRes: Int = R.color.text_primary,
): ImageButton = ImageButton(this).apply {
    setImageResource(iconRes)
    contentDescription = description
    tooltipText = description
    setColorFilter(color(tintRes))
    background = rippleDrawable(true)
    scaleType = ImageView.ScaleType.CENTER_INSIDE
    val pad = dp(10)
    setPadding(pad, pad, pad, pad)
    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
}

fun Context.field(
    hint: String,
    inputType: Int = InputType.TYPE_CLASS_TEXT,
    password: Boolean = false,
): TextInputLayout = TextInputLayout(this).apply {
    this.hint = hint
    boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
    setBoxCornerRadii(dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat())
    boxStrokeColor = color(R.color.brand_primary)
    hintTextColor = ColorStateList.valueOf(color(R.color.text_secondary))
    val edit = TextInputEditText(context).apply {
        textSize = 15f
        setTextColor(color(R.color.text_primary))
        setHintTextColor(color(R.color.text_tertiary))
        isSingleLine = true
        this.inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else inputType
        setPadding(dp(4), dp(10), dp(4), dp(10))
    }
    addView(edit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
}

fun TextInputLayout.edit(): TextInputEditText = editText as TextInputEditText

fun TextInputLayout.value(): String = editText?.text?.toString()?.trim().orEmpty()

fun TextInputLayout.setValue(text: String) {
    editText?.setText(text)
    editText?.setSelection(editText?.text?.length ?: 0)
}

fun Context.spinner(labels: List<String>, selectedIndex: Int = 0): Spinner = Spinner(this).apply {
    adapter = ArrayAdapter(this@spinner, android.R.layout.simple_spinner_item, labels).apply {
        setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
    }
    if (labels.isNotEmpty()) setSelection(selectedIndex.coerceIn(0, labels.lastIndex), false)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )
}

fun Context.loadingView(message: String): LinearLayout = hbox().apply {
    val pad = dp(8)
    setPadding(pad, pad, pad, pad)
    val progress = ProgressBar(this@loadingView).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(color(R.color.brand_primary))
        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
    }
    addView(progress)
    addView(txt(message, 14f, R.color.text_secondary).apply {
        setPadding(dp(12), 0, 0, 0)
    })
}

fun Context.errorCard(message: String, retryLabel: String = "", onRetry: () -> Unit): MaterialCardView =
    card(14).apply {
        val box = vbox()
        box.add(txt(message.ifBlank { getString(R.string.error_generic) }, 14f, R.color.error))
        val retry = button(retryLabel.ifBlank { getString(R.string.action_retry) }, primary = false)
        retry.setOnClickListener { onRetry() }
        box.add(retry, width = ViewGroup.LayoutParams.WRAP_CONTENT, top = 10)
        addView(box)
    }

fun Context.emptyState(
    @DrawableRes iconRes: Int,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
): LinearLayout = vbox(8).apply {
    gravity = Gravity.CENTER_HORIZONTAL
    val pad = dp(16)
    setPadding(pad, pad, pad, pad)
    addView(ImageView(this@emptyState).apply {
        setImageResource(iconRes)
        setColorFilter(color(R.color.text_tertiary))
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    })
    addView(txt(title, 16f, R.color.text_primary, bold = true).apply {
        gravity = Gravity.CENTER
    })
    addView(txt(message, 14f, R.color.text_secondary).apply {
        gravity = Gravity.CENTER
    })
    if (actionLabel != null && onAction != null) {
        val action = button(actionLabel, primary = true)
        action.setOnClickListener { onAction() }
        add(action, top = 8)
    }
}

fun Context.badge(text: String, backgroundColor: Int, textColor: Int): TextView =
    TextView(this).apply {
        this.text = text
        textSize = 11.5f
        setTextColor(textColor)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        this.background = roundedBg(backgroundColor, 20)
        val hp = dp(9)
        val vp = dp(3)
        setPadding(hp, vp, hp, vp)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

fun Context.dividerLine(): View = View(this).apply {
    setBackgroundColor(color(R.color.divider))
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        dp(1).coerceAtLeast(1),
    )
}

fun ImageView.loadMedia(
    url: String?,
    key: String? = "",
    maxSize: Int = 512,
    scope: CoroutineScope,
    @DrawableRes fallbackIcon: Int? = null,
) {
    val cleanUrl = (url ?: "").trim()
    val cleanKey = (key ?: "").trim()
    val token = cleanUrl + "\u0000" + cleanKey + "\u0000" + maxSize
    tag = token
    clearColorFilter()
    setImageDrawable(null)
    if (cleanUrl.isEmpty()) {
        if (fallbackIcon != null) {
            setImageResource(fallbackIcon)
            setColorFilter(context.color(R.color.text_tertiary))
        }
        return
    }
    if (fallbackIcon != null) {
        setImageResource(fallbackIcon)
        setColorFilter(context.color(R.color.text_tertiary))
    }
    scope.launch {
        val bitmap = runCatching { MediaRepository.loadBitmap(cleanUrl, cleanKey, maxSize) }.getOrNull()
        if (tag != token) return@launch
        if (bitmap != null) {
            clearColorFilter()
            setImageBitmap(bitmap)
        }
    }
}

/** Icona marchio YI Home (quadrato arrotondato verde). */
fun Context.brandMark(sizeDp: Int = 60): FrameLayout = FrameLayout(this).apply {
    background = roundedBg(color(R.color.brand_primary), 18)
    clipToOutline = true
    addView(ImageView(this@brandMark).apply {
        setImageResource(R.drawable.ic_camera)
        setColorFilter(color(R.color.surface_white))
        layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
    })
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

/** ScrollView verticale con contenuto a larghezza piena. */
fun Context.pageScroll(): Pair<ScrollView, LinearLayout> {
    val scroll = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
    }
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(24))
    }
    scroll.addView(
        content,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ),
    )
    return scroll to content
}

/** Avvia la raccolta di uno StateFlow al ciclo STARTED del proprietario. */
fun <T> androidx.lifecycle.LifecycleOwner.collectFlow(
    flow: kotlinx.coroutines.flow.Flow<T>,
    block: (T) -> Unit,
) {
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            flow.collect { block(it) }
        }
    }
}

@Suppress("unused")
private fun keepAppCompatReference() {
    // Evita rimozioni automatiche dell'import AppCompatActivity usato altrove.
    AppCompatActivity::class
}
