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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.flow.first

/**
 * Unfolds the panel out of the top of the screen on a soft spring, the lower rows a little later, and
 * folds it back faster.
 *
 * The progress of the shade is the only input, so a pull can stop or turn around at any point.
 * Elements move with layer transforms only, and no frame is requested once the panel rests.
 */
@Stable
internal class GlassQsMotion(
    private val progress: () -> Float,
    private val overPull: () -> Float,
) {
    private var lastProgress = progress().coerceIn(0f, 1f)
    private var settledProgress = lastProgress
    private var velocity = 0f
    private var closing = false
    /** 0 while opening, 1 while closing, blended so that turning around does not jump. */
    private var closeBlend = 0f

    /** 0 is gone, 1 is in place. Slightly more while the spring swings. */
    var value by mutableFloatStateOf(target(lastProgress))
        private set

    /** Extra stretch while the open panel is pulled further, 0 to [MAX_STRETCH]. */
    fun stretch(density: Float): Float {
        val pull = overPull()
        if (pull <= 0f) return 0f
        return MAX_STRETCH * (1f - exp(-pull / (OVER_PULL_DP * density)))
    }

    /** Fades the last bit out so that nothing pops when the shade hides its content. */
    fun tailAlpha(): Float = (progress() / TAIL_PROGRESS).coerceIn(0f, 1f)

    suspend fun run() {
        while (true) {
            snapshotFlow { progress().coerceIn(0f, 1f) }.first { it != settledProgress }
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

    /** Advances the panel by [seconds]. Returns whether another frame is needed. */
    private fun step(seconds: Float): Boolean {
        val current = progress().coerceIn(0f, 1f)
        if (current <= 0f) {
            value = 0f
            velocity = 0f
            closing = false
            closeBlend = 0f
            lastProgress = 0f
            settledProgress = 0f
            return false
        }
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
        val moving = !rests || closeBlend != goal
        if (!moving) settledProgress = current
        return moving
    }

    private fun target(progress: Float): Float {
        val open = (progress / OPEN_SPAN).coerceIn(0f, 1f)
        return open + (progress - open) * closeBlend
    }

    private companion object {
        const val OPEN_STIFFNESS = 210f
        const val OPEN_DAMPING = 22f
        const val CLOSE_STIFFNESS = 900f
        const val CLOSE_DAMPING = 58f
        /** Part of the shade's travel that opens the panel, so that a short pull is enough. */
        const val OPEN_SPAN = 0.45f
        const val BLEND_SPEED = 12f
        const val MAX_STRETCH = 0.16f
        const val OVER_PULL_DP = 240f
        const val TAIL_PROGRESS = 0.06f
        const val REST_DISTANCE = 0.0008f
        const val REST_VELOCITY = 0.01f
        const val FIRST_FRAME_SECONDS = 1f / 120f
        const val MAX_FRAME_SECONDS = 0.034f
        const val MAX_STEP_SECONDS = 1f / 240f
    }
}

/** [progress] goes from 0 (closed) to 1 (open). [overPull] is in pixels. */
@Composable
internal fun rememberGlassQsMotion(progress: () -> Float, overPull: () -> Float): GlassQsMotion {
    val currentProgress by rememberUpdatedState(progress)
    val currentOverPull by rememberUpdatedState(overPull)
    val motion = remember { GlassQsMotion({ currentProgress() }, { currentOverPull() }) }
    LaunchedEffect(motion) { motion.run() }
    return motion
}

/**
 * Moves one element of the panel with [motion]. The rows start close together below the top edge and
 * spread while they grow.
 *
 * @param fromMiddle how far the element's centre is right of the middle of the panel
 * @param fromTop distance of the element's centre from the top edge of the panel
 */
internal fun Modifier.glassQsElement(
    motion: GlassQsMotion,
    fromMiddle: Dp,
    fromTop: Dp,
): Modifier = graphicsLayer {
    val shared = motion.value
    val late = LAG * (fromTop / PanelHeight).coerceIn(0f, 1f)
    val value = shared - late * shared.coerceIn(0f, 1f) * (1f - shared.coerceIn(0f, 1f))
    val scale = START_SCALE + (1f - START_SCALE) * value
    val stretch = motion.stretch(density)
    val spread = START_SPREAD + (1f - START_SPREAD) * value
    translationX = fromMiddle.toPx() * (1f - START_WIDTH) * (value - 1f)
    translationY =
        (fromTop - Pivot).toPx() * (spread - 1f) - StartOffset.toPx() * (1f - value) +
            stretch * (20.dp + fromTop * 0.22f).toPx()
    scaleX = scale * (1f - 0.12f * stretch)
    scaleY = scale * (1f + 0.22f * stretch)
    alpha = (value * 1.7f - 0.15f).coerceIn(0f, 1f) * motion.tailAlpha()
    // Fades each draw on its own instead of through an offscreen buffer per element.
    compositingStrategy = CompositingStrategy.ModulateAlpha
}

private const val START_SCALE = 0.7f
/** Distance between the rows and between the columns at the start, as a part of the final one. */
private const val START_SPREAD = 0.55f
private const val START_WIDTH = 0.86f
/** How much later the lowest row comes, at most 1. */
private const val LAG = 0.6f
private val PanelHeight = 760.dp
/** The panel grows from this far below its top edge. */
private val Pivot = 16.dp
private val StartOffset = 36.dp
