package com.nuvio.tv.ui.rust

import android.content.Context
import android.graphics.*
import android.net.TrafficStats
import android.opengl.*
import android.os.Debug
import android.os.Process
import android.text.*
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.KeyEvent
import android.view.View
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.R
import com.nuvio.tv.core.party.*
import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.player.*
import com.nuvio.tv.ui.screens.player.autosync.*
import com.nuvio.tv.ui.util.languageCodeToName
import com.nuvio.tv.ui.util.localizeEpisodeTitle
import kotlinx.coroutines.*
import java.util.Date
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.ceil

internal class PlayerHudSnapshot(
    val ui: PlayerUiState,
    val timeline: PlaybackTimelineState,
    val badges: List<StreamBadge>,
    val controlsVisible: Boolean,
    val seekVisible: Boolean,
    val postPlayMode: PostPlayMode?,
    val postPlayRecVisible: Boolean,
    val postPlayHasRec: Boolean,
    val shouldConfirmEnd: Boolean,
    val endPromptEpisode: NextEpisodeInfo?,
    val reportCodeVisible: Boolean,
    val partySupported: Boolean,
    val partyActive: Boolean,
    val partyStatusText: String?,
    val partyMemberCount: Int,
    val currentFilename: String?,
    val debugLine: String?,
    val partyState: PartyUiState = PartyUiState(),
    val partyCanStart: Boolean = false,
    val partyCanShare: Boolean = false,
    val partyMedia: PartyMedia? = null
)

private class CtrlBtn(val id: String, val label: String, val icon: String, val active: Boolean = false, val onClick: () -> Unit, val onLong: (() -> Unit)? = null)
private class DrawerRow(val title: String, val sub: String = "", val right: String = "", val badge: String = "", val progress: Float = -1f, val selected: Boolean = false, val thumbUrl: String? = null, val blurThumb: Boolean = false, val onClick: () -> Unit, val onLong: (() -> Unit)? = null, val onLeft: (() -> Unit)? = null, val onRight: (() -> Unit)? = null)
private class ModalRow(val title: String, val value: String = "", val selected: Boolean = false, val colorChip: Int? = null, val onClick: () -> Unit, val onLeft: (() -> Unit)? = null, val onRight: (() -> Unit)? = null)

