package com.nuvio.tv.ui.rust

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.opengl.*
import android.text.*
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.party.PartyMedia
import com.nuvio.tv.core.party.formatPartyCode
import com.nuvio.tv.core.party.isValidPartyCode
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.ui.screens.account.AccountUiState
import com.nuvio.tv.ui.screens.account.ServerConnectionViewModel
import androidx.hilt.navigation.compose.hiltViewModel
import android.os.Process
import com.nuvio.tv.ui.screens.addon.CatalogOrderItem
import com.nuvio.tv.ui.screens.addon.CatalogOrderViewModel
import com.nuvio.tv.ui.screens.calendar.CalendarViewModel
import com.nuvio.tv.ui.screens.collection.CollectionManagementViewModel
import com.nuvio.tv.ui.screens.collection.FolderTab
import com.nuvio.tv.ui.screens.home.NextUpInfo
import com.nuvio.tv.ui.screens.party.PartyViewModel
import com.nuvio.tv.ui.screens.plugin.PluginUiEvent
import com.nuvio.tv.ui.screens.plugin.PluginViewModel
import com.nuvio.tv.ui.screens.ExperienceModeSelectionViewModel
import com.nuvio.tv.ui.screens.search.SearchViewModel
import com.nuvio.tv.ui.screens.settings.LayoutSettingsEvent
import com.nuvio.tv.ui.screens.settings.LayoutSettingsViewModel
import com.nuvio.tv.ui.screens.settings.SupportersContributorsTab
import com.nuvio.tv.ui.screens.settings.SupportersContributorsViewModel

import com.nuvio.tv.ui.util.localizedGenreLabel
import kotlinx.coroutines.launch
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

// ---------------- QR KART EKRANI (Auth QR + Plugin QR) ----------------

private class QrPageData(
    val title: String,
    val subtitle: String,
    val codeText: String,
    val bitmap: Bitmap?,
    val actions: List<Pair<String, () -> Unit>>
)

private class QrPageView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {
    private var data = QrPageData("", "", "", null, emptyList())
    private var sig = ""
    private var sel = 0
    private var last = 0L
    private val renderTick = Runnable { requestRender() }
    private val textures = IntArray(10)

    init {
        Fonts.load(context)
        force720p()
        setZOrderOnTop(true)
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun onReenter() { sig = ""; requestRender(); queueEvent { draw() } }

    fun submit(next: QrPageData) {
        val nSig = "${next.title}|${next.subtitle}|${next.codeText}|${next.bitmap?.hashCode()}|${next.actions.joinToString { it.first }}"
        data = next
        if (nSig == sig) return
        sig = nSig
        sel = sel.coerceIn(0, maxOf(next.actions.lastIndex, 0))
        queueEvent { draw() }
    }

    private fun upload(slot: Int, b: Bitmap) {
        if (textures[slot] != 0) GLES20.glDeleteTextures(1, textures, slot)
        GLES20.glGenTextures(1, textures, slot)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[slot])
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
        Native.pageTex(slot, textures[slot]); requestRender()
    }

    private fun paint(size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; textSize = size
        typeface = Typeface.create(Fonts.face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun draw() {
        val info = Bitmap.createBitmap(1100, 460, Bitmap.Config.ARGB_8888)
        val c = Canvas(info)
        c.drawText(TextUtils.ellipsize(data.title, paint(48f, bold = true), 700f, TextUtils.TruncateAt.END).toString(), 20f, 70f, paint(48f, Color.WHITE, true))
        if (data.subtitle.isNotBlank()) {
            val sl = StaticLayout.Builder.obtain(data.subtitle, 0, data.subtitle.length, paint(25f, 0xFFBAC5E2.toInt()), 680)
                .setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).build()
            c.save(); c.translate(20f, 108f); sl.draw(c); c.restore()
        }
        if (data.codeText.isNotBlank()) {
            c.drawRoundRect(RectF(20f, 268f, 520f, 356f), 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF })
            c.drawText(data.codeText, 270f, 326f, paint(42f, 0xFF60A5FA.toInt(), true).apply { textAlign = Paint.Align.CENTER })
        }
        data.bitmap?.let { qr ->
            c.drawRoundRect(RectF(756f, 36f, 1064f, 344f), 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            c.drawBitmap(qr, null, RectF(774f, 54f, 1046f, 326f), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        if (data.bitmap == null) {
            c.drawRoundRect(RectF(756f, 36f, 1064f, 344f), 20f, 20f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF })
            c.drawText("QR Yok", 910f, 198f, paint(26f, 0xFFB8C2E0.toInt(), true).apply { textAlign = Paint.Align.CENTER })
        }
        Native.pageTex(0, 0)
        upload(1, info)

        val first = (sel - 2).coerceIn(0, maxOf(data.actions.size - 5, 0))
        val visible = data.actions.drop(first).take(5)
        visible.forEachIndexed { i, (lbl, _) ->
            val rb = Bitmap.createBitmap(900, 64, Bitmap.Config.ARGB_8888)
            Canvas(rb).drawText(TextUtils.ellipsize(lbl, paint(28f, bold = true), 860f, TextUtils.TruncateAt.END).toString(), 24f, 42f, paint(28f, Color.WHITE, true))
            upload(2 + i, rb)
        }
        Native.page(visible.size, sel - first); requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { Native.init(); textures.fill(0); sig = "" }
    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) { Native.resize(w, h); draw(); requestRender() }
    override fun onDrawFrame(gl: GL10?) { last = step30(last, renderTick) }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) { sel--; queueEvent { draw() } }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < data.actions.lastIndex) { sel++; queueEvent { draw() } }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 0) data.actions.getOrNull(sel)?.second?.invoke()
            else -> return super.onKeyDown(code, event)
        }
        return true
    }
}

