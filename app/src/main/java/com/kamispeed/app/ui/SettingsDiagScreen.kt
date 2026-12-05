package com.kamispeed.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kamispeed.app.BuildConfig
import com.kamispeed.app.R
import com.kamispeed.app.data.AccentTheme
import com.kamispeed.app.data.AppLanguage
import com.kamispeed.app.data.AppSettings
import com.kamispeed.app.data.DiagnosticsCollector
import com.kamispeed.app.data.HostDeviceReport
import com.kamispeed.app.data.PermissionStatus
import com.kamispeed.app.data.ThemeMode
import com.kamispeed.app.data.VolumeKeyMode
import com.kamispeed.app.ui.components.PermissionChecklistCard
import com.kamispeed.app.ui.theme.accentPrimaryColor

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsDiagScreen(
    settings: AppSettings,
    report: HostDeviceReport,
    permStatus: PermissionStatus,
    onRefreshDiag: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onApplyLanguage: (AppLanguage) -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantNotification: () -> Unit,
    onGrantBattery: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var showEvents by remember { mutableStateOf(false) }
    var showAddPresetDialog by remember { mutableStateOf(false) }
    val copiedMsg = stringResource(R.string.diag_report_copied)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_settings_diag), fontWeight = FontWeight.Bold) },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Section A: Engine & Compatibility Diagnostics
            item(key = "diag") {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.diag_section_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row {
                                IconButton(onClick = onRefreshDiag) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.diag_refresh))
                                }
                                IconButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(
                                        ClipData.newPlainText(
                                            "KamiSpeed Diagnostics",
                                            DiagnosticsCollector.formatShareableText(report)
                                        )
                                    )
                                    onShowMessage(copiedMsg)
                                }) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.diag_copy_report))
                                }
                            }
                        }

                        Text(
                            text = stringResource(
                                R.string.diag_device_info,
                                report.androidVersion,
                                report.apiLevel,
                                report.manufacturerModel,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(
                                R.string.diag_abi_info,
                                report.supportedAbis,
                                report.is64BitProcess.toString(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(Modifier.height(10.dp))
                        val idle = !report.guestConnected
                        DiagStatusRow(stringResource(R.string.diag_guest_proc), report.guestConnected, idle)
                        DiagStatusRow(stringResource(R.string.diag_hidden_api), report.guest.hiddenApiBypassed, idle)
                        DiagStatusRow(stringResource(R.string.diag_at_hook), report.guest.activityThreadHooked, idle)
                        DiagStatusRow(stringResource(R.string.diag_am_proxy), report.guest.amProxyInstalled, idle)
                        DiagStatusRow(stringResource(R.string.diag_pm_proxy), report.guest.pmProxyInstalled, idle)
                        DiagStatusRow(stringResource(R.string.diag_bytehook), report.guest.speedEngineReady, idle)

                        if (report.guestConnected) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.diag_hooks_info,
                                    report.guest.hookedSlots,
                                    report.guest.hookedModules.ifBlank { "-" },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        if (report.guest.events.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showEvents = !showEvents }
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.diag_recent_events, report.guest.events.size),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Icon(
                                    if (showEvents) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                )
                            }
                            if (showEvents) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .padding(8.dp),
                                ) {
                                    report.guest.events.takeLast(12).forEach { ev ->
                                        Text(
                                            text = "[${ev.level}][${ev.stage}] ${ev.message}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section B: Floating Panel & Controls
            item(key = "float") {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.float_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(10.dp))

                        SettingSwitchRow(
                            title = stringResource(R.string.float_enable),
                            checked = settings.floatEnabled,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(floatEnabled = c) } },
                        )
                        SettingSwitchRow(
                            title = stringResource(R.string.float_show_hud),
                            checked = settings.floatShowHud,
                            onCheckedChange = { c -> onUpdateSettings { it.copy(floatShowHud = c) } },
                        )

                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.float_auto_fade), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        val fadeOpts = listOf(
                            0 to stringResource(R.string.float_fade_off),
                            3 to stringResource(R.string.float_fade_3s),
                            5 to stringResource(R.string.float_fade_5s),
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            fadeOpts.forEachIndexed { idx, (sec, label) ->
                                SegmentedButton(
                                    selected = settings.floatAutoFadeSec == sec,
                                    onClick = { onUpdateSettings { it.copy(floatAutoFadeSec = sec) } },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = fadeOpts.size),
                                ) {
                                    Text(label)
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.float_fine_step), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        val stepOpts = listOf(0.1f, 0.5f, 1.0f)
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            stepOpts.forEachIndexed { idx, step ->
                                SegmentedButton(
                                    selected = settings.fineStep == step,
                                    onClick = { onUpdateSettings { it.copy(fineStep = step) } },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = stepOpts.size),
                                ) {
                                    Text("${step}x")
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.float_presets), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                onUpdateSettings { it.copy(presetSpeeds = listOf(0.5f, 1.0f, 2.0f, 5.0f, 10.0f)) }
                            }) {
                                Text(stringResource(R.string.float_presets_reset))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            settings.presetSpeeds.forEach { preset ->
                                AssistChip(
                                    onClick = {
                                        if (settings.presetSpeeds.size > 1) {
                                            onUpdateSettings {
                                                it.copy(presetSpeeds = it.presetSpeeds.filterNot { p -> p == preset })
                                            }
                                        }
                                    },
                                    label = { Text("${preset}x ✕") },
                                )
                            }
                            AssistChip(
                                onClick = { showAddPresetDialog = true },
                                label = { Text("＋") },
                            )
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.volume_key_title), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        val volOpts = listOf(
                            VolumeKeyMode.OFF to stringResource(R.string.volume_key_off),
                            VolumeKeyMode.STEP_SPEED to stringResource(R.string.volume_key_step),
                            VolumeKeyMode.TOGGLE_PAUSE to stringResource(R.string.volume_key_pause),
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            volOpts.forEachIndexed { idx, (mode, label) ->
                                SegmentedButton(
                                    selected = settings.volumeKeyMode == mode,
                                    onClick = { onUpdateSettings { it.copy(volumeKeyMode = mode) } },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = volOpts.size),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }

            // Section C: Permissions & Keep-Alive
            item(key = "perms") {
                PermissionChecklistCard(
                    status = permStatus,
                    onGrantOverlay = onGrantOverlay,
                    onGrantNotification = onGrantNotification,
                    onGrantBattery = onGrantBattery,
                    onDismiss = null,
                )
            }

            // Section D: Appearance, Language & About
            item(key = "appearance") {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.appearance_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(10.dp))

                        Text(stringResource(R.string.theme_mode_title), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        val themeOpts = listOf(
                            ThemeMode.DARK to stringResource(R.string.theme_dark),
                            ThemeMode.LIGHT to stringResource(R.string.theme_light),
                            ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            themeOpts.forEachIndexed { idx, (mode, label) ->
                                SegmentedButton(
                                    selected = settings.themeMode == mode,
                                    onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = themeOpts.size),
                                ) {
                                    Text(label)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.accent_title), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val accents = buildList {
                                add(AccentTheme.EMERALD)
                                add(AccentTheme.CYAN)
                                add(AccentTheme.AMBER)
                                add(AccentTheme.VIOLET)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    add(AccentTheme.DYNAMIC)
                                }
                            }
                            accents.forEach { acc ->
                                val selected = settings.accentColor == acc
                                val color = accentPrimaryColor(acc)
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                        .then(
                                            if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            else Modifier
                                        )
                                        .clickable { onUpdateSettings { it.copy(accentColor = acc) } },
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.language_title), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        val langOpts = listOf(
                            AppLanguage.SYSTEM to stringResource(R.string.lang_system),
                            AppLanguage.ZH to stringResource(R.string.lang_zh),
                            AppLanguage.EN to stringResource(R.string.lang_en),
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            langOpts.forEachIndexed { idx, (lang, label) ->
                                SegmentedButton(
                                    selected = settings.language == lang,
                                    onClick = {
                                        onUpdateSettings { it.copy(language = lang) }
                                        onApplyLanguage(lang)
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = langOpts.size),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Mimikami/KamiSpeed"))
                                        )
                                    }
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "GitHub",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddPresetDialog) {
        var input by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddPresetDialog = false },
            title = { Text(stringResource(R.string.float_presets)) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("0.1 ~ 50.0") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = input.toFloatOrNull()?.coerceIn(0.1f, 50.0f)
                    if (v != null) {
                        val rounded = (v * 10f).toInt() / 10f
                        onUpdateSettings { s ->
                            val next = (s.presetSpeeds + rounded).distinct().sorted()
                            s.copy(presetSpeeds = next)
                        }
                    }
                    showAddPresetDialog = false
                }) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddPresetDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun DiagStatusRow(label: String, ok: Boolean, idle: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = when {
                idle -> Icons.Rounded.HourglassEmpty
                ok -> Icons.Rounded.CheckCircle
                else -> Icons.Rounded.WarningAmber
            }
            val color = when {
                idle -> MaterialTheme.colorScheme.onSurfaceVariant
                ok -> MaterialTheme.colorScheme.primary
                else -> Color(0xFFF59E0B)
            }
            val text = when {
                idle -> stringResource(R.string.diag_status_idle)
                ok -> stringResource(R.string.diag_status_ok)
                else -> stringResource(R.string.diag_status_fail)
            }
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
