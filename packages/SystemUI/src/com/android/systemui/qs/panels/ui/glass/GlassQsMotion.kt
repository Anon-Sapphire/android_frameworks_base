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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.util.lerp
import com.android.systemui.shade.axion.AxGlassQsShowing
import com.android.systemui.shade.axion.AxShadeScreenshotBlur
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlinx.coroutines.flow.first

/**
 * Brings the tiles in one after the other. They come out of the top corner, smaller at first, those
 * close to it before the others, and swing into place. They go back there together, and faster.
 *
 * The progress of the shade only says whether the panel comes or goes, so a pull can turn around at
 * any point. While the open panel is pulled further it hangs on the finger. Elements move with layer
 * transforms only, and no frame is requested once the panel rests.
 */
@Stable
internal class GlassQsMotion(
    private val progress: () -> Float,
    private val tracking: () -> Boolean,
    private val overPull: () -> Float,
    private val density: Float,
) : NestedScrollConnection {
    /** The furthest point of the shade since the panel last turned around. */
    private var turn = progress().coerceIn(0f, 1f)
    private var showing = turn >= 1f
    private var shownSeconds = 0f
    private var settledInput: Input? = null
    private var pullVelocity = 0f
    /** How far the open panel was pulled down by the finger, in pixels. */
    private var scrollPull by mutableFloatStateOf(0f)

    /** Springs for steps of the distance from the corner. Elements in between are mixed from two. */
    private val sideways = Springs(turn >= 1f)
    private val downwards = Springs(turn >= 1f)
    private val appearance = Springs(turn >= 1f)
    /** Read by the layers, so that they are placed again after each step. */
    private var frame by mutableIntStateOf(0)
    private var rested = true

    private var elementsMove by mutableStateOf(false)

    /** Whether a page or a sheet of the panel moves. Its glass is moved as pictures then, too. */
    var contentMoves by mutableStateOf(false)

    /** Whether the elements are on their way or hang on the finger, or something else moves them. */
    val isMoving: Boolean
        get() = elementsMove || contentMoves

    /** How far the panel hangs below its place, in dp. Less than 0 while the spring swings back. */
    var pull by mutableFloatStateOf(0f)
        private set

    /** Fades the last bit out so that nothing pops when the shade hides its content. */
    fun tailAlpha(): Float = (progress() / TAIL_PROGRESS).coerceIn(0f, 1f)

    /** 0 is at the corner and 1 in place, for an element at [distance] from the corner. */
    fun sidewaysAt(distance: Float): Float = frame.let { sideways.at(distance) }

    fun downwardsAt(distance: Float): Float = frame.let { downwards.at(distance) }

    /** 0 is gone and small, 1 is there. */
    fun appearanceAt(distance: Float): Float =
        frame.let { appearance.at(distance).coerceIn(0f, 1f) }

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
            turn = 0f
            showing = false
            sideways.reset()
            downwards.reset()
            appearance.reset()
            frame++
            rested = true
            elementsMove = false
            pull = 0f
            pullVelocity = 0f
            scrollPull = 0f
            settledInput = input.copy(pull = maxOf(overPull(), 0f))
            AxShadeScreenshotBlur.setPanelAlpha(-1f)
            AxGlassQsShowing.set(false)
            return false
        }
        AxGlassQsShowing.set(true)
        updateShowing(current)
        // The blur behind goes with the tiles, see AxShadeScreenshotBlur.
        AxShadeScreenshotBlur.setPanelAlpha(if (showing) -1f else 0f)

        shownSeconds += seconds
        val steps = (seconds / MAX_STEP_SECONDS).toInt() + 1
        val delta = seconds / steps
        var rests = true
        for (index in 0 until STEPS) {
            val waits = showing && shownSeconds < index * STEP_DISTANCE * DELAY_SECONDS
            val target = if (showing && !waits) 1f else 0f
            if (waits) rests = false
            val side = if (showing) SidewaysIn else SidewaysOut
            val down = if (showing) DownwardsIn else DownwardsOut
            val appear = if (showing) AppearanceIn else AppearanceOut
            rests = sideways.step(index, target, side, steps, delta) && rests
            rests = downwards.step(index, target, down, steps, delta) && rests
            rests = appearance.step(index, target, appear, steps, delta) && rests
        }
        // Nothing to place again while only the shade behind still closes.
        if (!rests || !rested) frame++
        rested = rests
        val pullRests = stepPull(input, steps, delta)
        val moving = !rests || !pullRests
        elementsMove = moving
        if (!moving) settledInput = input
        return moving
    }

    /** A finger that shakes a little does not turn the panel around. */
    private fun updateShowing(current: Float) {
        val turns =
            if (showing) current < turn - TURN_PROGRESS
            else current >= 1f || current > turn + if (turn <= 0f) 0f else TURN_PROGRESS
        if (turns) {
            showing = !showing
            shownSeconds = 0f
            turn = current
        } else {
            turn = if (showing) maxOf(turn, current) else minOf(turn, current)
        }
    }

    /** Follows the finger closely, and swings back once it is gone. Returns whether the panel rests. */
    private fun stepPull(input: Input, steps: Int, delta: Float): Boolean {
        val finger = input.pull / density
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
        val open = progress() >= 1f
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

    private companion object {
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
        const val TURN_PROGRESS = 0.015f
        /** Later start of an element that is one panel width away from the corner. */
        const val DELAY_SECONDS = 0.083f
        const val FIRST_FRAME_SECONDS = 1f / 120f
        const val MAX_FRAME_SECONDS = 0.034f
        const val MAX_STEP_SECONDS = 1f / 240f
    }
}