@Composable
internal fun RustQrCard(
    title: String,
    subtitle: String,
    codeText: String,
    bitmap: Bitmap?,
    actions: List<Pair<String, () -> Unit>>
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = remember { QrPageView(context) }
    DisposableEffect(lifecycleOwner, view) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) { view.visibility = View.VISIBLE; view.onResume(); view.onReenter() }
            else if (ev == Lifecycle.Event.ON_PAUSE) view.onPause()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { view.apply { if (visibility != View.VISIBLE) { visibility = View.VISIBLE; onResume(); onReenter() }; post { requestFocus() } } },
        update = { it.submit(QrPageData(title, subtitle, codeText, bitmap, actions)) },
        onRelease = { it.visibility = View.GONE; it.onPause() }
    )
}

// ---------------- CATALOG SEE ALL & FOLDER DETAIL ----------------

@Composable
fun RustCatalogGrid(row: CatalogRow, onOpen: (String, String, String) -> Unit) {
    val context = LocalContext.current
    val items = row.items.map { m ->
        val gTxt = m.genres.firstOrNull()?.let { localizedGenreLabel(context, it) }
        Item(
            key = "${m.apiType}:${m.id}", title = m.name, poster = m.poster,
            wide = m.backdropUrl ?: m.poster, desc = m.description.orEmpty(),
            open = { onOpen(m.id, m.apiType, row.addonBaseUrl) }, hold = null, menu = emptyList(),
            logo = m.logo, rating = m.imdbRating,
            info = listOfNotNull(m.releaseInfo, gTxt).joinToString("  ·  ")
        )
    }
    RustGrid(row.catalogName, items)
}

