package com.kamispeed.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kamispeed.app.AppEntry
import com.kamispeed.app.R
import com.kamispeed.app.data.GameProfile
import com.kamispeed.app.data.PermissionStatus
import com.kamispeed.app.data.SpeedSliderMapping
import com.kamispeed.app.ui.components.AppIconImage
import com.kamispeed.app.ui.components.PermissionChecklistCard
import com.kamispeed.container.AbiWarningType
import com.kamispeed.speedhack.EngineMode

data class GameHubItem(
    val profile: GameProfile,
    val app: AppEntry,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesHubScreen(
    items: List<GameHubItem>,
    activePackage: String?,
    activeSpeed: Float,
    permStatus: PermissionStatus,
    showPermCard: Boolean,
    onDismissPermCard: () -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantNotification: () -> Unit,
    onGrantBattery: () -> Unit,
    onAddClick: () -> Unit,
    onLaunch: (GameHubItem) -> Unit,
    onReturnToGame: (String) -> Unit,
    onStopGuest: () -> Unit,
    onOpenConfig: (GameHubItem) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_header_title),
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = onAddClick,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_add_app))
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!activePackage.isNullOrEmpty()) {
                item(key = "active_banner") {
                    val activeLabel = items.firstOrNull { it.profile.packageName == activePackage }?.app?.label
                        ?: activePackage
                    ActiveGuestBanner(
                        label = activeLabel,
                        speed = activeSpeed,
                        onReturn = { onReturnToGame(activePackage) },
                        onStop = onStopGuest,
                    )
                }
            }

            if (showPermCard && !permStatus.allCoreGranted) {
                item(key = "perm_card") {
                    PermissionChecklistCard(
                        status = permStatus,
                        onGrantOverlay = onGrantOverlay,
                        onGrantNotification = onGrantNotification,
                        onGrantBattery = onGrantBattery,
                        onDismiss = onDismissPermCard,
                    )
                }
            }

            if (items.isEmpty()) {
                item(key = "empty") {
                    EmptyGamesPlaceholder(onAddClick = onAddClick)
                }
            } else {
                items(items, key = { it.profile.packageName }) { item ->
                    GameProfileCard(
                        item = item,
                        isRunning = item.profile.packageName == activePackage,
                        onLaunch = { onLaunch(item) },
                        onOpenConfig = { onOpenConfig(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveGuestBanner(
    label: String,
    speed: Float,
    onReturn: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.running_pill_title, label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = SpeedSliderMapping.formatSpeed(speed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FilledTonalButton(onClick = onReturn) {
                Text(stringResource(R.string.action_return_game))
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = onStop) {
                Icon(
                    Icons.Rounded.Stop,
                    contentDescription = stringResource(R.string.action_stop_game),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun GameProfileCard(
    item: GameHubItem,
    isRunning: Boolean,
    onLaunch: () -> Unit,
    onOpenConfig: () -> Unit,
) {
    val profile = item.profile
    val app = item.app
    val abiWarn = !app.abiCheck.compatible

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(drawable = app.icon, contentDescription = app.label, size = 50.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalIconButton(onClick = onOpenConfig) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Button(onClick = onLaunch) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (isRunning) stringResource(R.string.action_return_game)
                        else stringResource(R.string.action_launch)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val speedText = SpeedSliderMapping.formatSpeed(profile.defaultSpeed)
                AssistChip(
                    onClick = onOpenConfig,
                    label = {
                        Text(
                            if (profile.autoEnableSpeed) stringResource(R.string.badge_auto_speed, speedText)
                            else stringResource(R.string.badge_manual_speed, speedText),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
                val modeRes = when (profile.engineMode) {
                    EngineMode.NATIVE -> R.string.mode_native
                    EngineMode.NATIVE_JAVA -> R.string.mode_native_java
                    EngineMode.NATIVE_JAVA_H5 -> R.string.mode_native_java_h5
                }
                AssistChip(
                    onClick = onOpenConfig,
                    label = {
                        Text(stringResource(modeRes), style = MaterialTheme.typography.labelSmall)
                    },
                )
            }

            if (abiWarn) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    val warnRes = when (app.abiCheck.warningType) {
                        AbiWarningType.GUEST_32BIT_ON_64BIT_ONLY_DEVICE -> R.string.badge_abi_warn_32_on_64
                        AbiWarningType.GUEST_64BIT_ON_32BIT_PROCESS -> R.string.badge_abi_warn_64_on_32
                        else -> R.string.badge_abi_warn_32_on_64
                    }
                    Text(
                        text = stringResource(warnRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFF59E0B),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyGamesPlaceholder(onAddClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.SportsEsports,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.empty_games_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.empty_games_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAddClick) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.empty_games_cta))
            }
        }
    }
}
