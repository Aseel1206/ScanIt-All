package com.scanitall.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.scanitall.app.data.Settings
import com.scanitall.app.ui.AppTheme
import com.scanitall.app.ui.CreateScreen
import com.scanitall.app.ui.DocScreen
import com.scanitall.app.ui.DocsScreen
import com.scanitall.app.pdf.PdfViewModel
import com.scanitall.app.ui.HistoryScreen
import com.scanitall.app.ui.PdfEditorScreen
import com.scanitall.app.ui.PdfHomeScreen
import com.scanitall.app.ui.ScanDetailScreen
import com.scanitall.app.ui.ScanScreen
import com.scanitall.app.ui.ScanViewModel
import com.scanitall.app.ui.SettingsScreen

/** Requests that arrive from shortcuts, the quick settings tile and other apps' share sheets. */
class LaunchViewModel : ViewModel() {
    var tab by mutableStateOf<String?>(null)
    var scanDocument by mutableStateOf(false)
    var createText by mutableStateOf<String?>(null)
}

class MainActivity : ComponentActivity() {
    private val launch: LaunchViewModel by viewModels()
    private val scan: ScanViewModel by viewModels()
    private val pdf: PdfViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            val settings by (application as ScanApp).settings.flow.collectAsStateWithLifecycle(null)
            val s = settings ?: return@setContent
            val dark = isDark(s)
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
            }
            AppTheme(dark, s) { Root(application as ScanApp, launch, scan, pdf, s) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        // Reopening from Recents replays the original intent; don't scan the same shared image again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            ACTION_CODE -> { scan.textMode = false; launch.tab = "scan" }
            ACTION_TEXT -> { scan.textMode = true; launch.tab = "scan" }
            ACTION_DOCUMENT -> { launch.scanDocument = true; launch.tab = "docs" }
            ACTION_CREATE -> launch.tab = "create"
            Intent.ACTION_VIEW -> intent.data?.let(::openPdf)
            Intent.ACTION_SEND -> {
                val image = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (image != null && intent.type == "application/pdf") {
                    openPdf(image)
                } else if (image != null) {
                    if (isForeign(image)) {
                        launch.tab = "scan"
                        scan.processImage(image)
                    }
                } else {
                    launch.createText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    launch.tab = "create"
                }
            }
        }
    }

    /** Only content: links, so another app can't point us at our own private files. */
    private fun isForeign(uri: Uri) = uri.scheme == "content" && uri.authority != "$packageName.files"

    private fun openPdf(uri: Uri) {
        if (!isForeign(uri)) return
        launch.tab = "pdf"
        pdf.open(uri)
    }

    companion object {
        const val ACTION_CODE = "com.scanitall.app.SCAN_CODE"
        const val ACTION_TEXT = "com.scanitall.app.SCAN_TEXT"
        const val ACTION_DOCUMENT = "com.scanitall.app.SCAN_DOCUMENT"
        const val ACTION_CREATE = "com.scanitall.app.CREATE"
    }
}

@Composable
private fun isDark(s: Settings) = when (s.theme) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}

private class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("scan", "Scan", Icons.Outlined.QrCodeScanner),
    Tab("docs", "Documents", Icons.Outlined.Description),
    Tab("pdf", "PDF", Icons.Outlined.PictureAsPdf),
    Tab("create", "Create", Icons.Outlined.QrCode2),
    Tab("history", "History", Icons.Outlined.History),
)

private fun NavHostController.toTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun Root(app: ScanApp, launch: LaunchViewModel, scan: ScanViewModel, pdf: PdfViewModel, settings: Settings) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val isTab = route == null || tabs.any { it.route == route }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        for (m in app.messages) {
            val r = snackbar.showSnackbar(m.text, m.action, duration = if (m.action != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) m.onAction()
        }
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            tabs.forEach { t ->
                item(
                    selected = route == t.route,
                    onClick = { nav.toTab(t.route) },
                    icon = { Icon(t.icon, null) },
                    label = { Text(t.label) },
                )
            }
        },
        layoutType = if (isTab) NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
        else NavigationSuiteType.None,
    ) {
        Box(Modifier.fillMaxSize()) {
            NavHost(nav, startDestination = "scan") {
                val openScan = { id: Long -> nav.navigate("scan/$id") }
                val openSettings = { nav.navigate("settings") { launchSingleTop = true } }
                val back: () -> Unit = { nav.popBackStack() }
                composable("scan") { ScanScreen(scan, settings, openSettings) }
                composable("docs") {
                    DocsScreen(
                        settings, startScan = launch.scanDocument, onScanStarted = { launch.scanDocument = false },
                        onOpen = { nav.navigate("doc/$it") }, onSettings = openSettings,
                    )
                }
                composable("create") { CreateScreen(launch.createText, { launch.createText = null }, openSettings) }
                composable("pdf") { PdfHomeScreen(pdf, { nav.navigate("pdf/edit") { launchSingleTop = true } }, openSettings) }
                composable("pdf/edit") { PdfEditorScreen(pdf, back) }
                composable("history") { HistoryScreen(openScan, openSettings) }
                composable("settings") { SettingsScreen(settings, back) }
                val id = listOf(navArgument("id") { type = NavType.LongType })
                composable("scan/{id}", id) { ScanDetailScreen(it.arguments!!.getLong("id"), back) }
                composable("doc/{id}", id) { DocScreen(it.arguments!!.getLong("id"), settings, back) { id, title -> launch.tab = "pdf"; pdf.openScan(id, title) } }
            }
            // Runs after NavHost has set its graph, so an early request can navigate safely.
            LaunchedEffect(launch.tab) {
                launch.tab?.let { t ->
                    if (!isTab) nav.popBackStack(nav.graph.findStartDestination().id, false)
                    if (nav.currentDestination?.route != t) nav.toTab(t)
                    launch.tab = null
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
        }
    }
}
