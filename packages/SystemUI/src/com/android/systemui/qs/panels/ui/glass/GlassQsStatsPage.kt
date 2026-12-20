/*
 * Copyright (C) 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.panels.ui.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.systemui.res.R

/** Charge, charging speed, temperature, screen time and time left. */
@Composable
internal fun GlassQsBatteryCard(
    info: GlassQsInfo,
    scale: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .glassSurface(WideShape)
            .clip(WideShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp * scale, vertical = 6.dp * scale),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(62.dp * scale), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = size.minDimension * 0.1f
                val inset = Offset(stroke / 2f, stroke / 2f)
                val arc = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = Color.White.copy(alpha = 0.2f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = inset,
                    size = arc,
                    style = Stroke(stroke),
                )
                drawArc(
                    brush = BatteryBrush,
                    startAngle = -90f,
                    sweepAngle = 360f * info.batteryLevel / 100f,
                    useCenter = false,
                    topLeft = inset,
                    size = arc,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
            GlassText("${info.batteryLevel}%", 14f * scale, FontWeight.SemiBold)
        }
        Spacer(Modifier.width(16.dp * scale))
        Column(Modifier.weight(1f)) {
            LabelledValue(stringResource(R.string.glass_qs_charging), info.charging, scale)
            LabelledValue(stringResource(R.string.glass_qs_screen_on), info.screenOn, scale)
        }
        Spacer(Modifier.width(12.dp * scale))
        Column(Modifier.weight(1f)) {
            LabelledValue(
                stringResource(R.string.glass_qs_temperature),
                info.batteryTemperature,
                scale,
            )
            LabelledValue(stringResource(R.string.glass_qs_time_left), info.timeLeft, scale)
        }
    }
}

@Composable
private fun LabelledValue(label: String, value: String, scale: Float) {
    GlassText(label, 11f * scale, FontWeight.Normal, alpha = 0.75f)
    GlassText(value, 13.5f * scale, FontWeight.SemiBold)
}

/** A small title, a large value and either a bar or a line of text. */
@Composable
internal fun GlassQsStatCard(
    title: String,
    value: String,
    scale: Float,
    modifier: Modifier = Modifier,
    detail: String = "",
    fraction: (() -> Float)? = null,
) {
    Column(
        modifier
            .glassSurface(StatShape)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 18.dp * scale, vertical = 10.dp * scale),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        GlassText(title, 12f * scale, FontWeight.Normal, alpha = 0.75f)
        GlassText(value, 18f * scale, FontWeight.SemiBold)
        if (fraction != null) {
            Spacer(
                Modifier.fillMaxWidth().height(4.dp).drawBehind {
                    val radius = CornerRadius(size.height / 2f)
                    drawRoundRect(Color.White.copy(alpha = 0.27f), cornerRadius = radius)
                    drawRoundRect(
                        Color.White,
                        size = Size(size.width * fraction().coerceIn(0f, 1f), size.height),
                        cornerRadius = radius,
                    )
                }
            )
        } else {
            GlassText(detail, 12f * scale, FontWeight.Normal, alpha = 0.75f)
        }
    }
}

/** One bar for every app that plays sound. */
@Composable
internal fun GlassQsAppVolumeCard(
    apps: List<GlassQsAppVolume>,
    scale: Float,
    onVolumeChange: (String, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .glassSurface(WideShape)
            .padding(horizontal = 18.dp * scale, vertical = 12.dp * scale),
        verticalArrangement = Arrangement.spacedBy(9.dp * scale, Alignment.CenterVertically),
    ) {
        GlassText(stringResource(R.string.glass_qs_app_volume), 15f * scale, FontWeight.SemiBold)
        if (apps.isEmpty()) {
            GlassText(
                stringResource(R.string.glass_qs_app_volume_empty),
                13.5f * scale,
                FontWeight.Normal,
                alpha = 0.7f,
            )
        }
        apps.forEach { app ->
            key(app.packageName) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlassText(
                        app.label,
                        13.5f * scale,
                        FontWeight.Medium,
                        modifier = Modifier.width(88.dp * scale),
                    )
                    Spacer(Modifier.width(8.dp))
                    VolumeBar(app, onVolumeChange, Modifier.weight(1f).height(24.dp * scale))
                }
            }
        }
    }
}

@Composable
private fun VolumeBar(
    app: GlassQsAppVolume,
    onVolumeChange: (String, Float) -> Unit,
    modifier: Modifier,
) {
    var value by remember { mutableFloatStateOf(app.volume) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(app.volume) { if (!dragging) value = app.volume }
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentOnVolumeChange by rememberUpdatedState(onVolumeChange)
    val setVolume: (Float) -> Unit = { newValue ->
        value = newValue.coerceIn(0f, 1f)
        currentOnVolumeChange(app.packageName, value)
    }
    Spacer(
        modifier
            .clip(BarShape)
            .drawBehind {
                drawRect(Color.White.copy(alpha = 0.16f))
                val filled = size.width * value
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.34f),
                    topLeft = Offset(if (mirrored) size.width - filled else 0f, 0f),
                    size = Size(filled, size.height),
                    cornerRadius = CornerRadius(size.height / 2f),
                )
            }
            .semantics {
                contentDescription = app.label
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                setProgress { target ->
                    setVolume(target)
                    true
                }
            }
            .pointerInput(app.packageName, mirrored) {
                detectTapGestures { setVolume(barFraction(it.x, size.width, mirrored)) }
            }
            .pointerInput(app.packageName, mirrored) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    setVolume(barFraction(change.position.x, size.width, mirrored))
                }
            }
    )
}

private fun barFraction(x: Float, width: Int, mirrored: Boolean): Float {
    val part = x / width.coerceAtLeast(1)
    return if (mirrored) 1f - part else part
}

internal val WideShape = RoundedCornerShape(36.dp)
internal val StatShape = RoundedCornerShape(34.dp)
private val BarShape = RoundedCornerShape(12.dp)
private val BatteryBrush = Brush.verticalGradient(listOf(Color(0xFF46E08A), Color(0xFF14A34A)))
