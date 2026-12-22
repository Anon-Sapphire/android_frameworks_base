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

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.ui.graphics.drawInOverlay
import com.android.systemui.brightness.shared.model.GammaBrightness
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.brightness.ui.viewmodel.Drag
import com.android.systemui.haptics.slider.SeekableSliderTrackerConfig
import com.android.systemui.haptics.slider.SliderHapticFeedbackConfig
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.panels.shared.model.LunarisQsSliderStyle
import com.android.systemui.qs.panels.ui.compose.LocalAxBrightnessSliderHaptic
import com.android.systemui.qs.panels.ui.compose.LocalAxTileHaptic
import com.android.systemui.qs.panels.ui.compose.LocalAxVolumeSliderHaptic
import com.android.systemui.qs.panels.ui.compose.LunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.lunarisSliderLongPress
import com.android.systemui.qs.panels.ui.viewmodel.LocalLunarisFlashlightSliderViewModel
import com.android.systemui.qs.tiles.ringer.LocalRingerSliderViewModel
import com.android.systemui.res.R
import com.android.systemui.utils.PolicyRestriction
import com.android.systemui.volume.haptics.ui.VolumeHapticsConfigsProvider
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.SliderState
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * The level that a slider shows. Under the finger it moves freely, without waiting for the system.
 * Otherwise it glides to the level that the system reports.
 */
@Stable
private class GlassSliderState {
    /** From 0 to 1. */
    var shown by mutableFloatStateOf(0f)
        private set

    /** A finger is on the slider. */
    var held by mutableStateOf(false)

    var dragging by mutableStateOf(false)
        private set

    var height = 0

    private var known = false
    private var releasedAt = 0L

    fun drag(pixels: Float): Float {
        dragging = true
        if (height > 0) shown = (shown - pixels / height).coerceIn(0f, 1f)
        return shown
    }

    /** Returns whether the level was being changed. */
    fun release(): Boolean {
        if (!dragging) return false
        releasedAt = SystemClock.uptimeMillis()
        dragging = false
        return true
    }

    /**
     * @param level what the system reports, or NaN while that is not known
     * @param steps how many steps the real level has, or 0 if it has none
     */
    suspend fun follow(level: () -> Float, steps: () -> Int) {
        snapshotFlow { if (dragging) Float.NaN else level() }
            .collectLatest { target ->
                if (target.isNaN()) return@collectLatest
                if (!known) {
                    known = true
                    shown = target
                    return@collectLatest
                }
                // The system still reports older levels for a moment.
                if (SystemClock.uptimeMillis() < releasedAt + REPORT_MILLIS) {
                    val count = steps()
                    if (count > 0) glide((shown * count).roundToInt() / count.toFloat())
                    val rest = releasedAt + REPORT_MILLIS - SystemClock.uptimeMillis()
                    if (rest > 0) delay(rest)
                }
                glide(target)
            }
    }

    private suspend fun glide(target: Float) {
        if (shown == target) return
        animate(
            initialValue = shown,
            targetValue = target,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        ) { value, _ ->
            shown = value
        }
    }

    private companion object {
        const val REPORT_MILLIS = 350L
    }
}

private const val LiftGrowth = 0.05f

/**
 * A vertical slider. The finger moves the level from wherever it starts. Only the drawing depends on
 * the level, so moving it neither composes nor measures anything.
 *
 * @param overlay put around the slider itself, without what lies behind it
 * @param onLevel called with a level from 0 to 1 while the finger moves
 * @param onLongPress called when the finger rests on the slider instead of moving it
 */
