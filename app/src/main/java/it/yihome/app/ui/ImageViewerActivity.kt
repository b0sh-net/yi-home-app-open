package it.yihome.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import it.yihome.app.R
import it.yihome.app.core.MediaRepository
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Visualizzatore immagini degli eventi cloud, con decrittografia locale YITAR. */
class ImageViewerActivity : BaseActivity() {
    private lateinit var root: FrameLayout
    private lateinit var imageView: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var counterText: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var prevButton: ImageButton
    private lateinit var nextButton: ImageButton

    private val urls = ArrayList<String>()
    private var key: String = ""
    private var index = 0
    private var loadJob: Job? = null
    private var loadToken = 0
    private var overlaysVisible = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(lightSystemBars = false)
        key = intent.getStringExtra(EXTRA_KEY).orEmpty().trim()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        urls.addAll(
            intent.getStringArrayListExtra(EXTRA_URLS).orEmpty().filter { it.isNotBlank() },
        )
        index = (savedInstanceState?.getInt(KEY_INDEX, 0) ?: 0)
            .coerceIn(0, (urls.size - 1).coerceAtLeast(0))

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.applySafeArea(true)
        setContentView(root)

        imageView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            contentDescription = getString(R.string.image_content_desc)
            setOnClickListener { toggleOverlays() }
        }
        root.addView(imageView)

        progress = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            visibility = View.GONE
        }
        root.addView(
            progress,
            FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER),
        )

        buildTopBar(title)
        buildBottomBar()
        buildErrorOverlay()

        if (urls.isEmpty()) {
            showError(getString(R.string.image_no_media_event))
        } else {
            updateHeader()
            loadCurrent()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_INDEX, index)
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }

    private fun buildTopBar(titleValue: String) {
        topBar = hbox(Gravity.CENTER).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setPadding(dp(6), dp(6), dp(14), dp(6))
        }
        val back = iconButton(R.drawable.ic_arrow_back, getString(R.string.action_back), R.color.surface_white)
        back.setOnClickListener { finish() }
        topBar.addView(back)

        val texts = vbox()
        titleText = txt(titleValue.ifBlank { getString(R.string.image_viewer_title) }, 15.5f, R.color.text_primary, bold = true).apply {
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(titleText)
        counterText = txt("", 12f, R.color.text_primary).apply {
            setTextColor(Color.parseColor("#CFD8D6"))
        }
        texts.addView(counterText)
        topBar.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2)
            },
        )
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            ),
        )
    }

    private fun buildBottomBar() {
        bottomBar = hbox(Gravity.CENTER).apply {
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = if (urls.size > 1) View.VISIBLE else View.GONE
        }
        prevButton = viewerNavButton(R.drawable.ic_arrow_back, getString(R.string.image_prev))
        prevButton.setOnClickListener { go(-1) }
        nextButton = viewerNavButton(R.drawable.ic_chevron_right, getString(R.string.image_next))
        nextButton.setOnClickListener { go(1) }
        bottomBar.addView(prevButton)
        bottomBar.addView(
            nextButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(48) },
        )
        root.addView(
            bottomBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
    }

    private fun viewerNavButton(iconRes: Int, description: String): ImageButton =
        ImageButton(this).apply {
            setImageResource(iconRes)
            contentDescription = description
            tooltipText = description
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = roundedBg(Color.argb(150, 0, 0, 0), 24, Color.argb(90, 255, 255, 255))
            val pad = dp(13)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        }

    private fun buildErrorOverlay() {
        errorOverlay = vbox(14).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedBg(Color.argb(238, 18, 24, 23), 16, Color.argb(70, 255, 255, 255))
            visibility = View.GONE
        }
        errorText = txt("", 14f, R.color.text_primary).apply {
            setTextColor(Color.parseColor("#FFDAD6"))
            gravity = Gravity.CENTER
        }
        errorOverlay.addView(errorText)
        val retry = button(getString(R.string.action_retry), primary = true).apply {
            textSize = 13.5f
            minimumHeight = dp(40)
            setOnClickListener {
                if (urls.isNotEmpty()) loadCurrent() else showError(getString(R.string.image_no_media))
            }
        }
        errorOverlay.addView(retry)
        root.addView(
            errorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply { setMargins(dp(24), dp(24), dp(24), dp(24)) },
        )
    }

    private fun updateHeader() {
        if (urls.isEmpty()) {
            counterText.text = ""
            return
        }
        counterText.text = getString(R.string.image_counter_format, index + 1, urls.size)
        val hasPrev = index > 0
        val hasNext = index < urls.lastIndex
        prevButton.isEnabled = hasPrev
        prevButton.alpha = if (hasPrev) 1f else 0.35f
        nextButton.isEnabled = hasNext
        nextButton.alpha = if (hasNext) 1f else 0.35f
    }

    private fun go(delta: Int) {
        if (urls.isEmpty()) return
        val next = (index + delta).coerceIn(0, urls.lastIndex)
        if (next == index) return
        index = next
        updateHeader()
        loadCurrent()
    }

    private fun loadCurrent() {
        if (urls.isEmpty()) return
        val token = ++loadToken
        loadJob?.cancel()
        errorOverlay.visibility = View.GONE
        imageView.setImageDrawable(null)
        progress.visibility = View.VISIBLE
        val url = urls[index]
        loadJob = lifecycleScope.launch {
            try {
                val bitmap = MediaRepository.loadBitmap(url, key, maxSize = 2048)
                if (token != loadToken || isFinishing || isDestroyed) return@launch
                if (bitmap == null) {
                    showError(getString(R.string.image_unsupported))
                } else {
                    progress.visibility = View.GONE
                    imageView.setImageBitmap(bitmap)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (token != loadToken) return@launch
                if (!isFinishing && !isDestroyed) showError(error.friendlyMessage())
            }
        }
    }

    private fun showError(message: String) {
        if (isFinishing || isDestroyed) return
        progress.visibility = View.GONE
        errorText.text = message.ifBlank { getString(R.string.image_load_failed) }
        errorOverlay.visibility = View.VISIBLE
    }

    private fun toggleOverlays() {
        overlaysVisible = !overlaysVisible
        val visibility = if (overlaysVisible) View.VISIBLE else View.GONE
        topBar.visibility = visibility
        bottomBar.visibility = if (overlaysVisible && urls.size > 1) View.VISIBLE else View.GONE
    }

    companion object {
        private const val EXTRA_URLS = "urls"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_TITLE = "title"
        private const val KEY_INDEX = "index"

        fun intent(
            context: Context,
            urls: List<String>,
            key: String,
            title: String,
        ): Intent = Intent(context, ImageViewerActivity::class.java).apply {
            putStringArrayListExtra(EXTRA_URLS, ArrayList(urls))
            putExtra(EXTRA_KEY, key)
            putExtra(EXTRA_TITLE, title)
        }
    }
}