private class PlayerHudView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    var onEvent: (PlayerEvent) -> Unit = {}
    var onResetHide: () -> Unit = {}
    var onHideControls: () -> Unit = {}
    var onShowParty: () -> Unit = {}
    var onPartyStart: () -> Unit = {}
    var onPartySwitch: () -> Unit = {}
    var onPartyWatch: (PartyMedia) -> Unit = {}
    var onPartyLeave: () -> Unit = {}
    var onPartyEnd: () -> Unit = {}
    var onPartyRemove: (String) -> Unit = {}
    var onPartyHostOnly: (Boolean) -> Unit = {}
    var onPartySharing: (Boolean) -> Unit = {}
    var onPartyCatchUp: () -> Unit = {}
    var onOpenExternal: () -> Unit = {}
    var onExpandSources: () -> Unit = {}
    var onContinueEnd: () -> Unit = {}
    var onReturnDetailsEnd: () -> Unit = {}
    var onBack: () -> Unit = {}
    var onExitPlayer: () -> Unit = {}
    var onExitError: () -> Unit = {}
    var onReturnFocusToContainer: () -> Unit = {}

    private var snap: PlayerHudSnapshot? = null
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val textures = IntArray(48)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val imgs = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()

    private var showEngineConfirm = false
    private var selectedCast: MetaCastMember? = null
    private var ctrlArea = 1 // 0=seek, 1=buttons, 2=skip, 3=postplay
    private var ctrlBtnIdx = 0
    private var postPlayBtn = 0
    private var pauseCastIdx = 0
    private var errorBtnIdx = 0
    private var endBtnIdx = 0
    private var drawerSel = 0
    private var drawerSubMode = 0 // for sources/episodes: 0=list, 1=chips
    private var drawerChipIdx = 0
    private var modalSel = 0
    private var delayBtn = 0 // 0=slider, 1=reset, 2=sync
    private var pressed = false
    private var held = false
    private var wasInteractive = false

    private var lastBgUrl: String? = null
    private var lastLoadSig = ""
    private var lastFullSig = ""
    private var lastHudLeftSig = ""
    private var lastHudRightSig = ""
    private var lastTopSig = ""
    private var lastCenterSig = ""
    private var lastInfoSig = ""
    private var lastSeekSig = ""
    private var lastBtnsSig = ""
    private var lastSkipSig = ""
    private var lastPostSig = ""
    private var lastDrawerHdrSig = ""
    private var lastDrawerRows = arrayOfNulls<String>(8)
    private var lastModalHdrSig = ""
    private var lastModalRows = arrayOfNulls<String>(8)
    private var lastFlags = 0

    init {
        Fonts.load(context)
        force720p()
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = false
        isFocusableInTouchMode = false
    }

    override fun onDetachedFromWindow() { scope.cancel(); super.onDetachedFromWindow() }

    fun onReenter() {
        lastLoadSig = ""; lastFullSig = ""; lastHudLeftSig = ""; lastHudRightSig = ""
        lastTopSig = ""; lastCenterSig = ""; lastInfoSig = ""; lastSeekSig = ""
        lastBtnsSig = ""; lastSkipSig = ""; lastPostSig = ""; lastDrawerHdrSig = ""
        lastModalHdrSig = ""; lastDrawerRows.fill(null); lastModalRows.fill(null)
        requestRender()
        queueEvent { draw() }
    }

    private fun isInteractive(s: PlayerHudSnapshot): Boolean {
        val ui = s.ui
        if (s.postPlayRecVisible) return false
        return ui.error != null || s.shouldConfirmEnd || (ui.showLoadingOverlay && ui.loadingIssueReportVisible) ||
            ui.showPauseOverlay || ui.showStreamInfoOverlay ||
            ui.showChaptersPanel || ui.showSourcesPanel || ui.showEpisodesPanel ||
            ui.showPartyPanel || ui.showAudioOverlay || ui.showSubtitleOverlay || ui.subtitleSyncPanel != null ||
            ui.showSubtitleStylePanel || ui.showSubtitleDelayOverlay || ui.showSubtitleTimingDialog ||
            ui.showSpeedDialog || ui.showDiscTitlesDialog || showEngineConfirm ||
            s.controlsVisible || s.postPlayMode != null ||
            (ui.activeSkipInterval != null && !ui.skipIntervalDismissed)
    }

    private fun hasAnyVisual(s: PlayerHudSnapshot): Boolean {
        val ui = s.ui
        if (s.postPlayRecVisible) return false
        return isInteractive(s) || ui.showLoadingOverlay || ui.showEpisodeAutoPlayLoadingOverlay ||
            ui.isBuffering || s.seekVisible || ui.showAspectRatioIndicator ||
            ui.showStreamSourceIndicator || ui.showPlayerEngineSwitchInfo ||
            ui.showParentalGuide || ui.showDisplayModeInfo ||
            (ui.playerStatsHudEnabled && ui.playerStatsHudButtonAvailable) ||
            (ui.isTorrentStream && ui.showTorrentStats && !ui.hideTorrentStats) ||
            (ui.osdClockEnabled && s.controlsVisible) ||
            !s.partyStatusText.isNullOrBlank()
    }

    fun submit(next: PlayerHudSnapshot) {
        val prevUi = snap?.ui
        snap = next
        if (prevUi?.showChaptersPanel != next.ui.showChaptersPanel && next.ui.showChaptersPanel) {
            drawerSel = PlayerChapters.indexAt(next.ui.chapters, next.timeline.currentPosition).coerceAtLeast(0)
            drawerSubMode = 0
        }
        if ((prevUi?.showSourcesPanel != next.ui.showSourcesPanel && next.ui.showSourcesPanel) ||
            (prevUi?.showEpisodesPanel != next.ui.showEpisodesPanel && next.ui.showEpisodesPanel) ||
            (prevUi?.showAudioOverlay != next.ui.showAudioOverlay && next.ui.showAudioOverlay) ||
            (prevUi?.showSubtitleOverlay != next.ui.showSubtitleOverlay && next.ui.showSubtitleOverlay) ||
            (prevUi?.subtitleSyncPanel != next.ui.subtitleSyncPanel && next.ui.subtitleSyncPanel != null) ||
            (prevUi?.showPartyPanel != next.ui.showPartyPanel && next.ui.showPartyPanel)
        ) {
            drawerSel = 0; drawerSubMode = 0; drawerChipIdx = 0
        }
        if ((prevUi?.showSubtitleStylePanel != next.ui.showSubtitleStylePanel && next.ui.showSubtitleStylePanel) ||
            (prevUi?.showSubtitleTimingDialog != next.ui.showSubtitleTimingDialog && next.ui.showSubtitleTimingDialog) ||
            (prevUi?.showSpeedDialog != next.ui.showSpeedDialog && next.ui.showSpeedDialog) ||
            (prevUi?.showDiscTitlesDialog != next.ui.showDiscTitlesDialog && next.ui.showDiscTitlesDialog)
        ) {
            modalSel = 0
        }
        if (prevUi?.showSubtitleDelayOverlay != next.ui.showSubtitleDelayOverlay && next.ui.showSubtitleDelayOverlay) delayBtn = 0
        if (prevUi?.showControls != next.controlsVisible && next.controlsVisible) {
            ctrlArea = 1; ctrlBtnIdx = 0
        }

        val showAny = hasAnyVisual(next)
        val wantInteractive = isInteractive(next)
        if (!showAny) {
            if (visibility != View.GONE) visibility = View.GONE
            if (wasInteractive) {
                wasInteractive = false
                isFocusable = false; isFocusableInTouchMode = false
                onReturnFocusToContainer()
            }
            return
        }
        if (visibility != View.VISIBLE) visibility = View.VISIBLE
        if (wantInteractive) {
            wasInteractive = true
            isFocusable = true; isFocusableInTouchMode = true
            post { requestFocus() }
        } else if (wasInteractive) {
            wasInteractive = false
            isFocusable = false; isFocusableInTouchMode = false
            clearFocus()
            onReturnFocusToContainer()
        }
        queueEvent { draw() }
    }

    private fun upload(slot: Int, b: Bitmap, recycle: Boolean = true) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        if (recycle) b.recycle()
        Native.pageTex(slot, textures[slot])
        requestRender()
    }

    private fun fetchBmp(url: String?, w: Int, h: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        val k = "$url@${w}x$h"
        imgs[k]?.let { return it }
        if (loading.add(k)) scope.launch(Dispatchers.IO) {
            val bmp = RustBitmapCache.fetch(context, url, w, h) ?: return@launch
            queueEvent { loading.remove(k); imgs[k] = bmp; draw() }
        }
        return null
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun controlButtons(s: PlayerHudSnapshot): List<CtrlBtn> {
        val ui = s.ui
        val isLive = s.timeline.isLive
        val hasEp = ui.currentSeason != null && ui.currentEpisode != null
        val hasSub = ui.subtitleTracks.isNotEmpty() || ui.addonSubtitles.isNotEmpty()
        val hasAudio = ui.audioTracks.isNotEmpty()
        val canPause = ui.isPlaying || ui.isExoBufferingWithPlayIntent
        val showNext = ui.nextEpisode?.hasAired == true &&
            (ui.postPlayMode as? PostPlayMode.AutoPlay)?.let { !it.searching && it.countdownSec == null } != false
        return buildList {
            add(CtrlBtn("play", context.getString(if (canPause) R.string.cd_pause else R.string.cd_play), if (canPause) "pause" else "play", false, { onEvent(PlayerEvent.OnPlayPause) }))
            if (showNext) add(CtrlBtn("next", context.getString(R.string.next_episode_label), "next", false, { onEvent(PlayerEvent.OnPlayNextEpisode) }))
            if (hasSub) add(CtrlBtn("sub", context.getString(R.string.cd_subtitles), "sub", ui.selectedSubtitleTrackIndex >= 0 || ui.selectedAddonSubtitle != null, { onEvent(PlayerEvent.OnShowSubtitleOverlay) }, { onEvent(PlayerEvent.OnToggleSubtitles) }))
            if (hasAudio) add(CtrlBtn("aud", context.getString(R.string.cd_audio_tracks), "audio", false, { onEvent(PlayerEvent.OnShowAudioOverlay) }))
            add(CtrlBtn("src", context.getString(R.string.cd_sources), "sources", false, { onEvent(PlayerEvent.OnShowSourcesPanel) }))
            if (ui.discTitles.size > 1 && ui.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER) add(CtrlBtn("disc", context.getString(R.string.player_disc_titles), "disc", false, { onEvent(PlayerEvent.OnShowDiscTitles) }))
            if (hasEp) add(CtrlBtn("ep", context.getString(R.string.cd_episodes), "episodes", false, { onEvent(PlayerEvent.OnShowEpisodesPanel) }))
            if (s.partySupported) add(CtrlBtn("party", context.getString(R.string.party_title), "party", s.partyActive, onShowParty))
            if (ui.showMoreDialog) {
                add(CtrlBtn("spd", context.getString(R.string.cd_playback_speed), "speed", ui.playbackSpeed != 1f, { onEvent(PlayerEvent.OnShowSpeedDialog) }))
                add(CtrlBtn("asp", context.getString(R.string.cd_aspect_ratio), "aspect", false, { onEvent(PlayerEvent.OnToggleAspectRatio) }))
                add(CtrlBtn("eng", context.getString(R.string.cd_switch_player_engine), "engine", false, { showEngineConfirm = true; queueEvent { draw() } }))
                add(CtrlBtn("info", context.getString(R.string.cd_stream_info), "info", false, { onEvent(PlayerEvent.OnShowStreamInfo) }))
                if (ui.playbackIssueReportsEnabled) add(CtrlBtn("rep", context.getString(R.string.player_report_issue), "report", s.reportCodeVisible, { onEvent(PlayerEvent.OnReportPlaybackIssue) }))
            }
            add(CtrlBtn("more", context.getString(if (ui.showMoreDialog) R.string.cd_close_more_actions else R.string.cd_more_actions), if (ui.showMoreDialog) "less" else "more", false, {
                onEvent(if (ui.showMoreDialog) PlayerEvent.OnDismissMoreDialog else PlayerEvent.OnShowMoreDialog)
            }))
        }
    }

    private fun drawCtrlIcon(c: Canvas, icon: String, cx: Float, cy: Float, fg: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; style = Paint.Style.STROKE; strokeWidth = 3.2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; style = Paint.Style.FILL }
        when (icon) {
            "play" -> c.drawPath(Path().apply { moveTo(cx - 8f, cy - 11f); lineTo(cx + 11f, cy); lineTo(cx - 8f, cy + 11f); close() }, fp)
            "pause" -> { c.drawRect(cx - 9f, cy - 10f, cx - 3f, cy + 10f, fp); c.drawRect(cx + 3f, cy - 10f, cx + 9f, cy + 10f, fp) }
            "next" -> { c.drawPath(Path().apply { moveTo(cx - 10f, cy - 10f); lineTo(cx + 4f, cy); lineTo(cx - 10f, cy + 10f); close() }, fp); c.drawRect(cx + 6f, cy - 10f, cx + 10f, cy + 10f, fp) }
            "sub" -> { c.drawRoundRect(RectF(cx - 13f, cy - 9f, cx + 13f, cy + 9f), 4f, 4f, p); c.drawLine(cx - 8f, cy + 2f, cx - 1f, cy + 2f, p); c.drawLine(cx + 2f, cy + 2f, cx + 8f, cy + 2f, p) }
            "audio" -> { c.drawPath(Path().apply { moveTo(cx - 11f, cy - 4f); lineTo(cx - 5f, cy - 4f); lineTo(cx + 2f, cy - 10f); lineTo(cx + 2f, cy + 10f); lineTo(cx - 5f, cy + 4f); lineTo(cx - 11f, cy + 4f); close() }, fp); c.drawArc(RectF(cx + 1f, cy - 7f, cx + 11f, cy + 7f), -55f, 110f, false, p) }
            "chapters" -> { for (dy in floatArrayOf(-7f, 0f, 7f)) { c.drawCircle(cx - 9f, cy + dy, 2f, fp); c.drawLine(cx - 3f, cy + dy, cx + 11f, cy + dy, p) } }
            "sources", "engine" -> { c.drawLine(cx - 10f, cy - 5f, cx + 10f, cy - 5f, p); c.drawLine(cx + 5f, cy - 10f, cx + 10f, cy - 5f, p); c.drawLine(cx + 10f, cy + 5f, cx - 10f, cy + 5f, p); c.drawLine(cx - 5f, cy + 10f, cx - 10f, cy + 5f, p) }
            "episodes" -> { c.drawRoundRect(RectF(cx - 11f, cy - 9f, cx + 11f, cy + 9f), 3f, 3f, p); c.drawLine(cx - 5f, cy - 2f, cx + 5f, cy - 2f, p); c.drawLine(cx - 5f, cy + 3f, cx + 5f, cy + 3f, p) }
            "disc" -> { c.drawCircle(cx, cy, 11f, p); c.drawCircle(cx, cy, 3f, fp) }
            "party" -> { c.drawCircle(cx - 4f, cy - 3f, 4f, p); c.drawCircle(cx + 5f, cy - 3f, 3.5f, p); c.drawArc(RectF(cx - 12f, cy + 2f, cx + 4f, cy + 14f), 180f, 180f, false, p) }
            "speed" -> { c.drawArc(RectF(cx - 11f, cy - 9f, cx + 11f, cy + 13f), 180f, 180f, false, p); c.drawLine(cx, cy + 3f, cx + 6f, cy - 5f, p) }
            "aspect" -> { c.drawRoundRect(RectF(cx - 12f, cy - 8f, cx + 12f, cy + 8f), 2f, 2f, p) }
            "external" -> { c.drawRect(cx - 10f, cy - 6f, cx + 4f, cy + 10f, p); c.drawLine(cx, cy, cx + 10f, cy - 10f, p); c.drawLine(cx + 4f, cy - 10f, cx + 10f, cy - 10f, p); c.drawLine(cx + 10f, cy - 10f, cx + 10f, cy - 4f, p) }
            "info" -> { c.drawCircle(cx, cy, 11f, p); c.drawLine(cx, cy - 1f, cx, cy + 6f, p); c.drawCircle(cx, cy - 5.5f, 1.5f, fp) }
            "report" -> { c.drawCircle(cx, cy, 10f, p); c.drawLine(cx, cy - 5f, cx, cy + 1f, p); c.drawCircle(cx, cy + 5f, 1.5f, fp) }
            "less" -> { c.drawLine(cx + 3f, cy - 6f, cx - 4f, cy, p); c.drawLine(cx - 4f, cy, cx + 3f, cy + 6f, p) }
            else -> { c.drawLine(cx - 3f, cy - 6f, cx + 4f, cy, p); c.drawLine(cx + 4f, cy, cx - 3f, cy + 6f, p) }
        }
    }

    private fun drawerSpec(s: PlayerHudSnapshot): Triple<String, List<Pair<String, Boolean>>, List<DrawerRow>> {
        val ui = s.ui
        return when {
            ui.showPartyPanel -> {
                val party = s.partyState.party
                val rows = if (party == null) {
                    buildList {
                        if (s.partySupported && s.partyCanStart) {
                            add(DrawerRow("Watch Party Başlat", "Oda oluştur ve arkadaşlarını davet et", "▶", onClick = onPartyStart))
                        } else {
                            add(DrawerRow("Watch Party Kullanılamıyor", if (!s.partySupported) "Desteklenmiyor" else "Hesap girişi gerekli", onClick = {}))
                        }
                        add(DrawerRow(context.getString(R.string.episodes_panel_close), onClick = { onEvent(PlayerEvent.OnDismissPartyPanel) }))
                    }
                } else {
                    buildList {
                        add(DrawerRow("Oda Kodu: ${formatPartyCode(party.code)}", "${party.members.size}/${party.maxMembers} kişi · ${if (party.connected) "Bağlı" else "Yeniden bağlanıyor"}", onClick = {}))
                        if (ui.partyBehind) {
                            add(DrawerRow("Odaya Yetiş (Catch Up)", "Partinin mevcut zamanına atla", "⏭", onClick = onPartyCatchUp))
                        }
                        if (s.partyCanShare && party.isHost) {
                            add(DrawerRow("İzlenen Yayını Paylaş", "Mevcut kaynağı odayla senkronla", onClick = onPartySwitch))
                        }
                        if (party.media.key != s.partyMedia?.key) {
                            add(DrawerRow("Oda Medyasına Geç", party.media.displayTitle(), "▶", onClick = { onPartyWatch(party.media) }))
                        }
                        if (party.isHost) {
                            add(DrawerRow("Sadece Host Kontrolü", "Katılımcı kontrolünü kapat/aç", "⚙", onClick = { onPartyHostOnly(true) }))
                            add(DrawerRow("Herkes Kontrol Etsin", "Tüm üyeler oynatmayı kontrol etsin", "⚙", onClick = { onPartyHostOnly(false) }))
                            add(DrawerRow("Odayı Sonlandır", "Watch Party oturumunu kapat", "✕", onClick = onPartyEnd))
                        } else {
                            add(DrawerRow("Odadan Ayrıl", "", "✕", onClick = onPartyLeave))
                        }
                        party.members.forEach { m ->
                            val isMe = m.memberId == party.memberId
                            add(DrawerRow(m.displayName + if (isMe) " (Sen)" else "", if (party.isHost && !isMe) "Çıkarmak için OK" else "Üye", onClick = {
                                if (party.isHost && !isMe) onPartyRemove(m.memberId)
                            }))
                        }
                    }
                }
                Triple(context.getString(R.string.party_title), emptyList(), rows)
            }
            ui.showChaptersPanel -> {
                val cur = PlayerChapters.indexAt(ui.chapters, s.timeline.currentPosition)
                val rows = ui.chapters.mapIndexed { idx, ch ->
                    val endMs = ui.chapters.getOrNull(idx + 1)?.startMs ?: s.timeline.duration
                    val prog = if (idx == cur && endMs > ch.startMs) ((s.timeline.currentPosition - ch.startMs).toFloat() / (endMs - ch.startMs)).coerceIn(0f, 1f) else -1f
                    DrawerRow(
                        title = ch.title ?: context.getString(R.string.player_chapter_number, idx + 1),
                        sub = if (idx == cur && endMs > ch.startMs) context.getString(R.string.player_chapter_remaining, formatTime((endMs - s.timeline.currentPosition).coerceAtLeast(0L))) else "",
                        right = formatTime(ch.startMs),
                        progress = prog,
                        selected = idx == cur,
                        onClick = { onEvent(PlayerEvent.OnSelectChapter(idx)) }
                    )
                }
                Triple(context.getString(R.string.player_chapters_title, ui.chapters.size), emptyList(), rows)
            }
            ui.showSourcesPanel -> {
                val chips = buildList {
                    add("↻" to false)
                    add(context.getString(R.string.library_type_all) to (ui.sourceSelectedAddonFilter == null))
                    ui.sourceAvailableAddons.forEach { n -> add(n to (ui.sourceSelectedAddonFilter == n)) }
                }
                val rows = ui.sourceFilteredStreams.mapIndexed { idx, st ->
                    val sz = st.behaviorHints?.videoSize?.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }.orEmpty()
                    val cur = st.url == ui.currentStreamUrl || (!s.currentFilename.isNullOrBlank() && st.behaviorHints?.filename == s.currentFilename)
                    DrawerRow(
                        title = st.getDisplayNameOrNull() ?: context.getString(R.string.stream_unknown),
                        sub = st.getDisplayDescription().orEmpty().replace('\n', ' '),
                        right = sz,
                        badge = st.addonName,
                        selected = cur,
                        onClick = { onEvent(PlayerEvent.OnSourceStreamSelected(st)) }
                    )
                }.ifEmpty {
                    val msg = when {
                        ui.isLoadingSourceStreams -> context.getString(R.string.stream_finding_source)
                        else -> context.getString(R.string.stream_no_streams)
                    }
                    listOf(DrawerRow(msg, onClick = { onEvent(PlayerEvent.OnReloadSourceStreams) }))
                }
                Triple(context.getString(R.string.cd_sources), chips, rows)
            }
            ui.showEpisodesPanel -> {
                if (ui.showEpisodeStreams) {
                    val chips = buildList {
                        add("‹" to false)
                        add("↻" to false)
                        add(context.getString(R.string.library_type_all) to (ui.episodeSelectedAddonFilter == null))
                        ui.episodeAvailableAddons.forEach { n -> add(n to (ui.episodeSelectedAddonFilter == n)) }
                    }
                    val hdr = "S${ui.episodeStreamsSeason ?: 1}:E${ui.episodeStreamsEpisode ?: 1} · ${ui.episodeStreamsTitle.orEmpty()}"
                    val rows = ui.episodeFilteredStreams.map { st ->
                        val sz = st.behaviorHints?.videoSize?.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }.orEmpty()
                        DrawerRow(
                            title = st.getDisplayNameOrNull() ?: context.getString(R.string.stream_unknown),
                            sub = st.getDisplayDescription().orEmpty().replace('\n', ' '),
                            right = sz,
                            badge = st.addonName,
                            onClick = { onEvent(PlayerEvent.OnEpisodeStreamSelected(st)) }
                        )
                    }.ifEmpty {
                        listOf(DrawerRow(if (ui.isLoadingEpisodeStreams) context.getString(R.string.stream_finding_source) else (ui.episodeStreamsError ?: context.getString(R.string.stream_no_streams)), onClick = { onEvent(PlayerEvent.OnReloadEpisodeStreams) }))
                    }
                    Triple(hdr, chips, rows)
                } else {
                    val chips = ui.episodesAvailableSeasons.map { sNum ->
                        val lbl = if (sNum == 0) context.getString(R.string.episodes_specials) else context.getString(R.string.episodes_season, sNum)
                        lbl to (sNum == ui.episodesSelectedSeason)
                    }
                    val rows = ui.episodes.map { ep ->
                        val key = ep.season to ep.episode
                        val wp = ui.episodeWatchProgressMap[key]
                        val watched = ui.watchedEpisodeKeys.contains(key) || wp?.isCompleted() == true
                        val cur = ep.season == ui.currentSeason && ep.episode == ui.currentEpisode
                        val frac = wp?.let { (it.progressPercent?.div(100f) ?: if (it.duration > 0L) it.position.toFloat() / it.duration else 0f).coerceIn(0f, 1f) } ?: -1f
                        DrawerRow(
                            title = "${ep.episode ?: 0}. ${ep.title.localizeEpisodeTitle(context)}",
                            sub = ep.released.orEmpty().take(10),
                            right = if (watched) "✓" else "",
                            badge = if (cur) "▶" else "",
                            progress = if (watched) -1f else frac,
                            selected = cur,
                            thumbUrl = ep.thumbnail,
                            onClick = { onEvent(PlayerEvent.OnEpisodeSelected(ep, false)) },
                            onLong = { onEvent(PlayerEvent.OnEpisodeSelected(ep, true)) }
                        )
                    }.ifEmpty {
                        listOf(DrawerRow(if (ui.isLoadingEpisodes) context.getString(R.string.stream_finding_source) else (ui.episodesError ?: context.getString(R.string.stream_no_streams)), onClick = {}))
                    }
                    Triple(context.getString(R.string.cd_episodes), chips, rows)
                }
            }
            ui.showAudioOverlay -> {
                val tracks = ui.serverAudioTracks.ifEmpty { ui.audioTracks }
                val selIdx = ui.serverAudioTracks.firstOrNull { it.isSelected }?.index ?: ui.selectedAudioTrackIndex
                val rows = buildList {
                    tracks.forEach { t ->
                        val lang = t.language?.let(::languageCodeToName) ?: ""
                        val meta = listOfNotNull(lang.takeIf { it.isNotBlank() }, t.codec, t.channelCount?.let { "${it}ch" }, t.sampleRate?.let { "${it / 1000}kHz" }).joinToString(" · ")
                        add(DrawerRow(t.name, meta, if (t.index == selIdx) "✓" else "", selected = t.index == selIdx, onClick = { onEvent(PlayerEvent.OnSelectAudioTrack(t.index)) }))
                    }
                    add(DrawerRow(
                        title = "Audio Delay",
                        sub = "Left / Right: ±50ms · OK: Reset",
                        right = "${if (ui.audioDelayMs >= 0) "+" else ""}${ui.audioDelayMs} ms",
                        onClick = { onEvent(PlayerEvent.OnSetAudioDelayMs(0)) },
                        onLeft = { onEvent(PlayerEvent.OnSetAudioDelayMs((ui.audioDelayMs - 50).coerceIn(-5000, 5000))) },
                        onRight = { onEvent(PlayerEvent.OnSetAudioDelayMs((ui.audioDelayMs + 50).coerceIn(-5000, 5000))) }
                    ))
                    if (ui.isAudioAmplificationAvailable) {
                        add(DrawerRow(
                            title = "Audio Amplification",
                            sub = "Left / Right: ±1 dB",
                            right = "+${ui.audioAmplificationDb} dB",
                            onClick = { onEvent(PlayerEvent.OnSetAudioAmplificationDb(0)) },
                            onLeft = { onEvent(PlayerEvent.OnSetAudioAmplificationDb((ui.audioAmplificationDb - 1).coerceIn(0, 15))) },
                            onRight = { onEvent(PlayerEvent.OnSetAudioAmplificationDb((ui.audioAmplificationDb + 1).coerceIn(0, 15))) }
                        ))
                        add(DrawerRow(
                            title = "Persist Amplification",
                            right = if (ui.persistAudioAmplification) "ON" else "OFF",
                            selected = ui.persistAudioAmplification,
                            onClick = { onEvent(PlayerEvent.OnSetPersistAudioAmplification(!ui.persistAudioAmplification)) }
                        ))
                    }
                    if (ui.isCenterMixAvailable) {
                        add(DrawerRow(
                            title = "Center Mix Level",
                            sub = "Left / Right: ±1 dB",
                            right = "${if (ui.centerMixLevelDb >= 0) "+" else ""}${ui.centerMixLevelDb} dB",
                            onClick = { onEvent(PlayerEvent.OnSetCenterMixLevelDb(0)) },
                            onLeft = { onEvent(PlayerEvent.OnSetCenterMixLevelDb((ui.centerMixLevelDb - 1).coerceIn(-12, 12))) },
                            onRight = { onEvent(PlayerEvent.OnSetCenterMixLevelDb((ui.centerMixLevelDb + 1).coerceIn(-12, 12))) }
                        ))
                    }
                    if (ui.isNightModeAvailable) {
                        val nextMode = NightMode.entries[(NightMode.entries.indexOf(ui.nightMode) + 1) % NightMode.entries.size]
                        add(DrawerRow("Night Mode", "", ui.nightMode.name, onClick = { onEvent(PlayerEvent.OnSetNightMode(nextMode)) }))
                    }
                }
                Triple(context.getString(R.string.cd_audio_tracks), emptyList(), rows)
            }
            ui.subtitleSyncPanel != null -> {
                val p = ui.subtitleSyncPanel
                val status = AutoSyncSyncedSubtitle.status.value?.takeIf { it.url == p.subtitleUrl }
                val emb = AutoSyncSyncedSubtitle.embeddedSyncedUrls.value
                val det = AutoSyncSyncedSubtitle.details.value?.takeIf { it.url == p.subtitleUrl && it.via == status?.via }
                val actions = subtitleSyncActions(p, status?.state, status?.via, p.subtitleUrl in emb)
                val rows = buildList {
                    det?.let { info ->
                        val off = info.offsetMsAt(s.timeline.currentPosition)
                        add(DrawerRow(context.getString(R.string.subtitle_sync_stat_offset), "", String.format(Locale.US, "%+d ms", off), onClick = {}))
                    }
                    if (ui.subtitleDelayMs != 0) {
                        add(DrawerRow(context.getString(R.string.subtitle_sync_stat_user_delay), "", String.format(Locale.US, "%+d ms", ui.subtitleDelayMs), onClick = {}))
                    }
                    actions.forEach { act ->
                        val lbl = when (act) {
                            SubtitleSyncAction.FORCE_AUDIO -> context.getString(R.string.subtitle_sync_force_audio)
                            SubtitleSyncAction.USE_EMBEDDED -> context.getString(R.string.subtitle_sync_use_embedded)
                            SubtitleSyncAction.DISABLE -> context.getString(R.string.subtitle_sync_disable)
                            SubtitleSyncAction.ENABLE -> context.getString(R.string.subtitle_sync_enable)
                        }
                        add(DrawerRow(lbl, onClick = { onEvent(PlayerEvent.OnApplySubtitleSyncAction(act)) }))
                    }
                }
                Triple(context.getString(R.string.subtitle_sync_panel_title), emptyList(), rows)
            }
            ui.showSubtitleOverlay -> {
                val internal = ui.serverSubtitleTracks.ifEmpty { ui.subtitleTracks }
                val selInt = if (ui.serverSubtitleTracks.isEmpty()) ui.selectedSubtitleTrackIndex else (ui.serverSubtitleTracks.firstOrNull { it.isSelected }?.index ?: -1)
                val off = selInt < 0 && ui.selectedAddonSubtitle == null
                val rows = buildList {
                    add(DrawerRow(context.getString(R.string.subtitle_none), "", if (off) "✓" else "", selected = off, onClick = { onEvent(PlayerEvent.OnDisableSubtitles) }))
                    add(DrawerRow(context.getString(R.string.subtitle_style_title), "Size ${ui.editableSubtitleStyle.size}%", "›", onClick = { onEvent(PlayerEvent.OnOpenSubtitleStylePanel) }))
                    add(DrawerRow(context.getString(R.string.player_subtitle_delay), String.format(Locale.US, "%+.2fs", ui.subtitleDelayMs / 1000f), "›", onClick = { onEvent(PlayerEvent.OnShowSubtitleDelayOverlay) }))
                    if (ui.selectedAddonSubtitle != null) {
                        add(DrawerRow(context.getString(R.string.subtitle_sync_panel_title), "", "›", onClick = { onEvent(PlayerEvent.OnOpenSubtitleSyncPanel) }))
                    }
                    internal.forEach { t ->
                        val lang = t.language?.let(::languageCodeToName) ?: ""
                        val forced = if (t.isForced) " · ${context.getString(R.string.sub_forced_lang)}" else ""
                        add(DrawerRow(t.name, "$lang$forced".trim(' ', '·'), if (t.index == selInt && ui.selectedAddonSubtitle == null) "✓" else "", badge = context.getString(R.string.subtitle_built_in), selected = t.index == selInt && ui.selectedAddonSubtitle == null, onClick = { onEvent(PlayerEvent.OnSelectSubtitleTrack(t.index)) }))
                    }
                    if (ui.isLoadingAddonSubtitles && ui.addonSubtitles.isEmpty()) {
                        add(DrawerRow(context.getString(R.string.stream_finding_source), onClick = {}))
                    } else {
                        ui.addonSubtitles.forEach { sub ->
                            val sel = ui.selectedAddonSubtitle?.id == sub.id && ui.selectedAddonSubtitle.url == sub.url
                            add(DrawerRow("${sub.getDisplayLanguage()} ${sub.label.orEmpty()}".trim(), sub.addonName, if (sel) "✓" else "", selected = sel, onClick = { onEvent(PlayerEvent.OnSelectAddonSubtitle(sub)) }))
                        }
                    }
                }
                Triple(context.getString(R.string.cd_subtitles), emptyList(), rows)
            }
            else -> Triple("", emptyList(), emptyList())
        }
    }

    private fun modalSpec(s: PlayerHudSnapshot): Pair<String, List<ModalRow>> {
        val ui = s.ui
        return when {
            showEngineConfirm -> {
                val target = context.getString(if (ui.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) R.string.playback_engine_exoplayer else R.string.playback_engine_mvplayer)
                context.getString(R.string.player_engine_switch_title, target) to listOf(
                    ModalRow(context.getString(R.string.action_switch), context.getString(R.string.player_engine_switch_message), selected = true, onClick = {
                        showEngineConfirm = false
                        onEvent(PlayerEvent.OnSwitchInternalPlayerEngine)
                    }),
                    ModalRow(context.getString(R.string.episodes_panel_close), "", onClick = { showEngineConfirm = false; queueEvent { draw() } })
                )
            }
            ui.showSpeedDialog -> {
                context.getString(R.string.player_speed_title) to PLAYBACK_SPEEDS.map { spd ->
                    val lbl = if (spd == 1f) context.getString(R.string.player_speed_normal) else "${spd}x"
                    ModalRow(lbl, if (spd == ui.playbackSpeed) "✓" else "", spd == ui.playbackSpeed, onClick = { onEvent(PlayerEvent.OnSetPlaybackSpeed(spd)) })
                }
            }
            ui.showDiscTitlesDialog -> {
                context.getString(R.string.player_disc_titles) to ui.discTitles.map { dt ->
                    val mins = (dt.durationMs / 60_000L).toInt()
                    val t = context.getString(if (dt.isFeature) R.string.player_disc_title_feature else R.string.player_disc_title_extra, mins)
                    ModalRow(t, "${dt.name.substringBeforeLast('.')} · ${dt.clipCount} clips", dt.name == ui.currentDiscTitle, onClick = { onEvent(PlayerEvent.OnSelectDiscTitle(dt.name)) })
                }
            }
            ui.showSubtitleTimingDialog -> {
                val rawAnchor = ui.subtitleAutoSyncCapturedVideoMs ?: s.timeline.currentPosition
                val anchor = (rawAnchor - ui.subtitleDelayMs).coerceAtLeast(0L)
                val cues = ui.subtitleAutoSyncCues
                val nearIdx = cues.indexOfFirst { it.endTimeMs >= anchor }.let { if (it < 0) maxOf(cues.lastIndex, 0) else it }
                val window = cues.drop(maxOf(nearIdx - 2, 0)).take(7)
                val delayStr = String.format(Locale.US, "%+.2fs", ui.subtitleDelayMs / 1000f)
                val rows = buildList {
                    add(ModalRow("Capture Current Time (${formatTime(s.timeline.currentPosition)})", delayStr, selected = true, onClick = { onEvent(PlayerEvent.OnCaptureSubtitleAutoSyncTime) }))
                    if (ui.subtitleAutoSyncLoading) {
                        add(ModalRow(context.getString(R.string.stream_finding_source), onClick = {}))
                    } else if (!ui.subtitleAutoSyncError.isNullOrBlank()) {
                        add(ModalRow(ui.subtitleAutoSyncError!!, onClick = { onEvent(PlayerEvent.OnReloadSubtitleAutoSyncCues) }))
                    } else {
                        window.forEach { cue ->
                            add(ModalRow(cue.text.replace('\n', ' '), formatTime(cue.startTimeMs), onClick = { onEvent(PlayerEvent.OnApplySubtitleAutoSyncCue(cue.startTimeMs)) }))
                        }
                    }
                }
                context.getString(R.string.player_sync_line) to rows
            }
            ui.showSubtitleStylePanel -> {
                val st = ui.editableSubtitleStyle
                val isMpv = ui.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER
                val canAss = ui.isAssSubtitleSelected && isMpv
                val restricted = ui.isAssSubtitleStyleActive && !(canAss && st.customizeAss)
                val rows = buildList {
                    if (canAss) {
                        add(ModalRow("Customize ASS", if (st.customizeAss) "ON" else "OFF", selected = st.customizeAss, onClick = { onEvent(PlayerEvent.OnSetSubtitleCustomizeAss(!st.customizeAss)) }))
                    }
                    add(ModalRow(context.getString(R.string.subtitle_style_font_size), "${st.size}%", onClick = { onEvent(PlayerEvent.OnSetSubtitleSize(st.size + 10)) }, onLeft = { onEvent(PlayerEvent.OnSetSubtitleSize(st.size - 10)) }, onRight = { onEvent(PlayerEvent.OnSetSubtitleSize(st.size + 10)) }))
                    if (!restricted) {
                        val tcIdx = SubtitleTextColorPresets.indexOfFirst { (it.toArgb() and 0xFFFFFF) == (st.textColor and 0xFFFFFF) }.coerceAtLeast(0)
                        val curAlpha = ((st.textColor ushr 24) / 2.55f).toInt().coerceIn(0, 100)
                        add(ModalRow(context.getString(if (ui.isEditingHdrSubtitleStyle) R.string.subtitle_style_text_color_hdr else R.string.subtitle_style_text_color), "$curAlpha%", colorChip = st.textColor, onClick = {
                            val nxt = SubtitleTextColorPresets[(tcIdx + 1) % SubtitleTextColorPresets.size].toArgb()
                            onEvent(PlayerEvent.OnSetSubtitleTextColor((st.textColor and 0xFF000000.toInt()) or (nxt and 0xFFFFFF)))
                        }, onLeft = {
                            val na = (((curAlpha - 10).coerceAtLeast(10) * 2.55f).toInt() shl 24)
                            onEvent(PlayerEvent.OnSetSubtitleTextColor(na or (st.textColor and 0xFFFFFF)))
                        }, onRight = {
                            val na = (((curAlpha + 10).coerceAtMost(100) * 2.55f).toInt() shl 24)
                            onEvent(PlayerEvent.OnSetSubtitleTextColor(na or (st.textColor and 0xFFFFFF)))
                        }))
                        if (ui.isEditingHdrSubtitleStyle) {
                            add(ModalRow(context.getString(R.string.subtitle_style_brightness_hdr), "${st.hdrBrightness}%", onClick = { onEvent(PlayerEvent.OnSetSubtitleHdrBrightness(st.hdrBrightness + 10)) }, onLeft = { onEvent(PlayerEvent.OnSetSubtitleHdrBrightness(st.hdrBrightness - 10)) }, onRight = { onEvent(PlayerEvent.OnSetSubtitleHdrBrightness(st.hdrBrightness + 10)) }))
                        }
                        add(ModalRow("Outline Color", "", colorChip = st.outlineColor, onClick = {
                            val oi = SubtitleOutlineColorPresets.indexOfFirst { it.toArgb() == st.outlineColor }.coerceAtLeast(0)
                            onEvent(PlayerEvent.OnSetSubtitleOutlineColor(SubtitleOutlineColorPresets[(oi + 1) % SubtitleOutlineColorPresets.size].toArgb()))
                        }, onLeft = {
                            val oi = SubtitleOutlineColorPresets.indexOfFirst { it.toArgb() == st.outlineColor }.coerceAtLeast(0)
                            onEvent(PlayerEvent.OnSetSubtitleOutlineColor(SubtitleOutlineColorPresets[(oi + SubtitleOutlineColorPresets.size - 1) % SubtitleOutlineColorPresets.size].toArgb()))
                        }, onRight = {
                            val oi = SubtitleOutlineColorPresets.indexOfFirst { it.toArgb() == st.outlineColor }.coerceAtLeast(0)
                            onEvent(PlayerEvent.OnSetSubtitleOutlineColor(SubtitleOutlineColorPresets[(oi + 1) % SubtitleOutlineColorPresets.size].toArgb()))
                        }))
                        add(ModalRow(context.getString(R.string.subtitle_style_bottom_offset), "${st.verticalOffset}", onClick = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(st.verticalOffset + 5)) }, onLeft = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(st.verticalOffset - 5)) }, onRight = { onEvent(PlayerEvent.OnSetSubtitleVerticalOffset(st.verticalOffset + 5)) }))
                        add(ModalRow(context.getString(R.string.subtitle_style_reset), "", onClick = { onEvent(PlayerEvent.OnResetSubtitleDefaults) }))
                    }
                }
                context.getString(R.string.subtitle_style_title) to rows
            }
            else -> "" to emptyList()
        }
    }

    private fun draw() {
        val s = snap ?: return
        val ui = s.ui
        if (s.postPlayRecVisible) {
            Native.playerHud(0, 0, 0, 0, 0, 0, 1f); requestRender(); return
        }

        var flags = 0
        var dCnt = 0; var dVisSel = 0
        var mCnt = 0; var mVisSel = 0

        val loadingVis = (ui.showLoadingOverlay || ui.showEpisodeAutoPlayLoadingOverlay) && ui.error == null
        if (loadingVis) {
            flags = flags or 1
            val bg = fetchBmp(ui.backdrop, 1280, 720)
            if (bg != null && lastBgUrl != ui.backdrop) { lastBgUrl = ui.backdrop; upload(0, bg, false) }
            val logo = fetchBmp(ui.logo, 480, 180)
            val msg = if (ui.isEpisodeAutoPlaySearching) context.getString(R.string.stream_finding_source) else ui.loadingMessage.orEmpty()
            val prog = ui.loadingProgress?.takeUnless { ui.isEpisodeAutoPlaySearching }
            val lSig = "${ui.title}|$msg|$prog|${logo != null}|${ui.loadingIssueReportVisible}|${ui.playbackIssueReportStatus}"
            if (lSig != lastLoadSig) {
                lastLoadSig = lSig
                val b = Bitmap.createBitmap(1200, 640, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                if (logo != null) {
                    val sc = minOf(480f / logo.width, 180f / logo.height)
                    val lw = logo.width * sc; val lh = logo.height * sc
                    c.drawBitmap(logo, null, RectF(600f - lw / 2, 190f - lh / 2, 600f + lw / 2, 190f + lh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                } else {
                    val tp = paint(50f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER }
                    c.drawText(TextUtils.ellipsize(ui.title, tp, 1100f, TextUtils.TruncateAt.END).toString(), 600f, 200f, tp)
                }
                if (msg.isNotBlank()) {
                    val mp = paint(26f, 0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER }
                    c.drawText(TextUtils.ellipsize(msg, mp, 1100f, TextUtils.TruncateAt.END).toString(), 600f, 360f, mp)
                }
                prog?.let { p ->
                    c.drawRoundRect(RectF(420f, 404f, 780f, 414f), 5f, 5f, Paint().apply { color = 0x33FFFFFF })
                    c.drawRoundRect(RectF(420f, 404f, 420f + 360f * p.coerceIn(0f, 1f), 414f), 5f, 5f, Paint().apply { color = 0xEEFFFFFF.toInt() })
                }
                if (ui.playbackIssueReportsEnabled && ui.loadingIssueReportVisible) {
                    val btnTxt = when (ui.playbackIssueReportStatus) {
                        PlaybackIssueReportStatus.Sending -> context.getString(R.string.player_report_issue_sending_button)
                        PlaybackIssueReportStatus.Sent -> context.getString(R.string.player_report_issue_sent_button)
                        else -> context.getString(R.string.player_report_loading_issue)
                    }
                    c.drawRoundRect(RectF(430f, 468f, 770f, 526f), 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEEFFFFFF.toInt() })
                    c.drawText(btnTxt, 600f, 505f, paint(24f, 0xFF14102A.toInt(), true).apply { textAlign = Paint.Align.CENTER })
                }
                upload(1, b)
            }
            Native.playerHud(flags, 0, 0, 0, 0, 0, ui.playerControlsBrightness); requestRender(); return
        }

        // Fullscreen scrim overlays: Error, EndPrompt, StreamInfo, Pause
        when {
            ui.error != null -> {
                flags = flags or 2
                val eSig = "err|${ui.error}|${ui.canPlayWithoutAudio}|${ui.showSwitchToMpvErrorAction}|${ui.playbackIssueReportStatus}|$errorBtnIdx"
                if (eSig != lastFullSig) {
                    lastFullSig = eSig
                    val b = Bitmap.createBitmap(1780, 1000, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    c.drawText(context.getString(R.string.player_error_title), 890f, 310f, paint(46f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    val sl = StaticLayout.Builder.obtain(ui.error, 0, ui.error.length, paint(26f, 0xCCFFFFFF.toInt()), 1200)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).build()
                    c.save(); c.translate(290f, 360f); sl.draw(c); c.restore()
                    val btns = errorButtons(ui)
                    errorBtnIdx = errorBtnIdx.coerceIn(0, maxOf(btns.lastIndex, 0))
                    val bw = 270f; val gap = 22f; val totalW = btns.size * bw + (btns.size - 1) * gap
                    var bx = 890f - totalW / 2f
                    btns.forEachIndexed { i, (lbl, _) ->
                        val on = i == errorBtnIdx
                        c.drawRoundRect(RectF(bx, 560f, bx + bw, 624f), 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) Color.WHITE else 0x26FFFFFF })
                        c.drawText(TextUtils.ellipsize(lbl, paint(22f), bw - 28f, TextUtils.TruncateAt.END).toString(), bx + bw / 2f, 600f, paint(22f, if (on) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                        bx += bw + gap
                    }
                    upload(10, b)
                    Native.pageTex(11, 0)
                }
            }
            s.shouldConfirmEnd && s.endPromptEpisode != null -> {
                flags = flags or 2
                val ep = s.endPromptEpisode
                val eSig = "end|${ep.videoId}|$endBtnIdx"
                if (eSig != lastFullSig) {
                    lastFullSig = eSig
                    val b = Bitmap.createBitmap(1780, 1000, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    c.drawText(context.getString(R.string.player_next_episode_prompt_title), 890f, 300f, paint(46f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    c.drawText(context.getString(R.string.player_next_episode_prompt_message), 890f, 365f, paint(26f, 0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER })
                    val epLabel = if (ep.isOtherType) ep.title else "${context.getString(R.string.season_episode_format, ep.season, ep.episode)} - ${ep.title}"
                    c.drawText(TextUtils.ellipsize(epLabel, paint(30f, Color.WHITE, true), 1200f, TextUtils.TruncateAt.END).toString(), 890f, 450f, paint(30f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    val btns = listOf(context.getString(R.string.player_next_episode_prompt_yes), context.getString(R.string.player_next_episode_prompt_no))
                    var bx = 890f - 280f
                    btns.forEachIndexed { i, lbl ->
                        val on = i == endBtnIdx
                        c.drawRoundRect(RectF(bx, 540f, bx + 260f, 604f), 32f, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) Color.WHITE else 0x26FFFFFF })
                        c.drawText(lbl, bx + 130f, 580f, paint(24f, if (on) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                        bx += 300f
                    }
                    upload(10, b); Native.pageTex(11, 0)
                }
            }
            ui.showStreamInfoOverlay -> {
                flags = flags or 2
                val d = ui.streamInfoData
                val iSig = "info|${d?.hashCode()}|${ui.playerStatsHudEnabled}|${ui.playerStatsHudButtonAvailable}"
                if (iSig != lastFullSig) {
                    lastFullSig = iSig
                    val b = Bitmap.createBitmap(1780, 1000, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    var y = 120f
                    fun sec(lbl: String, pairs: List<Pair<String, String?>>) {
                        val valid = pairs.mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { k to it } }
                        if (valid.isEmpty()) return
                        c.drawText(lbl.uppercase(), 40f, y, paint(20f, 0xFF8FA4D4.toInt(), true)); y += 36f
                        var x = 40f
                        valid.forEach { (k, v) ->
                            val vp = paint(24f, Color.WHITE, true); val kp = paint(18f, 0xFF9FB0D8.toInt())
                            val w = maxOf(kp.measureText(k), vp.measureText(v)) + 56f
                            if (x + w > 1700f) { x = 40f; y += 68f }
                            c.drawText(k, x, y, kp)
                            c.drawText(TextUtils.ellipsize(v, vp, 700f, TextUtils.TruncateAt.END).toString(), x, y + 28f, vp)
                            x += w.coerceAtMost(740f)
                        }
                        y += 84f
                    }
                    if (d != null) {
                        sec(context.getString(R.string.stream_info_section_source), listOf(
                            "Addon" to d.addonName, "Stream" to d.streamName?.replace('\n', ' '),
                            context.getString(R.string.stream_info_player_engine) to d.playerEngine,
                            context.getString(R.string.stream_info_server) to d.serverPlayback
                        ))
                        sec(context.getString(R.string.stream_info_section_file), listOf(
                            context.getString(R.string.stream_info_filename) to d.filename,
                            context.getString(R.string.stream_info_size) to d.fileSize?.let { Formatter.formatShortFileSize(context, it) }
                        ))
                        sec(context.getString(R.string.stream_info_section_video), listOf(
                            context.getString(R.string.stream_info_codec) to d.videoCodec,
                            context.getString(R.string.stream_info_dolby_vision) to d.videoDolbyVisionInfo,
                            context.getString(R.string.stream_info_resolution) to if (d.videoWidth != null && d.videoHeight != null) formatResolution(d.videoWidth, d.videoHeight) else null,
                            context.getString(R.string.stream_info_frame_rate) to d.videoFrameRate?.let { "%.3f fps".format(it) },
                            context.getString(R.string.stream_info_bitrate) to (d.videoBitrate ?: d.fileBitrate)?.let { "%.1f Mbps".format(it / 1_000_000.0) }
                        ))
                        sec(context.getString(R.string.stream_info_section_audio), listOf(
                            context.getString(R.string.stream_info_codec) to d.audioCodec,
                            context.getString(R.string.stream_info_channels) to d.audioChannels,
                            context.getString(R.string.stream_info_sample_rate) to d.audioSampleRate?.let { "${it / 1000} kHz" },
                            context.getString(R.string.stream_info_language) to d.audioLanguage?.let(::languageCodeToName)
                        ))
                        sec(context.getString(R.string.stream_info_section_subtitle), listOf(
                            context.getString(R.string.stream_info_name) to d.subtitleName,
                            context.getString(R.string.stream_info_codec) to d.subtitleCodec,
                            context.getString(R.string.stream_info_language) to d.subtitleLanguage?.let(::languageCodeToName),
                            context.getString(R.string.stream_info_source) to d.subtitleSource
                        ))
                    }
                    upload(10, b)
                    if (ui.playerStatsHudButtonAvailable) {
                        val hb = Bitmap.createBitmap(430, 80, Bitmap.Config.ARGB_8888)
                        val hc = Canvas(hb)
                        val on = ui.playerStatsHudEnabled
                        hc.drawRoundRect(RectF(10f, 10f, 420f, 70f), 16f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) 0xFF4ADE80.toInt() else Color.WHITE })
                        val lbl = "${context.getString(R.string.stream_info_hud)}: ${context.getString(if (on) R.string.diag_value_on else R.string.diag_value_off)}"
                        hc.drawText(lbl, 215f, 49f, paint(24f, Color.BLACK, true).apply { textAlign = Paint.Align.CENTER })
                        upload(11, hb)
                    } else Native.pageTex(11, 0)
                }
            }
            ui.showPauseOverlay -> {
                flags = flags or 2
                val castList = mergePauseCast(ui.castMembers).take(8)
                val selMember = selectedCast
                val logo = fetchBmp(ui.logo, 420, 120)
                val photo = selMember?.photo?.let { fetchBmp(it, 240, 360) }
                val clockStr = if (!s.timeline.isLive) DateFormat.getTimeFormat(context).format(Date()) else ""
                val pSig = "pause|${ui.title}|${ui.currentEpisodeTitle}|${selMember?.name}|${photo != null}|${logo != null}|$pauseCastIdx|$clockStr"
                if (pSig != lastFullSig) {
                    lastFullSig = pSig
                    val b = Bitmap.createBitmap(1780, 1000, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    if (clockStr.isNotEmpty()) c.drawText(clockStr, 1730f, 64f, paint(46f, Color.WHITE).apply { textAlign = Paint.Align.RIGHT })
                    if (selMember != null) {
                        c.drawText("‹  ${context.getString(R.string.pause_back_to_details)}", 40f, 340f, paint(24f, 0xFFB8C2E0.toInt()))
                        var tx = 40f
                        if (photo != null) {
                            c.drawBitmap(photo, null, RectF(40f, 390f, 240f, 690f), Paint(Paint.FILTER_BITMAP_FLAG))
                            tx = 280f
                        }
                        c.drawText(selMember.name, tx, 450f, paint(44f, Color.WHITE, true))
                        selMember.character?.takeIf { it.isNotBlank() }?.let { ch ->
                            c.drawText(context.getString(R.string.pause_as_character, ch), tx, 504f, paint(26f, 0xFFB8C2E0.toInt()))
                        }
                    } else {
                        var y = 410f
                        c.drawText(context.getString(R.string.pause_you_are_watching), 40f, y, paint(24f, 0xFF9FB0D8.toInt())); y += 44f
                        if (logo != null) {
                            val sc = minOf(420f / logo.width, 110f / logo.height)
                            c.drawBitmap(logo, null, RectF(40f, y, 40f + logo.width * sc, y + logo.height * sc), Paint(Paint.FILTER_BITMAP_FLAG))
                            y += logo.height * sc + 34f
                        } else {
                            c.drawText(TextUtils.ellipsize(ui.title, paint(48f, bold = true), 1400f, TextUtils.TruncateAt.END).toString(), 40f, y + 36f, paint(48f, Color.WHITE, true))
                            y += 66f
                        }
                        val subMeta = buildString {
                            if (ui.currentSeason != null && ui.currentEpisode != null) {
                                if (isNotEmpty()) append(" • ")
                                append(context.getString(R.string.season_episode_format, ui.currentSeason, ui.currentEpisode))
                            }
                        }
                        if (subMeta.isNotEmpty()) { c.drawText(subMeta, 40f, y, paint(25f, 0xFFC5CEE8.toInt())); y += 40f }
                        ui.currentEpisodeTitle?.takeIf { it.isNotBlank() }?.let { epT ->
                            c.drawText(TextUtils.ellipsize(epT.localizeEpisodeTitle(context), paint(30f, bold = true), 1400f, TextUtils.TruncateAt.END).toString(), 40f, y, paint(30f, Color.WHITE, true))
                            y += 42f
                        }
                        ui.description?.takeIf { it.isNotBlank() }?.let { desc ->
                            val sl = StaticLayout.Builder.obtain(desc.cleanHtml(), 0, desc.cleanHtml().length, paint(24f, 0xFFD2DAF0.toInt()), 1300)
                                .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build()
                            c.save(); c.translate(40f, y); sl.draw(c); c.restore()
                            y += sl.height + 32f
                        }
                        if (castList.isNotEmpty()) {
                            c.drawText(context.getString(R.string.pause_cast_label), 40f, y, paint(21f, 0xFF9FB0D8.toInt())); y += 20f
                            var cx = 40f
                            castList.forEachIndexed { idx, m ->
                                val cp = paint(22f, Color.WHITE, idx == pauseCastIdx)
                                val cw = cp.measureText(m.name) + 36f
                                if (cx + cw < 1720f) {
                                    val on = idx == pauseCastIdx
                                    c.drawRoundRect(RectF(cx, y, cx + cw, y + 48f), 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) Color.WHITE else 0x22FFFFFF })
                                    c.drawText(m.name, cx + 18f, y + 32f, paint(22f, if (on) Color.BLACK else Color.WHITE, on))
                                    cx += cw + 14f
                                }
                            }
                        }
                    }
                    upload(10, b); Native.pageTex(11, 0)
                }
            }
        }

        // Telemetry top-left & top-right
        val showDebugHud = ui.playerStatsHudEnabled && ui.playerStatsHudButtonAvailable
        val showParental = ui.showParentalGuide && ui.parentalWarnings.isNotEmpty()
        if (showDebugHud || showParental) {
            flags = flags or 128
            val lSig = "$showDebugHud|${s.debugLine}|$showParental|${ui.parentalWarnings.size}"
            if (lSig != lastHudLeftSig) {
                lastHudLeftSig = lSig
                val b = Bitmap.createBitmap(660, 520, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                if (showDebugHud && s.debugLine != null) {
                    val lines = s.debugLine.split('\n')
                    val boxH = 26f + lines.size * 28f
                    c.drawRoundRect(RectF(0f, 0f, 520f, boxH), 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC060A18.toInt() })
                    lines.forEachIndexed { i, ln -> c.drawText(ln, 16f, 32f + i * 28f, paint(20f, Color.WHITE)) }
                } else if (showParental) {
                    c.drawRoundRect(RectF(0f, 0f, 4f, ui.parentalWarnings.size * 34f), 2f, 2f, Paint().apply { color = 0xFF60A5FA.toInt() })
                    ui.parentalWarnings.forEachIndexed { i, w ->
                        c.drawText("${w.label} · ${w.severity}", 18f, 24f + i * 34f, paint(20f, 0xEEFFFFFF.toInt(), true))
                    }
                }
                upload(2, b)
            }
        }
        val showClock = s.controlsVisible && ui.osdClockEnabled && !ui.showPauseOverlay
        val showTorrent = ui.isTorrentStream && ui.showTorrentStats && !ui.hideTorrentStats
        val showDisp = ui.showDisplayModeInfo && ui.displayModeInfo != null
        if (showClock || showTorrent || showDisp) {
            flags = flags or 128
            val now = System.currentTimeMillis()
            val fmt = DateFormat.getTimeFormat(context)
            val spd = ui.playbackSpeed.takeIf { it > 0f } ?: 1f
            val rem = ceil(((s.timeline.duration - s.timeline.currentPosition).coerceAtLeast(0L)) / spd.toDouble()).toLong()
            val clk = if (showClock) {
                val end = if (s.timeline.duration > 0L && !s.timeline.isLive) context.getString(R.string.player_ends_at, fmt.format(Date(now + rem))) else ""
                "${fmt.format(Date(now))}|$end"
            } else ""
            val tor = if (showTorrent) "P2P ↓${Formatter.formatShortFileSize(context, ui.torrentDownloadSpeed)}/s ↑${Formatter.formatShortFileSize(context, ui.torrentUploadSpeed)}/s|${context.getString(R.string.player_torrent_stats, ui.torrentPeers, ui.torrentSeeds, (ui.torrentTotalProgress * 100).toInt())}" else ""
            val dm = ui.displayModeInfo?.let { "${it.width}x${it.height} @ ${"%.2f".format(it.refreshRate)}Hz" }.orEmpty()
            val rSig = "$clk|$tor|$dm"
            if (rSig != lastHudRightSig) {
                lastHudRightSig = rSig
                val b = Bitmap.createBitmap(532, 260, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                var y = 0f
                if (showClock) {
                    val parts = clk.split('|')
                    c.drawText(parts[0], 520f, 34f, paint(28f, Color.WHITE, true).apply { textAlign = Paint.Align.RIGHT })
                    if (parts[1].isNotEmpty()) c.drawText(parts[1], 520f, 62f, paint(19f, 0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.RIGHT })
                    y = 82f
                }
                if (showTorrent) {
                    val parts = tor.split('|')
                    c.drawRoundRect(RectF(140f, y, 524f, y + 66f), 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() })
                    c.drawText(parts[0], 508f, y + 27f, paint(19f, 0xFF4ADE80.toInt(), true).apply { textAlign = Paint.Align.RIGHT })
                    c.drawText(parts[1], 508f, y + 52f, paint(17f, 0xBBFFFFFF.toInt()).apply { textAlign = Paint.Align.RIGHT })
                    y += 78f
                }
                if (showDisp) {
                    c.drawRoundRect(RectF(210f, y, 524f, y + 48f), 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() })
                    c.drawText(dm, 508f, y + 32f, paint(20f, Color.WHITE, true).apply { textAlign = Paint.Align.RIGHT })
                }
                upload(3, b)
            }
        }

        // Top-center: SubtitleDelay OR Indicators / Party
        val showTopCenter = ui.showSubtitleDelayOverlay || ui.showAspectRatioIndicator || ui.showStreamSourceIndicator || !s.partyStatusText.isNullOrBlank()
        if (showTopCenter) {
            flags = flags or 64
            val tSig = "${ui.showSubtitleDelayOverlay}|${ui.subtitleDelayMs}|$delayBtn|${ui.showAspectRatioIndicator}|${ui.aspectRatioIndicatorText}|${ui.showStreamSourceIndicator}|${ui.streamSourceIndicatorText}|${s.partyStatusText}"
            if (tSig != lastTopSig) {
                lastTopSig = tSig
                val b = Bitmap.createBitmap(1160, 260, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                if (ui.showSubtitleDelayOverlay) {
                    c.drawRoundRect(RectF(160f, 10f, 1000f, 224f), 26f, 26f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDA0C1020.toInt() })
                    c.drawText(context.getString(R.string.player_subtitle_delay), 200f, 58f, paint(28f, Color.WHITE, true))
                    c.drawText(String.format(Locale.US, "%+.3fs", ui.subtitleDelayMs / 1000f), 960f, 58f, paint(28f, Color.WHITE, true).apply { textAlign = Paint.Align.RIGHT })
                    val frac = ((ui.subtitleDelayMs - SUBTITLE_DELAY_MIN_MS).toFloat() / (SUBTITLE_DELAY_MAX_MS - SUBTITLE_DELAY_MIN_MS)).coerceIn(0f, 1f)
                    c.drawRoundRect(RectF(200f, 102f, 960f, 110f), 4f, 4f, Paint().apply { color = 0x33FFFFFF })
                    val tx = 200f + 740f * frac
                    c.drawRoundRect(RectF(tx, 94f, tx + 24f, 118f), 8f, 8f, Paint().apply { color = if (delayBtn == 0) 0xFF4AA3FF.toInt() else Color.WHITE })
                    val b1On = delayBtn == 1; val b2On = delayBtn == 2
                    c.drawRoundRect(RectF(200f, 146f, 565f, 198f), 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (b1On) Color.WHITE else 0x24FFFFFF })
                    c.drawText(context.getString(R.string.subtitle_delay_reset), 382f, 180f, paint(22f, if (b1On) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    c.drawRoundRect(RectF(595f, 146f, 960f, 198f), 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (b2On) Color.WHITE else 0x24FFFFFF })
                    c.drawText(context.getString(R.string.player_sync_line), 777f, 180f, paint(22f, if (b2On) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                } else {
                    val txt = when {
                        ui.showAspectRatioIndicator -> ui.aspectRatioIndicatorText
                        ui.showStreamSourceIndicator -> ui.streamSourceIndicatorText
                        else -> ""
                    }
                    if (txt.isNotBlank()) {
                        val tp = paint(24f, Color.WHITE, true)
                        val pw = (tp.measureText(txt) + 64f).coerceAtMost(1080f)
                        val left = 580f - pw / 2f
                        c.drawRoundRect(RectF(left, 16f, left + pw, 72f), 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC080C1C.toInt() })
                        c.drawText(TextUtils.ellipsize(txt, tp, pw - 36f, TextUtils.TruncateAt.END).toString(), 580f, 52f, tp.apply { textAlign = Paint.Align.CENTER })
                    }
                }
                upload(9, b)
            }
        }

        // Center status: Buffering or Engine Switch
        val showCenter = ui.showPlayerEngineSwitchInfo || (ui.isBuffering && !loadingVis)
        if (showCenter) {
            flags = flags or 256
            val cSig = "${ui.isBuffering}|${ui.torrentBufferingMessage}|${ui.torrentBufferingProgress}|${ui.showPlayerEngineSwitchInfo}|${ui.playerEngineSwitchInfoText}"
            if (cSig != lastCenterSig) {
                lastCenterSig = cSig
                val b = Bitmap.createBitmap(640, 280, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                if (ui.showPlayerEngineSwitchInfo) {
                    c.drawRoundRect(RectF(40f, 60f, 600f, 210f), 22f, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDC080C1C.toInt() })
                    c.drawText(context.getString(R.string.player_engine_switching_title), 320f, 118f, paint(26f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    c.drawText(TextUtils.ellipsize(ui.playerEngineSwitchInfoText, paint(22f), 500f, TextUtils.TruncateAt.END).toString(), 320f, 168f, paint(22f, 0xCCFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER })
                } else {
                    c.drawCircle(320f, 112f, 34f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA080C1C.toInt() })
                    c.drawArc(RectF(294f, 86f, 346f, 138f), 0f, 250f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND })
                    ui.torrentBufferingMessage?.takeIf { ui.isTorrentStream }?.let { msg ->
                        c.drawText(TextUtils.ellipsize(msg, paint(21f), 600f, TextUtils.TruncateAt.END).toString(), 320f, 184f, paint(21f, 0xDDFFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER })
                        if (ui.torrentBufferingProgress > 0f) {
                            c.drawRoundRect(RectF(160f, 204f, 480f, 212f), 4f, 4f, Paint().apply { color = 0x33FFFFFF })
                            c.drawRoundRect(RectF(160f, 204f, 160f + 320f * ui.torrentBufferingProgress.coerceIn(0f, 1f), 212f), 4f, 4f, Paint().apply { color = Color.WHITE })
                        }
                    }
                }
                upload(23, b)
            }
        }

        // Controls / Seek bar
        if (s.controlsVisible || s.seekVisible) {
            if (s.controlsVisible) {
                flags = flags or 4
                val hideTitle = ui.activeSkipInterval != null
                val titleSig = "$hideTitle|${ui.contentName}|${ui.title}|${ui.currentSeason}|${ui.currentEpisode}|${ui.currentEpisodeTitle}|${ui.releaseYear}|${s.badges.size}"
                if (titleSig != lastInfoSig) {
                    lastInfoSig = titleSig
                    val b = Bitmap.createBitmap(1400, 190, Bitmap.Config.ARGB_8888)
                    if (!hideTitle) {
                        val c = Canvas(b)
                        var y = 44f
                        val name = if (ui.currentSeason != null && ui.currentEpisode != null) (ui.contentName ?: ui.title) else ui.title
                        c.drawText(TextUtils.ellipsize(name, paint(40f, bold = true), 1360f, TextUtils.TruncateAt.END).toString(), 0f, y, paint(40f, Color.WHITE, true))
                        y += 42f
                        if (ui.currentSeason != null && ui.currentEpisode != null) {
                            val code = context.getString(R.string.season_episode_format, ui.currentSeason, ui.currentEpisode)
                            val epT = ui.currentEpisodeTitle?.takeIf { it.isNotBlank() }?.localizeEpisodeTitle(context)
                            val line = if (epT != null) "$code • $epT" else code
                            c.drawText(TextUtils.ellipsize(line, paint(25f), 1360f, TextUtils.TruncateAt.END).toString(), 0f, y, paint(25f, 0xE6FFFFFF.toInt()))
                            y += 34f
                        }
                        if (s.badges.isNotEmpty()) {
                            var bx = 0f
                            s.badges.take(8).forEach { bg ->
                                if (bg.name.isNotBlank()) {
                                    val bp = paint(18f, Color.WHITE, true)
                                    val bw = bp.measureText(bg.name) + 20f
                                    c.drawRoundRect(RectF(bx, y - 16f, bx + bw, y + 14f), 7f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF })
                                    c.drawText(bg.name, bx + 10f, y + 6f, bp)
                                    bx += bw + 8f
                                }
                            }
                            y += 32f
                        }
                    }
                    upload(4, b)
                }

                val btns = controlButtons(s)
                ctrlBtnIdx = ctrlBtnIdx.coerceIn(0, maxOf(btns.lastIndex, 0))
                val bSig = "${btns.joinToString { it.id + it.active }}|$ctrlArea|$ctrlBtnIdx|${s.reportCodeVisible}|${ui.playbackIssueReportId}"
                if (bSig != lastBtnsSig) {
                    lastBtnsSig = bSig
                    val b = Bitmap.createBitmap(1792, 102, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    var bx = 8f
                    btns.forEachIndexed { idx, btn ->
                        val focused = ctrlArea == 1 && idx == ctrlBtnIdx
                        val cx = bx + 36f; val cy = 54f
                        if (focused) {
                            c.drawCircle(cx, cy, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
                        } else if (btn.active) {
                            c.drawCircle(cx, cy, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x3360A5FA })
                        }
                        drawCtrlIcon(c, btn.icon, cx, cy, if (focused) Color.BLACK else if (btn.active) 0xFF60A5FA.toInt() else Color.WHITE)
                        if (btn.id == "rep" && s.reportCodeVisible && !ui.playbackIssueReportId.isNullOrBlank()) {
                            c.drawText(ui.playbackIssueReportId, cx, 16f, paint(15f, Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                        }
                        bx += 74f
                    }
                    if (ctrlArea == 1) {
                        val focLbl = btns.getOrNull(ctrlBtnIdx)?.label.orEmpty()
                        if (focLbl.isNotBlank()) c.drawText(focLbl, bx + 18f, 62f, paint(22f, 0xCCFFFFFF.toInt()))
                    }
                    val tStr = if (s.timeline.isLive) context.getString(R.string.player_live_watched, formatTime(s.timeline.watchedDurationMs))
                    else "${formatTime(s.timeline.currentPosition)} / ${formatTime(s.timeline.duration)}"
                    c.drawText(tStr, 1776f, 62f, paint(25f, 0xE6FFFFFF.toInt(), true).apply { textAlign = Paint.Align.RIGHT })
                    upload(6, b)
                }
            } else {
                flags = flags or 8
            }

            // Seek bar (pt[5])
            if (!s.timeline.isLive) {
                val chIdx = if (ui.showChapterTitle) PlayerChapters.indexAt(ui.chapters, s.timeline.currentPosition) else -1
                val skSig = "${s.timeline.currentPosition / 500}|${s.timeline.duration}|${s.timeline.bufferedPosition / 1000}|${ctrlArea == 0}|${s.controlsVisible}|$chIdx|${ui.chapters.size}"
                if (skSig != lastSeekSig) {
                    lastSeekSig = skSig
                    val b = Bitmap.createBitmap(1776, if (s.controlsVisible) 76 else 96, Bitmap.Config.ARGB_8888)
                    val c = Canvas(b)
                    if (chIdx >= 0) {
                        val chTitle = ui.chapters[chIdx].title ?: context.getString(R.string.player_chapter_number, chIdx + 1)
                        c.drawText(TextUtils.ellipsize(chTitle, paint(23f), 1400f, TextUtils.TruncateAt.END).toString(), 0f, 24f, paint(23f, 0xE6FFFFFF.toInt()))
                    }
                    val foc = s.controlsVisible && ctrlArea == 0
                    val by = if (foc) 40f else 44f; val bh = if (foc) 16f else 10f
                    val dur = s.timeline.duration.coerceAtLeast(1L)
                    val frac = (s.timeline.currentPosition.toFloat() / dur).coerceIn(0f, 1f)
                    val bFrac = (s.timeline.bufferedPosition.toFloat() / dur).coerceIn(0f, 1f)
                    c.drawRoundRect(RectF(0f, by, 1776f, by + bh), 5f, 5f, Paint().apply { color = if (foc) 0x70FFFFFF else 0x48FFFFFF })
                    if (bFrac > frac) c.drawRoundRect(RectF(0f, by, 1776f * bFrac, by + bh), 5f, 5f, Paint().apply { color = 0x6660A5FA })
                    c.drawRoundRect(RectF(0f, by, 1776f * frac, by + bh), 5f, 5f, Paint().apply { color = if (foc) Color.WHITE else 0xFF60A5FA.toInt() })
                    ui.chapters.forEach { ch ->
                        val cf = ch.startMs.toFloat() / dur
                        if (cf > 0f && cf < 1f) c.drawRect(1776f * cf - 2f, by, 1776f * cf + 2f, by + bh, Paint().apply { color = 0xAA000000.toInt() })
                    }
                    if (!s.controlsVisible) {
                        val tStr = "${formatTime(s.timeline.currentPosition)} / ${formatTime(s.timeline.duration)}"
                        c.drawText(tStr, 1776f, 88f, paint(23f, 0xE6FFFFFF.toInt(), true).apply { textAlign = Paint.Align.RIGHT })
                    }
                    upload(5, b)
                }
            }
        }

        // Skip Intro button
        val skipVis = ui.activeSkipInterval != null && !ui.skipIntervalDismissed && !ui.showPauseOverlay && !loadingVis
        if (skipVis && ui.activeSkipInterval != null) {
            flags = flags or 16
            val focused = s.controlsVisible && ctrlArea == 2
            val lbl = when (ui.activeSkipInterval.type.trim().lowercase()) {
                "op", "opening", "mixed-op", "intro" -> context.getString(R.string.skip_intro)
                "ed", "ending", "mixed-ed", "outro", "credits" -> context.getString(if (ui.activeSkipTargetsPostCredits) R.string.skip_to_post_credits else R.string.skip_ending)
                "movie-credits" -> context.getString(if (ui.activeSkipTargetsPostCredits) R.string.skip_to_post_credits else R.string.skip_movie_credits)
                "recap" -> context.getString(R.string.skip_recap)
                else -> context.getString(R.string.skip_generic)
            }
            val skSig = "$lbl|$focused"
            if (skSig != lastSkipSig) {
                lastSkipSig = skSig
                val b = Bitmap.createBitmap(420, 88, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                c.drawRoundRect(RectF(4f, 6f, 360f, 78f), 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (focused) Color.WHITE else 0xD8181A24.toInt() })
                c.drawText("⏭  $lbl", 28f, 51f, paint(25f, if (focused) Color.BLACK else Color.WHITE, true))
                upload(7, b)
            }
        }

        // PostPlay Card
        val pp = s.postPlayMode
        if (pp != null) {
            flags = flags or 32
            val ep = pp.nextEpisode
            val th = fetchBmp(ep.thumbnail, 180, 102)
            val ppSig = "${ep.videoId}|${pp.hashCode()}|$focused|$postPlayBtn|${th != null}"
            val focused = (s.controlsVisible && ctrlArea == 3) || !s.controlsVisible
            if (ppSig != lastPostSig) {
                lastPostSig = ppSig
                val b = Bitmap.createBitmap(620, 136, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                c.drawRoundRect(RectF(4f, 4f, 616f, 132f), 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6141620.toInt() })
                if (focused) c.drawRoundRect(RectF(4f, 4f, 616f, 132f), 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f })
                if (th != null) c.drawBitmap(th, null, RectF(18f, 18f, 182f, 118f), Paint(Paint.FILTER_BITMAP_FLAG))
                val tx = if (th != null) 198f else 22f
                val code = if (ep.isOtherType) ep.title else "${context.getString(R.string.season_episode_format, ep.season, ep.episode)} • ${ep.title.localizeEpisodeTitle(context)}"
                when (pp) {
                    is PostPlayMode.AutoPlay -> {
                        c.drawText(context.getString(R.string.next_episode_label), tx, 38f, paint(17f, 0xCCFFFFFF.toInt()))
                        c.drawText(TextUtils.ellipsize(code, paint(22f, bold = true), 390f, TextUtils.TruncateAt.END).toString(), tx, 70f, paint(22f, Color.WHITE, true))
                        val stTxt = when {
                            pp.searching -> context.getString(R.string.next_episode_finding_source)
                            else -> context.getString(if (ep.hasAired) R.string.next_episode_play else R.string.next_episode_unaired)
                        }
                        c.drawText(TextUtils.ellipsize(stTxt, paint(18f), 390f, TextUtils.TruncateAt.END).toString(), tx, 102f, paint(18f, 0xFF9FB0D8.toInt()))
                    }
                    is PostPlayMode.StillWatching -> {
                        c.drawText(context.getString(R.string.still_watching_title), tx, 36f, paint(17f, 0xCCFFFFFF.toInt()))
                        c.drawText(TextUtils.ellipsize(code, paint(21f, bold = true), 390f, TextUtils.TruncateAt.END).toString(), tx, 64f, paint(21f, Color.WHITE, true))
                        val b0 = postPlayBtn == 0; val b1 = postPlayBtn == 1
                        c.drawRoundRect(RectF(tx, 80f, tx + 175f, 118f), 19f, 19f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (b0) Color.WHITE else 0x26FFFFFF })
                        c.drawText(context.getString(R.string.still_watching_continue), tx + 87f, 105f, paint(18f, if (b0) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                        c.drawRoundRect(RectF(tx + 190f, 80f, tx + 350f, 118f), 19f, 19f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (b1) Color.WHITE else 0x26FFFFFF })
                        c.drawText(context.getString(R.string.still_watching_exit), tx + 270f, 105f, paint(18f, if (b1) Color.BLACK else Color.WHITE, true).apply { textAlign = Paint.Align.CENTER })
                    }
                }
                upload(8, b)
            }
        }

        // Right-side Drawer
        val (dTitle, dChips, dRows) = drawerSpec(s)
        if (dTitle.isNotEmpty()) {
            flags = flags or 512
            drawerSel = drawerSel.coerceIn(0, maxOf(dRows.lastIndex, 0))
            if (dChips.isEmpty()) drawerSubMode = 0
            drawerChipIdx = drawerChipIdx.coerceIn(0, maxOf(dChips.lastIndex, 0))

            val hdrSig = "$dTitle|$drawerSubMode|$drawerChipIdx|${dChips.joinToString { it.first + it.second }}"
            if (hdrSig != lastDrawerHdrSig) {
                lastDrawerHdrSig = hdrSig
                val hb = Bitmap.createBitmap(688, 156, Bitmap.Config.ARGB_8888)
                val hc = Canvas(hb)
                hc.drawText(TextUtils.ellipsize(dTitle, paint(34f, bold = true), 660f, TextUtils.TruncateAt.END).toString(), 8f, 44f, paint(34f, Color.WHITE, true))
                var cx = 8f
                dChips.drop(maxOf(drawerChipIdx - 2, 0)).take(6).forEachIndexed { idx, (lbl, act) ->
                    val realIdx = maxOf(drawerChipIdx - 2, 0) + idx
                    val foc = drawerSubMode == 1 && realIdx == drawerChipIdx
                    val cp = paint(20f, Color.WHITE, act || foc)
                    val cw = (cp.measureText(lbl) + 34f).coerceIn(58f, 200f)
                    if (cx + cw < 680f) {
                        hc.drawRoundRect(RectF(cx, 78f, cx + cw, 126f), 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (foc) Color.WHITE else if (act) 0x4460A5FA else 0x22FFFFFF })
                        hc.drawText(TextUtils.ellipsize(lbl, cp, cw - 20f, TextUtils.TruncateAt.END).toString(), cx + cw / 2f, 109f, paint(20f, if (foc) Color.BLACK else Color.WHITE, act || foc).apply { textAlign = Paint.Align.CENTER })
                        cx += cw + 10f
                    }
                }
                upload(12, hb)
            }

            val first = (drawerSel - 3).coerceIn(0, maxOf(dRows.size - 8, 0))
            val vis = dRows.drop(first).take(8)
            dCnt = vis.size
            dVisSel = if (drawerSubMode == 0) (drawerSel - first) else 99
            vis.forEachIndexed { i, row ->
                val th = row.thumbUrl?.let { fetchBmp(it, 128, 72) }
                val rSig = "${row.title}|${row.sub}|${row.right}|${row.badge}|${row.progress}|${row.selected}|${th != null}"
                if (lastDrawerRows[i] != rSig) {
                    lastDrawerRows[i] = rSig
                    val rb = Bitmap.createBitmap(688, 92, Bitmap.Config.ARGB_8888)
                    val rc = Canvas(rb)
                    var tx = 22f
                    if (th != null) {
                        val dest = RectF(14f, 12f, 134f, 80f)
                        val p = Paint(Paint.FILTER_BITMAP_FLAG)
                        if (row.blurThumb) p.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(0.35f, 0.35f, 0.35f, 1f) })
                        rc.drawBitmap(th, null, dest, p)
                        tx = 152f
                    }
                    val rightReserved = if (row.right.isNotBlank()) 130f else 28f
                    val maxW = 688f - tx - rightReserved
                    val titleColor = if (row.selected) 0xFF60A5FA.toInt() else Color.WHITE
                    if (row.sub.isNotBlank()) {
                        rc.drawText(TextUtils.ellipsize(row.title, paint(23f, titleColor, true), maxW, TextUtils.TruncateAt.END).toString(), tx, 38f, paint(23f, titleColor, true))
                        rc.drawText(TextUtils.ellipsize(row.sub, paint(18f, 0xFFB8C2E0.toInt()), maxW, TextUtils.TruncateAt.END).toString(), tx, 67f, paint(18f, 0xFFB8C2E0.toInt()))
                    } else {
                        rc.drawText(TextUtils.ellipsize(row.title, paint(24f, titleColor, true), maxW, TextUtils.TruncateAt.END).toString(), tx, 55f, paint(24f, titleColor, true))
                    }
                    if (row.right.isNotBlank()) {
                        rc.drawText(row.right, 666f, 54f, paint(21f, if (row.selected) 0xFF4ADE80.toInt() else 0xFFE2E8F0.toInt(), true).apply { textAlign = Paint.Align.RIGHT })
                    }
                    if (row.progress >= 0f) {
                        rc.drawRoundRect(RectF(tx, 80f, 666f, 86f), 3f, 3f, Paint().apply { color = 0x33FFFFFF })
                        rc.drawRoundRect(RectF(tx, 80f, tx + (666f - tx) * row.progress, 86f), 3f, 3f, Paint().apply { color = 0xFF60A5FA.toInt() })
                    }
                    upload(13 + i, rb)
                }
            }
        }

        // Top-Center Modal (Speed, DiscTitles, SubtitleStyle, SubtitleTiming, EngineConfirm)
        val (mTitle, mRows) = modalSpec(s)
        if (mTitle.isNotEmpty()) {
            flags = flags or 1024
            modalSel = modalSel.coerceIn(0, maxOf(mRows.lastIndex, 0))
            if (mTitle != lastModalHdrSig) {
                lastModalHdrSig = mTitle
                val hb = Bitmap.createBitmap(976, 140, Bitmap.Config.ARGB_8888)
                Canvas(hb).drawText(TextUtils.ellipsize(mTitle, paint(36f, bold = true), 940f, TextUtils.TruncateAt.END).toString(), 12f, 82f, paint(36f, Color.WHITE, true))
                upload(24, hb)
            }
            val first = (modalSel - 3).coerceIn(0, maxOf(mRows.size - 8, 0))
            val vis = mRows.drop(first).take(8)
            mCnt = vis.size
            mVisSel = modalSel - first
            vis.forEachIndexed { i, row ->
                val rSig = "${row.title}|${row.value}|${row.selected}|${row.colorChip}"
                if (lastModalRows[i] != rSig) {
                    lastModalRows[i] = rSig
                    val rb = Bitmap.createBitmap(976, 72, Bitmap.Config.ARGB_8888)
                    val rc = Canvas(rb)
                    val tColor = if (row.selected) 0xFF60A5FA.toInt() else Color.WHITE
                    rc.drawText(TextUtils.ellipsize(row.title, paint(24f, tColor, true), 680f, TextUtils.TruncateAt.END).toString(), 24f, 45f, paint(24f, tColor, true))
                    row.colorChip?.let { col ->
                        rc.drawCircle(760f, 36f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col or 0xFF000000.toInt() })
                        rc.drawCircle(760f, 36f, 16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2f })
                    }
                    if (row.value.isNotBlank()) {
                        rc.drawText(TextUtils.ellipsize(row.value, paint(22f), 230f, TextUtils.TruncateAt.END).toString(), 948f, 45f, paint(22f, 0xFFE2E8F0.toInt(), true).apply { textAlign = Paint.Align.RIGHT })
                    }
                    upload(25 + i, rb)
                }
            }
        }

        lastFlags = flags
        Native.playerHud(flags, dCnt, dVisSel, mCnt, mVisSel, if (s.controlsVisible) 1 else 0, ui.playerControlsBrightness)
        requestRender()
    }

    private fun errorButtons(ui: PlayerUiState): List<Pair<String, () -> Unit>> = buildList {
        if (ui.canPlayWithoutAudio) add(context.getString(R.string.player_play_without_audio) to { onEvent(PlayerEvent.OnPlayWithoutAudio) })
        if (ui.showSwitchToMpvErrorAction && ui.internalPlayerEngine != InternalPlayerEngine.MVP_PLAYER) add(context.getString(R.string.player_switch_to_mpv) to { onEvent(PlayerEvent.OnSwitchToMpvPlayer) })
        if (ui.playbackIssueReportsEnabled && ui.playbackIssueReportStatus != PlaybackIssueReportStatus.Sent) add(context.getString(R.string.player_report_issue) to { onEvent(PlayerEvent.OnReportPlaybackIssue) })
        add(context.getString(R.string.player_go_back) to onExitError)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        Native.init(); textures.fill(0)
        lastLoadSig = ""; lastFullSig = ""; lastHudLeftSig = ""; lastHudRightSig = ""
        lastTopSig = ""; lastCenterSig = ""; lastInfoSig = ""; lastSeekSig = ""
        lastBtnsSig = ""; lastSkipSig = ""; lastPostSig = ""; lastDrawerHdrSig = ""
        lastModalHdrSig = ""; lastDrawerRows.fill(null); lastModalRows.fill(null); lastBgUrl = null
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val s = snap ?: return super.onKeyDown(code, event)
        val ui = s.ui
        if (s.controlsVisible) onResetHide()

        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> return true
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { onEvent(PlayerEvent.OnPlayPause); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { onEvent(PlayerEvent.OnSetPlaybackPaused(false)); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { onEvent(PlayerEvent.OnSetPlaybackPaused(true)); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { onEvent(PlayerEvent.OnSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, true))); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { onEvent(PlayerEvent.OnSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, false))); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> if (ui.chapters.isNotEmpty()) { onEvent(PlayerEvent.OnSkipChapter(true)); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> if (ui.chapters.isNotEmpty()) { onEvent(PlayerEvent.OnSkipChapter(false)); return true }
            KeyEvent.KEYCODE_INFO -> {
                if (ui.showStreamInfoOverlay) onEvent(PlayerEvent.OnDismissStreamInfo) else onEvent(PlayerEvent.OnShowStreamInfo)
                return true
            }
            KeyEvent.KEYCODE_CAPTIONS -> { onEvent(PlayerEvent.OnShowSubtitleOverlay); return true }
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> { onEvent(PlayerEvent.OnShowAudioOverlay); return true }
        }

        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

        // 1. Modals
        val (mTitle, mRows) = modalSpec(s)
        if (mTitle.isNotEmpty()) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (modalSel > 0) modalSel--
                KeyEvent.KEYCODE_DPAD_DOWN -> if (modalSel < mRows.lastIndex) modalSel++
                KeyEvent.KEYCODE_DPAD_LEFT -> mRows.getOrNull(modalSel)?.onLeft?.invoke()
                KeyEvent.KEYCODE_DPAD_RIGHT -> mRows.getOrNull(modalSel)?.onRight?.invoke()
                else -> if (isOk && event.repeatCount == 0) mRows.getOrNull(modalSel)?.onClick?.invoke()
            }
            queueEvent { draw() }; return true
        }

        // 2. Right Drawers
        val (dTitle, dChips, dRows) = drawerSpec(s)
        if (dTitle.isNotEmpty()) {
            if (isOk) {
                if (event.repeatCount == 0) { pressed = true; held = false }
                return true
            }
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (drawerSubMode == 0 && drawerSel > 0) drawerSel--
                    else if (drawerSubMode == 0 && dChips.isNotEmpty()) drawerSubMode = 1
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (drawerSubMode == 1) drawerSubMode = 0
                    else if (drawerSel < dRows.lastIndex) drawerSel++
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (drawerSubMode == 1) { if (drawerChipIdx > 0) drawerChipIdx-- }
                    else dRows.getOrNull(drawerSel)?.onLeft?.invoke()
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (drawerSubMode == 1) { if (drawerChipIdx < dChips.lastIndex) drawerChipIdx++ }
                    else dRows.getOrNull(drawerSel)?.onRight?.invoke()
                }
            }
            queueEvent { draw() }; return true
        }

        // 3. Fullscreen overlays
        if (ui.error != null) {
            val btns = errorButtons(ui)
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (errorBtnIdx > 0) errorBtnIdx--
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (errorBtnIdx < btns.lastIndex) errorBtnIdx++
                else -> if (isOk && event.repeatCount == 0) btns.getOrNull(errorBtnIdx)?.second?.invoke()
            }
            queueEvent { draw() }; return true
        }
        if (s.shouldConfirmEnd && s.endPromptEpisode != null) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> endBtnIdx = 0
                KeyEvent.KEYCODE_DPAD_RIGHT -> endBtnIdx = 1
                else -> if (isOk && event.repeatCount == 0) { if (endBtnIdx == 0) onContinueEnd() else onReturnDetailsEnd() }
            }
            queueEvent { draw() }; return true
        }
        if (ui.showStreamInfoOverlay) {
            if (isOk && event.repeatCount == 0) {
                if (ui.playerStatsHudButtonAvailable) onEvent(PlayerEvent.OnTogglePlayerStatsHud)
                else onEvent(PlayerEvent.OnDismissStreamInfo)
            }
            return true
        }
        if (ui.showPauseOverlay) {
            val castList = mergePauseCast(ui.castMembers).take(8)
            if (selectedCast != null) {
                if (isOk && event.repeatCount == 0) { selectedCast = null; queueEvent { draw() } }
                return true
            }
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (pauseCastIdx > 0) { pauseCastIdx--; queueEvent { draw() } }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (pauseCastIdx < castList.lastIndex) { pauseCastIdx++; queueEvent { draw() } }
                else -> if (isOk && event.repeatCount == 0) {
                    if (castList.isNotEmpty() && pauseCastIdx in castList.indices) {
                        selectedCast = castList[pauseCastIdx]; queueEvent { draw() }
                    } else onEvent(PlayerEvent.OnSetPlaybackPaused(false))
                } else if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) {
                    onEvent(PlayerEvent.OnDismissPauseOverlay)
                }
            }
            return true
        }
        if (ui.showLoadingOverlay && ui.loadingIssueReportVisible) {
            if (isOk && event.repeatCount == 0) onEvent(PlayerEvent.OnReportPlaybackIssue)
            return true
        }

        // 4. Subtitle Delay Overlay
        if (ui.showSubtitleDelayOverlay) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (delayBtn == 0) onEvent(PlayerEvent.OnAdjustSubtitleDelay(-SUBTITLE_DELAY_STEP_MS)) else delayBtn = 1
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (delayBtn == 0) onEvent(PlayerEvent.OnAdjustSubtitleDelay(SUBTITLE_DELAY_STEP_MS)) else delayBtn = 2
                KeyEvent.KEYCODE_DPAD_DOWN -> if (delayBtn == 0) delayBtn = 2
                KeyEvent.KEYCODE_DPAD_UP -> delayBtn = 0
                else -> if (isOk && event.repeatCount == 0) {
                    if (delayBtn == 1) { onEvent(PlayerEvent.OnResetSubtitleDelay()); delayBtn = 0 }
                    else if (delayBtn == 2) { delayBtn = 0; onEvent(PlayerEvent.OnShowSubtitleTimingDialog) }
                }
            }
            queueEvent { draw() }; return true
        }

        // 5. Controls Bar / Skip Intro / Post Play
        val pp = s.postPlayMode
        val skipVis = ui.activeSkipInterval != null && !ui.skipIntervalDismissed && !ui.showPauseOverlay && !ui.showLoadingOverlay
        if (isOk) {
            if (event.repeatCount == 0) { pressed = true; held = false }
            else if (pressed && !held && s.controlsVisible && ctrlArea == 1) {
                held = true
                controlButtons(s).getOrNull(ctrlBtnIdx)?.onLong?.invoke()
            }
            return true
        }
        if (s.controlsVisible) {
            val btns = controlButtons(s)
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> when (ctrlArea) {
                    0 -> onEvent(PlayerEvent.OnPreviewSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, false)))
                    1 -> if (ctrlBtnIdx > 0) ctrlBtnIdx--
                    3 -> if (pp is PostPlayMode.StillWatching) postPlayBtn = 0 else if (skipVis) ctrlArea = 2
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> when (ctrlArea) {
                    0 -> onEvent(PlayerEvent.OnPreviewSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, true)))
                    1 -> if (ctrlBtnIdx < btns.lastIndex) ctrlBtnIdx++
                    2 -> if (pp != null) ctrlArea = 3
                    3 -> if (pp is PostPlayMode.StillWatching) postPlayBtn = 1
                }
                KeyEvent.KEYCODE_DPAD_UP -> when (ctrlArea) {
                    0 -> if (skipVis) ctrlArea = 2 else if (pp != null) ctrlArea = 3 else onHideControls()
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> when (ctrlArea) {
                    0 -> ctrlArea = 1
                    1 -> onHideControls()
                }
            }
            queueEvent { draw() }; return true
        } else {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (pp is PostPlayMode.StillWatching) { postPlayBtn = 0; queueEvent { draw() } } else onEvent(PlayerEvent.OnPreviewSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, false)))
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (pp is PostPlayMode.StillWatching) { postPlayBtn = 1; queueEvent { draw() } } else onEvent(PlayerEvent.OnPreviewSeekBy(PlayerScrubRates.deltaMsForKeyRepeat(event.repeatCount, true)))
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> onEvent(PlayerEvent.OnToggleControls)
            }
            return true
        }
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        val s = snap ?: return super.onKeyUp(code, event)
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (showEngineConfirm) { showEngineConfirm = false; queueEvent { draw() }; return true }
            if (selectedCast != null) { selectedCast = null; queueEvent { draw() }; return true }
            onBack()
            return true
        }
        val skipVis = s.ui.activeSkipInterval != null && !s.ui.skipIntervalDismissed && !s.ui.showPauseOverlay && !s.ui.showLoadingOverlay
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) &&
            !s.controlsVisible && s.postPlayMode !is PostPlayMode.StillWatching
        ) {
            onEvent(PlayerEvent.OnCommitPreviewSeek)
            return true
        }
        val isOk = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        pressed = false
        if (held) return true

        val (dTitle, dChips, dRows) = drawerSpec(s)
        if (dTitle.isNotEmpty()) {
            if (drawerSubMode == 1) {
                val ui = s.ui
                if (ui.showSourcesPanel) {
                    when (drawerChipIdx) {
                        0 -> onEvent(PlayerEvent.OnReloadSourceStreams)
                        1 -> onEvent(PlayerEvent.OnSourceAddonFilterSelected(null))
                        else -> ui.sourceAvailableAddons.getOrNull(drawerChipIdx - 2)?.let { onEvent(PlayerEvent.OnSourceAddonFilterSelected(it)) }
                    }
                } else if (ui.showEpisodesPanel) {
                    if (ui.showEpisodeStreams) {
                        when (drawerChipIdx) {
                            0 -> onEvent(PlayerEvent.OnBackFromEpisodeStreams)
                            1 -> onEvent(PlayerEvent.OnReloadEpisodeStreams)
                            2 -> onEvent(PlayerEvent.OnEpisodeAddonFilterSelected(null))
                            else -> ui.episodeAvailableAddons.getOrNull(drawerChipIdx - 3)?.let { onEvent(PlayerEvent.OnEpisodeAddonFilterSelected(it)) }
                        }
                    } else {
                        ui.episodesAvailableSeasons.getOrNull(drawerChipIdx)?.let { onEvent(PlayerEvent.OnEpisodeSeasonSelected(it)) }
                    }
                }
                drawerSel = 0
                drawerSubMode = 0
                queueEvent { draw() }
            } else {
                dRows.getOrNull(drawerSel)?.onClick?.invoke()
            }
            return true
        }

        if (s.controlsVisible) {
            when (ctrlArea) {
                0 -> onEvent(PlayerEvent.OnPlayPause)
                1 -> controlButtons(s).getOrNull(ctrlBtnIdx)?.onClick?.invoke()
                2 -> onEvent(PlayerEvent.OnSkipIntro)
                3 -> when (s.postPlayMode) {
                    is PostPlayMode.AutoPlay -> if (s.postPlayMode.nextEpisode.hasAired) onEvent(PlayerEvent.OnPlayNextEpisode)
                    is PostPlayMode.StillWatching -> if (postPlayBtn == 0) onEvent(PlayerEvent.OnStillWatchingContinue) else onEvent(PlayerEvent.OnDismissStillWatchingPrompt)
                    null -> Unit
                }
            }
        } else {
            when {
                s.postPlayMode is PostPlayMode.StillWatching -> if (postPlayBtn == 0) onEvent(PlayerEvent.OnStillWatchingContinue) else onEvent(PlayerEvent.OnDismissStillWatchingPrompt)
                s.postPlayMode is PostPlayMode.AutoPlay -> if (s.postPlayMode.nextEpisode.hasAired) onEvent(PlayerEvent.OnPlayNextEpisode)
                skipVis -> onEvent(PlayerEvent.OnSkipIntro)
            }
        }
        return true
    }
}

