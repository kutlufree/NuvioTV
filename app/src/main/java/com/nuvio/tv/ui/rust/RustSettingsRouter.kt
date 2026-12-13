package com.nuvio.tv.ui.rust

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.LibassRenderType
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.domain.model.DebridStreamCodecFilter
import com.nuvio.tv.domain.model.DebridStreamFeatureFilter
import com.nuvio.tv.domain.model.DebridStreamMinimumQuality
import com.nuvio.tv.domain.model.DebridStreamSortMode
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
    onOpenClassic: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf("root") }
    BackHandler(enabled = page != "root") {
        page = when {
            page.startsWith("playback_") -> "playback"
            else -> "root"
        }
    }

    val playbackVm: PlaybackSettingsViewModel = hiltViewModel()
    val debridVm: DebridSettingsViewModel = hiltViewModel()
    val tmdbVm: TmdbSettingsViewModel = hiltViewModel()
    val themeVm: ThemeSettingsViewModel = hiltViewModel()
    val advVm: AdvancedSettingsViewModel = hiltViewModel()

    val ps by playbackVm.playerSettings.collectAsState(initial = PlayerSettings())
    val transparentLb by playbackVm.transparentLetterbox.collectAsState(initial = false)
    val zeroDovi by playbackVm.zeroDoviLevel5.collectAsState(initial = false)
    val releaseDec by playbackVm.releaseDecoderOnBackground.collectAsState(initial = false)
    val debrid by debridVm.uiState.collectAsState()
    val tmdb by tmdbVm.uiState.collectAsState()
    val theme by themeVm.uiState.collectAsState()
    val adv by advVm.uiState.collectAsState()

    val activeProf = Native.profileName.ifBlank { "Ana Profil" }

    when (page) {
        "root" -> {
            val activeDebrid = debrid.activeResolverProvider?.displayName ?: (if (debrid.enabled) "Açık" else "Kapalı")
            val items = listOf(
                RustMenuItem("Hesap Ayrıntıları", "QR giriş ve hesap durumu", "HESAP", "account", onClick = onNavigateToAuthQrSignIn),
                RustMenuItem("Profil Değiştir", "Geçerli: $activeProf", "HESAP", "profile", onClick = onNavigateToManageProfiles),
                RustMenuItem("Eklentiler", "Eklenti ekle, kaldır ve yönet", "EKLENTİLER", "addon", onClick = onNavigateToAddons),
                RustMenuItem("Plugin'ler", "Yerel sağlayıcılar ve eklentiler", "EKLENTİLER", "addon", onClick = onNavigateToPlugins),
                RustMenuItem("Katalog Sırası", "Ana ekran sıralamasını düzenle", "EKLENTİLER", "chevron", onClick = onNavigateToCatalogOrder),
                RustMenuItem("Koleksiyonlar", "Özel koleksiyonları yönet", "EKLENTİLER", "chevron", onClick = onNavigateToCollections),
                RustMenuItem("Debrid Hizmeti", "Aktif: $activeDebrid", "DEBRID & BAĞLANTI", "link") { page = "debrid" },
                RustMenuItem("Bağlantı Filtreleme", "Kalite: ${debrid.streamMinimumQuality.name} · Sıra: ${debrid.streamSortMode.name}", "DEBRID & BAĞLANTI", "link") { page = "debrid_filter" },
                RustMenuItem("TMDB Ayarları", if (tmdb.enabled) "Açık · Dil: ${tmdb.language}" else "Kapalı", "DEBRID & BAĞLANTI", "chevron") { page = "tmdb" },
                RustMenuItem("Oynatma Ayarları", "Motor: ${ps.internalPlayerEngine.name} · AFR: ${ps.frameRateMatchingMode.name}", "OYNATMA & GÖRÜNÜM", "play") { page = "playback" },
                RustMenuItem("Görünüm ve Tema", "Tema: ${theme.selectedTheme.name}", "OYNATMA & GÖRÜNÜM", "palette") { page = "appearance" },
                RustMenuItem("Gelişmiş Sistem", "HUD, bellek ve tanılama", "SİSTEM", "gear") { page = "advanced" },
                RustMenuItem("Klasik Ayarları Aç", "Nuvio'nun klasik ekranına geç (Trakt / Düzen vb.)", "SİSTEM", "chevron", onClick = onOpenClassic)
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
                RustMenuItem("Görseller & Logolar", "Poster, arka plan ve logo getir", "DETAYLAR", "chevron", toggle = tmdb.useArtwork) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleArtwork(!tmdb.useArtwork))
                },
                RustMenuItem("Bölüm Bilgileri", "Bölüm özetleri ve kapak görselleri", "DETAYLAR", "chevron", toggle = tmdb.useEpisodes) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleEpisodes(!tmdb.useEpisodes))
                },
                RustMenuItem("Benzer İçerikler", "Detay sayfasında benzerleri göster", "DETAYLAR", "chevron", toggle = tmdb.useMoreLikeThis) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleMoreLikeThis(!tmdb.useMoreLikeThis))
                },
                RustMenuItem("Fragmanlar", "TMDB fragmanlarını kullan", "DETAYLAR", "play", toggle = tmdb.useTrailers) {
                    tmdbVm.onEvent(TmdbSettingsEvent.ToggleTrailers(!tmdb.useTrailers))
                }
            )
            RustMenuScreen("TMDB Ayarları", "Meta veri ve dil tercihleri", "gear", "Değiştirmek için OK · Geri için BACK", items)
        }

        "playback" -> {
            val items = listOf(
                RustMenuItem("Ses Ayarları", "Dil, gecikme, stereo ve gece modu", "ALT MENÜLER", "chevron") { page = "playback_audio" },
                RustMenuItem("Altyazı Ayarları", "Dil, boyut, kenarlık ve libass", "ALT MENÜLER", "chevron") { page = "playback_sub" },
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
                RustMenuItem("Girişleri Atla (Skip Intro)", "Intro / Özet atlama butonu", "ARAYÜZ & KONTROL", "chevron", toggle = ps.skipIntroEnabled) {
                    scope.launch { playbackVm.setSkipIntroEnabled(!ps.skipIntroEnabled) }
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
                RustMenuItem("Şeffaf Letterbox", "Siyah barları şeffaflaştır", "GELİŞMİŞ", "chevron", toggle = transparentLb) {
                    scope.launch { playbackVm.setTransparentLetterbox(!transparentLb) }
                },
                RustMenuItem("Arka Planda Dekoderi Bırak", "Uygulama arka plana geçince serbest bırak", "GELİŞMİŞ", "chevron", toggle = releaseDec) {
                    scope.launch { playbackVm.setReleaseDecoderOnBackground(!releaseDec) }
                },
                RustMenuItem("Zero DoVi Level 5", "Dolby Vision L5 kırpma sıfırlama", "GELİŞMİŞ", "chevron", toggle = zeroDovi) {
                    scope.launch { playbackVm.setZeroDoviLevel5(!zeroDovi) }
                }
            )
            RustMenuScreen("Oynatma", "Motor, AFR ve oynatıcı tercihleri", "play", "Değiştirmek için OK · Geri için BACK", items)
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
                RustMenuItem("Libass Motorunu Kullan", "ASS/SSA gelişmiş altyazı işleyici", "MOTOR", "chevron", toggle = ps.useLibass) {
                    scope.launch { playbackVm.setUseLibass(!ps.useLibass) }
                },
                RustMenuItem("Libass İşleme Tipi", ps.libassRenderType.name, "MOTOR", "chevron") {
                    scope.launch { playbackVm.setLibassRenderType(cycleEnum(LibassRenderType.entries, ps.libassRenderType)) }
                }
            )
            RustMenuScreen("Altyazı Ayarları", "Dil, stil ve libass motoru", "play", "Değiştirmek için OK · Geri için BACK", items)
        }

        "appearance" -> {
            val items = listOf(
                RustMenuItem("Tema Rengi", theme.selectedTheme.name, "TEMA", "palette") {
                    themeVm.onEvent(ThemeSettingsEvent.SelectTheme(cycleEnum(theme.availableThemes, theme.selectedTheme)))
                },
                RustMenuItem("Yazı Tipi", theme.selectedFont.name, "TEMA", "palette") {
                    themeVm.onEvent(ThemeSettingsEvent.SelectFont(cycleEnum(theme.availableFonts, theme.selectedFont)))
                },
                RustMenuItem("AMOLED Modu", "Tam siyah arka plan (klasik paneller)", "TEMA", "palette", toggle = theme.amoledMode) {
                    themeVm.onEvent(ThemeSettingsEvent.ToggleAmoledMode(!theme.amoledMode))
                },
                RustMenuItem("AMOLED Yüzeyler", "Kart yüzeylerini koyulaştır", "TEMA", "palette", toggle = theme.amoledSurfacesMode) {
                    themeVm.onEvent(ThemeSettingsEvent.ToggleAmoledSurfacesMode(!theme.amoledSurfacesMode))
                }
            )
            RustMenuScreen("Görünüm ve Tema", "Renkler ve yazı tipi", "palette", "Değiştirmek için OK · Geri için BACK", items)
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
    }
}
