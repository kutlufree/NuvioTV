package com.nuvio.tv

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.auth.DeviceSessionRegistration
import com.nuvio.tv.core.player.ExternalPlaybackTracker
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.runtime.PluginRuntimeHooks
import com.nuvio.tv.core.sync.StartupSyncService
import com.nuvio.tv.core.tracking.TrackingProgressRefreshCoordinator
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.rustapp.NativePlayerHost
import com.nuvio.tv.rustapp.NuvioEngineController
import com.nuvio.tv.rustapp.RustGLView
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
open class MainActivity : ComponentActivity() {

    @Inject lateinit var addonRepository: AddonRepository
    @Inject lateinit var catalogRepository: CatalogRepository
    @Inject lateinit var metaRepository: MetaRepository
    @Inject lateinit var watchProgressRepository: WatchProgressRepository
    @Inject lateinit var playerSettingsDataStore: PlayerSettingsDataStore
    @Inject lateinit var debridSettingsDataStore: DebridSettingsDataStore
    @Inject lateinit var profileManager: ProfileManager
    @Inject lateinit var authManager: AuthManager
    @Inject lateinit var startupSyncService: StartupSyncService
    @Inject lateinit var memberAccessRepository: MemberAccessRepository
    @Inject lateinit var deviceSessionRegistration: DeviceSessionRegistration
    @Inject lateinit var trackingProgressRefreshCoordinator: TrackingProgressRefreshCoordinator
    @Inject lateinit var externalPlaybackTracker: ExternalPlaybackTracker

    private lateinit var glView: RustGLView
    private lateinit var playerHost: NativePlayerHost
    private lateinit var controller: NuvioEngineController
    private var isFirstResume = false

    private val externalPlayerLauncher = registerForActivityResult(
        com.nuvio.tv.core.player.ExternalPlayerResultContract()
    ) { result ->
        externalPlaybackTracker.onActivityResult(result)
    }

    override fun attachBaseContext(newBase: Context) {
        val tag = LocaleCache.localeTag.takeIf { it != LocaleCache.UNSET }
        if (!tag.isNullOrEmpty()) {
            val locale = Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(locale)
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isFirstResume = true
        window?.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
        externalPlaybackTracker.activityLauncher = externalPlayerLauncher
        PluginRuntimeHooks.onActivityCreate(this)

        lateinit var root: FrameLayout
        glView = RustGLView(this) { cmd ->
            glView.post { controller.handleCommand(cmd) }
        }
        playerHost = NativePlayerHost(
            activity = this,
            viewModelFactory = defaultViewModelProviderFactory,
            defaultExtras = defaultViewModelCreationExtras,
            onStateChanged = { json -> glView.pushStateJson(json) },
            onExited = { controller.onPlayerExited() }
        )
        controller = NuvioEngineController(
            activity = this,
            glView = glView,
            playerHost = playerHost,
            addonRepository = addonRepository,
            catalogRepository = catalogRepository,
            metaRepository = metaRepository,
            watchProgressRepository = watchProgressRepository,
            playerSettingsDataStore = playerSettingsDataStore,
            debridSettingsDataStore = debridSettingsDataStore,
            profileManager = profileManager
        )

        root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addView(playerHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(glView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
        glView.requestFocus()
        controller.start()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::glView.isInitialized && glView.handleKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        startupSyncService.startPeriodicSurfacePulls()
    }

    override fun onResume() {
        super.onResume()
        if (::glView.isInitialized) glView.onResume()
        if (::playerHost.isInitialized) playerHost.onResumeLifecycle()
        (application as? NuvioApplication)?.startDeferredServices()
        memberAccessRepository.refreshIfStale()
        startupSyncService.requestForegroundSync()
        lifecycleScope.launch(Dispatchers.Default) {
            deviceSessionRegistration.requestForegroundRegistration()
            trackingProgressRefreshCoordinator.refreshConnected(
                if (isFirstResume) TrackingRefreshIntent.INVALIDATED else TrackingRefreshIntent.AUTOMATIC
            )
            isFirstResume = false
        }
    }

    override fun onPause() {
        if (::playerHost.isInitialized) playerHost.onPauseLifecycle()
        if (::glView.isInitialized) glView.onPause()
        super.onPause()
    }

    override fun onStop() {
        if (::playerHost.isInitialized) playerHost.onStopLifecycle()
        super.onStop()
        startupSyncService.stopPeriodicSurfacePulls()
    }

    override fun onDestroy() {
        if (::controller.isInitialized) controller.destroy()
        super.onDestroy()
        PluginRuntimeHooks.onActivityDestroy()
    }
}

// Faz 3'te eski Compose dosyalari silinene kadar gecici uyumluluk sembolleri:
val LocalSidebarExpanded = compositionLocalOf { false }
val LocalRootContentInset = compositionLocalOf { 0.dp }
val LocalContentFocusRequester = compositionLocalOf { FocusRequester.Default }

data class SplashBackground(
    val profileColorHex: String? = null,
    val backgroundUrl: String? = null,
    val backgroundCacheKey: String? = null,
    val skipGradient: Boolean = false,
    val brandWordmarkRes: Int? = null
)
val LocalSplashBackground = compositionLocalOf { SplashBackground() }

data class DrawerItem(
    val route: String,
    val label: String,
    val iconRes: Int? = null,
    val icon: androidx.compose.ui.graphics.vector.ImageVector? = null
)

object LocaleCache {
    const val UNSET = "__UNSET__"
    @Volatile var localeTag: String = UNSET
}
