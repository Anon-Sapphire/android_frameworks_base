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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.android.systemui.shade.axion.AxShadeScreenshotBlur
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.flow.first

/**
 * Brings the panel in like an elastic band that is let go. While the finger is down the whole
 * panel hangs on it, lower and a little longer, and swings back into place when it is let go. It goes
 * away faster.
 *
 * The progress of the shade is the only input, so a pull can stop or turn around at any point.
 * Elements move with layer transforms only, and no frame is requested once the panel rests.
 */
@Stable
internal class GlassQsMotion(
    private val progress: () -> Float,
    private val tracking: () -> Boolean,
    private val overPull: () -> Float,
    private val density: Float,
) : NestedScrollConnection {
    private var lastProgress = progress().coerceIn(0f, 1f)
    private var settledInput: Input? = null
    /** The pull that opens the panel is still going on. */
    private var opening = false
    private var sawFinger = false
    private var pullVelocity = 0f
    /** How far the open panel was pulled down by the finger, in pixels. */
    private var scrollPull by mutableFloatStateOf(0f)
    private var velocity = 0f
    private var closing = false
    /** 0 while opening, 1 while closing, blended so that turning around does not jump. */
    private var closeBlend = 0f

    /** 0 is gone, 1 is in place. Slightly more while the spring swings. */
    var value by mutableFloatStateOf(target(lastProgress))
        private set

    /** How far the panel hangs below its place, in dp. Less than 0 while the spring swings back. */
    var pull by mutableFloatStateOf(0f)
        private set

    /** Fades the last bit out so that nothing pops when the shade hides its content. */
    fun tailAlpha(): Float = (progress() / TAIL_PROGRESS).coerceIn(0f, 1f)

    suspend fun run() {
        while (true) {
            snapshotFlow { input() }.first { it != settledInput }
            var lastFrame = -1L
            var moving = true
            while (moving) {
                withFrameNanos { now ->
                    val seconds =
                        if (lastFrame < 0L) FIRST_FRAME_SECONDS else (now - lastFrame) / 1e9f
                    lastFrame = now
                    moving = step(seconds.coerceIn(0.001f, MAX_FRAME_SECONDS))
                }
            }
        }
    }

    private fun input() =
        Input(progress().coerceIn(0f, 1f), tracking(), maxOf(overPull(), scrollPull))

    /** Advances the panel by [seconds]. Returns whether another frame is needed. */
    private fun step(seconds: Float): Boolean {
        val input = input()
        val current = input.progress
        if (current <= 0f) {
            value = 0f
            velocity = 0f
            closing = false
            closeBlend = 0f
            lastProgress = 0f
            opening = false
            pull = 0f
            pullVelocity = 0f
            scrollPull = 0f
            settledInput = input.copy(pull = maxOf(overPull(), 0f))
            AxShadeScreenshotBlur.setPanelAlpha(-1f)
            return false
        }
        if (lastProgress <= 0f) {
            opening = true
            sawFinger = false
        }
        if (input.tracking) sawFinger = true else if (sawFinger || current >= 1f) opening = false
        if (current >= 1f) {
            closing = false
        } else if (current != lastProgress) {
            closing = current < lastProgress
        }
        lastProgress = current

        val goal = if (closing) 1f else 0f
        closeBlend += (goal - closeBlend) * minOf(1f, seconds * BLEND_SPEED)
        if (abs(goal - closeBlend) < 0.01f) closeBlend = goal

        val stiffness = OPEN_STIFFNESS + (CLOSE_STIFFNESS - OPEN_STIFFNESS) * closeBlend
        val damping = OPEN_DAMPING + (CLOSE_DAMPING - OPEN_DAMPING) * closeBlend
        val steps = (seconds / MAX_STEP_SECONDS).toInt() + 1
        val delta = seconds / steps
        val target = target(current)
        var position = value
        repeat(steps) {
            velocity += ((target - position) * stiffness - velocity * damping) * delta
            position += velocity * delta
        }
        val rests = abs(target - position) < REST_DISTANCE && abs(velocity) < REST_VELOCITY
        if (rests) {
            position = target
            velocity = 0f
        }
        value = position
        // The blur behind fades with the tiles while it closes, see AxShadeScreenshotBlur.
        AxShadeScreenshotBlur.setPanelAlpha(if (closeBlend >= 0.5f) elementAlpha(position) else -1f)
        val pullRests = stepPull(input, steps, delta)
        val moving = !rests || !pullRests || closeBlend != goal
        if (!moving) settledInput = input
        return moving
    }

    /** Follows the finger closely, and swings back once it is gone. Returns whether the panel rests. */
    private fun stepPull(input: Input, steps: Int, delta: Float): Boolean {
        val byOpening =
            if (opening && input.tracking) (input.progress - PULL_START) * OPEN_TRAVEL_DP else 0f
        val finger = maxOf(byOpening, input.pull / density)
        val held = finger > 0f
        val goal = if (held) MAX_PULL_DP * (1f - exp(-finger / PULL_SOFTNESS_DP)) else 0f
        val stiffness = if (held) HELD_STIFFNESS else SWING_STIFFNESS
        val damping = if (held) HELD_DAMPING else SWING_DAMPING
        var position = pull
        repeat(steps) {
            pullVelocity += ((goal - position) * stiffness - pullVelocity * damping) * delta
            position += pullVelocity * delta
        }
        val rests =
            abs(goal - position) < PULL_REST_DISTANCE && abs(pullVelocity) < PULL_REST_VELOCITY
        if (rests) {
            position = goal
            pullVelocity = 0f
        }
        pull = position
        return rests
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (scrollPull <= 0f || available.y >= 0f) return Offset.Zero
        val used = maxOf(available.y, -scrollPull)
        scrollPull += used
        return Offset(0f, used)
    }

    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        val open = !opening && progress() >= 1f
        if (source != NestedScrollSource.UserInput || available.y <= 0f || !open) {
            return Offset.Zero
        }
        scrollPull += available.y
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (scrollPull <= 0f) return Velocity.Zero
        scrollPull = 0f
        return available
    }

    /** @param pull how far the open panel is pulled, in pixels */
    private data class Input(val progress: Float, val tracking: Boolean, val pull: Float)

    private fun target(progress: Float): Float {
        val open = (progress / OPEN_SPAN).coerceIn(0f, 1f)
        return open + (progress - open) * closeBlend
    }

    private companion object {
        /** Swings an eighth too far once, like a band that was let go. */
        const val OPEN_STIFFNESS = 300f
        const val OPEN_DAMPING = 19.4f
        const val CLOSE_STIFFNESS = 900f
        const val CLOSE_DAMPING = 58f
        /** Part of the shade's travel that opens the panel, so that a short pull is enough. */
        const val OPEN_SPAN = 0.45f
        const val BLEND_SPEED = 12f
        /** Where the finger is when the panel starts to hang on it, as a part of the travel. */
        const val PULL_START = 0.1f
        const val OPEN_TRAVEL_DP = 700f
        const val MAX_PULL_DP = 104f
        const val PULL_SOFTNESS_DP = 260f
        const val HELD_STIFFNESS = 900f
        const val HELD_DAMPING = 58f
        /** Measured on an iPhone: back after 0.27 s, then 5 % too far. */
        const val SWING_STIFFNESS = 266f
        const val SWING_DAMPING = 22.8f
        const val PULL_REST_DISTANCE = 0.05f
        const val PULL_REST_VELOCITY = 1f
        const val TAIL_PROGRESS = 0.06f
        const val REST_DISTANCE = 0.0003f
        const val REST_VELOCITY = 0.004f
        const val FIRST_FRAME_SECONDS = 1f / 120f
        const val MAX_FRAME_SECONDS = 0.034f
        const val MAX_STEP_SECONDS = 1f / 240f
    }
}

