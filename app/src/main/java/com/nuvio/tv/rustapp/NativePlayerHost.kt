package com.nuvio.tv.rustapp

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.LibassRenderMode
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView
import com.nuvio.tv.ui.screens.player.AspectMode
import com.nuvio.tv.ui.screens.player.NuvioMpvSurfaceView
import com.nuvio.tv.ui.screens.player.PlaybackTimelineState
import com.nuvio.tv.ui.screens.player.PlayerDisplayModeUtils
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.applyExoAspectMode
import com.nuvio.tv.ui.screens.player.getAssHandlerCompat
import com.nuvio.tv.ui.screens.stream.StreamPlaybackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

@OptIn(UnstableApi::class)
class NativePlayerHost(
    private val activity: Activity,
    private val viewModelFactory: ViewModelProvider.Factory,
    private val defaultExtras: androidx.lifecycle.viewmodel.CreationExtras,
    private val onStateChanged: (String) -> Unit,
    private val onExited: () -> Unit
) : FrameLayout(activity) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var vmStore: ViewModelStore? = null
    private var playerVm: PlayerViewModel? = null
    private var stateJob: Job? = null
    private var timelineJob: Job? = null
    private var hideTimerJob: Job? = null

    private var exoView: PlayerView? = null
    private var mpvView: NuvioMpvSurfaceView? = null
    private var boundExo: ExoPlayer? = null
    private var exoListener: Player.Listener? = null
    private var currentDrawer: String = ""
    private var lastUi: PlayerUiState = PlayerUiState()
    private var lastTimeline: PlaybackTimelineState = PlaybackTimelineState()
    private var activeInfo: StreamPlaybackInfo? = null

    init {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
    }

    private fun enc(v: String?): String? = v?.takeIf { it.isNotEmpty() }?.let {
        runCatching { URLEncoder.encode(it, "UTF-8") }.getOrDefault(it)
    }

    fun isActive(): Boolean = playerVm != null

    fun start(info: StreamPlaybackInfo) {
        stop()
        activeInfo = info
        currentDrawer = ""
        visibility = View.VISIBLE

        val args = Bundle().apply {
            putString("streamUrl", info.url.orEmpty())
            putString("title", enc(info.title) ?: "")
            enc(info.streamName)?.let { putString("streamName", it) }
            enc(info.year)?.let { putString("year", it) }
            info.headers?.takeIf { it.isNotEmpty() }?.let {
                putString("headers", enc(JSONObject(it).toString()))
            }
            info.contentId?.let { putString("contentId", it) }
            info.contentType?.let { putString("contentType", it) }
            enc(info.contentName)?.let { putString("contentName", it) }
            enc(info.poster)?.let { putString("poster", it) }
            enc(info.backdrop)?.let { putString("backdrop", it) }
            enc(info.logo)?.let { putString("logo", it) }
            info.videoId?.let { putString("videoId", it) }
            info.season?.let { putString("season", it.toString()) }
            info.episode?.let { putString("episode", it.toString()) }
            enc(info.episodeTitle)?.let { putString("episodeTitle", it) }
            info.bingeGroup?.let { putString("bingeGroup", it) }
            enc(info.filename)?.let { putString("filename", it) }
            info.videoHash?.let { putString("videoHash", it) }
            info.videoSize?.let { putString("videoSize", it.toString()) }
            enc(info.addonName)?.let { putString("addonName", it) }
            enc(info.addonLogo)?.let { putString("addonLogo", it) }
            enc(info.streamDescription)?.let { putString("streamDescription", it) }
            info.infoHash?.let { putString("infoHash", it) }
            info.fileIdx?.let { putString("fileIdx", it.toString()) }
            info.sources?.takeIf { it.isNotEmpty() }?.let {
                putString("sources", enc(JSONArray(it).toString()))
            }
            enc(info.contentLanguage)?.let { putString("contentLanguage", it) }
            putString("profileId", info.profileId.toString())
            info.audioDelayMs?.let { putString("audioDelayMs", it.toString()) }
            enc(info.audioDelayLanguage)?.let { putString("audioDelayLanguage", it) }
            enc(info.clearKeys)?.let { putString("clearKeys", it) }
        }

        val store = ViewModelStore()
        vmStore = store
        val extras = MutableCreationExtras(defaultExtras).apply {
            set(DEFAULT_ARGS_KEY, args)
        }
        val vm = ViewModelProvider(store, viewModelFactory, extras)[PlayerViewModel::class.java]
        playerVm = vm
        vm.attachHostActivity(activity)
        vm.startInitialPlaybackIfNeeded()

        stateJob = scope.launch {
            vm.uiState.collectLatest { st ->
                lastUi = st
                syncSurfaces(vm, st)
                if (st.playbackEnded && st.error == null) {
                    val next = st.nextEpisode?.takeIf { it.hasAired }
                    if (next != null && st.streamAutoPlayNextEpisodeEnabled) {
                        vm.onEvent(PlayerEvent.OnPlayNextEpisode)
                    } else {
                        stop()
                        onExited()
                        return@collectLatest
                    }
                }
                emitState()
            }
        }
        timelineJob = scope.launch {
            vm.playbackTimeline.collectLatest { tl ->
                lastTimeline = tl
                if (lastUi.showControls || lastUi.showSeekOverlay || !lastUi.isPlaying) {
                    emitState()
                }
            }
        }
        // Periyodik OSD/progress guncellemesi (sadece kontroller gorunurken)
        scope.launch {
            while (isActive && playerVm === vm) {
                if (lastUi.showControls || lastUi.showSeekOverlay || lastUi.loadingProgress != null) {
                    emitState()
                }
                delay(250L)
            }
        }
    }

    private fun syncSurfaces(vm: PlayerViewModel, st: PlayerUiState) {
        if (st.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) {
            if (exoView != null) {
                exoListener?.let { boundExo?.removeListener(it) }
                boundExo = null
                exoView?.player = null
                vm.bindExoSubtitleView(null)
                vm.controller.exoPlayerView = null
                removeView(exoView)
                exoView = null
            }
            val mv = mpvView ?: NuvioMpvSurfaceView(context).apply {
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                addView(this)
                vm.attachMpvView(this)
            }.also { mpvView = it }
            mv.keepScreenOn = st.isPlaying || st.isBuffering
            mv.applyAspectMode(st.aspectMode)
            val subStyle = st.subtitleStyle.forVideo(st.isHdrVideo)
            mv.applySubtitleStyle(subStyle, st.assSubtitleStyle)
        } else {
            if (mpvView != null) {
                vm.attachMpvView(null)
                removeView(mpvView)
                mpvView = null
            }
            val pv = exoView ?: PlayerView(context).apply {
                useController = false
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                addView(this)
            }.also { exoView = it }

            val exo = vm.exoPlayer
            if (exo != null && boundExo !== exo) {
                exoListener?.let { boundExo?.removeListener(it) }
                boundExo = exo
                pv.player = exo
                vm.controller.exoPlayerView = pv
                vm.bindExoSubtitleView(pv.subtitleView)
                val l = object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                        vm.controller.videoAspectRatio = if (videoSize.width > 0 && videoSize.height > 0) {
                            videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio / videoSize.height.toFloat()
                        } else 0f
                        pv.post { applyExoLayout(pv, lastUi) }
                    }
                    override fun onTracksChanged(tracks: Tracks) {
                        pv.post { applyExoSubStyle(pv, lastUi) }
                    }
                }
                exoListener = l
                exo.addListener(l)
            }
            pv.keepScreenOn = st.isPlaying || st.isBuffering
            applyExoLayout(pv, st)
            applyExoSubStyle(pv, st)
            syncLibassOverlay(pv, exo, st)
        }
    }

    private fun applyExoLayout(pv: PlayerView, st: PlayerUiState) {
        val targetResize = PlayerDisplayModeUtils.exoSurfaceResizeMode(
            tunnelingEnabled = st.tunnelingEnabled,
            tunneledSurfaceFill = st.tunneledSurfaceFill
        )
        if (pv.resizeMode != targetResize) pv.resizeMode = targetResize
        applyExoAspectMode(pv, st.aspectMode)
    }

    private fun applyExoSubStyle(pv: PlayerView, st: PlayerUiState) {
        val sv = pv.subtitleView ?: return
        val style = st.subtitleStyle.forVideo(st.isHdrVideo)
        sv.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 22f * (style.size / 100f))
        sv.setStyle(
            CaptionStyleCompat(
                style.textColor,
                style.backgroundColor,
                Color.TRANSPARENT,
                if (style.outlineEnabled) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE,
                style.outlineColor,
                if (style.bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            )
        )
    }

    private fun syncLibassOverlay(pv: PlayerView, exo: ExoPlayer?, st: PlayerUiState) {
        val container = pv.findViewById<FrameLayout>(R.id.libass_overlay_container_gl) ?: return
        val needsOverlay = st.useLibass && st.libassRenderMode == LibassRenderMode.OVERLAY && exo != null
        val existing = (0 until container.childCount).map { container.getChildAt(it) }.filterIsInstance<AssSubtitleSurfaceView>()
        if (!needsOverlay) {
            existing.forEach { container.removeView(it) }
            exo?.getAssHandlerCompat()?.videoFrameCallback = null
            return
        }
        val handler = exo?.getAssHandlerCompat() ?: return
        if (existing.isEmpty()) {
            val sv = AssSubtitleSurfaceView(container.context, handler)
            handler.videoFrameCallback = { pts, rel -> sv.requestRender(pts, rel) }
            container.addView(sv, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    fun handleCommand(cmd: String, obj: JSONObject) {
        val vm = playerVm ?: return
        when (cmd) {
            "player_reset_hide" -> { vm.scheduleHideControls(); vm.onUserInteraction() }
            "pl_play_pause" -> vm.onEvent(PlayerEvent.OnPlayPause)
            "pl_play" -> vm.onEvent(PlayerEvent.OnSetPlaybackPaused(false))
            "pl_pause" -> vm.onEvent(PlayerEvent.OnSetPlaybackPaused(true))
            "pl_seek_by" -> vm.onEvent(PlayerEvent.OnSeekBy(obj.optLong("int_val", 10_000L)))
            "pl_next_ep" -> vm.onEvent(PlayerEvent.OnPlayNextEpisode)
            "pl_show_controls" -> if (!lastUi.showControls) vm.onEvent(PlayerEvent.OnToggleControls)
            "pl_hide_controls" -> vm.hideControls()
            "pl_skip_intro" -> vm.onEvent(PlayerEvent.OnSkipIntro)
            "pl_dismiss_skip" -> vm.onEvent(PlayerEvent.OnDismissSkipIntro)
            "pl_toggle_aspect" -> vm.onEvent(PlayerEvent.OnToggleAspectRatio)
            "pl_switch_engine" -> vm.onEvent(PlayerEvent.OnSwitchInternalPlayerEngine)
            "pl_switch_mpv" -> vm.onEvent(PlayerEvent.OnSwitchToMpvPlayer)
            "pl_cycle_speed" -> {
                val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                val idx = speeds.indexOfFirst { kotlin.math.abs(it - lastUi.playbackSpeed) < 0.05f }
                vm.onEvent(PlayerEvent.OnSetPlaybackSpeed(speeds[(idx + 1) % speeds.size]))
            }
            "pl_open_audio" -> { currentDrawer = "audio"; emitState() }
            "pl_open_sub" -> { currentDrawer = "subtitle"; emitState() }
            "pl_open_sources" -> {
                currentDrawer = "sources"
                vm.onEvent(PlayerEvent.OnShowSourcesPanel)
                emitState()
            }
            "pl_open_info" -> { currentDrawer = "info"; emitState() }
            "pl_close_drawer" -> {
                if (currentDrawer == "sources") vm.onEvent(PlayerEvent.OnDismissSourcesPanel)
                currentDrawer = ""
                emitState()
            }
            "pl_select_audio" -> {
                vm.onEvent(PlayerEvent.OnSelectAudioTrack(obj.optInt("int_val", 0)))
                currentDrawer = ""
                emitState()
            }
            "pl_audio_delay" -> {
                val delta = obj.optInt("int_val", 0)
                val next = if (delta == 0) 0 else (lastUi.audioDelayMs + delta).coerceIn(-5000, 5000)
                vm.onEvent(PlayerEvent.OnSetAudioDelayMs(next))
            }
            "pl_night_mode" -> {
                val modes = NightMode.entries
                val nxt = modes[(modes.indexOf(lastUi.nightMode) + 1) % modes.size]
                vm.onEvent(PlayerEvent.OnSetNightMode(nxt))
            }
            "pl_sub_off" -> {
                vm.onEvent(PlayerEvent.OnDisableSubtitles)
                currentDrawer = ""
                emitState()
            }
            "pl_sub_size" -> {
                val d = obj.optInt("int_val", 10)
                vm.onEvent(PlayerEvent.OnSetSubtitleSize((lastUi.subtitleStyle.size + d).coerceIn(50, 200)))
            }
            "pl_sub_delay" -> {
                val d = obj.optInt("int_val", 0)
                if (d == 0) vm.onEvent(PlayerEvent.OnResetSubtitleDelay())
                else vm.onEvent(PlayerEvent.OnAdjustSubtitleDelay(d))
            }
            "pl_select_sub" -> {
                vm.onEvent(PlayerEvent.OnSelectSubtitleTrack(obj.optInt("int_val", -1)))
                currentDrawer = ""
                emitState()
            }
            "pl_select_addon_sub" -> {
                val id = obj.optString("str_val")
                val sub: Subtitle? = lastUi.addonSubtitles.firstOrNull { it.id == id }
                if (sub != null) vm.onEvent(PlayerEvent.OnSelectAddonSubtitle(sub))
                currentDrawer = ""
                emitState()
            }
            "pl_select_source" -> {
                val idx = obj.optInt("int_val", -1)
                val st: Stream? = lastUi.sourceFilteredStreams.getOrNull(idx)
                if (st != null) vm.onEvent(PlayerEvent.OnSourceStreamSelected(st))
                currentDrawer = ""
                emitState()
            }
            "pl_exit" -> {
                stop()
                onExited()
            }
        }
    }

    private fun emitState() {
        val st = lastUi
        val tl = lastTimeline
        val infoArr = JSONArray()
        st.streamInfoData?.let { d ->
            fun addInf(k: String, v: String?) {
                if (!v.isNullOrBlank()) infoArr.put(JSONObject().put("key", k).put("value", v))
            }
            addInf("Motor", d.playerEngine)
            addInf("Video Codec", d.videoCodec)
            addInf("Dolby Vision", d.videoDolbyVisionInfo)
            if (d.videoWidth != null && d.videoHeight != null) addInf("Çözünürlük", "${d.videoWidth}x${d.videoHeight}")
            d.videoFrameRate?.let { addInf("FPS", "%.3f".format(it)) }
            addInf("Ses Codec", d.audioCodec)
            addInf("Ses Kanalları", d.audioChannels)
            addInf("Kaynak", d.addonName)
            addInf("Dosya", d.filename)
        }

        val audArr = JSONArray()
        val aTracks = st.serverAudioTracks.ifEmpty { st.audioTracks }
        val selAud = st.serverAudioTracks.firstOrNull { it.isSelected }?.index ?: st.selectedAudioTrackIndex
        aTracks.forEach { t ->
            val det = listOfNotNull(t.language, t.codec, t.channelCount?.let { "${it}ch" }).joinToString(" · ")
            audArr.put(JSONObject().put("idx", t.index).put("name", t.name).put("detail", det).put("selected", t.index == selAud))
        }

        val subArr = JSONArray()
        val sTracks = st.serverSubtitleTracks.ifEmpty { st.subtitleTracks }
        val selSub = if (st.serverSubtitleTracks.isEmpty()) st.selectedSubtitleTrackIndex else (st.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1)
        sTracks.forEach { t ->
            subArr.put(JSONObject().put("idx", t.index).put("name", t.name).put("detail", t.language.orEmpty()).put("selected", t.index == selSub && st.selectedAddonSubtitle == null))
        }

        val addonSubArr = JSONArray()
        st.addonSubtitles.forEach { sub ->
            val sel = st.selectedAddonSubtitle?.id == sub.id && st.selectedAddonSubtitle?.url == sub.url
            addonSubArr.put(JSONObject().put("idx", 0).put("addon_id", sub.id).put("name", "${sub.getDisplayLanguage()} ${sub.label.orEmpty()}".trim()).put("detail", sub.addonName).put("selected", sel))
        }

        val srcArr = JSONArray()
        st.sourceFilteredStreams.take(40).forEachIndexed { idx, s ->
            srcArr.put(JSONObject().put("idx", idx).put("title", (s.name ?: s.title ?: "Stream")).put("addon", s.addonName).put("size", ""))
        }

        val skipLbl = st.activeSkipInterval?.takeIf { !st.skipIntervalDismissed }?.let {
            when (it.type.trim().lowercase()) {
                "op", "opening", "intro" -> "İntroyu Atla"
                "ed", "ending", "outro", "credits" -> "Kapanışı Atla"
                "recap" -> "Özeti Atla"
                else -> "Atla"
            }
        }.orEmpty()

        val badgesArr = JSONArray()
        badgesArr.put(if (st.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) "MPV" else "ExoPlayer")
        st.streamInfoData?.videoDolbyVisionInfo?.takeIf { it.isNotBlank() }?.let { badgesArr.put("Dolby Vision") }
        if (st.isHdrVideo && st.streamInfoData?.videoDolbyVisionInfo.isNullOrBlank()) badgesArr.put("HDR")
        st.streamInfoData?.let { d -> if (d.videoWidth != null && d.videoHeight != null) badgesArr.put("${d.videoHeight}p") }
        st.streamInfoData?.audioCodec?.takeIf { it.isNotBlank() }?.let { badgesArr.put(it.uppercase()) }

        val payload = JSONObject().put("screen", "player").put(
            "player",
            JSONObject()
                .put("active", true)
                .put("loading", st.showLoadingOverlay || st.showEpisodeAutoPlayLoadingOverlay)
                .put("loading_msg", st.loadingMessage.orEmpty())
                .put("loading_progress", (st.loadingProgress ?: 0f).toDouble())
                .put("playing", st.isPlaying)
                .put("buffering", st.isBuffering && !st.showLoadingOverlay)
                .put("title", st.contentName ?: st.title)
                .put("subtitle", if (st.currentSeason != null && st.currentEpisode != null) "S${st.currentSeason}:E${st.currentEpisode} ${st.currentEpisodeTitle.orEmpty()}".trim() else st.releaseYear.orEmpty())
                .put("badges", badgesArr)
                .put("pos_ms", tl.currentPosition)
                .put("dur_ms", tl.duration)
                .put("buf_ms", tl.bufferedPosition)
                .put("is_live", tl.isLive)
                .put("speed", st.playbackSpeed.toDouble())
                .put("aspect", st.aspectMode.name)
                .put("engine", if (st.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) "MPV" else "Exo")
                .put("show_controls", st.showControls)
                .put("show_seek", st.showSeekOverlay)
                .put("error", st.error.orEmpty())
                .put("can_switch_mpv", st.showSwitchToMpvErrorAction && st.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER)
                .put("skip_label", skipLbl)
                .put("drawer", currentDrawer)
                .put("audio_tracks", audArr)
                .put("sub_tracks", subArr)
                .put("addon_subs", addonSubArr)
                .put("sources", srcArr)
                .put("info", infoArr)
                .put("audio_delay_ms", st.audioDelayMs)
                .put("sub_delay_ms", st.subtitleDelayMs)
                .put("sub_size", st.subtitleStyle.size)
                .put("night_mode", st.nightMode.name)
        )
        onStateChanged(payload.toString())
    }

    fun onPauseLifecycle() { playerVm?.pauseForLifecycle() }
    fun onStopLifecycle() { playerVm?.releaseForBackground() }
    fun onResumeLifecycle() { playerVm?.resumeForLifecycle() }

    fun stop() {
        stateJob?.cancel(); stateJob = null
        timelineJob?.cancel(); timelineJob = null
        hideTimerJob?.cancel(); hideTimerJob = null
        exoListener?.let { boundExo?.removeListener(it) }
        exoListener = null
        boundExo = null
        exoView?.let {
            it.player = null
            playerVm?.bindExoSubtitleView(null)
            playerVm?.controller?.exoPlayerView = null
            removeView(it)
        }
        exoView = null
        mpvView?.let {
            playerVm?.attachMpvView(null)
            removeView(it)
        }
        mpvView = null
        playerVm?.stopAndRelease()
        playerVm?.attachHostActivity(null)
        playerVm = null
        vmStore?.clear()
        vmStore = null
        activeInfo = null
        currentDrawer = ""
        visibility = View.GONE
    }
}
