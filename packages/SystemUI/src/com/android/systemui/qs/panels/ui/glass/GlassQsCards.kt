/*
 * Copyright (C) 2026 The AxionOS Project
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

import android.service.quicksettings.Tile.STATE_ACTIVE
import android.service.quicksettings.Tile.STATE_UNAVAILABLE
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.Expandable
import com.android.compose.animation.rememberExpandableController
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.shared.model.asImageBitmap
import com.android.systemui.media.remedia.domain.model.MediaActionModel
import com.android.systemui.media.remedia.domain.model.MediaSessionModel
import com.android.systemui.media.remedia.shared.model.MediaSessionState
import com.android.systemui.qs.panels.shared.model.AxMediaSurface
import com.android.systemui.qs.panels.shared.model.LunarisQsRimSettings
import com.android.systemui.qs.panels.shared.model.LunarisQsSliderStyle
import com.android.systemui.qs.panels.ui.compose.AxQsBrightnessControl
import com.android.systemui.qs.panels.ui.compose.AxQsVolumeControl
import com.android.systemui.qs.panels.ui.compose.AxTile
import com.android.systemui.qs.panels.ui.compose.LocalAxTileHaptic
import com.android.systemui.qs.panels.ui.compose.LocalBrightnessDrag
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.compose.LocalVolumeDrag
import com.android.systemui.qs.panels.ui.compose.LunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.axQsSliderPercentage
import com.android.systemui.qs.panels.ui.compose.getAxTileIcon
import com.android.systemui.qs.panels.ui.compose.infinitegrid.SmallTileContent
import com.android.systemui.qs.panels.ui.compose.lunarisQsRim
import com.android.systemui.qs.panels.ui.compose.lunarisSliderLongPress
import com.android.systemui.qs.panels.ui.media.playPauseDescription
import com.android.systemui.qs.panels.ui.media.rememberAxMediaArtwork
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toIconProvider
import com.android.systemui.qs.panels.ui.viewmodel.toUiState
import com.android.systemui.res.R
import com.android.systemui.statusbar.featurepods.popups.shared.DynamicIslandFeatureSettings
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Glass with a light edge. */
@Composable
internal fun Modifier.glassSurface(
    shape: RoundedCornerShape = GlassShape,
    rim: LunarisQsRimSettings = LocalGlassQsLook.current.rim,
): Modifier = background(LocalGlassQsLook.current.glass.brush, shape).lunarisQsRim(rim, shape)

/** Three large round switches and, in the last place, three small ones and "more". */
@Composable
internal fun ContentScope.GlassQsConnectionsCard(
    tiles: Map<String, TileViewModel>,
    scale: Float,
    listening: () -> Boolean,
    onOpen: (GlassQsSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    val large = GlassQsTiles.LargeConnections.mapNotNull(tiles::get)
    val small = GlassQsTiles.SmallConnections.mapNotNull(tiles::get)
    val scope = this
    Box(
        modifier
            .glassSurface()
            .clip(GlassShape)
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onLongClick = { onOpen(GlassQsSheet.CONNECTIONS) },
                onClick = { onOpen(GlassQsSheet.CONNECTIONS) },
            )
            .padding(16.dp * scale)
    ) {
        CompositionLocalProvider(
            LocalLunarisQsTileBackgroundGradient provides LocalGlassQsLook.current.inset,
            LocalLunarisQsRim provides GlassQsColors.noRim,
        ) {
            large.forEachIndexed { index, tile ->
                scope.GlassQsSwitch(
                    tile,
                    size = 66.dp * scale,
                    iconSize = 31.dp * scale,
                    listening = listening,
                    onLongClick = { onOpen(connectionSheet(tile)) },
                    modifier = Modifier.align(Corners[index]),
                )
            }
            Box(Modifier.align(Corners[large.size]).size(66.dp * scale)) {
                small.forEachIndexed { index, tile ->
                    scope.GlassQsSwitch(
                        tile,
                        size = 30.dp * scale,
                        iconSize = 17.dp * scale,
                        listening = listening,
                        onLongClick = { onOpen(connectionSheet(tile)) },
                        modifier = Modifier.align(Corners[index]),
                    )
                }
                MoreConnectionsButton(
                    onClick = { onOpen(GlassQsSheet.CONNECTIONS) },
                    size = 30.dp * scale,
                    modifier = Modifier.align(Corners[small.size]),
                )
            }
        }
    }
}

