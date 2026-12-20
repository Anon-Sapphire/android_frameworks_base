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
import androidx.compose.runtime.DisposableEffect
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
import kotlin.math.hypot
import kotlinx.coroutines.flow.first

/**
 * Fans the panel out of the top right corner, where the finger pulls it from.
 *
 * Opening, the elements closest to the corner come first and swing in on a light spring. Closing,
 * the farthest ones leave first and everything gathers back faster. The progress of the shade is
 * the only input, so a pull can stop or turn around at any point. Elements move with layer
 * transforms only, and no frame is requested once they all rest.
 */
@Stable
internal class GlassQsMotion(
    private val progress: () -> Float,
    private val overPull: () -> Float,
) {
    @Stable
    class Element(val distance: Float, initial: Float) {
        /** 0 is gathered in the corner, 1 is in place. Slightly more while the spring swings. */
        var value by mutableFloatStateOf(initial)
        var velocity = 0f
    }

    private val elements = ArrayList<Element>()
    private var maxDistance = 1f
    private var lastProgress = progress().coerceIn(0f, 1f)
    private var settledProgress = lastProgress
    private var closing = false
    /** 0 while opening, 1 while closing, blended so that turning around does not jump. */
    private var closeBlend = 0f

    fun create(distance: Float): Element {
        maxDistance = maxOf(maxDistance, distance)
        return Element(distance, target(distance, lastProgress))
    }

    fun add(element: Element) {
        elements += element
    }

    fun remove(element: Element) {
        elements -= element
        maxDistance = elements.maxOfOrNull { it.distance }?.coerceAtLeast(1f) ?: 1f
    }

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

    /** Advances all the elements by [seconds]. Returns whether another frame is needed. */
    private fun step(seconds: Float): Boolean {
        val current = progress().coerceIn(0f, 1f)
        if (current <= 0f) {
            elements.forEach {
                it.value = 0f
                it.velocity = 0f
            }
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
        var moving = closeBlend != goal
        elements.forEach { element ->
            val target = target(element.distance, current)
            var value = element.value
            var velocity = element.velocity
            repeat(steps) {
                velocity += ((target - value) * stiffness - velocity * damping) * delta
                value += velocity * delta
            }
            if (abs(target - value) < REST_DISTANCE && abs(velocity) < REST_VELOCITY) {
                value = target
                velocity = 0f
            } else {
                moving = true
            }
            element.value = value
            element.velocity = velocity
        }
        if (!moving) settledProgress = current
        return moving
    }

    private fun target(distance: Float, progress: Float): Float {
        val far = (distance / maxDistance).coerceIn(0f, 1f)
        val opened = (progress / OPEN_SPAN).coerceIn(0f, 1f)
        val open = (opened * (1f + OPEN_STAGGER) - OPEN_STAGGER * far).coerceIn(0f, 1f)
        val close = ((progress - CLOSE_STAGGER * far) / (1f - CLOSE_STAGGER)).coerceIn(0f, 1f)
        return open + (close - open) * closeBlend
    }

    private companion object {
        const val OPEN_STIFFNESS = 210f
        const val OPEN_DAMPING = 22f
        const val CLOSE_STIFFNESS = 900f
        const val CLOSE_DAMPING = 56f
        /** Part of the shade's travel that opens the panel, so that a short pull is enough. */
        const val OPEN_SPAN = 0.45f
        const val OPEN_STAGGER = 0.6f
        const val CLOSE_STAGGER = 0.45f
        const val BLEND_SPEED = 12f
        const val MAX_STRETCH = 0.16f
        const val OVER_PULL_DP = 240f
        const val TAIL_PROGRESS = 0.06f
        const val REST_DISTANCE = 0.0015f
        const val REST_VELOCITY = 0.015f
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
 * Moves one element of the panel with [motion].
 *
 * @param fromRight distance of the element's centre from the right edge of the panel
 * @param fromTop distance of the element's centre from the top edge of the panel
 */
@Composable
internal fun Modifier.glassQsElement(
    motion: GlassQsMotion,
    fromRight: Dp,
    fromTop: Dp,
): Modifier {
    val element =
        remember(motion, fromRight, fromTop) {
            motion.create(hypot(fromRight.value, fromTop.value) / DISTANCE_UNIT)
        }
    DisposableEffect(motion, element) {
        motion.add(element)
        onDispose { motion.remove(element) }
    }
    return graphicsLayer {
        val value = element.value
        val placed = value.coerceIn(0f, 1f)
        val gathered = 1f - placed
        val stretch = (value - 1f).coerceAtLeast(0f) + motion.stretch(density)
        translationX = gathered * (fromRight - CornerInset).toPx() * 0.42f
        translationY =
            -gathered * (40.dp + fromTop * 0.4f).toPx() + stretch * (20.dp + fromTop * 0.22f).toPx()
        val scale = 0.55f + 0.45f * placed
        scaleX = scale * (1f - 0.12f * stretch)
        scaleY = scale * (1f + 0.22f * stretch)
        alpha = (value * 1.8f - 0.15f).coerceIn(0f, 1f) * motion.tailAlpha()
        // Fades each draw on its own instead of through an offscreen buffer per element.
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

private const val DISTANCE_UNIT = 130f
private val CornerInset = 12.dp