@Composable
private fun GlassSlider(
    state: GlassSliderState,
    level: () -> Float,
    icon: Painter,
    fill: LunarisQsGradient,
    onLevel: (Float) -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Modifier = Modifier,
    overlay: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    canDrag: Boolean = enabled,
    interactionSource: MutableInteractionSource? = null,
    onTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val haptics = LocalAxTileHaptic.current
    val currentLevel by rememberUpdatedState(level)
    val currentSteps by rememberUpdatedState(steps)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnRelease by rememberUpdatedState(onRelease)
    LaunchedEffect(state) { state.follow({ currentLevel() }, { currentSteps }) }
    val lift = animateFloatAsState(if (state.held) 1f else 0f, label = "GlassSliderLift")
    val filledLevel = LocalGlassQsLook.current.filledLevel
    val measurer = rememberTextMeasurer()
    val textStyle =
        LocalTextStyle.current.merge(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium))
    val fillBrush = fill.brush
    val fillContent = fill.contentColor
    val strength = if (enabled) 1f else 0.38f
    Box(
        modifier
            .onSizeChanged { state.height = it.height }
            .graphicsLayer {
                // Grow up to the full slot only: anything larger is cut off by the card around it,
                // which turns the round ends into flat ones with cut corners.
                val scale = (1f + LiftGrowth * lift.value) / (1f + LiftGrowth)
                scaleX = scale
                scaleY = scale
            }
            .then(backdrop)
            .pointerInput(state, view) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    state.held = true
                    // Moving the level must not move the shade.
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        state.held = false
                        view.parent?.requestDisallowInterceptTouchEvent(false)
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
            .pointerInput(Unit) { detectTapGestures { currentOnTap?.invoke() } }
            .draggable(
                state = rememberDraggableState { delta -> onLevel(state.drag(delta)) },
                orientation = Orientation.Vertical,
                enabled = canDrag,
                interactionSource = interactionSource,
                onDragStopped = { if (state.release()) currentOnRelease() },
            )
    ) {
        Spacer(
            Modifier.fillMaxSize()
                .then(overlay)
                .glassSurface(CircleShape)
                .clip(CircleShape)
                .drawBehind {
                    val edge = size.height * (1f - state.shown)
                    val iconSize = minOf(IconSize.toPx(), size.width)
                    clipRect(bottom = edge) {
                        sliderIcon(icon, iconSize, Color.White.copy(alpha = strength))
                    }
                    clipRect(top = edge) {
                        drawRect(fillBrush, alpha = strength)
                        sliderIcon(icon, iconSize, fillContent.copy(alpha = strength))
                    }
                    val numberAlpha = lift.value.coerceIn(0f, 1f)
                    if (numberAlpha > 0f) {
                        val text =
                            measurer.measure("${(state.shown * 100f).roundToInt()}%", textStyle)
                        drawText(
                            text,
                            color = if (state.shown > 0.84f) filledLevel else Color.White,
                            topLeft =
                                Offset((size.width - text.size.width) / 2f, NumberTop.toPx()),
                            alpha = numberAlpha,
                        )
                    }
                }
        )
    }
    DisposableEffect(state) { onDispose { if (state.release()) currentOnRelease() } }
}

/** Draws [icon] in the round end at the bottom. */
private fun DrawScope.sliderIcon(icon: Painter, iconSize: Float, color: Color) {
    val slot = minOf(size.width, size.height / 2f)
    translate((size.width - iconSize) / 2f, size.height - (slot + iconSize) / 2f) {
        with(icon) { draw(Size(iconSize, iconSize), color.alpha, ColorFilter.tint(color.copy(alpha = 1f))) }
    }
}

/** Sends the brightness while it is dragged, and stores it at the end. */
private class GlassBrightnessDrag(
    private val viewModel: BrightnessSliderViewModel,
    private val scope: CoroutineScope,
) {
    private var dragging = false
    private var last = 0
    private var write: Job? = null

    fun move(brightness: Int) {
        if (dragging && brightness == last) return
        last = brightness
        if (!dragging) {
            dragging = true
            viewModel.setIsDragging(true)
        }
        write?.cancel()
        write =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                viewModel.onDrag(Drag.Dragging(GammaBrightness(last)))
            }
    }

    fun end(store: Boolean) {
        if (!dragging) return
        dragging = false
        write?.cancel()
        write = null
        if (store) {
            viewModel.emitBrightnessTouchForFalsing()
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                viewModel.onDrag(Drag.Stopped(GammaBrightness(last)))
            }
        } else {
            viewModel.cancelDrag()
        }
        viewModel.setIsDragging(false)
    }
}