@Composable
internal fun RustPlayerHud(
    uiState: PlayerUiState,
    viewModel: PlayerViewModel,
    playerBadges: List<StreamBadge>,
    controlsVisible: Boolean,
    seekVisible: Boolean,
    postPlayMode: PostPlayMode?,
    postPlayRecommendationVisible: Boolean,
    postPlayRecommendationHasTarget: Boolean,
    shouldConfirmNextEpisodeOnEnd: Boolean,
    nextEpisodeForEndPrompt: NextEpisodeInfo?,
    reportCodeVisible: Boolean,
    partySupported: Boolean,
    partyActive: Boolean,
    partyStatusText: String?,
    partyMemberCount: Int,
    partyState: PartyUiState = PartyUiState(),
    partyCanStart: Boolean = false,
    partyCanShare: Boolean = false,
    partyMedia: PartyMedia? = null,
    onPartyStart: () -> Unit = {},
    onPartySwitch: () -> Unit = {},
    onPartyWatch: (PartyMedia) -> Unit = {},
    onPartyLeave: () -> Unit = {},
    onPartyEnd: () -> Unit = {},
    onPartyRemove: (String) -> Unit = {},
    onPartyHostOnly: (Boolean) -> Unit = {},
    onPartySharing: (Boolean) -> Unit = {},
    onPartyCatchUp: () -> Unit = {},
    onOpenExternal: () -> Unit,
    onContinueEndPrompt: () -> Unit,
    onReturnDetailsEndPrompt: () -> Unit,
    onBack: () -> Unit,
    onExitPlayer: () -> Unit,
    onExitFromError: () -> Unit,
    onReturnContainerFocus: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val timeline by viewModel.playbackTimeline.collectAsState()
    var debugLine by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uiState.playerStatsHudEnabled, uiState.playerStatsHudButtonAvailable) {
        if (!uiState.playerStatsHudEnabled || !uiState.playerStatsHudButtonAvailable) {
            debugLine = null; return@LaunchedEffect
        }
        while (true) {
            val exo = viewModel.exoPlayer
            val d = uiState.streamInfoData
            val ahead = exo?.let { (it.bufferedPosition - it.currentPosition).coerceAtLeast(0L) }
            val natMem = viewModel.getPlayerNativeMemoryBytes() ?: Debug.getNativeHeapAllocatedSize()
            val rxMb = TrafficStats.getUidRxBytes(Process.myUid()).takeIf { it > 0L }?.let { Formatter.formatShortFileSize(context, it) }
            debugLine = buildList {
                add("Engine: ${uiState.internalPlayerEngine.name}")
                d?.videoCodec?.let { add("Video: $it ${d.videoWidth ?: ""}x${d.videoHeight ?: ""} ${d.videoFrameRate?.let { f -> "%.2ffps".format(f) } ?: ""}".trim()) }
                d?.audioCodec?.let { add("Audio: $it ${d.audioChannels ?: ""}".trim()) }
                ahead?.let { add("Buffer: ${it}ms") }
                add("Native Mem: ${Formatter.formatShortFileSize(context, natMem)}")
                rxMb?.let { add("Net Rx: $it") }
            }.joinToString("\n")
            delay(1000L)
        }
    }

    val snapshot = PlayerHudSnapshot(
        ui = uiState,
        timeline = timeline,
        badges = playerBadges,
        controlsVisible = controlsVisible,
        seekVisible = seekVisible,
        postPlayMode = postPlayMode,
        postPlayRecVisible = postPlayRecommendationVisible,
        postPlayHasRec = postPlayRecommendationHasTarget,
        shouldConfirmEnd = shouldConfirmNextEpisodeOnEnd,
        endPromptEpisode = nextEpisodeForEndPrompt,
        reportCodeVisible = reportCodeVisible,
        partySupported = partySupported,
        partyActive = partyActive,
        partyStatusText = partyStatusText,
        partyMemberCount = partyMemberCount,
        currentFilename = viewModel.playerStreamFilename(),
        debugLine = debugLine,
        partyState = partyState,
        partyCanStart = partyCanStart,
        partyCanShare = partyCanShare,
        partyMedia = partyMedia
    )

    val view = remember { PlayerHudView(context) }
    DisposableEffect(lifecycleOwner, view) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) { view.onResume(); view.onReenter() }
            else if (ev == Lifecycle.Event.ON_PAUSE) view.onPause()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { view.apply { onResume(); onReenter() } },
        update = {
            it.onEvent = viewModel::onEvent
            it.onResetHide = { viewModel.scheduleHideControls(); viewModel.onUserInteraction() }
            it.onHideControls = { viewModel.hideControls() }
            it.onShowParty = { viewModel.onEvent(PlayerEvent.OnShowPartyPanel) }
            it.onPartyStart = onPartyStart
            it.onPartySwitch = onPartySwitch
            it.onPartyWatch = onPartyWatch
            it.onPartyLeave = onPartyLeave
            it.onPartyEnd = onPartyEnd
            it.onPartyRemove = onPartyRemove
            it.onPartyHostOnly = onPartyHostOnly
            it.onPartySharing = onPartySharing
            it.onPartyCatchUp = onPartyCatchUp
            it.onOpenExternal = onOpenExternal
            it.onExpandSources = { viewModel.controller.expandSourceFilteredStreamsIfNeeded() }
            it.onContinueEnd = onContinueEndPrompt
            it.onReturnDetailsEnd = onReturnDetailsEndPrompt
            it.onBack = onBack
            it.onExitPlayer = onExitPlayer
            it.onExitError = onExitFromError
            it.onReturnFocusToContainer = onReturnContainerFocus
            it.submit(snapshot)
        },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}