/** [progress] goes from 0 (closed) to 1 (open). [overPull] is in pixels. */
@Composable
internal fun rememberGlassQsMotion(
    progress: () -> Float,
    tracking: () -> Boolean,
    overPull: () -> Float,
): GlassQsMotion {
    val density = LocalDensity.current.density
    val currentProgress by rememberUpdatedState(progress)
    val currentTracking by rememberUpdatedState(tracking)
    val currentOverPull by rememberUpdatedState(overPull)
    val motion =
        remember(density) {
            GlassQsMotion(
                { currentProgress() },
                { currentTracking() },
                { currentOverPull() },
                density,
            )
        }
    LaunchedEffect(motion) { motion.run() }
    return motion
}

/**
 * Moves one element of the panel with [motion]: all elements lie together at the top, flat, and are
 * pulled apart like an elastic band. While the panel hangs on the finger they also stretch together,
 * as one piece that is fixed at the middle of the top edge.
 *
 * @param fromMiddle how far the element's centre is right of the middle of the panel
 * @param fromTop distance of the element's centre from the top edge of the panel
 * @param moves whether it comes down, or only fades
 */
internal fun Modifier.glassQsElement(
    motion: GlassQsMotion,
    fromMiddle: Dp,
    fromTop: Dp,
    moves: Boolean = true,
): Modifier = graphicsLayer {
    val value = motion.value
    if (moves) {
        // Less than 0 while the spring swings too far: then they are a little too far apart.
        val folded = 1f - value
        val pull = motion.pull
        val wider = 1f - NARROWER_PER_DP * pull
        val longer = 1f + LONGER_PER_DP * pull
        val middle = fromTop.value - (fromTop.value - FoldedTop.value) * FOLDED_TRAVEL * folded
        translationX = (fromMiddle.value * (wider - 1f)).dp.toPx()
        translationY = (middle * longer + pull - fromTop.value).dp.toPx()
        scaleX = (1f - FOLDED_WIDTH * folded) * wider
        scaleY = (1f - FOLDED_HEIGHT * folded) * longer
    }
    alpha = elementAlpha(value) * motion.tailAlpha()
    // Fades each draw on its own instead of through an offscreen buffer per element.
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

/** How much of an element is seen at [value] of the motion: they are gone a little before it ends. */
internal fun elementAlpha(value: Float): Float = (value * 1.7f - 0.05f).coerceIn(0f, 1f)

/** Where the elements lie together, from the top edge. */
private val FoldedTop = 34.dp
/** How much of the way to there they move, and how much narrower and flatter they are. */
private const val FOLDED_TRAVEL = 0.74f
private const val FOLDED_WIDTH = 0.16f
private const val FOLDED_HEIGHT = 0.42f
/** Measured: 93 dp lower is an eighth longer and 3 % narrower. */
private const val LONGER_PER_DP = 0.00134f
private const val NARROWER_PER_DP = 0.00032f