@Composable
fun RustFolderDetail(
    isLoading: Boolean,
    folder: CollectionFolder?,
    tabs: List<FolderTab>,
    onOpen: (String, String, String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    if (isLoading) {
        RustPage(null, folder?.title ?: "Koleksiyon", context.getString(R.string.stream_finding_source), emptyList(), Modifier.fillMaxSize())
        return
    }
    if (folder == null) {
        RustPage(null, "Koleksiyon", context.getString(R.string.folder_detail_not_found), listOf("Geri" to onBack), Modifier.fillMaxSize())
        return
    }
    val items = tabs.flatMap { tab ->
        val base = tab.catalogRow?.addonBaseUrl.orEmpty()
        tab.catalogRow?.items.orEmpty().map { m ->
            val gTxt = m.genres.firstOrNull()?.let { localizedGenreLabel(context, it) }
            Item(
                key = "${m.apiType}:${m.id}", title = m.name, poster = m.poster,
                wide = m.backdropUrl ?: m.poster, desc = m.description.orEmpty(),
                open = { onOpen(m.id, m.apiType, m.sourceAddonBaseUrl ?: base) }, hold = null, menu = emptyList(),
                logo = m.logo, rating = m.imdbRating,
                info = listOfNotNull(m.releaseInfo, gTxt).joinToString("  ·  ")
            )
        }
    }.distinctBy { it.key }
    if (items.isEmpty()) {
        RustPage(folder.heroBackdropUrl, folder.title, "Bu klasörde içerik bulunamadı.", listOf("Geri" to onBack), Modifier.fillMaxSize())
    } else {
        RustGrid(folder.title, items)
    }
}

// ---------------- CATALOG ORDER ----------------

@Composable
fun RustCatalogOrder(viewModel: CatalogOrderViewModel, onBackPress: () -> Unit) {
    val uiState by viewModel.uiState.collectAsState()
    var selected by remember { mutableStateOf<CatalogOrderItem?>(null) }
    BackHandler(enabled = selected != null) { selected = null }

    val cur = selected
    val items = if (cur != null) {
        buildList {
            if (cur.canMoveUp) {
                add(RustMenuItem("Yukarı Taşı", cur.catalogName, "SIRALAMA", "chevron") {
                    viewModel.enterMoveMode(cur.key)
                    viewModel.moveDuringDrag(cur.key, -1)
                    viewModel.confirmMove()
                    selected = null
                })
            }
            if (cur.canMoveDown) {
                add(RustMenuItem("Aşağı Taşı", cur.catalogName, "SIRALAMA", "chevron") {
                    viewModel.enterMoveMode(cur.key)
                    viewModel.moveDuringDrag(cur.key, 1)
                    viewModel.confirmMove()
                    selected = null
                })
            }
            add(RustMenuItem(
                title = if (cur.isDisabled) "Ana Ekranda Göster" else "Ana Ekranda Gizle",
                subtitle = cur.addonName,
                section = "GÖRÜNÜRLÜK",
                icon = "addon",
                toggle = !cur.isDisabled
            ) {
                viewModel.toggleCatalogEnabled(cur.disableKey)
                selected = null
            })
            add(RustMenuItem("Geri Dön", "Listeye dön", "GÖRÜNÜRLÜK", "chevron") { selected = null })
        }
    } else {
        buildList {
            add(RustMenuItem(
                title = "Eklenti Sırasını Takip Et",
                subtitle = "Katalogları kurulu eklenti sırasına göre diz",
                section = "GENEL",
                icon = "gear",
                toggle = uiState.followAddonsOrder
            ) {
                viewModel.toggleFollowAddonsOrder(!uiState.followAddonsOrder)
            })
            uiState.items.forEachIndexed { idx, item ->
                add(RustMenuItem(
                    title = "${idx + 1}. ${item.catalogName}",
                    subtitle = "${item.addonName} · ${item.typeLabel}" + if (item.isPinnedToTop) " · Sabit" else "",
                    section = "KATALOGLAR",
                    icon = "chevron",
                    toggle = !item.isDisabled
                ) {
                    selected = item
                })
            }
        }
    }
    RustMenuScreen("Katalog Sırası", if (uiState.isLoading) "Yükleniyor…" else "${uiState.items.size} katalog", "gear", "Düzenlemek için OK · Geri için BACK", items)
}

// ---------------- PLUGINS ----------------

@Composable
fun RustPlugins(viewModel: PluginViewModel, onBackPress: () -> Unit) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    var selectedRepo by remember { mutableStateOf<PluginRepository?>(null) }
    BackHandler(enabled = selectedRepo != null || uiState.isQrModeActive) {
        if (uiState.isQrModeActive) viewModel.onEvent(PluginUiEvent.StopQrMode)
        else selectedRepo = null
    }

    if (uiState.isQrModeActive && uiState.qrCodeBitmap != null) {
        RustQrCard(
            title = "Plugin'leri Telefondan Yönet",
            subtitle = uiState.serverUrl.orEmpty(),
            codeText = "",
            bitmap = uiState.qrCodeBitmap,
            actions = listOf("QR Modunu Kapat" to { viewModel.onEvent(PluginUiEvent.StopQrMode) })
        )
        return
    }

    val pendingRepo = uiState.pendingRepoChange
    if (pendingRepo != null) {
        RustMenuScreen(
            "Bekleyen Repo Değişikliği",
            "${pendingRepo.addedUrls.size} eklendi · ${pendingRepo.removedUrls.size} kaldırıldı",
            "puzzle",
            "Onaylamak için OK",
            listOf(
                RustMenuItem("Değişiklikleri Uygula", "${pendingRepo.proposedUrls.size} depo", "ONAY", "plus") { viewModel.onEvent(PluginUiEvent.ConfirmPendingRepoChange) },
                RustMenuItem("Reddet", "Mevcut listeyi koru", "ONAY", "trash") { viewModel.onEvent(PluginUiEvent.RejectPendingRepoChange) }
            )
        )
        return
    }

    val pendingScraper = uiState.pendingScraperEnable
    if (pendingScraper != null) {
        RustMenuScreen(
            "Sağlayıcıyı Etkinleştir",
            pendingScraper.scraperName,
            "puzzle",
            "Onaylamak için OK",
            listOf(
                RustMenuItem("Evet, Etkinleştir", pendingScraper.scraperName, "ONAY", "play") { viewModel.onEvent(PluginUiEvent.ConfirmPendingScraperEnable) },
                RustMenuItem("İptal", "Kapalı kalsın", "ONAY", "chevron") { viewModel.onEvent(PluginUiEvent.DismissPendingScraperEnable) }
            )
        )
        return
    }

    val repo = selectedRepo
    val items = if (repo != null) {
        listOf(
            RustMenuItem("Depoyu Yenile", repo.url, "DEPO İŞLEMLERİ", "chevron") { viewModel.onEvent(PluginUiEvent.RefreshRepository(repo.id)); selectedRepo = null },
            RustMenuItem("Tüm Sağlayıcıları Aç", repo.name, "DEPO İŞLEMLERİ", "play") { viewModel.onEvent(PluginUiEvent.ToggleAllScrapersForRepo(repo.id, true)); selectedRepo = null },
            RustMenuItem("Tüm Sağlayıcıları Kapat", repo.name, "DEPO İŞLEMLERİ", "chevron") { viewModel.onEvent(PluginUiEvent.ToggleAllScrapersForRepo(repo.id, false)); selectedRepo = null },
            RustMenuItem("Depoyu Kaldır", repo.name, "DEPO İŞLEMLERİ", "trash") { viewModel.onEvent(PluginUiEvent.RemoveRepository(repo.id)); selectedRepo = null },
            RustMenuItem("Geri Dön", "", "DEPO İŞLEMLERİ", "chevron") { selectedRepo = null }
        )
    } else {
        buildList {
            if (!viewModel.isReadOnly) {
                add(RustMenuItem("Plugin'ler Aktif", "Yerel JS/DEX sağlayıcıları kullan", "GENEL", "puzzle", toggle = uiState.pluginsEnabled) {
                    viewModel.onEvent(PluginUiEvent.SetPluginsEnabled(!uiState.pluginsEnabled))
                })
                add(RustMenuItem("Akışları Depoya Göre Grupla", "Kaynak listesini repo adına göre ayır", "GENEL", "gear", toggle = uiState.groupStreamsByRepository) {
                    viewModel.onEvent(PluginUiEvent.SetGroupStreamsByRepository(!uiState.groupStreamsByRepository))
                })
                add(RustMenuItem("Depo URL Ekle", "Yeni manifest URL ile kur", "YÖNETİM", "plus") {
                    askText(context, "Plugin Repository URL") { url -> viewModel.onEvent(PluginUiEvent.AddRepository(url)) }
                })
                add(RustMenuItem("Telefondan Yönet (QR)", "QR kod ile repo düzenle", "YÖNETİM", "qr") {
                    viewModel.onEvent(PluginUiEvent.StartQrMode)
                })
            }
            uiState.repositories.forEach { r ->
                add(RustMenuItem(r.name, "${r.scraperCount} sağlayıcı · ${r.url}", "KURULU DEPOLAR", "addon") {
                    if (!viewModel.isReadOnly) selectedRepo = r
                })
            }
            uiState.scrapers.forEach { sc ->
                add(RustMenuItem(sc.name, "v${sc.version} · ${sc.supportedTypes.joinToString()}", "SAĞLAYICILAR", "play", toggle = sc.enabled) {
                    if (!viewModel.isReadOnly) viewModel.onEvent(PluginUiEvent.ToggleScraper(sc.id, !sc.enabled))
                })
            }
        }
    }
    val sub = uiState.errorMessage ?: uiState.successMessage ?: "${uiState.repositories.size} depo · ${uiState.scrapers.count { it.enabled }} aktif sağlayıcı"
    RustMenuScreen("Plugin'ler", sub, "puzzle", "Seçmek için OK · Geri için BACK", items)
}

