package com.daylight.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.daylight.camera.R
import com.daylight.camera.ui.theme.DaylightPalette

/**
 * Single-sentence camera permission screen — calm, warm, zero enterprise chrome.
 */
@Composable
fun PermissionScreen(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onPickExternalPhoto: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DaylightPalette.PureBlack)
            .padding(horizontal = 36.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            DaylightSunMark(modifier = Modifier.size(64.dp))

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = DaylightPalette.PureWhite,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.permission_camera_message),
                style = MaterialTheme.typography.bodyLarge,
                color = DaylightPalette.SoftWhite,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(32.dp))

            val actionLabel = if (permanentlyDenied) {
                stringResource(R.string.permission_camera_settings)
            } else {
                stringResource(R.string.permission_camera_action)
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(DaylightPalette.WarmGold)
                    .clickable(
                        role = Role.Button,
                        onClick = if (permanentlyDenied) onOpenSettings else onRequestPermission,
                    )
                    .padding(horizontal = 28.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.PureBlack,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(
                        role = Role.Button,
                        onClick = onPickExternalPhoto,
                    )
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.permission_pick_photo),
                    style = MaterialTheme.typography.labelLarge,
                    color = DaylightPalette.SoftWhite,
                )
            }
        }
    }
}

@Composable
private fun DaylightSunMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val radius = size.minDimension * 0.42f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    DaylightPalette.WarmGoldSoft,
                    DaylightPalette.PureBlack,
                ),
                center = center,
                radius = size.minDimension * 0.55f,
            ),
            radius = size.minDimension * 0.5f,
            center = center,
        )
        drawCircle(
            color = DaylightPalette.WarmGold,
            radius = radius,
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(
            color = DaylightPalette.WarmGold,
            radius = radius * 0.34f,
            center = center,
        )
    }
}