/** Holding it switches automatic brightness unless [onLongPress] is given. */
@Composable
internal fun GlassQsBrightnessSlider(
    viewModel: BrightnessSliderViewModel,
    modifier: Modifier = Modifier,
    backdrop: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
) {
    val state = remember { GlassSliderState() }
    val scope = rememberCoroutineScope()
    val drag = remember(viewModel, scope) { GlassBrightnessDrag(viewModel, scope) }
    val start = viewModel.minBrightness.value.toFloat()
    val length = (viewModel.maxBrightness.value - start).coerceAtLeast(1f)
    val interactionSource = remember { MutableInteractionSource() }
    val haptics =
        if (LocalAxBrightnessSliderHaptic.current) {
            rememberViewModel(traceName = "GlassBrightnessHaptics") {
                viewModel.hapticsViewModelFactory.create(
                    interactionSource,
                    0f..1f,
                    Orientation.Horizontal,
                    SliderHapticFeedbackConfig(maxVelocityToScale = 1f),
                    SeekableSliderTrackerConfig(),
                )
            }
        } else null
    val restriction by
        viewModel.policyRestriction.collectAsStateWithLifecycle(
            initialValue = PolicyRestriction.NoRestriction
        )
    val restricted = restriction as? PolicyRestriction.Restricted
    val overridden by viewModel.brightnessOverriddenByWindow.collectAsStateWithLifecycle()
    val enabled = restricted == null
    val context = LocalContext.current
    val icon by
        remember(viewModel, state) {
            derivedStateOf {
                if (viewModel.autoMode) R.drawable.ic_qs_brightness_auto_on
                else BrightnessSliderViewModel.getIconForPercentage(state.shown * 100f)
            }
        }
    val description = stringResource(R.string.accessibility_brightness)
    val mirrored = state.dragging && viewModel.showMirror
    GlassSlider(
        state = state,
        level = {
            val current = viewModel.currentBrightness
            if (current == BrightnessSliderViewModel.initialValue) Float.NaN
            else ((current.value - start) / length).coerceIn(0f, 1f)
        },
        icon = painterResource(icon),
        fill = LocalGlassQsLook.current.brightness,
        onLevel = { level ->
            haptics?.onValueChange(level)
            drag.move((start + level * length).roundToInt())
        },
        onRelease = {
            haptics?.onValueChangeEnded()
            drag.end(store = true)
        },
        enabled = enabled,
        canDrag = enabled && !overridden,
        interactionSource = interactionSource,
        onTap = {
            when {
                restricted != null -> viewModel.showPolicyRestrictionDialog(restricted)
                overridden ->
                    viewModel.showToast(
                        context,
                        R.string.quick_settings_brightness_unable_adjust_msg,
                    )
            }
        },
        onLongPress = onLongPress ?: { if (enabled && !overridden) viewModel.onIconClick() },
        backdrop = backdrop,
        overlay = if (mirrored) Modifier.drawInOverlay() else Modifier,
        modifier =
            modifier.clearAndSetSemantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(state.shown, 0f..1f)
                if (enabled && !overridden) {
                    setProgress { target ->
                        drag.move((start + target.coerceIn(0f, 1f) * length).roundToInt())
                        drag.end(store = true)
                        true
                    }
                    onLongPress?.let { action -> onLongClick { action(); true } }
                } else {
                    disabled()
                }
            },
    )
    DisposableEffect(drag) { onDispose { drag.end(store = false) } }
}