// ---------------- CALENDAR ----------------

@Composable
fun RustCalendar(viewModel: CalendarViewModel, onEpisodeClick: (NextUpInfo) -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val items = buildList {
        val nextMode = if (viewMode == CalendarViewMode.MONTH) CalendarViewMode.AGENDA else CalendarViewMode.MONTH
        add(RustMenuItem("Görünüm: ${viewMode?.name ?: "AGENDA"}", "Değiştirmek için OK", "TAKVİM", "gear") {
            viewModel.setViewMode(nextMode)
        })
        uiState.days.forEach { day ->
            val dateLbl = if (day.date == uiState.today) "BUGÜN · ${day.date}" else day.date.toString()
            day.items.forEach { cw ->
                val ep = cw.info
                add(RustMenuItem(
                    title = "${ep.name} · S${ep.season}:E${ep.episode}",
                    subtitle = ep.episodeTitle.orEmpty(),
                    section = dateLbl,
                    icon = "play"
                ) {
                    onEpisodeClick(ep)
                })
            }
        }
    }
    val status = if (!uiState.isLoaded || uiState.isRefreshing) "Takvim güncelleniyor…" else "${uiState.days.sumOf { it.items.size }} yaklaşan bölüm"
    RustMenuScreen("Takvim", status, "play", "Bölümü açmak için OK · Geri için BACK", items)
}