private fun connectionSheet(tile: TileViewModel): GlassQsSheet =
    when (tile.spec.spec) {
        GlassQsTiles.WIFI -> GlassQsSheet.WIFI
        GlassQsTiles.BLUETOOTH -> GlassQsSheet.BLUETOOTH
        else -> GlassQsSheet.CONNECTIONS
    }

/** A round tile. Holding it opens its settings unless [onLongClick] is given. */
@Composable
internal fun ContentScope.GlassQsSwitch(
    tile: TileViewModel,
    size: Dp,
    iconSize: Dp,
    listening: () -> Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val scope = this
    Box(modifier.size(size)) {
        GlassActiveFill(LocalGlassQsLook.current.switch(tile.spec.spec)) {
            scope.AxTile(
                tile = tile,
                iconOnly = true,
                squishiness = { 1f },
                coroutineScope = rememberCoroutineScope(),
                bounceableInfo = null,
                interactionSource = null,
                modifier = Modifier.fillMaxSize(),
                isVisible = listening,
                detailsViewModel = null,
                fillHeight = true,
                compactIconSize = iconSize,
                tileShapeOverride = CircleShape,
                onLongClickOverride = onLongClick,
            )
        }
    }
}

@Composable
private fun MoreConnectionsButton(onClick: () -> Unit, size: Dp, modifier: Modifier) {
    Box(
        modifier
            .size(size)
            .background(LocalGlassQsLook.current.inset.brush, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = stringResource(R.string.glass_qs_more_connections),
            tint = Color.White,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

/** A tap switches Do Not Disturb, holding it or tapping the arrow lists the modes. */
@Composable
internal fun GlassQsFocusTile(
    tile: TileViewModel,
    scale: Float,
    onOpenModes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
    val resources = LocalResources.current
    val uiState = remember(state, resources) { state.toUiState(resources) }
    val icon = remember(state) { state.toIconProvider() }
    val active = uiState.state == STATE_ACTIVE
    val enabled = uiState.state != STATE_UNAVAILABLE
    val view = LocalView.current
    val haptics = LocalAxTileHaptic.current
    val look = LocalGlassQsLook.current
    val circle =
        if (active) look.focus?.tileBrush() ?: glassAccent() else look.inset.brush
    val label = stringResource(R.string.glass_qs_focus)
    Expandable(
        controller =
            rememberExpandableController(color = { Color.Transparent }, shape = GlassShape),
        modifier = modifier,
        useModifierBasedImplementation = true,
        defaultMinSize = false,
    ) { expandable ->
        Row(
            modifier =
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
                    .glassSurface()
                    .clip(GlassShape)
                    .combinedClickable(
                        enabled = enabled,
                        interactionSource = null,
                        hapticFeedbackEnabled = false,
                        onLongClick = {
                            if (haptics) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            onOpenModes()
                        },
                        onClick = {
                            if (haptics) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            if (uiState.handlesSecondaryClick) tile.toggleClick()
                            else tile.mainClick(expandable)
                        },
                    )
                    .semantics(mergeDescendants = true) {
                        role = uiState.accessibilityUiState.accessibilityRole
                        stateDescription = uiState.accessibilityUiState.stateDescription
                        uiState.accessibilityUiState.toggleableState?.let { toggleableState = it }
                    }
                    .padding(horizontal = 14.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(52.dp * scale).background(circle, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                SmallTileContent(
                    iconProvider = { getAxTileIcon(icon) },
                    color =
                        if (active) look.focus?.contentColor ?: MaterialTheme.colorScheme.onPrimary
                        else Color.White,
                    size = { 28.dp * scale },
                )
            }
            Spacer(Modifier.width(10.dp * scale))
            Column(Modifier.weight(1f)) {
                GlassText(label, 16.5f, FontWeight.Medium)
                if (uiState.secondaryLabel.isNotEmpty()) {
                    GlassText(uiState.secondaryLabel, 12.5f, FontWeight.Normal, alpha = 0.7f)
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.6f),
                modifier =
                    Modifier.size(20.dp * scale)
                        .clip(CircleShape)
                        .clickable(enabled = enabled, onClick = onOpenModes)
                        .clearAndSetSemantics {},
            )
        }
    }
}

@Composable
internal fun GlassQsBrightnessSlider(
    viewModel: BrightnessSliderViewModel,
    modifier: Modifier = Modifier,
    backdrop: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
) {
    val drag = LocalBrightnessDrag.current
    GlassSliderFrame(
        percentage = {
            axQsSliderPercentage(
                (drag?.value ?: viewModel.currentBrightness.value).toFloat(),
                viewModel.minBrightness.value.toFloat()..viewModel.maxBrightness.value.toFloat(),
            )
        },
        modifier = modifier,
        backdrop = backdrop,
        fill = LocalGlassQsLook.current.brightness,
        onLongPress = onLongPress,
    ) {
        AxQsBrightnessControl(
            vertical = true,
            sliderStyle = LunarisQsSliderStyle.PILL_FLAT,
            viewModel = viewModel,
            entranceProgress = { 1f },
            longPressEnabled = onLongPress == null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun GlassQsVolumeSlider(
    viewModel: AudioStreamSliderViewModel,
    modifier: Modifier = Modifier,
    backdrop: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
) {
    val state by viewModel.slider.collectAsStateWithLifecycle()
    val drag = LocalVolumeDrag.current
    GlassSliderFrame(
        percentage = { axQsSliderPercentage(drag?.value ?: state.value, state.valueRange) },
        modifier = modifier,
        backdrop = backdrop,
        fill = LocalGlassQsLook.current.volume,
        onLongPress = onLongPress,
    ) {
        AxQsVolumeControl(
            vertical = true,
            sliderStyle = LunarisQsSliderStyle.PILL_FLAT,
            viewModel = viewModel,
            longPressEnabled = onLongPress == null,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * Grows a little under the finger and shows the level above it meanwhile.
 *
 * @param backdrop drawn behind the slider, and grows with it
 * @param onLongPress called when the finger rests on the slider instead of moving it
 */
@Composable
internal fun GlassSliderFrame(
    percentage: () -> Float,
    modifier: Modifier,
    backdrop: Modifier = Modifier,
    fill: LunarisQsGradient = LocalGlassQsLook.current.slider,
    onLongPress: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var held by remember { mutableStateOf(false) }
    val view = LocalView.current
    val haptics = LocalAxTileHaptic.current
    val lift by animateFloatAsState(if (held) 1f else 0f, label = "GlassSliderLift")
    Box(
        modifier
            .graphicsLayer {
                scaleX = 1f + 0.05f * lift
                scaleY = 1f + 0.05f * lift
            }
            .then(backdrop)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    held = true
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        held = false
                    }
                }
            }
            .lunarisSliderLongPress(
                vertical = true,
                sliderStyle = LunarisQsSliderStyle.PILL_FLAT,
                onLongPress =
                    onLongPress?.let {
                        {
                            if (haptics) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            it()
                        }
                    },
            )
    ) {
        CompositionLocalProvider(LocalLunarisQsGradient provides fill) { content() }
        if (held) {
            val level = percentage()
            GlassText(
                "${level.roundToInt()}%",
                15f,
                FontWeight.Medium,
                color = if (level > 84f) LocalGlassQsLook.current.filledLevel else Color.White,
                modifier =
                    Modifier.align(Alignment.TopCenter)
                        .padding(top = 16.dp)
                        .clearAndSetSemantics {},
            )
        }
    }
}

/** Cover, output device, title, progress wave and the three buttons. */
@Composable
internal fun GlassQsMediaCard(
    viewModel: AxMediaViewModel,
    scale: Float,
    visible: () -> Boolean,
    onOpenOutputs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = viewModel.currentSession(AxMediaSurface.CONTROL)
    LaunchedEffect(viewModel, session?.key) { viewModel.synchronizeSession(session?.key) }
    val clear = LocalGlassQsLook.current.clear
    Expandable(
        controller =
            rememberExpandableController(color = { Color.Transparent }, shape = GlassShape),
        modifier = modifier,
        useModifierBasedImplementation = true,
        defaultMinSize = false,
    ) { expandable ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .glassSurface()
                    .clip(GlassShape)
                    .clickable {
                        if (session != null) viewModel.openSession(session, expandable)
                        else viewModel.openLastMediaApp(expandable)
                    }
                    .padding(start = 17.dp * scale, top = 17.dp * scale, end = 17.dp * scale, bottom = 14.dp * scale),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                MediaCover(session, 63.dp * scale)
                Spacer(Modifier.weight(1f))
                if (session != null) {
                    MediaOutputButton(
                        session,
                        onOpenOutputs,
                        size = 35.dp * scale,
                        modifier = Modifier.padding(top = 3.dp * scale, end = 3.dp * scale),
                    )
                }
            }
            Column {
                GlassText(
                    session?.title ?: stringResource(R.string.glass_qs_not_playing),
                    17f * scale,
                    FontWeight.Normal,
                )
                val artist = session?.subtitle
                if (!artist.isNullOrEmpty()) {
                    GlassText(artist, 14f * scale, FontWeight.Normal, alpha = 0.55f)
                }
            }
            if (!clear) {
                MediaWave(
                    progress = {
                        if (session != null && visible()) viewModel.progress(session) else 0f
                    },
                    modifier = Modifier.fillMaxWidth().height(18.dp * scale),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaButton(
                    R.drawable.ax_qs_media_rewind,
                    Alignment.CenterStart,
                    stringResource(R.string.controls_media_button_prev),
                    session?.leftAction,
                    viewModel,
                    scale,
                )
                MediaButton(
                    if (session?.state == MediaSessionState.Playing) R.drawable.ax_qs_media_pause
                    else R.drawable.ax_qs_media_play,
                    Alignment.Center,
                    stringResource(playPauseDescription(session)),
                    session?.playPauseAction,
                    viewModel,
                    scale,
                )
                MediaButton(
                    R.drawable.ax_qs_media_forward,
                    Alignment.CenterEnd,
                    stringResource(R.string.controls_media_button_next),
                    session?.rightAction,
                    viewModel,
                    scale,
                )
            }
        }
    }
}

/**
 * The island around the camera, while music plays. The real one lives in the status bar, which the
 * shade covers. It stands still, so that it costs no frames.
 */
@Composable
internal fun GlassQsIsland(viewModel: AxMediaViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val enabled by
        remember(context) { DynamicIslandFeatureSettings.observeDynamicIslandEnabled(context) }
            .collectAsStateWithLifecycle(initialValue = false)
    val session = viewModel.currentSession(AxMediaSurface.CONTROL)
    if (!enabled || session == null || session.state != MediaSessionState.Playing) return
    Expandable(
        controller =
            rememberExpandableController(color = { Color.Transparent }, shape = CircleShape),
        modifier = modifier,
        useModifierBasedImplementation = true,
        defaultMinSize = false,
    ) { expandable ->
        Row(
            Modifier.fillMaxSize()
                .background(Color.Black, CircleShape)
                .clip(CircleShape)
                .clickable { viewModel.openSession(session, expandable) }
                .clearAndSetSemantics {}
                .padding(start = 5.dp, end = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MediaCover(session, 23.dp, CircleShape)
            Canvas(Modifier.size(width = 18.dp, height = 12.dp)) {
                val bar = size.width / (IslandBars.size * 2 - 1)
                IslandBars.forEachIndexed { index, height ->
                    val length = size.height * height
                    drawRoundRect(
                        color = IslandBarColor,
                        topLeft = Offset(index * 2 * bar, (size.height - length) / 2f),
                        size = Size(bar, length),
                        cornerRadius = CornerRadius(bar / 2f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaCover(
    session: MediaSessionModel?,
    size: Dp,
    shape: RoundedCornerShape = CoverShape,
) {
    val songKey = session?.let { "${it.appName}:${it.title}:${it.subtitle}" }
    val cover = rememberAxMediaArtwork(session?.background, songKey).artwork
    Box(
        Modifier.size(size).clip(shape).background(LocalGlassQsLook.current.inset.brush),
        contentAlignment = Alignment.Center,
    ) {
        if (cover is IconModel.Loaded) {
            Image(
                bitmap = remember(cover) { cover.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.45f),
            )
        }
    }
}

@Composable
private fun MediaOutputButton(
    session: MediaSessionModel,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val description = session.outputDevice.name.ifEmpty { stringResource(R.string.ax_dynamic_bar_media_output) }
    Box(
        modifier
            .size(size)
            .background(LocalGlassQsLook.current.inset.brush, CircleShape)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ax_qs_media_output),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.68f),
        )
    }
}

@Composable
private fun MediaButton(
    @DrawableRes icon: Int,
    alignment: Alignment,
    description: String,
    action: MediaActionModel?,
    viewModel: AxMediaViewModel,
    scale: Float,
) {
    val available = action as? MediaActionModel.Action
    val enabled = available?.onClick != null
    Box(
        Modifier.size(width = 46.dp * scale, height = 34.dp * scale)
            .clip(MediaButtonShape)
            .clickable(enabled = enabled, role = Role.Button) {
                available?.let(viewModel::runAction)
            },
        contentAlignment = alignment,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
            modifier = Modifier.size(26.dp * scale),
        )
    }
}

/** Thirty bars that fill with the song. Only this is redrawn as the song goes on. */
@Composable
private fun MediaWave(progress: () -> Float, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val slot = size.width / WaveHeights.size
        val bar = slot * 0.5f
        val played = progress() * WaveHeights.size
        WaveHeights.forEachIndexed { index, height ->
            val length = size.height * height
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(index * slot + (slot - bar) / 2f, (size.height - length) / 2f),
                size = Size(bar, length),
                cornerRadius = CornerRadius(bar / 2f),
                alpha = if (index < played) 1f else 0.34f,
            )
        }
    }
}

@Composable
internal fun GlassText(
    text: String,
    size: Float,
    weight: FontWeight,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    color: Color = Color.White,
) {
    Text(
        text = text,
        color = color.copy(alpha = alpha),
        fontSize = size.sp,
        lineHeight = (size * 1.25f).sp,
        fontWeight = weight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

internal val GlassShape = RoundedCornerShape(40.dp)
private val MediaButtonShape = RoundedCornerShape(8.dp)
private val CoverShape = RoundedCornerShape(15.dp)
private val IslandBars = floatArrayOf(0.5f, 0.85f, 1f, 0.7f, 0.45f)
private val IslandBarColor = Color(0xFFA9D18E)
private val Corners =
    listOf(Alignment.TopStart, Alignment.TopEnd, Alignment.BottomStart, Alignment.BottomEnd)
private val WaveHeights =
    FloatArray(30) { 0.28f + 0.34f * abs(sin(it * 1.7f)) + 0.34f * abs(sin(it * 0.63f + 1f)) }