/** Holding it switches between ring, vibrate and silent unless [onLongPress] is given. */
@Composable
internal fun GlassQsVolumeSlider(
    viewModel: AudioStreamSliderViewModel,
    modifier: Modifier = Modifier,
    backdrop: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
) {
    val volume by viewModel.slider.collectAsStateWithLifecycle()
    val state = remember { GlassSliderState() }
    val range = volume.valueRange
    val length = (range.endInclusive - range.start).coerceAtLeast(1f)
    val interactionSource = remember { MutableInteractionSource() }
    val haptics =
        if (LocalAxVolumeSliderHaptic.current) {
            rememberViewModel(traceName = "GlassVolumeHaptics", key = range) {
                val configs =
                    VolumeHapticsConfigsProvider.discreteConfigs(1f / length, volume.hapticFilter)
                viewModel
                    .getSliderHapticsViewModelFactory()
                    .create(
                        interactionSource,
                        range,
                        Orientation.Horizontal,
                        configs.hapticFeedbackConfig,
                        configs.sliderTrackerConfig,
                    )
            }
        } else null
    val sent = remember { intArrayOf(NOTHING_SENT) }
    val ringer = LocalRingerSliderViewModel.current
    GlassSlider(
        state = state,
        level = {
            val current = volume
            if (current is SliderState.Empty) Float.NaN
            else ((current.value - range.start) / length).coerceIn(0f, 1f)
        },
        steps = length.roundToInt(),
        icon = painterResource(volume.icon?.resId ?: R.drawable.ic_music_note),
        fill = LocalGlassQsLook.current.volume,
        onLevel = { level ->
            val value = (range.start + level * length).roundToInt()
            if (value != sent[0]) {
                sent[0] = value
                haptics?.onValueChange(value.toFloat())
                viewModel.onValueChanged(volume, value.toFloat())
            }
        },
        onRelease = {
            sent[0] = NOTHING_SENT
            haptics?.onValueChangeEnded()
            viewModel.onValueChangeFinished()
        },
        enabled = volume.isEnabled,
        interactionSource = interactionSource,
        onLongPress =
            onLongPress
                ?: {
                    val modes = ringer.availableModes
                    if (modes.isNotEmpty() && !ringer.isZenMuted.value) {
                        val index = modes.indexOfFirst { it.mode == ringer.currentMode }
                        ringer.setRingerMode(modes[(index + 1) % modes.size].mode)
                    }
                },
        backdrop = backdrop,
        modifier =
            modifier.clearAndSetSemantics {
                contentDescription = volume.a11yContentDescription
                progressBarRangeInfo = ProgressBarRangeInfo(volume.value, range)
                if (volume.isEnabled) {
                    setProgress { target ->
                        viewModel.onValueChanged(
                            volume,
                            target.coerceIn(range.start, range.endInclusive),
                        )
                        true
                    }
                    onLongPress?.let { action -> onLongClick { action(); true } }
                } else {
                    disabled()
                }
            },
    )
}

/** A tap switches it. The strength can be dragged if the light has one. */
@Composable
internal fun GlassQsFlashlightSlider(modifier: Modifier = Modifier) {
    val viewModel = LocalLunarisFlashlightSliderViewModel.current
    val light by viewModel.state.collectAsStateWithLifecycle()
    val state = remember { GlassSliderState() }
    val view = LocalView.current
    val haptics = LocalAxTileHaptic.current
    val sent = remember { intArrayOf(NOTHING_SENT) }
    val label = stringResource(R.string.quick_settings_flashlight_label)
    val toggle: () -> Unit = {
        if (viewModel.toggle() && haptics) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
    }
    GlassSlider(
        state = state,
        level = {
            when {
                !light.enabled -> 0f
                light.supportsStrength -> light.level.toFloat() / light.maxLevel
                else -> 1f
            }
        },
        steps = if (light.supportsStrength) light.maxLevel else 1,
        icon =
            painterResource(
                if (light.enabled) R.drawable.vd_flashlight_on else R.drawable.vd_flashlight_off
            ),
        fill = LocalGlassQsLook.current.slider,
        onLevel = { level ->
            val value = (level * light.maxLevel).roundToInt().coerceAtLeast(1)
            if (value != sent[0]) {
                sent[0] = value
                if (viewModel.setLevel(value.toFloat()) && haptics) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        },
        onRelease = { sent[0] = NOTHING_SENT },
        enabled = light.available,
        canDrag = light.available && light.supportsStrength,
        onTap = toggle,
        modifier =
            modifier.clearAndSetSemantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(state.shown, 0f..1f)
                if (light.available) {
                    onClick {
                        toggle()
                        true
                    }
                } else {
                    disabled()
                }
            },
    )
}

private const val NOTHING_SENT = Int.MIN_VALUE
private val IconSize = 38.dp
private val NumberTop = 16.dp