// ---------------- COLLECTIONS ----------------

@Composable
fun RustCollections(
    viewModel: CollectionManagementViewModel,
    onNavigateToEditor: (String?) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<com.nuvio.tv.domain.model.Collection?>(null) }
    BackHandler(enabled = selected != null) { selected = null }

    val cur = selected
    val items = if (cur != null) {
        listOf(
            RustMenuItem("Koleksiyonu Düzenle", cur.title, "KOLEKSİYON", "chevron") { selected = null; onNavigateToEditor(cur.id) },
            RustMenuItem("Yukarı Taşı", cur.title, "SIRALAMA", "chevron") {
                viewModel.enterCollectionMoveMode(cur.id); viewModel.moveCollectionDuringDrag(cur.id, -1); viewModel.confirmCollectionMove(); selected = null
            },
            RustMenuItem("Aşağı Taşı", cur.title, "SIRALAMA", "chevron") {
                viewModel.enterCollectionMoveMode(cur.id); viewModel.moveCollectionDuringDrag(cur.id, 1); viewModel.confirmCollectionMove(); selected = null
            },
            RustMenuItem("Koleksiyonu Sil", cur.title, "TEHLİKELİ ALAN", "trash") {
                viewModel.deleteCollection(cur.id); selected = null
            },
            RustMenuItem("Geri Dön", "", "KOLEKSİYON", "chevron") { selected = null }
        )
    } else {
        buildList {
            add(RustMenuItem("Yeni Koleksiyon Oluştur", "Klasörler ve katalog kaynakları ekle", "YÖNETİM", "plus") { onNavigateToEditor(null) })
            add(RustMenuItem("URL'den İçe Aktar", "JSON koleksiyon bağlantısı gir", "YÖNETİM", "link") {
                askText(context, "Koleksiyon JSON URL") { url ->
                    viewModel.updateImportUrl(url)
                    viewModel.fetchUrl()
                }
            })
            if (uiState.validationResult != null) {
                add(RustMenuItem("İndirilen Koleksiyonu Onayla ve Ekle", uiState.importUrl, "İÇE AKTARMA", "plus") {
                    viewModel.confirmImport()
                })
            }
            uiState.collections.forEach { col ->
                add(RustMenuItem(col.title, "${col.folders.size} klasör" + if (col.pinToTop) " · Sabit" else "", "KOLEKSİYONLAR", "chevron") {
                    selected = col
                })
            }
        }
    }
    val sub = uiState.error ?: uiState.importError ?: "${uiState.collections.size} koleksiyon"
    RustMenuScreen("Koleksiyonlar", sub, "palette", "Düzenlemek için OK · Geri için BACK", items)
}

// ---------------- ABOUT & LICENSES ----------------

@Composable
fun RustAbout(
    onNavigateToSupportersContributors: () -> Unit,
    onNavigateToLicensesAttributions: () -> Unit
) {
    val context = LocalContext.current
    val items = listOf(
        RustMenuItem("NuvioTV", "Sürüm v${BuildConfig.VERSION_NAME} · Rust 720p OpenGL UI", "UYGULAMA", "gear") {},
        RustMenuItem("Gizlilik Politikası", "nuvio.tv/privacy-policy", "BİLGİ", "link") {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://nuvio.tv/privacy-policy"))) }
        },
        RustMenuItem("Destekçiler & Katkıda Bulunanlar", "Topluluk ve bağışçılar", "BİLGİ", "profile", onClick = onNavigateToSupportersContributors),
        RustMenuItem("Lisanslar & Atıflar", "Açık kaynak kütüphaneler", "BİLGİ", "chevron", onClick = onNavigateToLicensesAttributions)
    )
    RustMenuScreen("Hakkında", "NuvioTV Rust Edition", "gear", "Geri için BACK", items)
}

@Composable
fun RustLicenses() {
    val context = LocalContext.current
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    val items = listOf(
        RustMenuItem("NuvioTV", "GitHub · NuvioMedia/NuvioTV", "UYGULAMA", "link") { open("https://github.com/NuvioMedia/NuvioTV") },
        RustMenuItem("TMDB", "The Movie Database API", "VERİ SAĞLAYICILAR", "link") { open("https://www.themoviedb.org") },
        RustMenuItem("Trakt & Simkl", "İzleme geçmişi ve senkronizasyon", "VERİ SAĞLAYICILAR", "link") { open("https://trakt.tv") },
        RustMenuItem("MDBList & IntroDB & IMDb", "Puanlar, intro/outro zamanları, veri setleri", "VERİ SAĞLAYICILAR", "link") { open("https://mdblist.com") },
        RustMenuItem("libmpv-android & FFmpeg & ExoPlayer", "Video ve ses oynatma motorları", "OYNATMA", "play") { open("https://github.com/jarnedemeulemeester/libmpv-android") },
        RustMenuItem("Sherpa-ONNX & Haze", "Otomatik ses/altyazı senkronu ve arayüz", "KÜTÜPHANELER", "gear") { open("https://github.com/k2-fsa/sherpa-onnx") }
    )
    RustMenuScreen("Lisanslar & Atıflar", "Açık kaynak ve veri kaynakları", "gear", "Bağlantıyı açmak için OK · Geri için BACK", items)
}

