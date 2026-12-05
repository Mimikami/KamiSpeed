package com.kamispeed.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kamispeed.app.R
import com.kamispeed.app.data.GameProfile
import com.kamispeed.app.data.SpeedSliderMapping
import com.kamispeed.app.ui.components.AppIconImage
import com.kamispeed.app.ui.components.SegmentedSpeedSlider
import com.kamispeed.container.SandboxDataManager
import com.kamispeed.speedhack.EngineMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameConfigSheet(
    item: GameHubItem,
    onDismiss: () -> Unit,
    onUpdateProfile: (GameProfile) -> Unit,
    onBackupZip: (String) -> Unit,
    onRestoreZip: (String) -> Unit,
    onClearCache: (String) -> Unit,
    onClearAllData: (String) -> Unit,
    onRemoveGame: (String) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var profile by remember(item.profile.packageName) { mutableStateOf(item.profile) }
    var sandboxSizeTick by remember { mutableStateOf(0) }
    val sandboxBytes = remember(item.profile.packageName, sandboxSizeTick) {
        SandboxDataManager.calculateSizeBytes(context, item.profile.packageName)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(drawable = item.app.icon, contentDescription = item.app.label, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.app.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        item.app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.config_default_speed), style = MaterialTheme.typography.titleSmall)
                Text(
                    SpeedSliderMapping.formatSpeed(profile.defaultSpeed),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            SegmentedSpeedSlider(
                speed = profile.defaultSpeed,
                onSpeedChange = { s ->
                    profile = profile.copy(defaultSpeed = s)
                    onUpdateProfile(profile)
                },
            )

            Spacer(Modifier.height(8.dp))
            SwitchRow(
                title = stringResource(R.string.config_auto_enable),
                checked = profile.autoEnableSpeed,
                onCheckedChange = { c ->
                    profile = profile.copy(autoEnableSpeed = c)
                    onUpdateProfile(profile)
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(stringResource(R.string.config_engine_mode), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            val modes = listOf(
                EngineMode.NATIVE to stringResource(R.string.mode_native),
                EngineMode.NATIVE_JAVA to stringResource(R.string.mode_native_java),
                EngineMode.NATIVE_JAVA_H5 to stringResource(R.string.mode_native_java_h5),
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                modes.forEachIndexed { idx, (mode, label) ->
                    SegmentedButton(
                        selected = profile.engineMode == mode,
                        onClick = {
                            profile = profile.copy(engineModeCode = mode.code)
                            onUpdateProfile(profile)
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val modeDescRes = when (profile.engineMode) {
                EngineMode.NATIVE -> R.string.mode_desc_native
                EngineMode.NATIVE_JAVA -> R.string.mode_desc_java
                EngineMode.NATIVE_JAVA_H5 -> R.string.mode_desc_h5
            }
            Text(
                text = stringResource(modeDescRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(10.dp))
            SwitchRow(
                title = stringResource(R.string.config_scale_io),
                subtitle = stringResource(R.string.config_scale_io_desc),
                checked = profile.scaleIoTimeouts,
                onCheckedChange = { c ->
                    profile = profile.copy(scaleIoTimeouts = c)
                    onUpdateProfile(profile)
                },
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                title = stringResource(R.string.config_spoof),
                subtitle = stringResource(R.string.config_spoof_desc),
                checked = profile.spoofEnabled,
                onCheckedChange = { c ->
                    profile = profile.copy(spoofEnabled = c)
                    onUpdateProfile(profile)
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(stringResource(R.string.config_sandbox_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.config_sandbox_size, Formatter.formatFileSize(context, sandboxBytes)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { onBackupZip(profile.packageName) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.config_backup_zip))
                }
                FilledTonalButton(
                    onClick = { onRestoreZip(profile.packageName) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.config_restore_zip))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onClearCache(profile.packageName)
                        sandboxSizeTick++
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.config_clear_cache))
                }
                OutlinedButton(
                    onClick = {
                        onClearAllData(profile.packageName)
                        sandboxSizeTick++
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.config_clear_all))
                }
            }

            Spacer(Modifier.height(14.dp))
            TextButton(
                onClick = {
                    onRemoveGame(profile.packageName)
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(stringResource(R.string.config_remove_game))
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
