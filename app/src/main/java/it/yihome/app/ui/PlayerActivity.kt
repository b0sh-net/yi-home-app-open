package it.yihome.app.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.android.material.button.MaterialButton
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.Formatters
import it.yihome.app.core.MediaRepository
import it.yihome.app.core.friendlyMessage
import it.yihome.app.p2p.LiveStreamDecoder
import it.yihome.app.p2p.TnpCommands
import it.yihome.app.p2p.TnpSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Player a schermo intero:
 *  - `live`: flusso H.264 P2P diretto dalla telecamera (MediaCodec su SurfaceView);
 *  - `sd`: riproduzione di una registrazione SD via P2P con barra di avanzamento
 *    (ogni seek riapre la sessione sul timestamp scelto);
 *  - `remote`: clip cloud/evento via ExoPlayer (HLS diretto o file decifrato YITAR).
 */
class PlayerActivity : BaseActivity() {
    private lateinit var root: FrameLayout
    private var surfaceView: AspectSurfaceView? = null
    private var playerView: PlayerView? = null
    private lateinit var topBar: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var metaText: TextView
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingText: TextView
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var closeErrorButton: MaterialButton
    private var sdControls: LinearLayout? = null
    private var seekBar: SeekBar? = null
    private var sdTimeText: TextView? = null

    private var mode: String = MODE_REMOTE
    private var uid: String = ""
    private var titleValue: String = ""
    private var metaValue: String = ""
    private var remoteUrl: String = ""
    private var remoteKey: String = ""
    private var sdBaseStart: String = ""
    private var sdDuration: Int = 0