// ---------------- AUTH QR & SIGN IN ----------------

@Composable
fun RustAuthQr(
    uiState: AccountUiState,
    usesEmailLogin: Boolean,
    isSignedIn: Boolean,
    isOnboarding: Boolean,
    onSignInEmail: (String, String) -> Unit,
    onSignUpEmail: (String, String) -> Unit = { _, _ -> },
    onPollQr: () -> Unit = {},
    onClaimSyncCode: (String, String) -> Unit = { _, _ -> },
    onRefreshQr: () -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var emailMode by remember { mutableStateOf(usesEmailLogin) }
    BackHandler(enabled = !usesEmailLogin && emailMode) { emailMode = false }

    if (isSignedIn || emailMode) {
        val items = buildList {
            if (isSignedIn) {
                val stats = uiState.connectedStats
                val statStr = if (stats != null) "${stats.addons} eklenti · ${stats.library} kütüphane · ${stats.watchProgress} izleme" else "Senkronizasyon aktif"
                add(RustMenuItem("Hesap Bağlı", "${uiState.effectiveOwnerId ?: "Oturum açık"} · $statStr", "HESAP", "account") {})
                add(RustMenuItem(if (isOnboarding) "Devam Et" else "Geri Dön", "", "HESAP", "chevron", onClick = if (isOnboarding) onContinue else onBack))
                add(RustMenuItem("Sync Kodu ile Bağla", "Başka cihazdan sync kodu ve PIN gir", "HESAP", "link") {
                    askText(context, "Sync Kodu") { code ->
                        askText(context, "PIN", isPassword = true) { pin -> onClaimSyncCode(code, pin) }
                    }
                })
                add(RustMenuItem("Çıkış Yap", "Hesap oturumunu kapat", "HESAP", "trash", onClick = onRefreshQr))
            } else {
                add(RustMenuItem("E-posta ve Şifre ile Giriş", "Mevcut hesabınızla giriş yapın", "GİRİŞ", "account") {
                    askText(context, "E-posta") { email ->
                        askText(context, "Şifre", isPassword = true) { pass -> onSignInEmail(email, pass) }
                    }
                })
                add(RustMenuItem("Yeni Hesap Oluştur (Kayıt)", "E-posta ve şifre belirleyin", "GİRİŞ", "plus") {
                    askText(context, "E-posta") { email ->
                        askText(context, "Şifre (en az 6 karakter)", isPassword = true) { pass -> onSignUpEmail(email, pass) }
                    }
                })
                if (!usesEmailLogin) {
                    add(RustMenuItem("QR Kod ile Giriş Ekranına Dön", "", "GİRİŞ", "qr") { emailMode = false })
                }
                add(RustMenuItem(if (isOnboarding) "Atla ve Devam Et" else "Geri Dön", "", "GİRİŞ", "chevron", onClick = if (isOnboarding) onContinue else onBack))
            }
        }
        val st = uiState.error ?: (if (uiState.isLoading) "İşlem yapılıyor…" else if (isSignedIn) "Bağlı" else "Giriş yapın")
        RustMenuScreen("Nuvio Hesabı", st, "account", "Seçmek için OK (Rust klavye açılır) · Geri için BACK", items)
        return
    }

    val serverVm: ServerConnectionViewModel = hiltViewModel()
    val serverUi by serverVm.uiState.collectAsState()
    LaunchedEffect(serverUi.discoveredServer) {
        if (serverUi.discoveredServer != null) serverVm.connectDiscoveredServer()
    }
    val hasBackend = RuntimeAuthKeys.supabaseUrl().isNotBlank() && RuntimeAuthKeys.supabaseAnonKey().isNotBlank()
    val sub = buildString {
        appendLine("Telefonunuzdan QR kodu okutun veya tarayıcıda açın:")
        append(uiState.qrLoginVerificationUri ?: uiState.qrLoginUrl ?: "Kod alınıyor…")
        uiState.qrLoginStatus?.let { append("\nDurum: $it") }
        uiState.error?.let { append("\nHata: $it") }
    }
    val actions = listOf(
        "Onayı Kontrol Et" to onPollQr,
        "QR Kodu Yenile" to onRefreshQr,
        "E-posta / Şifre ile Giriş" to { emailMode = true },
        "Özel Sunucu URL Bağla" to {
            askText(context, "Özel Sunucu Adresi (https://...)") { u -> serverVm.discover(u) }
        },
        "Supabase URL & Anon Key Gir" to {
            askText(context, "Supabase URL (https://xxx.supabase.co)") { u ->
                askText(context, "Supabase Anon Key") { k ->
                    RuntimeAuthKeys.saveSupabase(u, k)
                    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        context.startActivity(intent)
                        Process.killProcess(Process.myPid())
                    }
                }
            }
        },
        (if (isOnboarding) "Giriş Yapmadan Devam Et" else "Geri Dön") to (if (isOnboarding) onContinue else onBack)
    )
    RustQrCard(
        title = "QR ile Giriş Yap",
        subtitle = sub,
        codeText = uiState.qrLoginUserCode.orEmpty(),
        bitmap = uiState.qrLoginBitmap,
        actions = actions
    )
}

