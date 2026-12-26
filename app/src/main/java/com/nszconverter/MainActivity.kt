package com.nszconverter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.activity.viewModels
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nszconverter.data.prefs.UserPreferences
import com.nszconverter.ui.navigation.Destination
import com.nszconverter.ui.navigation.NavGraph
import com.nszconverter.ui.theme.NSZConverterTheme
import dagger.hilt.android.AndroidEntryPoint
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()
    @javax.inject.Inject lateinit var fileManager: com.nszconverter.util.FileManager

    /** "Open with Kumquat": a game file or .nup from a file manager, handed to the right tool (see [OpenWith]). */
    private fun handleOpen(intent: android.content.Intent?) {
        val uri = intent?.takeIf { it.action == android.content.Intent.ACTION_VIEW }?.data ?: return
        val f = runCatching { fileManager.resolveDocumentToPath(uri) }.getOrNull()
        if (f == null || f.extension.lowercase() !in setOf("nup", "nsp", "nsz", "xci", "xcz")) {
            android.widget.Toast.makeText(this, if (f == null) com.nszconverter.util.Tr.s(R.string.msg_kumquat_can_open_that_file_once)
                else com.nszconverter.util.Tr.s(R.string.msg_kumquat_opens_nsp_nsz_xci_xcz), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        OpenWith.pending.value = f.absolutePath
    }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(com.nszconverter.util.Lang.wrap(base))

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); handleOpen(intent) }

    // Android 13+: the queue's notifications (progress, finished jobs) need this; asked once, when the first job is queued
    private val askNotify = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onStart() { super.onStart(); com.nszconverter.ui.components.WaitScreen.touched(); com.nszconverter.tasks.TaskQueue.visible = true; com.nszconverter.link.Link.appVisible(true) }

    // Controller shoulder buttons switch tabs (L1 left, R1 right); only keys no screen used reach here
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val step = when (keyCode) { android.view.KeyEvent.KEYCODE_BUTTON_L1 -> -1; android.view.KeyEvent.KEYCODE_BUTTON_R1 -> 1; else -> 0 }
        if (step != 0 && event.repeatCount == 0 && TabKeys.events.tryEmit(step)) return true
        return super.onKeyDown(keyCode, event)
    }
    // Settings › While Kumquat waits: any touch or button counts as "someone's here"; while the black screen covers the app,
    // a button only brings it back (it doesn't also press what's under it)
    override fun onUserInteraction() { super.onUserInteraction(); com.nszconverter.ui.components.WaitScreen.touched() }
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.nszconverter.ui.components.WaitScreen.covering) { com.nszconverter.ui.components.WaitScreen.touched(); return true }
        return super.dispatchKeyEvent(event)
    }
    override fun onStop() { com.nszconverter.tasks.TaskQueue.visible = false; com.nszconverter.link.Link.appVisible(false); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        splash.setKeepOnScreenCondition { viewModel.isLoading.value }
        if (savedInstanceState == null) handleOpen(intent)

        // the screen stays on while jobs run or files go between devices and Kumquat is open (Settings › Keep screen on).
        // In the background a wake lock keeps the work going, but tools that turn Wi-Fi off when the screen goes off
        // (sleep / battery managers) would still cut a transfer: a screen kept on doesn't let them start.
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(com.nszconverter.tasks.TaskQueue.tasks, com.nszconverter.link.Link.transfers, viewModel.preferences) { jobs, tr, p ->
                com.nszconverter.util.KeepScreen.enabled = p.keepScreenOn
                p.keepScreenOn && (jobs.any { it.active } || tr.any { it.state == "running" || it.state == "waiting" || it.state == "reconnecting" })
            }.collect { on ->
                com.nszconverter.ui.components.WaitScreen.keepOn.value = on
                if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) lifecycleScope.launch {
            val p = getSharedPreferences("queue", MODE_PRIVATE)
            com.nszconverter.tasks.TaskQueue.tasks.collect { l ->
                if (l.any { it.active } && !p.getBoolean("asked_notify", false) &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    p.edit().putBoolean("asked_notify", true).apply()
                    askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle(initialValue = UserPreferences())
            NSZConverterTheme(themeMode = prefs.themeMode) {
                // a translation being tried (Settings → Language): every screen's text comes from it first
                val base = androidx.compose.ui.platform.LocalContext.current
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides com.nszconverter.util.TranslationPreview.wrap(base)) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppScaffold(
                        start = if (prefs.onboardingComplete) Destination.Home.route else Destination.Onboarding.route,
                    )
                    // after updating Kumquat: asked once (new installs answer it on the first-start pages)
                    if (prefs.onboardingComplete) com.nszconverter.ui.components.UpdateKeepQuestion()
                    com.nszconverter.ui.components.WaitOverlay()
                }
                }
            }
        }
    }

    override fun onDestroy() {
        // History lives only while the app is open
        if (isFinishing && !isChangingConfigurations) com.nszconverter.tasks.TaskQueue.clearFinished()
        super.onDestroy()
    }
}

/** A file opened with Kumquat, waiting for the app's screens: a .nup opens its Library page, a game file Game files. */
object OpenWith { val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }

