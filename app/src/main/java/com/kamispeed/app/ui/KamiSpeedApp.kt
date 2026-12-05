package com.kamispeed.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kamispeed.app.AppRepository
import com.kamispeed.app.R
import com.kamispeed.app.SpeedService
import com.kamispeed.app.SpeedState
import com.kamispeed.app.data.AppLanguage
import com.kamispeed.app.data.DiagnosticsCollector
import com.kamispeed.app.data.PermissionChecker
import com.kamispeed.app.data.ProfileStore
import com.kamispeed.app.data.SettingsStore
import com.kamispeed.container.GuestClient
import com.kamispeed.container.GuestErrorEvent
import com.kamispeed.container.SandboxDataManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object Routes {
    const val GAMES = "games"
    const val ADD_APP = "add_app"
    const val SETTINGS_DIAG = "settings_diag"
}

@Composable
fun KamiSpeedApp(
    onApplyLanguage: (AppLanguage) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val profiles by ProfileStore.profiles.collectAsState()
    val settings by SettingsStore.settings.collectAsState()
    val speedSnap by SpeedState.state.collectAsState()
    val activePackage by GuestClient.activePackage.collectAsState()
    val guestConnected by GuestClient.connected.collectAsState()
    val guestDiag by GuestClient.diagnostics.collectAsState()

    var permStatus by remember { mutableStateOf(PermissionChecker.check(context)) }
    var diagTick by remember { mutableStateOf(0) }
    var selectedConfigItem by remember { mutableStateOf<GameHubItem?>(null) }
    var activeError by remember { mutableStateOf<GuestErrorEvent?>(null) }
    var pendingBackupPkg by remember { mutableStateOf<String?>(null) }
    var pendingRestorePkg by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permStatus = PermissionChecker.check(context)
                GuestClient.refreshDiagnostics()
                diagTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        GuestClient.errors.collect { err -> activeError = err }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val pkg = pendingBackupPkg ?: return@rememberLauncherForActivityResult
        pendingBackupPkg = null
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    SandboxDataManager.exportToZip(context, pkg, uri)
                }
                res.onSuccess { bytes ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.msg_backup_ok, Formatter.formatFileSize(context, bytes))
                    )
                }.onFailure { t ->
                    snackbarHostState.showSnackbar(t.message ?: "Backup failed")
                }
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pkg = pendingRestorePkg ?: return@rememberLauncherForActivityResult
        pendingRestorePkg = null
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    SandboxDataManager.importFromZip(context, pkg, uri)
                }
                res.onSuccess { count ->
                    snackbarHostState.showSnackbar(context.getString(R.string.msg_restore_ok, count))
                }.onFailure { t ->
                    snackbarHostState.showSnackbar(t.message ?: "Restore failed")
                }
            }
        }
    }

    val hubItems = remember(profiles) {
        profiles.mapNotNull { prof ->
            AppRepository.entryOf(context, prof.packageName)?.let { GameHubItem(prof, it) }
        }
    }

    val report = remember(diagTick, guestConnected, guestDiag, permStatus) {
        DiagnosticsCollector.collect(context)
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute == Routes.GAMES || currentRoute == Routes.SETTINGS_DIAG

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == Routes.GAMES,
                        onClick = {
                            navController.navigate(Routes.GAMES) {
                                launchSingleTop = true
                                popUpTo(Routes.GAMES)
                            }
                        },
                        icon = { Icon(Icons.Rounded.SportsEsports, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_games)) },
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SETTINGS_DIAG,
                        onClick = {
                            GuestClient.refreshDiagnostics()
                            diagTick++
                            navController.navigate(Routes.SETTINGS_DIAG) {
                                launchSingleTop = true
                                popUpTo(Routes.GAMES)
                            }
                        },
                        icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_settings_diag)) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            NavHost(navController = navController, startDestination = Routes.GAMES) {
                composable(Routes.GAMES) {
                    GamesHubScreen(
                        items = hubItems,
                        activePackage = activePackage,
                        activeSpeed = speedSnap.speed,
                        permStatus = permStatus,
                        showPermCard = !settings.onboardingDismissed,
                        onDismissPermCard = {
                            SettingsStore.update { it.copy(onboardingDismissed = true) }
                        },
                        onGrantOverlay = {
                            runCatching { context.startActivity(PermissionChecker.overlaySettingsIntent(context)) }
                        },
                        onGrantNotification = {
                            runCatching { context.startActivity(PermissionChecker.notificationSettingsIntent(context)) }
                        },
                        onGrantBattery = {
                            runCatching { context.startActivity(PermissionChecker.batterySettingsIntent(context)) }
                        },
                        onAddClick = { navController.navigate(Routes.ADD_APP) },
                        onLaunch = { item ->
                            launchProfile(context, item.profile, scope)
                        },
                        onReturnToGame = { pkg ->
                            val prof = ProfileStore.get(pkg)
                            if (prof != null) {
                                launchProfile(context, prof, scope)
                            }
                        },
                        onStopGuest = { GuestClient.stopGuest() },
                        onOpenConfig = { item -> selectedConfigItem = item },
                    )
                }

                composable(Routes.ADD_APP) {
                    AddAppScreen(
                        addedPackages = profiles.map { it.packageName }.toSet(),
                        onTogglePackage = { pkg ->
                            if (ProfileStore.contains(pkg)) {
                                ProfileStore.remove(pkg)
                            } else {
                                ProfileStore.addIfAbsent(pkg)
                            }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(Routes.SETTINGS_DIAG) {
                    SettingsDiagScreen(
                        settings = settings,
                        report = report,
                        permStatus = permStatus,
                        onRefreshDiag = {
                            permStatus = PermissionChecker.check(context)
                            GuestClient.refreshDiagnostics()
                            diagTick++
                        },
                        onUpdateSettings = { transform -> SettingsStore.update(transform) },
                        onApplyLanguage = onApplyLanguage,
                        onGrantOverlay = {
                            runCatching { context.startActivity(PermissionChecker.overlaySettingsIntent(context)) }
                        },
                        onGrantNotification = {
                            runCatching { context.startActivity(PermissionChecker.notificationSettingsIntent(context)) }
                        },
                        onGrantBattery = {
                            runCatching { context.startActivity(PermissionChecker.batterySettingsIntent(context)) }
                        },
                        onShowMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                    )
                }
            }
        }
    }

    selectedConfigItem?.let { current ->
        val freshProfile = profiles.firstOrNull { it.packageName == current.profile.packageName } ?: current.profile
        GameConfigSheet(
            item = current.copy(profile = freshProfile),
            onDismiss = { selectedConfigItem = null },
            onUpdateProfile = { updated -> ProfileStore.upsert(updated) },
            onBackupZip = { pkg ->
                pendingBackupPkg = pkg
                backupLauncher.launch("kamispeed_${pkg}.zip")
            },
            onRestoreZip = { pkg ->
                pendingRestorePkg = pkg
                restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            },
            onClearCache = { pkg ->
                SandboxDataManager.clearCache(context, pkg)
                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.msg_cache_cleared)) }
            },
            onClearAllData = { pkg ->
                SandboxDataManager.clearAllData(context, pkg)
                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.msg_data_cleared)) }
            },
            onRemoveGame = { pkg -> ProfileStore.remove(pkg) },
        )
    }

    activeError?.let { err ->
        AlertDialog(
            onDismissRequest = { activeError = null },
            title = { Text(stringResource(R.string.msg_launch_failed_title, err.packageName)) },
            text = { Text(err.detail) },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("KamiSpeed Error", err.detail))
                    activeError = null
                }) {
                    Text(stringResource(R.string.action_copy))
                }
            },
            dismissButton = {
                TextButton(onClick = { activeError = null }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }
}

private fun launchProfile(
    context: Context,
    profile: com.kamispeed.app.data.GameProfile,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    SpeedService.send(context, SpeedService.ACTION_SHOW_PANEL)
    SpeedState.applyProfile(profile)
    ProfileStore.markLaunched(profile.packageName)
    scope.launch {
        GuestClient.launchGuest(
            packageName = profile.packageName,
            preferredActivity = profile.preferredActivity,
            scale = profile.defaultSpeed.toDouble(),
            enabled = profile.autoEnableSpeed,
            paused = false,
            engineMode = profile.engineMode,
            scaleIo = profile.scaleIoTimeouts,
            spoofEnabled = profile.spoofEnabled,
        )
    }
}