@Composable
fun RustAuthSignIn(onNavigateToQrSignIn: () -> Unit, onBackPress: () -> Unit) {
    RustMenuScreen(
        "Hesap Girişi",
        "TV'de hızlı giriş için QR kodu kullanın",
        "account",
        "Seçmek için OK · Geri için BACK",
        listOf(
            RustMenuItem("QR ile Giriş Yap", "Telefon kamerasıyla hızlıca bağlan", "GİRİŞ", "qr", onClick = onNavigateToQrSignIn),
            RustMenuItem("Geri Dön", "", "GİRİŞ", "chevron", onClick = onBackPress)
        )
    )
}

// ---------------- WATCH PARTY SCREEN ----------------

@Composable
fun RustPartyScreen(
    initialCode: String,
    onBackPress: () -> Unit,
    onWatch: (PartyMedia) -> Unit,
    viewModel: PartyViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = viewModel.party
    val state by repo.state.collectAsStateWithLifecycle()
    val available by repo.available.collectAsStateWithLifecycle()
    val canUse by repo.canUse.collectAsStateWithLifecycle()
    var statusMsg by remember { mutableStateOf("") }
    val party = state.party

    LaunchedEffect(initialCode) {
        if (isValidPartyCode(initialCode) && party == null && available && canUse) {
            repo.join(initialCode)
        }
    }

    val items = if (party == null) {
        buildList {
            if (available && canUse) {
                add(RustMenuItem("Oda Koduyla Katıl", "6 haneli Watch Party kodunu gir", "WATCH PARTY", "plus") {
                    askText(context, "Watch Party Kodu") { code ->
                        scope.launch {
                            val err = repo.join(code)
                            statusMsg = if (err != null) "Hata: ${err.name}" else "Odaya katılındı"
                        }
                    }
                })
            } else {
                add(RustMenuItem("Watch Party Kullanılamıyor", if (!available) "Sunucu özelliği kapalı" else "Giriş yapmanız gerekiyor", "WATCH PARTY", "account") {})
            }
            add(RustMenuItem("Geri Dön", "", "WATCH PARTY", "chevron", onClick = onBackPress))
        }
    } else {
        buildList {
            add(RustMenuItem("İzlemeye Geç: ${party.media.displayTitle()}", "Oda Kodu: ${formatPartyCode(party.code)} · ${party.members.size}/${party.maxMembers} kişi", "AKTİF ODA", "play") {
                onWatch(party.media)
            })
            if (party.isHost) {
                add(RustMenuItem("Kontrol: Sadece Host", "Katılımcıların duraklatma/atma yetkisini kısıtla", "HOST AYARLARI", "gear") { repo.setHostOnly(true) })
                add(RustMenuItem("Kontrol: Herkes", "Tüm oda üyeleri kontrol edebilir", "HOST AYARLARI", "gear") { repo.setHostOnly(false) })
                add(RustMenuItem("Odayı Sonlandır", "Tüm üyeler için odayı kapat", "HOST AYARLARI", "trash") { repo.end() })
            } else {
                add(RustMenuItem("Odadan Ayrıl", "", "ÜYE", "trash") { repo.leave() })
            }
            party.members.forEach { m ->
                val isMe = m.memberId == party.memberId
                add(RustMenuItem(m.displayName + if (isMe) " (Sen)" else "", if (party.isHost && !isMe) "Çıkarmak için OK" else "Bağlı", "ÜYELER", "profile") {
                    if (party.isHost && !isMe) repo.removeMember(m.memberId)
                })
            }
        }
    }
    val sub = statusMsg.ifBlank { if (party != null) "Kod: ${formatPartyCode(party.code)}" else "Birlikte izleme odasına katılın" }
    RustMenuScreen("Watch Party", sub, "profile", "Seçmek için OK · Geri için BACK", items)
}


