package com.nuvio.tv.rustapp

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.Dv7HandlingMode
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.stream.StreamScreenEvent
import com.nuvio.tv.ui.screens.stream.StreamScreenUiState
import com.nuvio.tv.ui.screens.stream.StreamScreenViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class NuvioEngineController(
    private val activity: ComponentActivity,
    private val glView: RustGLView,
    private val playerHost: NativePlayerHost,
    private val addonRepository: AddonRepository,
    private val catalogRepository: CatalogRepository,
    private val metaRepository: MetaRepository,
    private val watchProgressRepository: WatchProgressRepository,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val debridSettingsDataStore: DebridSettingsDataStore,
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var currentScreen = "home"
    private val backStack = ArrayDeque<String>()

    private var addons: List<Addon> = emptyList()
    private var homeRows: List<CatalogRow> = emptyList()
    private var homeLoading = true
    private var cwItems: List<WatchProgress> = emptyList()

    private var currentMeta: Meta? = null
    private var currentMetaAddonUrl: String? = null
    private var detailEpProgress: Map<Pair<Int, Int>, WatchProgress> = emptyMap()
    private var selectedSeason: Int = 1

    private var streamStore: ViewModelStore? = null
    private var streamVm: StreamScreenViewModel? = null
    private var streamJob: Job? = null
    private var streamResolveJob: Job? = null
    private var latestStreamState: StreamScreenUiState = StreamScreenUiState()
    private var isResolvingStream = false
    private var resolvingMsg = ""

    private var lastSearchQuery = ""
    private var lastSearchItems = emptyList<com.nuvio.tv.domain.model.MetaPreview>()
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var homeJob: Job? = null

    private var curPlayerSettings = PlayerSettings()
    private var curDebridSettings = DebridSettings()
    private var settingsStatusMsg = ""

    fun start() {
        scope.launch {
            watchProgressRepository.continueWatching.collectLatest { list ->
                cwItems = list.take(20)
                list.take(15).forEach {
                    glView.texturePool.prefetch(it.poster, false)
                    glView.texturePool.prefetch(it.backdrop, true)
                }
                if (currentScreen == "home") emitHome()
            }
        }
        scope.launch {
            addonRepository.getInstalledAddons().collectLatest { list ->
                addons = list
                loadHomeCatalogs(list)
                if (currentScreen == "settings") emitSettings()
            }
        }
        scope.launch {
            combine(
                playerSettingsDataStore.playerSettings,
                debridSettingsDataStore.settings
            ) { ps, ds -> ps to ds }.collectLatest { (ps, ds) ->
                curPlayerSettings = ps
                curDebridSettings = ds
                if (currentScreen == "settings") emitSettings()
            }
        }
        emitHome()
    }

    private fun loadHomeCatalogs(list: List<Addon>) {
        homeJob?.cancel()
        homeJob = scope.launch {
            homeLoading = true
            emitHome()
            val targets = list.enabledAddons().flatMap { addon ->
                addon.catalogs.filter { !it.isSearchOnlyCatalog() }.take(3).map { cat -> addon to cat }
            }.take(12)

            if (targets.isEmpty()) {
                homeRows = emptyList()
                homeLoading = false
                emitHome()
                return@launch
            }

            val collected = mutableListOf<CatalogRow>()
            coroutineScope {
                targets.map { (addon, cat) ->
                    async(Dispatchers.IO) {
                        runCatching {
                            catalogRepository.getCatalog(
                                addonBaseUrl = addon.baseUrl,
                                addonId = addon.id,
                                addonName = addon.displayName,
                                catalogId = cat.id,
                                catalogName = cat.name,
                                type = cat.apiType,
                                skip = 0
                            ).first { it !is NetworkResult.Loading }
                        }.getOrNull()
                    }
                }.awaitAll().forEach { res ->
                    if (res is NetworkResult.Success) {
                        collected.add(res.data)
                    }
                }
            }
            homeRows = collected
            homeLoading = false
            collected.forEach { row ->
                row.items.take(12).forEach { m ->
                    glView.texturePool.prefetch(m.poster, false)
                    glView.texturePool.prefetch(m.backdropUrl, true)
                }
            }
            if (currentScreen == "home") emitHome()
        }
    }

    private fun emitHome() {
        val profName = profileManager.activeProfile?.name.orEmpty()
        val cwArr = JSONArray()
        cwItems.forEach { w ->
            val badge = if (w.season != null && w.episode != null) "S${w.season}:E${w.episode}" else ""
            val frac = (w.progressPercent?.div(100f) ?: if (w.duration > 0L) w.position.toFloat() / w.duration else 0f).coerceIn(0f, 1f)
            cwArr.put(
                JSONObject()
                    .put("id", w.contentId)
                    .put("item_type", w.contentType)
                    .put("video_id", w.videoId)
                    .put("title", w.name)
                    .put("poster", w.poster.orEmpty())
                    .put("backdrop", (w.backdrop ?: w.poster).orEmpty())
                    .put("desc", w.episodeTitle.orEmpty())
                    .put("info", badge)
                    .put("badge", badge)
                    .put("prog", frac.toDouble())
                    .put("season", w.season ?: 0)
                    .put("episode", w.episode ?: 0)
                    .put("is_cw", true)
            )
        }

        val rowsArr = JSONArray()
        homeRows.forEach { r ->
            if (r.items.isEmpty()) return@forEach
            val itemsArr = JSONArray()
            r.items.take(25).forEach { m ->
                val ratingStr = m.imdbRating?.let { "${(it * 10).toInt()}%" }.orEmpty()
                val info = listOfNotNull(ratingStr.takeIf { it.isNotBlank() }, m.releaseInfo, m.genres.firstOrNull()).joinToString(" · ")
                itemsArr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("item_type", m.apiType)
                        .put("addon_url", r.addonBaseUrl)
                        .put("title", m.name)
                        .put("poster", m.poster.orEmpty())
                        .put("backdrop", (m.backdropUrl ?: m.poster).orEmpty())
                        .put("desc", m.description.orEmpty())
                        .put("info", info)
                        .put("badge", ratingStr)
                )
            }
            rowsArr.put(JSONObject().put("title", r.catalogName).put("items", itemsArr))
        }

        val payload = JSONObject().put("screen", "home").put(
            "home",
            JSONObject()
                .put("profile_name", profName)
                .put("loading", homeLoading && homeRows.isEmpty())
                .put("cw", cwArr)
                .put("rows", rowsArr)
        )
        glView.pushStateJson(payload.toString())
    }

    private fun openDetail(id: String, type: String, addonUrl: String?, posterHint: String?) {
        pushScreen("detail")
        currentMeta = null
        currentMetaAddonUrl = addonUrl
        detailJob?.cancel()
        glView.texturePool.prefetch(posterHint, false)

        glView.pushStateJson(
            JSONObject().put("screen", "detail").put(
                "detail",
                JSONObject().put("loading", true).put("id", id).put("item_type", type).put("poster", posterHint.orEmpty())
            ).toString()
        )

        detailJob = scope.launch {
            launch {
                watchProgressRepository.getAllEpisodeProgress(id).collectLatest { map ->
                    detailEpProgress = map
                    if (currentScreen == "detail" && currentMeta != null) emitDetail()
                }
            }
            val res = metaRepository.getMetaFromAllAddons(type, id, addonUrl?.takeIf { it.isNotBlank() })
                .first { it !is NetworkResult.Loading }
            when (res) {
                is NetworkResult.Success -> {
                    val m = res.data
                    currentMeta = m
                    val seasons = m.videos.mapNotNull { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
                    selectedSeason = seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull() ?: 1
                    glView.texturePool.prefetch(m.backdropUrl ?: m.poster, true)
                    glView.texturePool.prefetch(m.poster, false)
                    m.videos.filter { it.season == selectedSeason }.take(12).forEach {
                        glView.texturePool.prefetch(it.thumbnail, true)
                    }
                    emitDetail()
                }
                is NetworkResult.Error -> {
                    glView.pushStateJson(
                        JSONObject().put("screen", "detail").put(
                            "detail",
                            JSONObject().put("loading", false).put("error", res.message)
                        ).toString()
                    )
                }
                else -> Unit
            }
        }
    }

    private fun emitDetail() {
        val m = currentMeta ?: return
        val seasons = m.videos.mapNotNull { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
        val eps = m.videos.filter { it.season == selectedSeason }.sortedBy { it.episode ?: 0 }
        val epArr = JSONArray()
        eps.forEach { v ->
            val key = (v.season ?: 0) to (v.episode ?: 0)
            val wp = detailEpProgress[key]
            val watched = wp?.isCompleted() == true
            val frac = wp?.let { (it.progressPercent?.div(100f) ?: if (it.duration > 0L) it.position.toFloat() / it.duration else 0f).coerceIn(0f, 1f) } ?: 0f
            epArr.put(
                JSONObject()
                    .put("id", v.id)
                    .put("season", v.season ?: 0)
                    .put("episode", v.episode ?: 0)
                    .put("title", v.title)
                    .put("desc", v.overview.orEmpty())
                    .put("thumb", v.thumbnail.orEmpty())
                    .put("released", v.released.orEmpty().take(10))
                    .put("prog", frac.toDouble())
                    .put("watched", watched)
            )
        }
        val playLabel = if (eps.isNotEmpty()) {
            val firstEp = eps.first()
            "▶   Oynat (S${firstEp.season ?: 1}:E${firstEp.episode ?: 1})"
        } else {
            "▶   Kaynakları Aç"
        }

        val payload = JSONObject().put("screen", "detail").put(
            "detail",
            JSONObject()
                .put("loading", false)
                .put("id", m.id)
                .put("item_type", m.apiType)
                .put("title", m.name)
                .put("poster", m.poster.orEmpty())
                .put("backdrop", (m.backdropUrl ?: m.poster).orEmpty())
                .put("year", m.releaseInfo.orEmpty())
                .put("rating", m.imdbRating?.let { "${(it * 10).toInt()}%" }.orEmpty())
                .put("runtime", m.runtime.orEmpty())
                .put("genres", m.genres.take(3).joinToString(" · "))
                .put("desc", m.description.orEmpty())
                .put("play_label", playLabel)
                .put("seasons", JSONArray(seasons))
                .put("selected_season", selectedSeason)
                .put("episodes", epArr)
        )
        glView.pushStateJson(payload.toString())
    }

    private fun openStreams(
        videoId: String,
        contentType: String,
        title: String,
        poster: String?,
        backdrop: String?,
        logo: String?,
        season: Int?,
        episode: Int?,
        episodeName: String?,
        contentId: String?,
        contentName: String?
    ) {
        pushScreen("streams")
        closeStreamSession()
        isResolvingStream = false
        resolvingMsg = ""

        val args = Bundle().apply {
            putString("videoId", videoId)
            putString("contentType", contentType)
            putString("title", title)
            poster?.let { putString("poster", it) }
            backdrop?.let { putString("backdrop", it) }
            logo?.let { putString("logo", it) }
            season?.let { putString("season", it.toString()) }
            episode?.let { putString("episode", it.toString()) }
            episodeName?.let { putString("episodeName", it) }
            contentId?.let { putString("contentId", it) }
            contentName?.let { putString("contentName", it) }
            putString("profileId", profileManager.activeProfileId.value.toString())
            putString("manualSelection", "true")
        }

        val store = ViewModelStore()
        streamStore = store
        val extras = MutableCreationExtras(activity.defaultViewModelCreationExtras).apply {
            set(DEFAULT_ARGS_KEY, args)
        }
        val vm = ViewModelProvider(store, activity.defaultViewModelProviderFactory, extras)[StreamScreenViewModel::class.java]
        streamVm = vm
        glView.texturePool.prefetch(backdrop ?: poster, true)

        streamJob = scope.launch {
            vm.uiState.collectLatest { st ->
                latestStreamState = st
                if (st.autoPlayPlaybackInfo != null) {
                    val info = st.autoPlayPlaybackInfo
                    vm.onEvent(StreamScreenEvent.OnAutoPlayConsumed)
                    if (!info.isExternal && (!info.url.isNullOrBlank() || info.isTorrent)) {
                        vm.onInternalPlayerLaunching(info)
                        playerHost.start(info)
                        return@collectLatest
                    }
                }
                if (currentScreen == "streams") emitStreams(st)
            }
        }
    }

    private fun emitStreams(st: StreamScreenUiState) {
        val chipsArr = JSONArray().apply {
            put(JSONObject().put("key", "__refresh__").put("label", "↻").put("status", 0))
            put(JSONObject().put("key", "").put("label", "Tümü").put("status", 0))
            st.sourceChips.forEach { ch ->
                val sInt = when (ch.status) {
                    SourceChipStatus.SUCCESS -> 1
                    SourceChipStatus.LOADING -> 2
                    SourceChipStatus.ERROR -> 3
                }
                put(JSONObject().put("key", ch.name).put("label", ch.name).put("status", sInt))
            }
        }

        val strArr = JSONArray()
        st.filteredStreams.take(60).forEachIndexed { idx, s ->
            val sz = s.behaviorHints?.videoSize?.takeIf { it > 0L }?.let { Formatter.formatShortFileSize(activity, it) }.orEmpty()
            val badges = s.badges.mapNotNull { it.name.takeIf { n -> n.isNotBlank() } }.take(6).joinToString(" · ")
            strArr.put(
                JSONObject()
                    .put("idx", idx)
                    .put("title", (s.name ?: s.title ?: "Stream"))
                    .put("desc", s.description.orEmpty().replace('\n', ' '))
                    .put("addon", s.addonName)
                    .put("size", sz)
                    .put("badges", badges)
            )
        }

        val sub = if (st.isEpisode && st.season != null && st.episode != null) {
            "S${st.season}:E${st.episode} ${st.episodeName.orEmpty()}".trim()
        } else {
            listOfNotNull(st.genres, st.year).joinToString(" · ")
        }

        val payload = JSONObject().put("screen", "streams").put(
            "streams",
            JSONObject()
                .put("title", st.title)
                .put("subtitle", sub)
                .put("backdrop", (st.backdrop ?: st.poster).orEmpty())
                .put("loading", st.isLoading)
                .put("resolving", isResolvingStream || st.showDirectAutoPlayOverlay)
                .put("resolving_msg", resolvingMsg.ifBlank { st.directAutoPlayMessage.orEmpty() })
                .put("error", (st.playbackErrorMessage ?: st.error).orEmpty())
                .put("selected_filter", st.selectedAddonFilter.orEmpty())
                .put("chips", chipsArr)
                .put("streams", strArr)
        )
        glView.pushStateJson(payload.toString())
    }

    private fun runSearch(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        lastSearchQuery = q
        searchJob?.cancel()
        emitSearch(loading = true)
        searchJob = scope.launch {
            val targets = addons.enabledAddons().flatMap { addon ->
                addon.catalogs.filter { c -> c.extra.any { it.name.equals("search", ignoreCase = true) } }.map { c -> addon to c }
            }.take(8)
            val found = mutableListOf<com.nuvio.tv.domain.model.MetaPreview>()
            coroutineScope {
                targets.map { (addon, cat) ->
                    async(Dispatchers.IO) {
                        runCatching {
                            catalogRepository.getCatalog(
                                addonBaseUrl = addon.baseUrl,
                                addonId = addon.id,
                                addonName = addon.displayName,
                                catalogId = cat.id,
                                catalogName = cat.name,
                                type = cat.apiType,
                                extraArgs = mapOf("search" to q)
                            ).first { it !is NetworkResult.Loading }
                        }.getOrNull()
                    }
                }.awaitAll().forEach { res ->
                    if (res is NetworkResult.Success) found.addAll(res.data.items)
                }
            }
            lastSearchItems = found.distinctBy { "${it.apiType}:${it.id}" }
            lastSearchItems.take(25).forEach { glView.texturePool.prefetch(it.poster, false) }
            emitSearch(loading = false)
        }
    }

    private fun emitSearch(loading: Boolean) {
        val arr = JSONArray()
        lastSearchItems.take(40).forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("item_type", m.apiType)
                    .put("addon_url", m.sourceAddonBaseUrl.orEmpty())
                    .put("title", m.name)
                    .put("poster", m.poster.orEmpty())
                    .put("backdrop", (m.backdropUrl ?: m.poster).orEmpty())
            )
        }
        glView.pushStateJson(
            JSONObject().put("screen", "search").put(
                "search",
                JSONObject().put("query", lastSearchQuery).put("loading", loading).put("items", arr)
            ).toString()
        )
    }

    private fun emitSettings() {
        val ps = curPlayerSettings
        val ds = curDebridSettings
        val addonsArr = JSONArray()
        addons.forEach { a ->
            addonsArr.put(JSONObject().put("url", a.baseUrl).put("name", a.displayName).put("version", a.version).put("enabled", a.enabled))
        }
        val payload = JSONObject().put("screen", "settings").put(
            "settings",
            JSONObject()
                .put("debrid_enabled", ds.enabled)
                .put("debrid_provider", ds.preferredResolverProviderId)
                .put("rd_key_set", ds.realDebridApiKey.isNotBlank())
                .put("tb_key_set", ds.torboxApiKey.isNotBlank())
                .put("pm_key_set", ds.premiumizeApiKey.isNotBlank())
                .put("engine", ps.internalPlayerEngine.name)
                .put("afr_mode", ps.frameRateMatchingMode.name)
                .put("dv5_to_81", ps.dv5ToDv81Enabled)
                .put("dv7_mode", ps.dv7HandlingMode.name)
                .put("strip_hdr10_plus", ps.stripHdr10PlusSei)
                .put("decoder_priority", ps.decoderPriority)
                .put("downmix", ps.downmixEnabled)
                .put("audio_lang", ps.preferredAudioLanguage)
                .put("sub_lang", ps.subtitleStyle.preferredLanguage)
                .put("sub_size", ps.subtitleStyle.size)
                .put("use_libass", ps.useLibass)
                .put("addons", addonsArr)
                .put("status_msg", settingsStatusMsg)
        )
        glView.pushStateJson(payload.toString())
    }

    fun handleCommand(jsonStr: String) {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return
        val cmd = obj.optString("cmd")

        if (cmd.startsWith("pl_") || cmd == "player_reset_hide") {
            playerHost.handleCommand(cmd, obj)
            return
        }

        when (cmd) {
            "kb_paste" -> {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(activity)?.toString()
                if (!clip.isNullOrEmpty()) RustBridge.pasteText(clip)
            }
            "kb_submit" -> {
                val purpose = obj.optString("id")
                val value = obj.optString("str_val")
                when (purpose) {
                    "search" -> runSearch(value)
                    "rd_key" -> scope.launch {
                        debridSettingsDataStore.setProviderApiKey("real_debrid", value)
                        settingsStatusMsg = "Real-Debrid API anahtarı kaydedildi."
                        emitSettings()
                    }
                    "tb_key" -> scope.launch {
                        debridSettingsDataStore.setProviderApiKey("torbox", value)
                        settingsStatusMsg = "TorBox API anahtarı kaydedildi."
                        emitSettings()
                    }
                    "pm_key" -> scope.launch {
                        debridSettingsDataStore.setProviderApiKey("premiumize", value)
                        settingsStatusMsg = "Premiumize API anahtarı kaydedildi."
                        emitSettings()
                    }
                    "addon_url" -> scope.launch {
                        settingsStatusMsg = "Eklenti doğrulanıyor…"
                        emitSettings()
                        when (val res = addonRepository.fetchAddon(value)) {
                            is NetworkResult.Success -> {
                                addonRepository.addAddon(value)
                                settingsStatusMsg = "Eklenti eklendi: ${res.data.displayName}"
                            }
                            is NetworkResult.Error -> settingsStatusMsg = "Hata: ${res.message}"
                            else -> Unit
                        }
                        emitSettings()
                    }
                }
            }
            "open_settings" -> {
                settingsStatusMsg = ""
                pushScreen("settings")
                emitSettings()
            }
            "refresh_home" -> loadHomeCatalogs(addons)
            "back_home" -> {
                backStack.clear()
                currentScreen = "home"
                emitHome()
            }
            "back" -> navigateBack()
            "open_detail" -> openDetail(
                id = obj.optString("id"),
                type = obj.optString("item_type"),
                addonUrl = obj.optString("addon_url").takeIf { it.isNotBlank() },
                posterHint = obj.optString("str_val").takeIf { it.isNotBlank() }
            )
            "open_cw" -> {
                val id = obj.optString("id")
                val type = obj.optString("item_type")
                val vid = obj.optString("video_id").ifBlank { id }
                val sNum = obj.optInt("season", 0).takeIf { it > 0 }
                val eNum = obj.optInt("episode", 0).takeIf { it > 0 }
                openStreams(
                    videoId = vid,
                    contentType = type,
                    title = obj.optString("title"),
                    poster = obj.optString("str_val").takeIf { it.isNotBlank() },
                    backdrop = obj.optString("addon_url").takeIf { it.isNotBlank() },
                    logo = null,
                    season = sNum,
                    episode = eNum,
                    episodeName = null,
                    contentId = id,
                    contentName = obj.optString("title")
                )
            }
            "detail_season" -> {
                selectedSeason = obj.optInt("season", selectedSeason)
                currentMeta?.videos?.filter { it.season == selectedSeason }?.take(12)?.forEach {
                    glView.texturePool.prefetch(it.thumbnail, true)
                }
                emitDetail()
            }
            "detail_play" -> {
                val m = currentMeta ?: return
                val firstEp = m.videos.filter { it.season == selectedSeason }.minByOrNull { it.episode ?: 0 }
                openStreams(
                    videoId = firstEp?.id ?: m.id,
                    contentType = m.apiType,
                    title = m.name,
                    poster = m.poster,
                    backdrop = m.backdropUrl,
                    logo = m.logo,
                    season = firstEp?.season,
                    episode = firstEp?.episode,
                    episodeName = firstEp?.title,
                    contentId = m.id,
                    contentName = m.name
                )
            }
            "detail_play_ep" -> {
                val m = currentMeta ?: return
                openStreams(
                    videoId = obj.optString("video_id"),
                    contentType = m.apiType,
                    title = m.name,
                    poster = m.poster,
                    backdrop = m.backdropUrl,
                    logo = m.logo,
                    season = obj.optInt("season", 1),
                    episode = obj.optInt("episode", 1),
                    episodeName = obj.optString("title"),
                    contentId = m.id,
                    contentName = m.name
                )
            }
            "stream_chip" -> {
                val k = obj.optString("str_val")
                val vm = streamVm ?: return
                when (k) {
                    "__refresh__" -> vm.onEvent(StreamScreenEvent.OnRefresh)
                    "" -> vm.onEvent(StreamScreenEvent.OnAddonFilterSelected(null))
                    else -> vm.onEvent(StreamScreenEvent.OnAddonFilterSelected(k))
                }
            }
            "stream_retry" -> streamVm?.onEvent(StreamScreenEvent.OnRetry)
            "stream_play" -> {
                val idx = obj.optInt("int_val", -1)
                val st: Stream = latestStreamState.filteredStreams.getOrNull(idx) ?: return
                val vm = streamVm ?: return
                streamResolveJob?.cancel()
                streamResolveJob = scope.launch {
                    isResolvingStream = true
                    resolvingMsg = "Debrid / Akış hazırlanıyor: ${st.addonName}"
                    emitStreams(latestStreamState)
                    val info = vm.resolveStreamForPlayback(st, saveLastLink = true, progressPercent = 0.0)
                    isResolvingStream = false
                    resolvingMsg = ""
                    if (info != null) {
                        if (info.isExternal) {
                            Toast.makeText(activity, "Harici oynatıcı yerine dahili oynatıcı seçin.", Toast.LENGTH_SHORT).show()
                            emitStreams(latestStreamState)
                        } else {
                            vm.onInternalPlayerLaunching(info)
                            playerHost.start(info)
                        }
                    } else {
                        emitStreams(latestStreamState)
                    }
                }
            }
            // Settings commands
            "set_debrid_toggle" -> scope.launch { debridSettingsDataStore.setEnabled(!curDebridSettings.enabled) }
            "set_debrid_provider" -> scope.launch {
                val ids = DebridProviders.visible().map { it.id }
                if (ids.isNotEmpty()) {
                    val idx = ids.indexOf(curDebridSettings.preferredResolverProviderId)
                    debridSettingsDataStore.setPreferredResolverProviderId(ids[(idx + 1) % ids.size])
                }
            }
            "set_engine" -> scope.launch {
                val next = if (curPlayerSettings.internalPlayerEngine == InternalPlayerEngine.MVP_PLAYER) {
                    InternalPlayerEngine.EXOPLAYER
                } else {
                    InternalPlayerEngine.MVP_PLAYER
                }
                playerSettingsDataStore.setInternalPlayerEngine(next)
            }
            "set_afr" -> scope.launch {
                val vals = FrameRateMatchingMode.entries
                playerSettingsDataStore.setFrameRateMatchingMode(vals[(vals.indexOf(curPlayerSettings.frameRateMatchingMode) + 1) % vals.size])
            }
            "set_dv5" -> scope.launch { playerSettingsDataStore.setDv5ToDv81Enabled(!curPlayerSettings.dv5ToDv81Enabled) }
            "set_dv7" -> scope.launch {
                val vals = Dv7HandlingMode.entries
                playerSettingsDataStore.setDv7HandlingMode(vals[(vals.indexOf(curPlayerSettings.dv7HandlingMode) + 1) % vals.size])
            }
            "set_hdr10p" -> scope.launch { playerSettingsDataStore.setStripHdr10PlusSei(!curPlayerSettings.stripHdr10PlusSei) }
            "set_dec_prio" -> scope.launch {
                val opts = listOf(0, 1, 2)
                val nxt = opts[(opts.indexOf(curPlayerSettings.decoderPriority).coerceAtLeast(0) + 1) % opts.size]
                playerSettingsDataStore.setDecoderPriority(nxt)
            }
            "set_downmix" -> scope.launch { playerSettingsDataStore.setDownmixEnabled(!curPlayerSettings.downmixEnabled) }
            "set_aud_lang" -> scope.launch {
                val langs = listOf("device", "tr", "en", "ja", "de", "fr")
                val nxt = langs[(langs.indexOf(curPlayerSettings.preferredAudioLanguage).coerceAtLeast(0) + 1) % langs.size]
                playerSettingsDataStore.setPreferredAudioLanguage(nxt)
            }
            "set_sub_lang" -> scope.launch {
                val langs = listOf("tr", "en", "de", "fr", "es")
                val nxt = langs[(langs.indexOf(curPlayerSettings.subtitleStyle.preferredLanguage).coerceAtLeast(0) + 1) % langs.size]
                playerSettingsDataStore.setSubtitlePreferredLanguage(nxt)
            }
            "set_sub_size" -> scope.launch {
                val sizes = listOf(80, 100, 120, 140, 160)
                val nxt = sizes[(sizes.indexOf(curPlayerSettings.subtitleStyle.size).coerceAtLeast(0) + 1) % sizes.size]
                playerSettingsDataStore.setSubtitleSize(nxt)
            }
            "set_libass" -> scope.launch { playerSettingsDataStore.setUseLibass(!curPlayerSettings.useLibass) }
            "set_rm_addon" -> scope.launch {
                val u = obj.optString("str_val")
                if (u.isNotBlank()) {
                    addonRepository.removeAddon(u)
                    settingsStatusMsg = "Eklenti kaldırıldı."
                    emitSettings()
                }
            }
        }
    }

    fun onPlayerExited() {
        if (currentScreen == "streams") emitStreams(latestStreamState)
        else if (currentScreen == "detail") emitDetail()
        else emitHome()
    }

    private fun pushScreen(next: String) {
        if (currentScreen != next) {
            backStack.addLast(currentScreen)
            currentScreen = next
        }
    }

    private fun navigateBack() {
        if (currentScreen == "streams") closeStreamSession()
        val prev = backStack.removeLastOrNull() ?: "home"
        currentScreen = prev
        when (prev) {
            "home" -> emitHome()
            "detail" -> emitDetail()
            "streams" -> emitStreams(latestStreamState)
            "search" -> emitSearch(false)
            "settings" -> emitSettings()
        }
    }

    private fun closeStreamSession() {
        streamResolveJob?.cancel(); streamResolveJob = null
        streamJob?.cancel(); streamJob = null
        streamVm?.cancelStreamsLoad()
        streamVm = null
        streamStore?.clear(); streamStore = null
    }

    fun destroy() {
        closeStreamSession()
        playerHost.stop()
    }
}
