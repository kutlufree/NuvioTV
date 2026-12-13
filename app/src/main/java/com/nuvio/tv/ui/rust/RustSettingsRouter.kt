package com.nuvio.tv.ui.rust

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.simkl.SimklAnimeIdPreference
import com.nuvio.tv.data.simkl.SimklConnectionMode
import com.nuvio.tv.data.simkl.SimklRewatchMode
import com.nuvio.tv.data.local.*
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.settings.*
import kotlinx.coroutines.launch

private fun <T> cycleEnum(list: List<T>, current: T): T {
    if (list.isEmpty()) return current
    val idx = list.indexOf(current)
    return list[(idx + 1) % list.size]
}

@Composable
internal fun RustSettingsRouter(
    onNavigateToAddons: () -> Unit,
    onNavigateToPlugins: () -> Unit,
    onNavigateToCatalogOrder: () -> Unit,
    onNavigateToCollections: () -> Unit,
    onNavigateToAuthQrSignIn: () -> Unit,
    onNavigateToManageProfiles: () -> Unit,
    onNavigateToSupportersContributors: () -> Unit,
    onNavigateToLicensesAttributions: () -> Unit,
    onNavigateToWatchParty: () -> Unit = {},
    initialPage: String = "root",
    onStandaloneBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(initialPage) }
    BackHandler(enabled = page != initialPage) {
        page = when {
            page.startsWith("playback_") -> "playback"
            page.startsWith("layout_") -> "layout"
            page in setOf("simkl", "trakt", "tracking_sources") -> "tracking"
            else -> initialPage
        }
    }

    val playbackVm: PlaybackSettingsViewModel = hiltViewModel()
    val debridVm: DebridSettingsViewModel = hiltViewModel()
    val tmdbVm: TmdbSettingsViewModel = hiltViewModel()
    val mdbVm: MDBListSettingsViewModel = hiltViewModel()
    val animeVm: AnimeSkipSettingsViewModel = hiltViewModel()
    val themeVm: ThemeSettingsViewModel = hiltViewModel()
    val layoutVm: LayoutSettingsViewModel = hiltViewModel()
    val advVm: AdvancedSettingsViewModel = hiltViewModel()
    val simklVm: SimklSettingsViewModel = hiltViewModel()
    val traktVm: TraktViewModel = hiltViewModel()
    val trackingVm: TrackingSettingsViewModel = hiltViewModel()

    val ps by playbackVm.playerSettings.collectAsState(initial = PlayerSettings())
    val transparentLb by playbackVm.transparentLetterbox.collectAsState(initial = false)
    val zeroDovi by playbackVm.zeroDoviLevel5.collectAsState(initial = false)
    val releaseDec by playbackVm.releaseDecoderOnBackground.collectAsState(initial = false)
    val debrid by debridVm.uiState.collectAsState()
    val tmdb by tmdbVm.uiState.collectAsState()
    val mdb by mdbVm.uiState.collectAsState()
    val animeEnabled by animeVm.enabled.collectAsState()
    val animeClientId by animeVm.clientId.collectAsState()
    val theme by themeVm.uiState.collectAsState()
    val layout by layoutVm.uiState.collectAsState()
    val adv by advVm.uiState.collectAsState()
    val simkl by simklVm.uiState.collectAsState()
    val trakt by traktVm.uiState.collectAsState()
    val tracking by trackingVm.uiState.collectAsState()

    val activeProf = Native.profileName.ifBlank { "Ana Profil" }

    when (page) {
        "root" -> {
            val activeDebrid = debrid.activeResolverProvider?.displayName ?: (if (debrid.enabled) "Açık" else "Kapalı")
            val items = listOf(
                RustMenuItem("Hesap Ayrıntıları", "QR giriş ve hesap durumu", "HESAP & PROFİLLER", "account", onClick = onNavigateToAuthQrSignIn),
                RustMenuItem("Profil Değiştir", "Geçerli: $activeProf", "HESAP & PROFİLLER", "profile", onClick = onNavigateToManageProfiles),
                RustMenuItem("Watch Party", "Birlikte izleme odasına katıl", "HESAP & PROFİLLER", "profile", onClick = onNavigateToWatchParty),
                RustMenuItem("Eklentiler", "Eklenti ekle, kaldır ve yönet", "EKLENTİLER & İÇERİK", "addon", onClick = onNavigateToAddons),
                RustMenuItem("Plugin'ler", "Yerel sağlayıcılar ve eklentiler", "EKLENTİLER & İÇERİK", "addon", onClick = onNavigateToPlugins),
                RustMenuItem("Katalog Sırası", "Ana ekran sıralamasını düzenle", "EKLENTİLER & İÇERİK", "chevron", onClick = onNavigateToCatalogOrder),
                RustMenuItem("Koleksiyonlar", "Özel koleksiyonları yönet", "EKLENTİLER & İÇERİK", "chevron", onClick = onNavigateToCollections),
                RustMenuItem("Debrid Hizmeti", "Aktif: $activeDebrid", "DEBRID & SERVİSLER", "link") { page = "debrid" },
                RustMenuItem("Bağlantı Filtreleme", "Kalite: ${debrid.streamMinimumQuality.name} · Sıra: ${debrid.streamSortMode.name}", "DEBRID & SERVİSLER", "link") { page = "debrid_filter" },
                RustMenuItem("TMDB Ayarları", if (tmdb.enabled) "Açık · Dil: ${tmdb.language}" else "Kapalı", "DEBRID & SERVİSLER", "chevron") { page = "tmdb" },
                RustMenuItem("İzleme Takibi (Trakt & Simkl)", "Simkl: ${simkl.mode.name} · Trakt: ${trakt.mode.name}", "DEBRID & SERVİSLER", "link") { page = "tracking" },
                RustMenuItem("MDBList Puanları", if (mdb.enabled) "Açık" else "Kapalı", "DEBRID & SERVİSLER", "chevron") { page = "mdblist" },
                RustMenuItem("Anime-Skip", if (animeEnabled) "Açık" else "Kapalı", "DEBRID & SERVİSLER", "chevron") { page = "animeskip" },
                RustMenuItem("Oynatma Ayarları", "Motor: ${ps.internalPlayerEngine.name} · AFR: ${ps.frameRateMatchingMode.name}", "OYNATMA & GÖRÜNÜM", "play") { page = "playback" },
                RustMenuItem("Görünüm ve Tema", "Tema: ${theme.selectedTheme.name} · Font: ${theme.selectedFont.name}", "OYNATMA & GÖRÜNÜM", "palette") { page = "appearance" },
                RustMenuItem("Ana Sayfa ve İçerik Düzeni", "Hero, Devam Et, Fragman ve Bölüm tercihleri", "OYNATMA & GÖRÜNÜM", "palette") { page = "layout" },
                RustMenuItem("Gelişmiş Sistem", "HUD, bellek ve P2P/Torrent", "SİSTEM", "gear") { page = "advanced" },
                RustMenuItem("Hakkında", "NuvioTV v${BuildConfig.VERSION_NAME} · Rust 720p UI", "SİSTEM", "chevron") { page = "about" }
            )
            RustMenuScreen("Ayarlar", "Debrid & Nuvio Yapılandırması", "gear", "Açmak için OK · Geri için BACK", items)
        }

        "debrid" -> {
            val providers = DebridProviders.visible()
            val curProv = debrid.activeResolverProvider?.displayName ?: debrid.preferredResolverProviderId.ifBlank { "Otomatik" }
            val items = buildList {
                add(RustMenuItem("Debrid Hizmeti Aktif", "Çözümleme ve oynatma için kullan", "GENEL", "link", toggle = debrid.enabled) {
                    debridVm.onEvent(DebridSettingsEvent.ToggleEnabled(!debrid.enabled))
                })
                add(RustMenuItem("Bulut Kütüphanesi", "Debrid bulut dosyalarını göster", "GENEL", "link", toggle = debrid.cloudLibraryEnabled) {
                    debridVm.setCloudLibraryEnabled(!debrid.cloudLibraryEnabled)
                })
                add(RustMenuItem("Tercih Edilen Sağlayıcı", "Seçili: $curProv (Değiştirmek için OK)", "GENEL", "chevron") {
                    val ids = providers.map { it.id }
                    if (ids.isNotEmpty()) debridVm.setPreferredResolverProviderId(cycleEnum(ids, debrid.preferredResolverProviderId))
                })
                add(RustMenuItem("Anlık Oynatma Hazırlığı", if (debrid.instantPlaybackPreparationLimit > 0) "Açık (${debrid.instantPlaybackPreparationLimit})" else "Kapalı", "GENEL", "play", toggle = debrid.instantPlaybackPreparationLimit > 0) {
                    debridVm.setInstantPlaybackPreparationEnabled(debrid.instantPlaybackPreparationLimit == 0)
                })
                providers.forEach { p ->
                    val hasKey = debrid.apiKeyFor(p.id).isNotBlank()
                    add(RustMenuItem("${p.displayName} API Anahtarı", if (hasKey) "Kayıtlı (Değiştirmek için OK)" else "Ayarlanmamış (Eklemek için OK)", "SAĞLAYICI ANAHTARLARI", "account") {
                        askText(context, "${p.displayName} API Key") { key ->
                            debridVm.saveProviderCredential(p.id, key)
                        }
                    })
                }
            }
            RustMenuScreen("Debrid Hizmeti", "Sağlayıcılar & API", "link", "Değiştirmek için OK · Geri için BACK", items)
        }

        "debrid_filter" -> {
            val maxOpts = listOf(0, 10, 25, 50, 100)
            val items = listOf(
                RustMenuItem("Sıralama Modu", debrid.streamSortMode.name, "FİLTRELEME", "chevron") {
                    debridVm.setStreamSortMode(cycleEnum(DebridStreamSortMode.entries, debrid.streamSortMode))
                },
                RustMenuItem("Minimum Kalite", debrid.streamMinimumQuality.name, "FİLTRELEME", "chevron") {
                    debridVm.setStreamMinimumQuality(cycleEnum(DebridStreamMinimumQuality.entries, debrid.streamMinimumQuality))
                },
                RustMenuItem("Dolby Vision Filtresi", debrid.streamDolbyVisionFilter.name, "FİLTRELEME", "chevron") {
                    debridVm.setStreamDolbyVisionFilter(cycleEnum(DebridStreamFeatureFilter.entries, debrid.streamDolbyVisionFilter))
                },
                RustMenuItem("HDR Filtresi", debrid.streamHdrFilter.name, "FİLTRELEME", "chevron") {
                    debridVm.setStreamHdrFilter(cycleEnum(DebridStreamFeatureFilter.entries, debrid.streamHdrFilter))
                },
                RustMenuItem("Kodek Filtresi", debrid.streamCodecFilter.name, "FİLTRELEME", "chevron") {
                    debridVm.setStreamCodecFilter(cycleEnum(DebridStreamCodecFilter.entries, debrid.streamCodecFilter))
                },
                RustMenuItem("Maksimum Sonuç", if (debrid.streamMaxResults == 0) "Sınırsız" else "${debrid.streamMaxResults} kaynak", "FİLTRELEME", "chevron") {
                    debridVm.setStreamMaxResults(cycleEnum(maxOpts, debrid.streamMaxResults))
                },
                RustMenuItem("Sonuçları Biçimlendir", "Sunucu sonuçlarına şablon uygula", "BİÇİM", "chevron", toggle = debrid.formatServerResults) {
                    debridVm.setFormatServerResults(!debrid.formatServerResults)
                },
                RustMenuItem("Şablonları Sıfırla", "İsim ve açıklama şablonlarını sıfırla", "BİÇİM", "trash") {
                    debridVm.resetFormatterTemplates()
                }
            )
            RustMenuScreen("Bağlantı Filtreleme", "Kaynak sıralama ve kalite kuralları", "link", "Değiştirmek için OK · Geri için BACK", items)
        }

        "tmdb" -> {
            val langs = listOf("tr", "en", "de", "fr", "es")
            val items = listOf(
                RustMenuItem("TMDB Zenginleştirme", "Meta veri ve görseller için TMDB kullan", "GENEL", "chevron", toggle = tmdb.enabled) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleEnabled(!tmdb.enabled))
                },
                RustMenuItem("TMDB Dili", "Seçili: ${tmdb.language.uppercase()}", "GENEL", "chevron") {
                    tmdbVm.onEvent(TmdbSettingsEvent.SetLanguage(cycleEnum(langs, tmdb.language)))
                },
                RustMenuItem("Ana Sayfada TMDB", "Modern ana sayfayı TMDB ile zenginleştir", "DETAYLAR", "chevron", toggle = tmdb.modernHomeEnabled) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleModernHomeEnabled(!tmdb.modernHomeEnabled))
                },
                RustMenuItem("İzlemeye Devam Et Zenginleştir", "CW öğelerini TMDB ile güncelle", "DETAYLAR", "chevron", toggle = tmdb.enrichContinueWatching) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleEnrichContinueWatching(!tmdb.enrichContinueWatching))
                },
                RustMenuItem("Görseller & Logolar", "Poster, arka plan ve logo getir", "DETAYLAR", "chevron", toggle = tmdb.useArtwork) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleArtwork(!tmdb.useArtwork))
                },
                RustMenuItem("Temel Bilgiler", "Başlık, yıl, türler", "DETAYLAR", "chevron", toggle = tmdb.useBasicInfo) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleBasicInfo(!tmdb.useBasicInfo))
                },
                RustMenuItem("Detay Açıklamaları", "Özet ve süre bilgisi", "DETAYLAR", "chevron", toggle = tmdb.useDetails) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleDetails(!tmdb.useDetails))
                },
                RustMenuItem("Oyuncular", "Kadro bilgisi", "DETAYLAR", "chevron", toggle = tmdb.useCredits) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleCredits(!tmdb.useCredits))
                },
                RustMenuItem("Bölüm Bilgileri", "Bölüm özetleri ve kapak görselleri", "DETAYLAR", "chevron", toggle = tmdb.useEpisodes) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleEpisodes(!tmdb.useEpisodes))
                },
                RustMenuItem("Sezon Posterleri", "Sezon kapakları", "DETAYLAR", "chevron", toggle = tmdb.useSeasonPosters) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleSeasonPosters(!tmdb.useSeasonPosters))
                },
                RustMenuItem("Benzer İçerikler", "Detay sayfasında benzerleri göster", "DETAYLAR", "chevron", toggle = tmdb.useMoreLikeThis) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleMoreLikeThis(!tmdb.useMoreLikeThis))
                },
                RustMenuItem("Fragmanlar", "TMDB fragmanlarını kullan", "DETAYLAR", "play", toggle = tmdb.useTrailers) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleTrailers(!tmdb.useTrailers))
                },
                RustMenuItem("Koleksiyonlar", "TMDB film serileri", "DETAYLAR", "chevron", toggle = tmdb.useCollections) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleCollections(!tmdb.useCollections))
                }
            )
            RustMenuScreen("TMDB Ayarları", "Meta veri ve dil tercihleri", "gear", "Değiştirmek için OK · Geri için BACK", items)
        }

        "mdblist" -> {
            val items = listOf(
                RustMenuItem("MDBList Aktif", "Ekstra puanları etkinleştir", "GENEL", "chevron", toggle = mdb.enabled) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleEnabled(!mdb.enabled))
                },
                RustMenuItem("MDBList API Anahtarı", if (mdb.apiKey.isNotBlank()) "Kayıtlı (Değiştirmek için OK)" else "Ayarlanmamış (Eklemek için OK)", "GENEL", "account") {
                    askText(context, "MDBList API Key") { key -> mdbVm.validateAndSaveApiKey(key) {} }
                },
                RustMenuItem("Hero Üzerinde Göster", "Ana bannerda puan rozetleri", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showOnHero) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleShowOnHero(!mdb.showOnHero))
                },
                RustMenuItem("IMDb", "IMDb puanını göster", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showImdb) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleImdb(!mdb.showImdb))
                },
                RustMenuItem("TMDb", "TMDb puanını göster", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showTmdb) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleTmdb(!mdb.showTmdb))
                },
                RustMenuItem("Trakt", "Trakt puanını göster", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showTrakt) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleTrakt(!mdb.showTrakt))
                },
                RustMenuItem("Rotten Tomatoes", "Eleştirmen puanı", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showTomatoes) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleTomatoes(!mdb.showTomatoes))
                },
                RustMenuItem("Letterboxd", "Letterboxd puanı", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showLetterboxd) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleLetterboxd(!mdb.showLetterboxd))
                },
                RustMenuItem("Metacritic", "Metacritic puanı", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showMetacritic) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleMetacritic(!mdb.showMetacritic))
                },
                RustMenuItem("MyAnimeList", "MAL puanı", "PUAN KAYNAKLARI", "chevron", toggle = mdb.showMal) {
                    mdbVm.onEvent(MDBListSettingsEvent.ToggleMal(!mdb.showMal))
                }
            )
            RustMenuScreen("MDBList Puanları", if (mdb.isConnected) "Bağlı" else "Bağlı Değil", "gear", "Değiştirmek için OK · Geri için BACK", items)
        }

        "animeskip" -> {
            val items = listOf(
                RustMenuItem("Anime-Skip Aktif", "Anime açılış/kapanış bölümlerini atla", "GENEL", "play", toggle = animeEnabled) {
                    animeVm.setEnabled(!animeEnabled)
                },
                RustMenuItem("Client ID", if (animeClientId.isNotBlank()) animeClientId else "Ayarlanmamış (Eklemek için OK)", "GENEL", "account") {
                    askText(context, "Anime-Skip Client ID") { id -> animeVm.validateAndSave(id) {} }
                }
            )
            RustMenuScreen("Anime-Skip", "Otomatik anime intro atlama", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback" -> {
            val items = listOf(
                RustMenuItem("Ses Ayarları", "Dil, gecikme, stereo ve gece modu", "ALT MENÜLER", "chevron") { page = "playback_audio" },
                RustMenuItem("Altyazı Ayarları", "Dil, boyut, kenarlık ve libass", "ALT MENÜLER", "chevron") { page = "playback_sub" },
                RustMenuItem("Video & Dolby Vision", "DV5/DV7 dönüşüm, HDR10+ ve MPV HW decode", "ALT MENÜLER", "chevron") { page = "playback_video" },
                RustMenuItem("P2P / Torrent", "P2P aktarım ve önbellek temizleme", "ALT MENÜLER", "chevron") { page = "playback_p2p" },
                RustMenuItem("Oynatıcı Tercihi", ps.playerPreference.name, "MOTOR & GÖRÜNTÜ", "play") {
                    scope.launch { playbackVm.setPlayerPreference(cycleEnum(PlayerPreference.entries, ps.playerPreference)) }
                },
                RustMenuItem("Dahili Oynatıcı Motoru", ps.internalPlayerEngine.name, "MOTOR & GÖRÜNTÜ", "play") {
                    scope.launch { playbackVm.setInternalPlayerEngine(cycleEnum(InternalPlayerEngine.entries, ps.internalPlayerEngine)) }
                },
                RustMenuItem("Hata Durumunda Motor Değiştir", "Exo/MPV arası otomatik geçiş", "MOTOR & GÖRÜNTÜ", "chevron", toggle = ps.autoSwitchInternalPlayerOnError) {
                    scope.launch { playbackVm.setAutoSwitchInternalPlayerOnError(!ps.autoSwitchInternalPlayerOnError) }
                },
                RustMenuItem("Kare Hızı Eşleştirme (AFR)", ps.frameRateMatchingMode.name, "MOTOR & GÖRÜNTÜ", "chevron") {
                    scope.launch { playbackVm.setFrameRateMatchingMode(cycleEnum(FrameRateMatchingMode.entries, ps.frameRateMatchingMode)) }
                },
                RustMenuItem("Çözünürlük Eşleştirme", "TV çözünürlüğünü içeriğe uydur", "MOTOR & GÖRÜNTÜ", "chevron", toggle = ps.resolutionMatchingEnabled) {
                    scope.launch { playbackVm.setResolutionMatchingEnabled(!ps.resolutionMatchingEnabled) }
                },
                RustMenuItem("Harici Oynatıcı Altyazıları", "Harici oynatıcıya altyazı gönder", "HARİCİ OYNATICI", "chevron", toggle = ps.externalPlayerForwardSubtitles) {
                    scope.launch { playbackVm.setExternalPlayerForwardSubtitles(!ps.externalPlayerForwardSubtitles) }
                },
                RustMenuItem("Girişleri Atla (Skip Intro)", "Intro / Özet atlama butonu", "ARAYÜZ & KONTROL", "chevron", toggle = ps.skipIntroEnabled) {
                    scope.launch { playbackVm.setSkipIntroEnabled(!ps.skipIntroEnabled) }
                },
                RustMenuItem("Ebeveyn Rehberi Uyarısı", "Başlangıçta yaş/içerik uyarısı", "ARAYÜZ & KONTROL", "chevron", toggle = ps.parentalGuideEnabled) {
                    scope.launch { playbackVm.setParentalGuideEnabled(!ps.parentalGuideEnabled) }
                },
                RustMenuItem("Yükleme Ekranı", "Başlangıç yükleme katmanı", "ARAYÜZ & KONTROL", "chevron", toggle = ps.loadingOverlayEnabled) {
                    scope.launch { playbackVm.setLoadingOverlayEnabled(!ps.loadingOverlayEnabled) }
                },
                RustMenuItem("Duraklatma Ekranı", "Duraklatınca bilgi katmanını göster", "ARAYÜZ & KONTROL", "chevron", toggle = ps.pauseOverlayEnabled) {
                    scope.launch { playbackVm.setPauseOverlayEnabled(!ps.pauseOverlayEnabled) }
                },
                RustMenuItem("Oynatıcı Saati (OSD)", "Sağ üstte saat ve bitiş zamanı", "ARAYÜZ & KONTROL", "chevron", toggle = ps.osdClockEnabled) {
                    scope.launch { playbackVm.setOsdClockEnabled(!ps.osdClockEnabled) }
                },
                RustMenuItem("Bölüm İşaretleri (Chapters)", "İlerleme çubuğunda bölümleri göster", "ARAYÜZ & KONTROL", "chevron", toggle = ps.exoChaptersEnabled) {
                    scope.launch { playbackVm.setExoChaptersEnabled(!ps.exoChaptersEnabled) }
                },
                RustMenuItem("Bölüm Başlığı Göster", "İlerleme çubuğu üstünde bölüm adı", "ARAYÜZ & KONTROL", "chevron", toggle = ps.chapterTitleEnabled) {
                    scope.launch { playbackVm.setChapterTitleEnabled(!ps.chapterTitleEnabled) }
                }
            )
            RustMenuScreen("Oynatma", "Motor, AFR ve oynatıcı tercihleri", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback_video" -> {
            val items = listOf(
                RustMenuItem("DV5 -> DV8.1 Dönüştür", "Dolby Vision Profile 5 uyumluluğu", "DOLBY VISION", "play", toggle = ps.dv5ToDv81Enabled) {
                    scope.launch { playbackVm.setDv5ToDv81Enabled(!ps.dv5ToDv81Enabled) }
                },
                RustMenuItem("DV7 İşleme Modu", ps.dv7HandlingMode.name, "DOLBY VISION", "chevron") {
                    scope.launch { playbackVm.setDv7HandlingMode(cycleEnum(Dv7HandlingMode.entries, ps.dv7HandlingMode)) }
                },
                RustMenuItem("DV7->8.1 Eşlemeyi Koru", "Preserve mapping enabled", "DOLBY VISION", "chevron", toggle = ps.dv7ToDv81PreserveMappingEnabled) {
                    scope.launch { playbackVm.setDv7ToDv81PreserveMappingEnabled(!ps.dv7ToDv81PreserveMappingEnabled) }
                },
                RustMenuItem("HDR10+ SEI Temizle", "HDR10+ ek bilgisini soy", "DOLBY VISION", "chevron", toggle = ps.stripHdr10PlusSei) {
                    scope.launch { playbackVm.setStripHdr10PlusSei(!ps.stripHdr10PlusSei) }
                },
                RustMenuItem("Zero DoVi Level 5", "Dolby Vision L5 kırpma sıfırlama", "DOLBY VISION", "chevron", toggle = zeroDovi) {
                    scope.launch { playbackVm.setZeroDoviLevel5(!zeroDovi) }
                },
                RustMenuItem("MPV Donanım Dekodlama", ps.mpvHardwareDecodeMode.name, "MPV MOTORU", "chevron") {
                    scope.launch { playbackVm.setMpvHardwareDecodeMode(cycleEnum(MpvHardwareDecodeMode.entries, ps.mpvHardwareDecodeMode)) }
                },
                RustMenuItem("MPV Hi10p Yazılımsal Yedek", "10-bit H264 için yazılımsal fallback", "MPV MOTORU", "chevron", toggle = ps.mpvHi10pGnextSoftwareFallbackEnabled) {
                    scope.launch { playbackVm.setMpvHi10pGnextSoftwareFallbackEnabled(!ps.mpvHi10pGnextSoftwareFallbackEnabled) }
                },
                RustMenuItem("Şeffaf Letterbox", "Siyah barları şeffaflaştır", "DİĞER", "chevron", toggle = transparentLb) {
                    scope.launch { playbackVm.setTransparentLetterbox(!transparentLb) }
                },
                RustMenuItem("Arka Planda Dekoderi Bırak", "Uygulama arka plana geçince serbest bırak", "DİĞER", "chevron", toggle = releaseDec) {
                    scope.launch { playbackVm.setReleaseDecoderOnBackground(!releaseDec) }
                }
            )
            RustMenuScreen("Video & Dolby Vision", "DV dönüşüm ve donanım dekoder", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback_audio" -> {
            val langs = listOf("device", "tr", "en", "ja", "de", "fr")
            val decOpts = listOf(0, 1, 2)
            val decLabel = when (ps.decoderPriority) { 0 -> "Kapalı"; 2 -> "Uygulama (FFmpeg) Tercihli"; else -> "Açık (Otomatik)" }
            val items = listOf(
                RustMenuItem("Tercih Edilen Ses Dili", ps.preferredAudioLanguage.uppercase(), "DİL", "chevron") {
                    scope.launch { playbackVm.setPreferredAudioLanguage(cycleEnum(langs, ps.preferredAudioLanguage)) }
                },
                RustMenuItem("Dekoder Önceliği", decLabel, "SES İŞLEME", "chevron") {
                    scope.launch { playbackVm.setDecoderPriority(cycleEnum(decOpts, ps.decoderPriority)) }
                },
                RustMenuItem("Surround Sesi Stereoya İndir", "Downmix (FFmpeg dekoder gerektirir)", "SES İŞLEME", "chevron", toggle = ps.downmixEnabled) {
                    scope.launch { playbackVm.setDownmixEnabled(!ps.downmixEnabled) }
                },
                RustMenuItem("Çıkış Kanalları", ps.audioOutputChannels.name, "SES İŞLEME", "chevron") {
                    scope.launch { playbackVm.setAudioOutputChannels(cycleEnum(AudioOutputChannels.entries, ps.audioOutputChannels)) }
                },
                RustMenuItem("Gece Modu", ps.nightMode.name, "SES İŞLEME", "chevron") {
                    scope.launch { playbackVm.setNightMode(cycleEnum(NightMode.entries, ps.nightMode)) }
                },
                RustMenuItem("Tünelli Oynatma (Tunneling)", "Donanımsal ses/görüntü senkronu", "SES İŞLEME", "chevron", toggle = ps.tunnelingEnabled) {
                    scope.launch { playbackVm.setTunnelingEnabled(!ps.tunnelingEnabled) }
                },
                RustMenuItem("Optik Passthrough Zorla", "AC3/DTS doğrudan aktarım", "SES İŞLEME", "chevron", toggle = ps.forceOpticalPassthrough) {
                    scope.launch { playbackVm.setForceOpticalPassthrough(!ps.forceOpticalPassthrough) }
                },
                RustMenuItem("Sessizliği Atla", "Sessiz bölümleri hızlandır", "SES İŞLEME", "chevron", toggle = ps.skipSilence) {
                    scope.launch { playbackVm.setSkipSilence(!ps.skipSilence) }
                },
                RustMenuItem("Cihaz Bazlı Ses Gecikmesi", "Her ses cihazı için gecikmeyi hatırla", "SES İŞLEME", "chevron", toggle = ps.rememberAudioDelayPerDevice) {
                    scope.launch { playbackVm.setRememberAudioDelayPerDevice(!ps.rememberAudioDelayPerDevice) }
                }
            )
            RustMenuScreen("Ses Ayarları", "Dil, downmix ve passthrough", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback_sub" -> {
            val langs = listOf("tr", "en", "de", "fr", "es", "ja")
            val sizes = listOf(80, 100, 110, 120, 135, 150, 175)
            val offsets = listOf(-10, 0, 5, 10, 15, 25)
            val st = ps.subtitleStyle
            val items = listOf(
                RustMenuItem("Tercih Edilen Altyazı Dili", st.preferredLanguage.uppercase(), "DİL", "chevron") {
                    scope.launch { playbackVm.setSubtitlePreferredLanguage(cycleEnum(langs, st.preferredLanguage)) }
                },
                RustMenuItem("Zorunlu Altyazılar (Forced)", "Yabancı konuşmalarda otomatik aç", "DİL", "chevron", toggle = st.useForcedSubtitles) {
                    scope.launch { playbackVm.setUseForcedSubtitles(!st.useForcedSubtitles) }
                },
                RustMenuItem("Sadece Tercih Edilen Diller", "Diğer dilleri listede gizle", "DİL", "chevron", toggle = st.showOnlyPreferredLanguages) {
                    scope.launch { playbackVm.setSubtitleShowOnlyPreferredLanguages(!st.showOnlyPreferredLanguages) }
                },
                RustMenuItem("SDH Etiketlerini Temizle", "[Müzik], [Gülüşme] gibi notları gizle", "STİL", "chevron", toggle = st.stripSdh) {
                    scope.launch { playbackVm.setSubtitleStripSdh(!st.stripSdh) }
                },
                RustMenuItem("Altyazı Boyutu", "%${st.size}", "STİL", "chevron") {
                    scope.launch { playbackVm.setSubtitleSize(cycleEnum(sizes, st.size)) }
                },
                RustMenuItem("Dikey Konum", "%${st.verticalOffset}", "STİL", "chevron") {
                    scope.launch { playbackVm.setSubtitleVerticalOffset(cycleEnum(offsets, st.verticalOffset)) }
                },
                RustMenuItem("Kalın Yazı (Bold)", "Altyazıları kalınlaştır", "STİL", "chevron", toggle = st.bold) {
                    scope.launch { playbackVm.setSubtitleBold(!st.bold) }
                },
                RustMenuItem("Dış Çizgi (Outline)", "Metin kenarlığı", "STİL", "chevron", toggle = st.outlineEnabled) {
                    scope.launch { playbackVm.setSubtitleOutlineEnabled(!st.outlineEnabled) }
                },
                RustMenuItem("Gölge", "Altyazı arkası gölge", "STİL", "chevron", toggle = st.shadowEnabled) {
                    scope.launch { playbackVm.setSubtitleShadowEnabled(!st.shadowEnabled) }
                },
                RustMenuItem("HDR Altyazı Stili", "HDR içerikte ayrı stil kullan", "STİL", "chevron", toggle = st.hdrStyleEnabled) {
                    scope.launch { playbackVm.setSubtitleHdrStyleEnabled(!st.hdrStyleEnabled) }
                },
                RustMenuItem("Libass Motorunu Kullan", "ASS/SSA gelişmiş altyazı işleyici", "MOTOR", "chevron", toggle = ps.useLibass) {
                    scope.launch { playbackVm.setUseLibass(!ps.useLibass) }
                },
                RustMenuItem("Libass İşleme Tipi", ps.libassRenderType.name, "MOTOR", "chevron") {
                    scope.launch { playbackVm.setLibassRenderType(cycleEnum(LibassRenderType.entries, ps.libassRenderType)) }
                },
                RustMenuItem("Libass Render Modu", ps.libassRenderMode.name, "MOTOR", "chevron") {
                    scope.launch { playbackVm.setLibassRenderMode(cycleEnum(LibassRenderMode.entries, ps.libassRenderMode)) }
                },
                RustMenuItem("Altyazı Stilini Sıfırla", "Varsayılan görünüme dön", "STİL", "trash") {
                    scope.launch { playbackVm.resetSubtitleAppearance() }
                }
            )
            RustMenuScreen("Altyazı Ayarları", "Dil, stil ve libass motoru", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback_p2p" -> {
            val items = listOf(
                RustMenuItem("P2P / Torrent Önbelleğini Temizle", "İndirilen geçici torrent parçalarını sil", "TORRENT", "trash") {
                    scope.launch { playbackVm.clearTorrentCache() }
                }
            )
            RustMenuScreen("P2P / Torrent", "Önbellek yönetimi", "gear", "Çalıştırmak için OK · Geri için BACK", items)
        }

        "appearance" -> {
            val items = listOf(
                RustMenuItem("Tema Rengi", theme.selectedTheme.name, "TEMA", "palette") {
                    themeVm.onEvent(ThemeSettingsEvent.SelectTheme(cycleEnum(theme.availableThemes, theme.selectedTheme)))
                },
                RustMenuItem("Yazı Tipi", theme.selectedFont.name, "TEMA", "palette") {
                    themeVm.onEvent(ThemeSettingsEvent.SelectFont(cycleEnum(theme.availableFonts, theme.selectedFont)))
                },
                RustMenuItem("AMOLED Modu", "Tam siyah arka plan", "TEMA", "palette", toggle = theme.amoledMode) {
                    themeVm.onEvent(ThemeSettingsEvent.ToggleAmoledMode(!theme.amoledMode))
                },
                RustMenuItem("AMOLED Yüzeyler", "Kart yüzeylerini koyulaştır", "TEMA", "palette", toggle = theme.amoledSurfacesMode) {
                    themeVm.onEvent(ThemeSettingsEvent.ToggleAmoledSurfacesMode(!theme.amoledSurfacesMode))
                }
            )
            RustMenuScreen("Görünüm ve Tema", "Renkler ve yazı tipi", "palette", "Değiştirmek için OK · Geri için BACK", items)
        }

        "layout" -> {
            val items = listOf(
                RustMenuItem("Hero Bölümü", "Ana sayfa üst büyük vitrin", "ANA SAYFA", "palette", toggle = layout.heroSectionEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetHeroSectionEnabled(!layout.heroSectionEnabled))
                },
                RustMenuItem("İzlemeye Devam Et", "Ana sayfada CW satırını göster", "ANA SAYFA", "play", toggle = layout.continueWatchingEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetContinueWatchingEnabled(!layout.continueWatchingEnabled))
                },
                RustMenuItem("CW Bölüm Küçük Resimleri", "Dizilerde bölüm görseli kullan", "ANA SAYFA", "chevron", toggle = layout.useEpisodeThumbnailsInCw) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetUseEpisodeThumbnailsInCw(!layout.useEpisodeThumbnailsInCw))
                },
                RustMenuItem("En Son İzlenen Bölümden Devam", "Next Up hesaplaması", "ANA SAYFA", "chevron", toggle = layout.nextUpFromFurthestEpisode) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetNextUpFromFurthestEpisode(!layout.nextUpFromFurthestEpisode))
                },
                RustMenuItem("Yayınlanmamış Next Up", "Gelecek bölümleri CW'de göster", "ANA SAYFA", "chevron", toggle = layout.showUnairedNextUp) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetShowUnairedNextUp(!layout.showUnairedNextUp))
                },
                RustMenuItem("İzlenmemiş Bölümleri Bulanıklaştır", "Spoiler koruması", "DETAY & BÖLÜMLER", "chevron", toggle = layout.blurUnwatchedEpisodes) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetBlurUnwatchedEpisodes(!layout.blurUnwatchedEpisodes))
                },
                RustMenuItem("Sezon Posterleri", "Sezonlarda ayrı kapak göster", "DETAY & BÖLÜMLER", "chevron", toggle = layout.detailSeasonPostersEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetDetailSeasonPostersEnabled(!layout.detailSeasonPostersEnabled))
                },
                RustMenuItem("Rastgele Bölüm Butonu", "Detay sayfasında rastgele oynat", "DETAY & BÖLÜMLER", "chevron", toggle = layout.randomEpisodeEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetRandomEpisodeEnabled(!layout.randomEpisodeEnabled))
                },
                RustMenuItem("Fragman Butonu", "Detayda fragman oynat butonu", "FRAGMAN", "play", toggle = layout.detailPageTrailerButtonEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetDetailPageTrailerButtonEnabled(!layout.detailPageTrailerButtonEnabled))
                },
                RustMenuItem("4K Fragman Tercihi", "Mümkünse 4K fragman aç", "FRAGMAN", "play", toggle = layout.trailer4kEnabled) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetTrailer4kEnabled(!layout.trailer4kEnabled))
                },
                RustMenuItem("Kütüphane Rozeti", "Kartlarda kütüphane işareti", "DİĞER", "chevron", toggle = layout.showLibraryBadge) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetShowLibraryBadge(!layout.showLibraryBadge))
                },
                RustMenuItem("Tam Çıkış Tarihi", "Gün/Ay/Yıl göster", "DİĞER", "chevron", toggle = layout.showFullReleaseDate) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetShowFullReleaseDate(!layout.showFullReleaseDate))
                },
                RustMenuItem("Yayınlanmamış İçerikleri Gizle", "Henüz çıkmamış filmleri sakla", "DİĞER", "chevron", toggle = layout.hideUnreleasedContent) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetHideUnreleasedContent(!layout.hideUnreleasedContent))
                },
                RustMenuItem("Takvimi Gizle", "Takvim sekmesini gizle", "DİĞER", "chevron", toggle = layout.hideCalendar) {
                    layoutVm.onEvent(LayoutSettingsEvent.SetHideCalendar(!layout.hideCalendar))
                }
            )
            RustMenuScreen("Ana Sayfa ve İçerik Düzeni", "Vitrin, bölüm ve spoiler tercihleri", "palette", "Değiştirmek için OK · Geri için BACK", items)
        }

        "advanced" -> {
            val items = listOf(
                RustMenuItem("Hızlı Yatay Gezinme", "Odak hareketini hızlandır", "PERFORMANS", "gear", toggle = adv.fastHorizontalNavigationEnabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetFastHorizontalNavigationEnabled(!adv.fastHorizontalNavigationEnabled))
                },
                RustMenuItem("Oynatıcı İstatistik HUD", "Video/ses kodek & FPS göstergesi", "TANILAMA", "gear", toggle = adv.playerStatsHudEnabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetPlayerStatsHudEnabled(!adv.playerStatsHudEnabled))
                },
                RustMenuItem("Oynatma Hata Raporları", "Hata durumunda kod üret", "TANILAMA", "gear", toggle = adv.playbackIssueReportsEnabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetPlaybackIssueReportsEnabled(!adv.playbackIssueReportsEnabled))
                },
                RustMenuItem("RGB565 Bellek Modu", "Düşük RAM'li TV'lerde görsel belleğini azalt", "BELLEK", "gear", toggle = adv.rgb565Enabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetRgb565Enabled(!adv.rgb565Enabled))
                },
                RustMenuItem("Donanımsal Bitmapler", "GPU bitmap önbelleği", "BELLEK", "gear", toggle = adv.hardwareBitmapsEnabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetHardwareBitmapsEnabled(!adv.hardwareBitmapsEnabled))
                },
                RustMenuItem("Sentry Hata Kaydı", "Çökme raporlarını gönder", "TANILAMA", "gear", toggle = adv.sentryEnabled) {
                    advVm.onEvent(AdvancedSettingsEvent.SetSentryEnabled(!adv.sentryEnabled))
                }
            )
            RustMenuScreen("Gelişmiş Sistem", "Performans, bellek ve tanılama", "gear", "Değiştirmek için OK · Geri için BACK", items)
        }


        "tracking" -> {
            val simklSub = when (simkl.mode) {
                SimklConnectionMode.CONNECTED -> "Bağlı: ${simkl.username ?: "Simkl"}"
                SimklConnectionMode.AWAITING_APPROVAL -> "Onay bekleniyor: ${simkl.userCode.orEmpty()}"
                SimklConnectionMode.DISCONNECTED -> "Bağlı Değil (Bağlamak için OK)"
            }
            val traktSub = when (trakt.mode) {
                TraktConnectionMode.CONNECTED -> "Bağlı: ${trakt.username ?: "Trakt"}"
                TraktConnectionMode.AWAITING_APPROVAL -> "Onay bekleniyor: ${trakt.deviceUserCode.orEmpty()}"
                TraktConnectionMode.DISCONNECTED -> "Bağlı Değil (Bağlamak için OK)"
            }
            val items = listOf(
                RustMenuItem("Simkl Hesabı", simklSub, "HESAPLAR", "link") { page = "simkl" },
                RustMenuItem("Trakt Hesabı", traktSub, "HESAPLAR", "link") { page = "trakt" },
                RustMenuItem("İzleme & Kütüphane Kaynakları", "İlerleme: ${tracking.watchProgressSource.name} · Kütüphane: ${tracking.librarySourceMode.name}", "SENKRONİZASYON", "gear") { page = "tracking_sources" }
            )
            RustMenuScreen("İzleme Takibi", "Simkl, Trakt & Senkronizasyon", "link", "Açmak için OK · Geri için BACK", items)
        }

        "simkl" -> {
            if (simkl.mode == SimklConnectionMode.AWAITING_APPROVAL && !simkl.userCode.isNullOrBlank()) {
                val url = simkl.verificationUri ?: "https://simkl.com/pin"
                val qr = remember(url) { runCatching { QrCodeGenerator.generate(url, 420, margin = 1) }.getOrNull() }
                val sub = buildString {
                    appendLine("Tarayıcıdan adrese gidip kodu girin:")
                    appendLine(url)
                    simkl.statusMessage?.let { appendLine(it) }
                    simkl.errorMessage?.let { append("Hata: $it") }
                }
                RustQrCard(
                    title = "Simkl Bağla",
                    subtitle = sub,
                    codeText = simkl.userCode.orEmpty(),
                    bitmap = qr,
                    actions = listOf(
                        "Onayı Kontrol Et" to { simklVm.onRetryPolling() },
                        "İptal Et" to { simklVm.onCancel() }
                    )
                )
            } else {
                val items = buildList {
                    if (simkl.mode == SimklConnectionMode.CONNECTED) {
                        add(RustMenuItem("Bağlı Hesap: ${simkl.username ?: "Simkl"}", simkl.statusMessage ?: "Senkronizasyon aktif", "SIMKL", "account") {})
                        add(RustMenuItem("Şimdi Senkronla", "İzleme geçmişini Simkl ile eşitle", "SIMKL", "play") { simklVm.onSyncNow() })
                        add(RustMenuItem("Anime ID Tercihi", tracking.simklAnimeIdPreference.name, "SIMKL AYARLARI", "gear") {
                            trackingVm.selectSimklAnimeIdPreference(cycleEnum(SimklAnimeIdPreference.entries, tracking.simklAnimeIdPreference))
                        })
                        add(RustMenuItem("Rewatch Modu", tracking.simklRewatchMode.name, "SIMKL AYARLARI", "gear") {
                            trackingVm.setSimklRewatchMode(cycleEnum(SimklRewatchMode.entries, tracking.simklRewatchMode))
                        })
                        add(RustMenuItem("İzlendi Eşiği", "%${tracking.simklWatchedThresholdPercent}", "SIMKL AYARLARI", "gear") {
                            val opts = listOf(70, 75, 80, 85, 90, 95)
                            trackingVm.setSimklWatchedThresholdPercent(cycleEnum(opts, tracking.simklWatchedThresholdPercent))
                        })
                        add(RustMenuItem("Bağlantıyı Kes", "Simkl hesabından çıkış yap", "SIMKL", "trash") { simklVm.onDisconnect() })
                    } else {
                        if (!simkl.credentialsConfigured && RuntimeAuthKeys.simklClientId().isBlank()) {
                            add(RustMenuItem("Simkl Client ID Gir (Gerekli)", "simkl.com/settings/developer adresinden alıp girin", "SIMKL", "account") {
                                askText(context, "Simkl Client ID") { cid ->
                                    RuntimeAuthKeys.saveSimkl(cid)
                                    simklVm.onConnect()
                                }
                            })
                        }
                        add(RustMenuItem("Simkl'a Bağlan", simkl.errorMessage ?: "QR & PIN kodu oluşturmak için OK", "SIMKL", "link") { simklVm.onConnect() })
                    }
                }
                val st = simkl.errorMessage ?: simkl.statusMessage ?: (if (simkl.mode == SimklConnectionMode.CONNECTED) "Bağlı" else "Bağlı Değil")
                RustMenuScreen("Simkl", st, "link", "Seçmek için OK · Geri için BACK", items)
            }
        }

        "trakt" -> {
            if (trakt.mode == TraktConnectionMode.AWAITING_APPROVAL && !trakt.deviceUserCode.isNullOrBlank()) {
                val url = trakt.verificationUrl ?: "https://trakt.tv/activate"
                val qr = remember(url) { runCatching { QrCodeGenerator.generate(url, 420, margin = 1) }.getOrNull() }
                val sub = buildString {
                    appendLine("Tarayıcıdan adrese gidip kodu girin:")
                    appendLine(url)
                    trakt.statusMessage?.let { appendLine(it) }
                    trakt.errorMessage?.let { append("Hata: $it") }
                }
                RustQrCard(
                    title = "Trakt Bağla",
                    subtitle = sub,
                    codeText = trakt.deviceUserCode.orEmpty(),
                    bitmap = qr,
                    actions = listOf(
                        "Onayı Kontrol Et" to { traktVm.onRetryPolling() },
                        "İptal Et" to { traktVm.onCancelDeviceFlow() }
                    )
                )
            } else {
                val items = buildList {
                    if (trakt.mode == TraktConnectionMode.CONNECTED) {
                        add(RustMenuItem("Bağlı Hesap: ${trakt.username ?: "Trakt"}", trakt.statusMessage ?: "Senkronizasyon aktif", "TRAKT", "account") {})
                        add(RustMenuItem("Şimdi Senkronla", "İzleme geçmişini Trakt ile eşitle", "TRAKT", "play") { traktVm.onSyncNow() })
                        add(RustMenuItem("CW Gün Sınırı", if (trakt.continueWatchingDaysCap == 0) "Sınırsız" else "${trakt.continueWatchingDaysCap} gün", "TRAKT AYARLARI", "gear") {
                            val opts = listOf(0, 7, 14, 30, 60, 90)
                            traktVm.onContinueWatchingDaysCapSelected(cycleEnum(opts, trakt.continueWatchingDaysCap))
                        })
                        add(RustMenuItem("Bölüm/Film Yorumları", "Detay sayfasında Trakt yorumları", "TRAKT AYARLARI", "chevron", toggle = trakt.showMetaComments) {
                            traktVm.onShowMetaCommentsChanged(!trakt.showMetaComments)
                        })
                        add(RustMenuItem("Bağlantıyı Kes", "Trakt hesabından çıkış yap", "TRAKT", "trash") { traktVm.onDisconnectClick() })
                    } else {
                        if (!trakt.credentialsConfigured && RuntimeAuthKeys.traktClientId().isBlank()) {
                            add(RustMenuItem("Trakt Client ID & Secret Gir (Gerekli)", "trakt.tv/oauth/applications adresinden alıp girin", "TRAKT", "account") {
                                askText(context, "Trakt Client ID") { cid ->
                                    askText(context, "Trakt Client Secret", isPassword = true) { sec ->
                                        RuntimeAuthKeys.saveTrakt(cid, sec)
                                        traktVm.onConnectClick()
                                    }
                                }
                            })
                        }
                        add(RustMenuItem("Trakt'a Bağlan", trakt.errorMessage ?: "QR & Aktivasyon kodu almak için OK", "TRAKT", "link") { traktVm.onConnectClick() })
                    }
                }
                val st = trakt.errorMessage ?: trakt.statusMessage ?: (if (trakt.mode == TraktConnectionMode.CONNECTED) "Bağlı" else "Bağlı Değil")
                RustMenuScreen("Trakt", st, "link", "Seçmek için OK · Geri için BACK", items)
            }
        }

        "tracking_sources" -> {
            val items = listOf(
                RustMenuItem("İzleme İlerlemesi Kaynağı", tracking.watchProgressSource.name, "KAYNAKLAR", "gear") {
                    val opts = tracking.availableWatchProgressSources
                    if (opts.isNotEmpty()) trackingVm.selectWatchProgressSource(cycleEnum(opts, tracking.watchProgressSource))
                },
                RustMenuItem("Kütüphane Kaynağı", tracking.librarySourceMode.name, "KAYNAKLAR", "gear") {
                    val opts = tracking.availableLibrarySourceModes
                    if (opts.isNotEmpty()) trackingVm.selectLibrarySourceMode(cycleEnum(opts, tracking.librarySourceMode))
                },
                RustMenuItem("Puanlama Kaynağı", tracking.ratingSource?.name ?: "Kapalı", "KAYNAKLAR", "gear") {
                    val opts: List<TrackingProviderId?> = listOf(null) + tracking.availableRatingSources
                    trackingVm.selectRatingSource(cycleEnum(opts, tracking.ratingSource))
                }
            )
            RustMenuScreen("Takip Kaynakları", "İlerleme ve kütüphane önceliği", "gear", "Değiştirmek için OK · Geri için BACK", items)
        }

        "about" -> {
            val items = listOf(
                RustMenuItem("NuvioTV Rust Edition", "Sürüm: v${BuildConfig.VERSION_NAME} · 720p OpenGL ES 2.0", "UYGULAMA", "gear") {},
                RustMenuItem("Destekçiler & Katkıda Bulunanlar", "Topluluk listesi", "BİLGİ", "chevron", onClick = onNavigateToSupportersContributors),
                RustMenuItem("Lisanslar", "Açık kaynak lisansları", "BİLGİ", "chevron", onClick = onNavigateToLicensesAttributions)
            )
            RustMenuScreen("Hakkında", "Sürüm ve lisans bilgileri", "gear", "Geri için BACK", items)
        }
    }
}