/** How many distances from the corner have springs of their own, and how far those are apart. */
private const val STEPS = 13
private const val STEP_DISTANCE = 0.2f

/** Stiffness and damping for each step of the distance, which is in widths of the panel. */
private class SpringSet(ratio: (Float) -> Float, seconds: (Float) -> Float) {
    val stiffness = FloatArray(STEPS)
    val damping = FloatArray(STEPS)

    init {
        for (index in 0 until STEPS) {
            val distance = minOf(index * STEP_DISTANCE, 1.2f)
            val speed = 2f * PI.toFloat() * SPEED / seconds(distance)
            stiffness[index] = speed * speed
            damping[index] = 2f * ratio(distance) * speed
        }
    }

    private companion object {
        const val SPEED = 1.2f
    }
}

// The same springs as MiuiQsMotion while the tiles come in.
private val SidewaysIn = SpringSet({ lerp(0.8f, 0.95f, it) }, { lerp(0.3f, 0.55f, it) })
private val DownwardsIn = SpringSet({ lerp(0.6f, 0.95f, it) }, { lerp(0.35f, 0.45f, it) })
private val AppearanceIn = SpringSet({ lerp(0.8f, 0.95f, it) }, { lerp(0.4f, 0.6f, it) })
private val SidewaysOut = SpringSet({ lerp(0.8f, 0.95f, it) }, { lerp(0.25f, 0.3f, it) })
private val DownwardsOut = SpringSet({ 0.9f }, { lerp(0.25f, 0.3f, it) })
private val AppearanceOut = SpringSet({ lerp(0.8f, 0.9f, it) }, { lerp(0.25f, 0.2f, it) })

/** One value for each step of the distance. */
private class Springs(inPlace: Boolean) {
    private val values = FloatArray(STEPS) { if (inPlace) 1f else 0f }
    private val velocities = FloatArray(STEPS)

    fun reset() {
        values.fill(0f)
        velocities.fill(0f)
    }

    fun at(distance: Float): Float {
        val place = (distance / STEP_DISTANCE).coerceIn(0f, STEPS - 1f)
        val index = minOf(place.toInt(), STEPS - 2)
        return lerp(values[index], values[index + 1], place - index)
    }

    /** Returns whether the value rests at [target]. */
    fun step(index: Int, target: Float, set: SpringSet, steps: Int, delta: Float): Boolean {
        var position = values[index]
        var velocity = velocities[index]
        if (position == target && velocity == 0f) return true
        repeat(steps) {
            velocity +=
                ((target - position) * set.stiffness[index] - velocity * set.damping[index]) * delta
            position += velocity * delta
        }
        val rests = abs(target - position) < REST_DISTANCE && abs(velocity) < REST_VELOCITY
        values[index] = if (rests) target else position
        velocities[index] = if (rests) 0f else velocity
        return rests
    }

    private companion object {
        const val REST_DISTANCE = 0.001f
        const val REST_VELOCITY = 0.02f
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
    // A panel that leaves the screen half open must not keep the notifications hidden.
    // Nor the blur behind them.
    DisposableEffect(motion) {
        onDispose {
            AxGlassQsShowing.set(false)
            AxShadeScreenshotBlur.setPanelAlpha(-1f)
        }
    }
    return motion
}

/**
 * Moves one element of the panel with [motion]: it comes out of the top corner, and goes back there.
 * While the open panel hangs on the finger all elements also stretch together, as one piece that is
 * fixed at the middle of the top edge.
 *
 * @param grid says where the corner is
 * @param fromMiddle how far the element's centre is right of the middle of the panel
 * @param fromTop distance of the element's centre from the top edge of the panel
 * @param moves whether it moves, or only fades
 * @param asPicture whether it is drawn once and moved as a picture. It must not draw outside its bounds
 */
internal fun Modifier.glassQsElement(
    motion: GlassQsMotion,
    grid: GlassQsGrid,
    fromMiddle: Dp,
    fromTop: Dp,
    moves: Boolean = true,
    asPicture: () -> Boolean = { false },
): Modifier {
    val cornerX = grid.corner.x.value
    val cornerY = grid.corner.y.value
    val distance =
        hypot(cornerX - fromMiddle.value, fromTop.value - cornerY) / grid.cornerUnit.value
    return graphicsLayer {
        val appearance = motion.appearanceAt(distance)
        if (moves) {
            // Less than 0 while the springs swing too far.
            val aside = (1f - motion.sidewaysAt(distance)) * (1f - START_SCALE)
            val above = (1f - motion.downwardsAt(distance)) * (1f - START_SCALE)
            val scale = START_SCALE + (1f - START_SCALE) * appearance
            val pull = motion.pull
            val wider = 1f - NARROWER_PER_DP * pull
            val longer = 1f + LONGER_PER_DP * pull
            val x = lerp(fromMiddle.value, cornerX, aside)
            val y = lerp(fromTop.value, cornerY, above)
            translationX = (x * wider - fromMiddle.value).dp.toPx()
            translationY = (y * longer + pull - fromTop.value).dp.toPx()
            scaleX = scale * wider
            scaleY = scale * longer
        }
        alpha = appearance * motion.tailAlpha()
        // The bent glass has thousands of points, too many to send to the GPU again for each frame.
        // At rest there is no next frame, and each draw fades on its own without a buffer.
        compositingStrategy =
            if (motion.isMoving && asPicture()) CompositingStrategy.Offscreen
            else CompositingStrategy.ModulateAlpha
    }
}

/** How large an element is when it begins to show. */
private const val START_SCALE = 0.65f
/** Measured: 93 dp lower is an eighth longer and 3 % narrower. */
private const val LONGER_PER_DP = 0.00134f
private const val NARROWER_PER_DP = 0.00032f
