package it.yihome.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import it.yihome.app.R
import it.yihome.app.core.AppGraph
import it.yihome.app.core.CloudClip
import it.yihome.app.core.Formatters
import it.yihome.app.core.Normalizers
import it.yihome.app.core.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class CloudFragment : Fragment() {
    private lateinit var container: FrameLayout
    private var selectedUid: String = ""
    private var days: Int = 7
    private var clips: List<CloudClip> = emptyList()
    private var loading = false
    private var error = ""
    private var loadedUid = ""
    private var loadedDays = -1
    private var pendingReload = false
    private var requestToken = 0

    override fun onCreateView(
        inflater: LayoutInflater,
        parent: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = FrameLayout(requireContext())

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        container = view as FrameLayout
        viewLifecycleOwner.collectFlow(AppGraph.devices.state) { state ->
            val list = state.devices
            var selectionChanged = false
            if (selectedUid.isBlank() && list.isNotEmpty()) {
                selectedUid = list.first().uid
                selectionChanged = true
            } else if (selectedUid.isNotBlank() && list.none { it.uid == selectedUid }) {
                selectedUid = list.firstOrNull()?.uid.orEmpty()
                selectionChanged = true
            }
            if (selectionChanged) {
                resetClips()
            }
            render()
            if (selectedUid.isNotBlank() && !loading &&
                (loadedUid != selectedUid || loadedDays != days)
            ) {
                loadClips()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewLifecycleOwner.lifecycleScope.launch { AppGraph.devices.refresh() }
    }

    private fun resetClips() {
        clips = emptyList()
        error = ""
        loadedUid = ""
        loadedDays = -1
        pendingReload = false
        requestToken++
        loading = false
    }

    private fun selectCamera(uid: String) {
        if (uid == selectedUid) return
        selectedUid = uid
        clips = emptyList()
        error = ""
        loadedUid = ""
        loadedDays = -1
        render()
        loadClips(force = true)
    }

    private fun selectDays(value: Int) {
        if (value == days) return
        days = value
        clips = emptyList()
        error = ""
        loadedUid = ""
        loadedDays = -1
        render()
        loadClips(force = true)
    }

    private fun loadClips(force: Boolean = false) {
        if (selectedUid.isBlank()) return
        if (!force && loadedUid == selectedUid && loadedDays == days && error.isBlank()) return
        if (loading) {
            pendingReload = true
            return
        }
        val uid = selectedUid
        val requestedDays = days
        val token = ++requestToken
        loading = true
        pendingReload = false
        error = ""
        clips = emptyList()
        loadedUid = ""
        loadedDays = -1
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            var success = false
            var failure: String? = null
            var collected: List<CloudClip> = emptyList()
            try {
                val now = System.currentTimeMillis() / 1000
                val windowSeconds = requestedDays.coerceAtLeast(1) * 86_400L
                val from = now - windowSeconds
                var to = now
                val all = ArrayList<CloudClip>()
                for (page in 0 until 3) {
                    val batch = AppGraph.api.getCloudClips(uid, from, to)
                    all.addAll(batch)
                    if (batch.size < 100) break
                    val oldest = batch.minOfOrNull { Normalizers.toSeconds(it.createTime) } ?: break
                    val nextTo = maxOf(from + 1, oldest - 1)
                    if (nextTo >= to) break
                    to = nextTo
                }
                val unique = LinkedHashMap<String, CloudClip>()
                for (clip in all) unique[clip.id] = clip
                collected = unique.values.sortedByDescending { clip ->
                    Formatters.toMillis(if (clip.createTime > 0L) clip.createTime else clip.startTime)
                }
                success = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                failure = caught.friendlyMessage()
            }

            if (token != requestToken) return@launch
            loading = false
            if (success && uid == selectedUid && requestedDays == days) {
                clips = collected
                loadedUid = uid
                loadedDays = requestedDays
                error = ""
            } else if (failure != null && uid == selectedUid && requestedDays == days) {
                error = failure ?: getString(R.string.cloud_error_load)
                clips = emptyList()
                loadedUid = ""
                loadedDays = -1
            } else {
                pendingReload = true
            }
            render()
            if (pendingReload && selectedUid.isNotBlank() &&
                (loadedUid != selectedUid || loadedDays != days)
            ) {
                pendingReload = false
                loadClips(force = true)
            }
        }
    }

    private fun render() {
        if (!isAdded) return
        val context = requireContext()
        val devicesState = AppGraph.devices.state.value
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
        titleBox.add(context.txt(context.getString(R.string.title_cloud), 23f, R.color.text_primary, bold = true))
        titleBox.add(
            context.txt(
                context.getString(R.string.cloud_subtitle),
                13.5f,
                R.color.text_secondary,
            ),
            top = 3,
        )
        header.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.iconButton(R.drawable.ic_refresh, context.getString(R.string.desc_refresh_cloud))
        refresh.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                launch { AppGraph.devices.refresh(force = true) }
                loadClips(force = true)
            }
        }
        header.addView(refresh)
        content.addView(header)

        if (devicesState.error.isNotBlank()) {
            content.add(
                context.errorCard(devicesState.error) {
                    viewLifecycleOwner.lifecycleScope.launch { AppGraph.devices.refresh(force = true) }
                },
                top = 12,
                bottom = 4,
            )
        }
        if (devicesState.loading && devices.isEmpty()) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView(context.getString(R.string.loading_cameras)))
            content.add(loadingCard, top = 12)
            return
        }
        if (devices.isEmpty()) {
            if (devicesState.error.isBlank()) {
                val emptyCard = context.card(8)
                emptyCard.addView(
                    context.emptyState(
                        R.drawable.ic_cloud,
                        context.getString(R.string.empty_no_cameras),
                        context.getString(R.string.cloud_no_cameras_message),
                        context.getString(R.string.action_refresh),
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

        val filterCard = context.card(14)
        val filterBody = context.vbox()
        filterBody.add(context.txt(context.getString(R.string.label_camera), 12.5f, R.color.text_secondary))
        val labels = devices.map { Formatters.deviceName(it) }
        val selectedIndex = devices.indexOfFirst { it.uid == selectedUid }.coerceAtLeast(0)
        val cameraSpinner = context.spinner(labels, selectedIndex)
        cameraSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val uid = devices.getOrNull(position)?.uid.orEmpty()
                if (uid.isNotBlank() && uid != selectedUid) selectCamera(uid)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        filterBody.add(cameraSpinner, top = 2)

        val daysRow = context.hbox()
        daysRow.addView(
            context.txt(context.getString(R.string.label_period), 12.5f, R.color.text_secondary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        listOf(7 to context.getString(R.string.cloud_days_7), 30 to context.getString(R.string.cloud_days_30)).forEach { (value, label) ->
            val button = context.button(label, primary = days == value).apply {
                textSize = 12.5f
                minimumHeight = context.dp(36)
                setPadding(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
            }
            button.setOnClickListener { selectDays(value) }
            daysRow.addView(
                button,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = context.dp(6) },
            )
        }
        filterBody.add(daysRow, top = 10)
        filterCard.addView(filterBody)
        content.add(filterCard, top = 12, bottom = 8)

        val selectedDevice = devices.firstOrNull { it.uid == selectedUid }
        content.add(
            context.txt(
                if (selectedDevice != null) {
                    context.getString(
                        R.string.cloud_camera_summary_format,
                        Formatters.deviceName(selectedDevice),
                        Formatters.deviceModel(selectedDevice),
                        days,
                    )
                } else "",
                12.5f,
                R.color.text_tertiary,
            ),
            bottom = 8,
        )

        if (loading) {
            val loadingCard = context.card(12)
            loadingCard.addView(context.loadingView(context.getString(R.string.cloud_loading)))
            content.add(loadingCard, top = 4)
            return
        }
        if (error.isNotBlank()) {
            content.add(
                context.errorCard(error) { loadClips(force = true) },
                top = 4,
                bottom = 8,
            )
            if (clips.isEmpty()) return
        }
        if (clips.isEmpty()) {
            val emptyCard = context.card(8)
            emptyCard.addView(
                context.emptyState(
                    R.drawable.ic_cloud,
                    context.getString(R.string.cloud_empty_title),
                    context.getString(R.string.cloud_empty_message, days),
                    context.getString(R.string.action_reload),
                ) { loadClips(force = true) },
            )
            content.add(emptyCard, top = 4)
            return
        }

        for (clip in clips) {
            val clipCard = context.card(16)
            val body = context.vbox()
            val topRow = context.hbox()
            topRow.addView(
                context.badge(
                    Formatters.cloudClipTypeLabel(clip.type),
                    context.color(R.color.brand_secondary_light),
                    context.color(R.color.brand_secondary),
                ),
            )
            topRow.add(
                context.txt(
                    Formatters.timeAgo(if (clip.createTime > 0L) clip.createTime else clip.startTime),
                    12f,
                    R.color.text_secondary,
                ),
                width = 0,
                start = 8,
                weight = 1f,
            )
            body.add(topRow)
            val dateValue = if (clip.createTime > 0L) clip.createTime else clip.startTime
            body.add(
                context.txt(
                    "${Formatters.deviceName(selectedDevice)} • ${Formatters.fullDate(dateValue)}",
                    14.5f,
                    R.color.text_primary,
                    bold = true,
                ),
                top = 8,
            )
            val durationSeconds = Formatters.decodeDurationSeconds(clip.duration)
            body.add(
                context.txt(
                    if (durationSeconds > 0) {
                        context.getString(R.string.cloud_duration_format, Formatters.formatDuration(durationSeconds))
                    } else {
                        context.getString(R.string.cloud_duration_unknown)
                    },
                    12.5f,
                    R.color.text_secondary,
                ),
                top = 3,
            )
            val play = context.button(context.getString(R.string.action_play), primary = true)
            play.isEnabled = clip.videoUrl.isNotBlank()
            play.setOnClickListener {
                startActivity(
                    PlayerActivity.intentRemote(
                        context = context,
                        url = clip.videoUrl,
                        key = "",
                        title = context.getString(R.string.cloud_player_title_format, Formatters.deviceName(selectedDevice), Formatters.cloudClipTypeLabel(clip.type)),
                        meta = context.getString(
                            R.string.cloud_clip_meta_format,
                            Formatters.fullDate(dateValue),
                            Formatters.formatDuration(durationSeconds),
                        ),
                    ),
                )
            }
            body.add(play, width = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12)
            clipCard.addView(body)
            content.add(clipCard, bottom = 10)
        }
    }
}