// ---------------- EXPERIENCE MODE & LAYOUT SELECTION ----------------

@Composable
fun RustExperienceMode(
    viewModel: ExperienceModeSelectionViewModel,
    onContinue: (ExperienceMode) -> Unit
) {
    val scope = rememberCoroutineScope()
    val items = listOf(
        RustMenuItem("Essential Mod (Hızlı & Basit)", "Sade arayüz ve temel oynatma ayarları", "DENEYİM MODU", "play") {
            scope.launch { viewModel.choose(ExperienceMode.ESSENTIAL); onContinue(ExperienceMode.ESSENTIAL) }
        },
        RustMenuItem("Advanced Mod (Tam Özellikli)", "Tüm gelişmiş ayarlar, eklentiler ve koleksiyonlar", "DENEYİM MODU", "gear") {
            scope.launch { viewModel.choose(ExperienceMode.ADVANCED); onContinue(ExperienceMode.ADVANCED) }
        }
    )
    RustMenuScreen("NuvioTV'ye Hoş Geldiniz", "Kullanım deneyimini seçin", "gear", "Seçmek için OK", items)
}

@Composable
fun RustLayoutSelection(
    viewModel: LayoutSettingsViewModel,
    onContinue: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val items = HomeLayout.entries.map { layout ->
        RustMenuItem(
            title = layout.name,
            subtitle = if (layout == uiState.selectedLayout) "Seçili düzen" else "Bu düzeni seç ve devam et",
            section = "ANA EKRAN DÜZENİ",
            icon = "palette",
            toggle = layout == uiState.selectedLayout
        ) {
            val it = layout
            viewModel.onEvent(LayoutSettingsEvent.SelectLayout(it)); onContinue()
        }
    }
    RustMenuScreen("Ana Ekran Düzeni", "Görünümü seçin (Rust 720p arayüz aktif)", "palette", "Devam etmek için OK", items)
}

// ---------------- DISCOVER ----------------

@Composable
fun RustDiscover(
    viewModel: SearchViewModel,
    onNavigateToDetail: (String, String, String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    if (uiState.discoverLocation == DiscoverLocation.OFF) {
        RustPage(null, "Keşfet", "Keşfet özelliği ayarlardan kapatılmış.", emptyList(), Modifier.fillMaxSize())
        return
    }
    val rows = uiState.catalogRows.ifEmpty { SearchSeed.rows }
    RustSearch(
        submitted = "",
        searching = false,
        rows = rows,
        onSearch = {},
        onOpen = onNavigateToDetail
    )
}

// ---------------- SUPPORTERS & CONTRIBUTORS ----------------

@Composable
fun RustSupportersContributors(viewModel: SupportersContributorsViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val items = buildList {
        val nextTab = when (uiState.selectedTab) {
            SupportersContributorsTab.Contributors -> SupportersContributorsTab.Supporters
            SupportersContributorsTab.Supporters -> SupportersContributorsTab.Sponsors
            SupportersContributorsTab.Sponsors -> SupportersContributorsTab.Contributors
        }
        add(RustMenuItem("Sekme: ${uiState.selectedTab.name}", "Sonraki sekmeye geçmek için OK", "KATEGORİ", "chevron") {
            viewModel.onSelectTab(nextTab)
        })
        val memSub = when {
            uiState.membership.isLoading -> "Yükleniyor…"
            uiState.membership.overview?.active == true -> "Aktif Üyelik"
            else -> "Üyelik durumunu yenilemek için OK"
        }
        add(RustMenuItem("Destekçi Üyeliği", memSub, "ÜYELİK", "account") {
            viewModel.refreshMembership()
        })
        when (uiState.selectedTab) {
            SupportersContributorsTab.Contributors -> {
                uiState.contributors.forEach { c ->
                    add(RustMenuItem(c.name, "${c.totalContributions} katkı (TV: ${c.tvContributions})", "KATKIDA BULUNANLAR", "profile") {})
                }
            }
            SupportersContributorsTab.Supporters -> {
                uiState.supporters.forEach { s ->
                    add(RustMenuItem(s.name, "${s.membershipLevel.name} · ${s.supporterSince.orEmpty()}", "DESTEKÇİLER", "profile") {})
                }
            }
            SupportersContributorsTab.Sponsors -> {
                uiState.sponsors.forEach { sp ->
                    add(RustMenuItem(sp.name, "Geliştirme Sponsoru", "SPONSORLAR", "profile") {})
                }
            }
        }
    }
    RustMenuScreen("Destekçiler & Katkılar", "NuvioTV Topluluğu", "profile", "Sekme değiştirmek için OK · Geri için BACK", items)
}
