package com.kamispeed.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kamispeed.app.R
import com.kamispeed.app.data.OemFamily
import com.kamispeed.app.data.PermissionStatus
import com.kamispeed.app.data.SpeedSliderMapping

@Composable
fun AppIconImage(
    drawable: Drawable,
    contentDescription: String?,
    size: Dp = 48.dp,
) {
    val bmp = remember(drawable) { drawable.toImageBitmap() }
    Image(
        bitmap = bmp,
        contentDescription = contentDescription,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp)),
    )
}

private fun Drawable.toImageBitmap(): ImageBitmap {
    if (this is BitmapDrawable && bitmap != null) {
        return bitmap.asImageBitmap()
    }
    val w = intrinsicWidth.coerceAtLeast(1)
    val h = intrinsicHeight.coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bmp.asImageBitmap()
}

@Composable
fun SegmentedSpeedSlider(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = SpeedSliderMapping.speedToProgress(speed).toFloat()
    val isTurbo = speed > SpeedSliderMapping.SOFT_WARN_SPEED
    val isSlow = speed < 1.0f
    val activeColor = when {
        isTurbo -> Color(0xFFF59E0B)
        isSlow -> Color(0xFF22D3EE)
        else -> MaterialTheme.colorScheme.primary
    }

    Column(modifier = modifier) {
        Slider(
            value = progress,
            onValueChange = { p -> onSpeedChange(SpeedSliderMapping.progressToSpeed(p.toInt())) },
            valueRange = 0f..SpeedSliderMapping.PROGRESS_MAX.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = activeColor,
                activeTrackColor = activeColor,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("0.1x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("1.0x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("20.0x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("50.0x", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isTurbo) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.float_turbo_warn),
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFF59E0B),
            )
        }
    }
}

@Composable
fun PermissionChecklistCard(
    status: PermissionStatus,
    onGrantOverlay: () -> Unit,
    onGrantNotification: () -> Unit,
    onGrantBattery: () -> Unit,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.perm_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.perm_card_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onDismiss != null) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_dismiss))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            PermissionItemRow(
                title = stringResource(R.string.perm_overlay),
                desc = stringResource(R.string.perm_overlay_desc),
                granted = status.overlayGranted,
                onGrant = onGrantOverlay,
            )
            Spacer(Modifier.height(8.dp))
            PermissionItemRow(
                title = stringResource(R.string.perm_notif),
                desc = stringResource(R.string.perm_notif_desc),
                granted = status.notificationGranted,
                onGrant = onGrantNotification,
            )
            Spacer(Modifier.height(8.dp))
            PermissionItemRow(
                title = stringResource(R.string.perm_battery),
                desc = stringResource(R.string.perm_battery_desc),
                granted = status.batteryOptimizationIgnored,
                onGrant = onGrantBattery,
            )

            Spacer(Modifier.height(10.dp))
            val oemTipRes = when (status.oemFamily) {
                OemFamily.XIAOMI_HYPEROS -> R.string.oem_tip_xiaomi
                OemFamily.OPPO_COLOROS -> R.string.oem_tip_oppo
                OemFamily.VIVO_ORIGINOS -> R.string.oem_tip_vivo
                OemFamily.HUAWEI_HONOR -> R.string.oem_tip_huawei
                OemFamily.SAMSUNG_ONEUI -> R.string.oem_tip_samsung
                OemFamily.GENERIC -> R.string.oem_tip_generic
            }
            Text(
                text = stringResource(oemTipRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PermissionItemRow(
    title: String,
    desc: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = if (granted) MaterialTheme.colorScheme.primary else Color(0xFFF59E0B),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Text(
                text = stringResource(R.string.perm_granted),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            FilledTonalButton(onClick = onGrant) {
                Text(stringResource(R.string.action_grant))
            }
        }
    }
}