/** L1 / R1 from [MainActivity.onKeyDown] to the tab bar. */
object TabKeys { val events = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 4) }

@Composable
private fun AppScaffold(start: String) {
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val currentRoute = entry?.destination?.route

    val showBottomBar = currentRoute in setOf(
        Destination.Home.route, Destination.Library.route, Destination.Repack.route, Destination.Cleanup.route, Destination.Settings.route,
    ) || currentRoute?.startsWith(Destination.Repack.route + "/") == true

    com.nszconverter.tasks.SpaceDialog()
    com.nszconverter.ui.eden.EdenFreeDialog()
    // five tabs, in the order of the work: what you have, making it, running it, tidying up, settings (History is inside the Queue)
    val tabs = listOf(Destination.Library, Destination.Repack, Destination.Home, Destination.Cleanup, Destination.Settings)
    val routeNow by androidx.compose.runtime.rememberUpdatedState(currentRoute)
    val barNow by androidx.compose.runtime.rememberUpdatedState(showBottomBar)
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // newer updates / DLC for .nups you have: looked for on start and whenever a job finishes
    val finishedJobs by com.nszconverter.tasks.TaskQueue.tasks.collectAsStateWithLifecycle()
    val doneCount = finishedJobs.count { !it.active }
    androidx.compose.runtime.LaunchedEffect(doneCount) { runCatching { com.nszconverter.nup.UpdateFinder.scan(appCtx) } }
    val opened by OpenWith.pending.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(opened, showBottomBar) {
        opened?.let { p ->
            if (!showBottomBar) return@let   // first start: after setup
            OpenWith.pending.value = null
            if (p.endsWith(".nup", true)) {
                com.nszconverter.ui.library.LibraryNav.open(p)
                navController.navigate(Destination.Library.route) { popUpTo(Destination.Home.route) { inclusive = false; saveState = true }; launchSingleTop = true; restoreState = true }
            } else {
                com.nszconverter.ui.library.NupLaunch.game = p
                navController.navigate(Destination.Repack.route) { popUpTo(Destination.Home.route) { inclusive = false; saveState = true }; launchSingleTop = true }
                navController.navigate(com.nszconverter.ui.repack.RepackRoutes.GAME)
            }
        }
    }
    androidx.compose.runtime.LaunchedEffect(navController) {
        TabKeys.events.collect { step ->
            if (!barNow) return@collect
            val i = tabs.indexOfFirst { routeNow == it.route || routeNow?.startsWith(it.route + "/") == true }.coerceAtLeast(0)
            val to = tabs[(i + step + tabs.size) % tabs.size]
            navController.navigate(to.route) {
                popUpTo(Destination.Home.route) { inclusive = false; saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    val tasks by com.nszconverter.tasks.TaskQueue.tasks.collectAsStateWithLifecycle()
                    val offers by com.nszconverter.nup.UpdateFinder.found.collectAsStateWithLifecycle()
                    NavBarItem(navController, currentRoute, Destination.Library, Icons.Filled.VideoLibrary, R.string.nav_library, badge = offers.size)
                    NavBarItem(navController, currentRoute, Destination.Repack, Icons.Filled.Layers, R.string.nav_repack)
                    NavBarItem(navController, currentRoute, Destination.Home, Icons.Filled.FormatListNumbered, R.string.nav_home, badge = tasks.count { it.active })
                    val reclaim by com.nszconverter.ui.cleanup.CleanupSummary.reclaimable.collectAsStateWithLifecycle()
                    NavBarItem(navController, currentRoute, Destination.Cleanup, Icons.Filled.CleaningServices, R.string.nav_cleanup,
                        badgeText = reclaim.takeIf { it >= 100L shl 20 }?.let { com.nszconverter.ui.cleanup.CleanupSummary.short(it) })
                    NavBarItem(navController, currentRoute, Destination.Settings, Icons.Filled.Settings, R.string.nav_settings)
                }
            }
        },
    ) { padding ->
        // the screens get the status bar's room through [padding] already: marked as taken, so their own top bars
        // don't add it a second time (that made every top bar about twice as tall as it should be)
        androidx.compose.foundation.layout.Box(Modifier.consumeWindowInsets(padding)) {
            NavGraph(navController = navController, startDestination = start, padding = padding)
        }
        com.nszconverter.update.UpdatePrompt()
        // another device asking to pair or to send: answered on whatever screen is open
        com.nszconverter.ui.devices.LinkPrompts()
    }
}

@Composable
private fun RowScope.NavBarItem(
    navController: NavHostController,
    currentRoute: String?,
    destination: Destination,
    icon: ImageVector,
    labelRes: Int,
    badge: Int = 0,
    badgeText: String? = null,
) {
    NavigationBarItem(
        selected = currentRoute == destination.route || currentRoute?.startsWith(destination.route + "/") == true,
        onClick = {
            navController.navigate(destination.route) {
                popUpTo(Destination.Home.route) { inclusive = false; saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        },
        icon = {
            val b = badgeText ?: badge.takeIf { it > 0 }?.toString()
            if (b != null) androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge { Text(b) } }) { Icon(icon, null) }
            else Icon(icon, null)
        },
        label = { Text(stringResource(labelRes)) },
    )
}