    private val mainHandler = Handler(Looper.getMainLooper())
    private val p2pExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "yi-player-p2p").apply { isDaemon = true }
    }

    @Volatile
    private var generation = 0
    @Volatile
    private var session: TnpSession? = null
    @Volatile
    private var decoder: LiveStreamDecoder? = null

    private var streamStarted = false
    private var streamReady = false
    private var foreground = false
    private var surfaceReady = false
    private var currentSdOffset = 0
    private var seeking = false

    private var tickerJob: Job? = null
    private var exoPlayer: ExoPlayer? = null
    private var remoteJob: Job? = null
    private var remoteWasPlaying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(this)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_REMOTE
        uid = intent.getStringExtra(EXTRA_UID).orEmpty()
        titleValue = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        metaValue = intent.getStringExtra(EXTRA_META).orEmpty()
        remoteUrl = intent.getStringExtra(EXTRA_URL).orEmpty().trim()
        remoteKey = intent.getStringExtra(EXTRA_KEY).orEmpty().trim()
        sdBaseStart = intent.getStringExtra(EXTRA_START).orEmpty().trim()
        sdDuration = intent.getIntExtra(EXTRA_DURATION, 0).coerceAtLeast(0)
        currentSdOffset = (savedInstanceState?.getInt(KEY_SD_OFFSET, 0) ?: 0)
            .coerceIn(0, sdDuration)

        enableEdgeToEdge(lightSystemBars = false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        root.applySafeArea(true)
        setContentView(root)

        buildTopBar()
        if (mode == MODE_REMOTE) {
            buildRemoteSurface()
        } else {
            buildP2pSurface()
        }
        buildLoadingOverlay()
        if (mode == MODE_SD) {
            buildSdControls()
        }
        buildErrorOverlay()

        if (mode == MODE_REMOTE) {
            titleText.text = titleValue.ifBlank { getString(R.string.player_default_title_remote) }
            metaText.text = metaValue
            metaText.visibility = if (metaValue.isBlank()) View.GONE else View.VISIBLE
        } else if (mode == MODE_SD) {
            titleText.text = titleValue.ifBlank { getString(R.string.player_default_title_camera) }
            metaText.text = getString(R.string.player_meta_sd)
            updateSdUi()
        } else {
            titleText.text = titleValue.ifBlank { getString(R.string.player_default_title_camera) }
            metaText.text = getString(R.string.player_meta_live)
        }
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        if (mode == MODE_REMOTE) {
            if (exoPlayer == null) {
                startRemote()
            } else if (remoteWasPlaying) {
                exoPlayer?.playWhenReady = true
            }
        } else {
            maybeStartP2p()
        }
    }

    override fun onStop() {
        super.onStop()
        foreground = false
        if (mode == MODE_REMOTE) {
            remoteWasPlaying = exoPlayer?.playWhenReady == true
            exoPlayer?.pause()
        } else {
            stopP2p()
        }
    }

    override fun onDestroy() {
        stopP2p()
        releaseRemote()
        p2pExecutor.shutdown()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SD_OFFSET, currentSdOffset)
    }

    /* ---------------------------------------------------------------- */
    /* Costruzione UI                                                    */
    /* ---------------------------------------------------------------- */

    private fun buildTopBar() {
        topBar = hbox(Gravity.CENTER).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setPadding(dp(6), dp(6), dp(14), dp(6))
        }
        val back = iconButton(R.drawable.ic_arrow_back, getString(R.string.action_back), R.color.surface_white)
        back.setOnClickListener { finish() }
        topBar.addView(back)

        val texts = vbox()
        titleText = txt(titleValue, 16f, R.color.text_primary, bold = true).apply {
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaText = txt(metaValue, 12.5f, R.color.text_primary).apply {
            setTextColor(Color.parseColor("#CFD8D6"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        texts.addView(titleText)
        texts.addView(metaText)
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

    private fun buildRemoteSurface() {
        val view = PlayerView(this).apply {
            useController = true
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        playerView = view
        root.addView(view)
    }

    private fun buildP2pSurface() {
        val view = AspectSurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            )
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    surfaceReady = holder.surface.isValid
                    maybeStartP2p()
                }

                override fun surfaceChanged(
                    holder: SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int,
                ) {
                    surfaceReady = holder.surface.isValid
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    surfaceReady = false
                    stopP2p()
                }
            })
        }
        surfaceView = view
        root.addView(view)
    }

    private fun buildLoadingOverlay() {
        loadingOverlay = vbox(18).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedBg(Color.argb(175, 0, 0, 0), 16)
        }
        loadingSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        }
        loadingText = txt("", 14f, R.color.text_primary).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        loadingOverlay.addView(loadingSpinner)
        loadingOverlay.addView(
            loadingText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(
            loadingOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply { setMargins(dp(24), dp(24), dp(24), dp(24)) },
        )
        loadingOverlay.visibility = View.GONE
    }

    private fun buildErrorOverlay() {
        errorOverlay = vbox(16).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundedBg(Color.argb(238, 18, 24, 23), 16, Color.argb(70, 255, 255, 255))
            visibility = View.GONE
        }
        errorText = txt("", 14f, R.color.text_primary).apply {
            setTextColor(Color.parseColor("#FFDAD6"))
            gravity = Gravity.CENTER
        }
        errorOverlay.addView(errorText)
        val buttons = hbox(Gravity.CENTER)
        retryButton = button(getString(R.string.action_retry), primary = true).apply {
            textSize = 13.5f
            minimumHeight = dp(40)
            setOnClickListener { onRetryClicked() }
        }
        closeErrorButton = button(getString(R.string.action_close), primary = false).apply {
            textSize = 13.5f
            minimumHeight = dp(40)
            setTextColor(Color.WHITE)
            strokeColor = ColorStateList.valueOf(Color.argb(110, 255, 255, 255))
            setOnClickListener { finish() }
        }
        buttons.addView(retryButton)
        buttons.addView(
            closeErrorButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(10) },
        )
        errorOverlay.addView(buttons)
        root.addView(
            errorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply { setMargins(dp(24), dp(24), dp(24), dp(24)) },
        )
    }

    private fun buildSdControls() {
        val panel = vbox(12).apply {
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val row = hbox()
        val startLabel = txt(Formatters.sdStartLocal(sdBaseStart), 12f, R.color.text_primary).apply {
            setTextColor(Color.parseColor("#CFD8D6"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        row.addView(startLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sdTimeText = txt("", 12.5f, R.color.text_primary, bold = true).apply {
            setTextColor(Color.WHITE)
        }
        row.addView(sdTimeText)
        panel.addView(row)

        val bar = SeekBar(this).apply {
            max = sdDuration.coerceAtLeast(1)
            progress = currentSdOffset.coerceIn(0, max)
            isEnabled = false
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                sdTimeText?.text = getString(
                    R.string.duration_progress_format,
                    Formatters.formatDuration(progress.toLong()),
                    Formatters.formatDuration(sdDuration.toLong()),
                )
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                seeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seeking = false
                val target = (seekBar?.progress ?: 0).coerceIn(0, sdDuration)
                if (target != currentSdOffset) {
                    restartSd(target)
                } else {
                    updateSdUi()
                }
            }
        })
        seekBar = bar
        panel.addView(bar)

        val actions = hbox(Gravity.CENTER)
        val back15 = darkActionButton(getString(R.string.player_seek_back_15))
        back15.setOnClickListener {
            if (streamReady) restartSd((currentSdOffset - 15).coerceAtLeast(0))
        }
        val restart = darkActionButton(getString(R.string.player_sd_restart))
        restart.setOnClickListener {
            if (streamReady) restartSd(0)
        }
        val forward15 = darkActionButton(getString(R.string.player_seek_forward_15))
        forward15.setOnClickListener {
            if (streamReady) restartSd((currentSdOffset + 15).coerceAtMost(sdDuration))
        }
        actions.addView(back15, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(
            restart,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            },
        )
        actions.addView(forward15, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(actions)

        sdControls = panel
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
    }

    private fun darkActionButton(label: String): MaterialButton =
        button(label, primary = false).apply {
            textSize = 12.5f
            minimumHeight = dp(38)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setTextColor(Color.WHITE)
            strokeColor = ColorStateList.valueOf(Color.argb(110, 255, 255, 255))
            isAllCaps = false
        }

    /* ---------------------------------------------------------------- */
    /* Stato / overlay                                                   */
    /* ---------------------------------------------------------------- */

    private fun showLoading(message: String) {
        if (isFinishing || isDestroyed) return
        errorOverlay.visibility = View.GONE
        loadingText.text = message
        loadingOverlay.visibility = View.VISIBLE
        if (mode == MODE_SD) {
            sdControls?.visibility = View.VISIBLE
            seekBar?.isEnabled = false
        }
    }

    private fun hideLoading() {
        loadingOverlay.visibility = View.GONE
    }

    private fun showError(message: String) {
        if (isFinishing || isDestroyed) return
        loadingOverlay.visibility = View.GONE
        errorText.text = message.ifBlank { getString(R.string.player_error_generic) }
        errorOverlay.visibility = View.VISIBLE
        if (mode == MODE_SD) {
            sdControls?.visibility = View.GONE
        }
    }

    private fun hideError() {
        errorOverlay.visibility = View.GONE
    }

    private fun onRetryClicked() {
        if (mode == MODE_REMOTE) {
            hideError()
            startRemote()
            return
        }
        hideError()
        if (!foreground || !surfaceReady) {
            showError(getString(R.string.player_error_surface))
            return
        }
        streamStarted = true
        startP2pSession(currentSdOffset)
    }

    /* ---------------------------------------------------------------- */
    /* Modalità remota (cloud/eventi) con ExoPlayer                      */
    /* ---------------------------------------------------------------- */

    private fun startRemote() {
        remoteJob?.cancel()
        releaseExoOnly()
        if (remoteUrl.isBlank()) {
            showError(getString(R.string.player_error_no_video))
            return
        }
        showLoading(
            getString(
                if (remoteKey.isNotBlank()) R.string.player_loading_download_decrypt else R.string.player_loading_prep,
            ),
        )
        remoteJob = lifecycleScope.launch {
            try {
                val uri: Uri = if (remoteKey.isNotBlank()) {
                    val file = withContext(Dispatchers.IO) {
                        MediaRepository.localFile(remoteUrl, remoteKey)
                    }
                    Uri.fromFile(file)
                } else {
                    Uri.parse(remoteUrl)
                }
                if (isDestroyed || isFinishing) return@launch
                showLoading(getString(R.string.player_loading))
                val player = ExoPlayer.Builder(this@PlayerActivity).build()
                exoPlayer = player
                playerView?.player = player
                val hls = remoteKey.isBlank() && MediaRepository.isHls(remoteUrl)
                val item = MediaItem.Builder()
                    .setUri(uri)
                    .apply { if (hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
                    .build()
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (exoPlayer !== player) return
                        when (playbackState) {
                            Player.STATE_BUFFERING -> showLoading(getString(R.string.player_loading))
                            Player.STATE_READY, Player.STATE_ENDED -> hideLoading()
                            Player.STATE_IDLE -> Unit
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (exoPlayer !== player) return
                        val detail = error.errorCodeName
                        showError(
                            if (detail.isNotBlank()) {
                                getString(R.string.player_error_code_format, detail)
                            } else {
                                getString(R.string.player_error_connection)
                            },
                        )
                    }
                })
                player.setMediaItem(item)
                player.prepare()
                if (foreground) player.playWhenReady = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isFinishing && !isDestroyed) showError(error.friendlyMessage())
            }
        }
    }

    private fun releaseExoOnly() {
        val player = exoPlayer
        exoPlayer = null
        playerView?.player = null
        if (player != null) {
            runCatching { player.release() }
        }
    }

    private fun releaseRemote() {
        remoteJob?.cancel()
        remoteJob = null
        releaseExoOnly()
    }

    /* ---------------------------------------------------------------- */
    /* Modalità P2P (live e SD) con MediaCodec                           */
    /* ---------------------------------------------------------------- */

    private fun maybeStartP2p(force: Boolean = false) {
        if (mode == MODE_REMOTE) return
        if (!foreground || !surfaceReady) return
        if (streamStarted && !force) return
        streamStarted = true
        startP2pSession(currentSdOffset)
    }

    private fun startP2pSession(offset: Int) {
        val myGen = ++generation
        streamReady = false
        tickerJob?.cancel()
        tickerJob = null
        if (mode == MODE_SD) {
            sdControls?.visibility = View.VISIBLE
            seekBar?.isEnabled = false
            updateSdUi()
        }
        showLoading(
            getString(
                if (mode == MODE_SD) R.string.player_loading_sd else R.string.player_loading_p2p,
            ),
        )
        val targetOffset = offset.coerceIn(0, sdDuration)
        val playbackStart = if (mode == MODE_SD) {
            TnpCommands.shiftDeviceTime(sdBaseStart, targetOffset)
        } else {
            ""
        }
        if (p2pExecutor.isShutdown) return
        try {
            p2pExecutor.execute {
                if (myGen != generation) return@execute
                closeResources()
                if (myGen != generation) return@execute
                var createdSession: TnpSession? = null
                var createdDecoder: LiveStreamDecoder? = null
                try {
                    val view = surfaceView
                    if (view == null || !view.holder.surface.isValid) {
                        throw IllegalStateException(getString(R.string.player_error_surface_short))
                    }
                    val cameraParams = runBlocking { AppGraph.api.resolveP2p(uid) }
                    if (myGen != generation) return@execute
                    val newSession = TnpSession(cameraParams)
                    createdSession = newSession
                    session = newSession
                    newSession.connect()
                    if (myGen != generation) return@execute
                    newSession.startCommandReader()

                    val newDecoder = LiveStreamDecoder(
                        surface = view.holder.surface,
                        onFirstFrame = {
                            mainHandler.post {
                                if (myGen == generation && !isFinishing && !isDestroyed) {
                                    onStreamFirstFrame()
                                }
                            }
                        },
                        onError = { message ->
                            mainHandler.post {
                                if (myGen == generation && !isFinishing && !isDestroyed) {
                                    onStreamError(myGen, message)
                                }
                            }
                        },
                    )
                    createdDecoder = newDecoder
                    decoder = newDecoder
                    newDecoder.start()

                    val channels = if (mode == MODE_LIVE) {
                        intArrayOf(2, 3, 6)
                    } else {
                        intArrayOf(4, 5, 7)
                    }
                    var lastWidth = 0
                    var lastHeight = 0
                    newSession.startVideoReaders(
                        channels = channels,
                        onFrame = { frame ->
                            if (myGen != generation) return@startVideoReaders
                            // Il codec 78 è H.264; eventuali altri canali vengono ignorati.
                            if (frame.codec != 78) return@startVideoReaders
                            if (frame.width > 0 && frame.height > 0 &&
                                (frame.width != lastWidth || frame.height != lastHeight)
                            ) {
                                lastWidth = frame.width
                                lastHeight = frame.height
                                mainHandler.post {
                                    if (myGen == generation) {
                                        surfaceView?.setVideoSize(frame.width, frame.height)
                                    }
                                }
                            }
                            newDecoder.submit(frame)
                        },
                        onError = { error ->
                            mainHandler.post {
                                if (myGen == generation && !isFinishing && !isDestroyed) {
                                    onStreamError(myGen, error.friendlyMessage())
                                }
                            }
                        },
                    )
                    // Come nel bridge: lascia partire i lettori video prima del comando TNP.
                    try {
                        Thread.sleep(180)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    if (myGen != generation) return@execute
                    if (mode == MODE_LIVE) {
                        newSession.sendCommand(COMMAND_LIVE, TnpCommands.livePayload(1))
                    } else {
                        newSession.sendCommand(
                            COMMAND_PLAYBACK,
                            TnpCommands.playbackPayload(playbackStart, 1),
                        )
                    }
                } catch (error: Throwable) {
                    if (myGen == generation && !isFinishing && !isDestroyed) {
                        val message = (error as? Exception)?.friendlyMessage()
                            ?: error.message?.takeIf { it.isNotBlank() }
                            ?: getString(R.string.error_p2p_connection)
                        mainHandler.post {
                            if (myGen == generation) onStreamError(myGen, message)
                        }
                    }
                    runCatching { if (decoder === createdDecoder) decoder = null }
                    runCatching { createdDecoder?.stop() }
                    runCatching { if (session === createdSession) session = null }
                    runCatching { createdSession?.close() }
                }
            }
        } catch (_: Exception) {
            onStreamError(myGen, getString(R.string.player_error_start_p2p))
        }
    }

    private fun stopP2p() {
        streamStarted = false
        streamReady = false
        tickerJob?.cancel()
        tickerJob = null
        val gen = ++generation
        if (mode != MODE_REMOTE && !isFinishing && !isDestroyed) {
            loadingOverlay.visibility = View.GONE
            if (mode == MODE_SD) {
                seekBar?.isEnabled = false
                updateSdUi()
            }
        }
        if (p2pExecutor.isShutdown) return
        try {
            p2pExecutor.execute {
                if (gen == generation) {
                    closeResources()
                } else {
                    // Una nuova sessione è già stata richiesta: chiudi comunque le
                    // risorse residue senza toccare la generazione corrente.
                    closeResources()
                }
            }
        } catch (_: Exception) {
            Unit
        }
    }

    private fun closeResources() {
        val activeDecoder = decoder
        decoder = null
        runCatching { activeDecoder?.stop() }
        val activeSession = session
        session = null
        runCatching { activeSession?.close() }
    }

    private fun onStreamFirstFrame() {
        if (mode == MODE_REMOTE) return
        streamReady = true
        hideLoading()
        hideError()
        if (mode == MODE_SD) {
            seekBar?.isEnabled = true
            updateSdUi()
            startTicker()
        }
    }

    private fun onStreamError(gen: Int, message: String) {
        if (gen != generation) return
        generation++
        streamStarted = false
        streamReady = false
        tickerJob?.cancel()
        tickerJob = null
        seekBar?.isEnabled = false
        showError(message)
        if (!p2pExecutor.isShutdown) {
            try {
                p2pExecutor.execute { closeResources() }
            } catch (_: Exception) {
                Unit
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        if (mode != MODE_SD) return
        tickerJob = lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                if (!streamReady || mode != MODE_SD) break
                if (seeking) continue
                if (currentSdOffset < sdDuration) {
                    currentSdOffset = (currentSdOffset + 1).coerceAtMost(sdDuration)
                    updateSdUi()
                }
            }
        }
    }

    private fun updateSdUi() {
        if (mode != MODE_SD) return
        val bar = seekBar ?: return
        bar.max = sdDuration.coerceAtLeast(1)
        if (!seeking) bar.progress = currentSdOffset.coerceIn(0, bar.max)
        sdTimeText?.text = getString(
            R.string.duration_progress_format,
            Formatters.formatDuration(currentSdOffset.toLong()),
            Formatters.formatDuration(sdDuration.toLong()),
        )
    }

    private fun restartSd(offset: Int) {
        if (mode != MODE_SD) return
        val target = offset.coerceIn(0, sdDuration)
        currentSdOffset = target
        seeking = false
        tickerJob?.cancel()
        tickerJob = null
        streamReady = false
        seekBar?.isEnabled = false
        updateSdUi()
        if (!foreground || !surfaceReady) return
        streamStarted = true
        startP2pSession(target)
    }

    /* ---------------------------------------------------------------- */
    /* Surface con rapporto d'aspetto                                    */
    /* ---------------------------------------------------------------- */

    private class AspectSurfaceView(context: Context) : SurfaceView(context) {
        private var ratio = 16f / 9f

        fun setVideoSize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            val next = width.toFloat() / height.toFloat()
            if (kotlin.math.abs(next - ratio) > 0.001f) {
                ratio = next
                requestLayout()
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
            val maxHeight = MeasureSpec.getSize(heightMeasureSpec)
            if (maxWidth <= 0 || maxHeight <= 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val viewRatio = maxWidth.toFloat() / maxHeight.toFloat()
            val measuredWidth: Int
            val measuredHeight: Int
            if (viewRatio > ratio) {
                measuredHeight = maxHeight
                measuredWidth = (maxHeight * ratio).toInt()
            } else {
                measuredWidth = maxWidth
                measuredHeight = (maxWidth / ratio).toInt()
            }
            setMeasuredDimension(
                measuredWidth.coerceAtLeast(1),
                measuredHeight.coerceAtLeast(1),
            )
        }
    }

    companion object {
        private const val MODE_LIVE = "live"
        private const val MODE_SD = "sd"
        private const val MODE_REMOTE = "remote"
        private const val COMMAND_LIVE = 9029
        private const val COMMAND_PLAYBACK = 9030
        private const val KEY_SD_OFFSET = "sd_offset"

        private const val EXTRA_MODE = "mode"
        private const val EXTRA_UID = "uid"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_META = "meta"
        private const val EXTRA_URL = "url"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_START = "start"
        private const val EXTRA_DURATION = "duration"

        fun intentLive(context: Context, uid: String, name: String): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_LIVE)
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_TITLE, name)
            }

        fun intentSd(
            context: Context,
            uid: String,
            name: String,
            start: String,
            duration: Int,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_MODE, MODE_SD)
            putExtra(EXTRA_UID, uid)
            putExtra(EXTRA_TITLE, name)
            putExtra(EXTRA_START, start)
            putExtra(EXTRA_DURATION, duration)
        }

        fun intentRemote(
            context: Context,
            url: String,
            key: String,
            title: String,
            meta: String,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_MODE, MODE_REMOTE)
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_KEY, key)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_META, meta)
        }
    }
}
