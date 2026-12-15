/*
 * SPDX-FileCopyrightText: AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axdynamicbar.ui.compose

import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import kotlin.math.floor
import kotlin.math.max

/** Updates per second for looping status bar and island decorations. */
const val AX_LOOP_FPS = 60

/**
 * tween() for endless decoration loops (charging glow, now playing, timers...).
 *
 * The animated value only changes AX_LOOP_FPS times a second instead of on every
 * display frame, so on a 120 Hz panel the status bar redraws half as often for as long
 * as the loop runs (hours while charging or playing music). Curve and duration
 * stay the same.
 */
fun <T> axLoopTween(
    durationMillis: Int,
    delayMillis: Int = 0,
    easing: Easing = FastOutSlowInEasing,
): DurationBasedAnimationSpec<T> {
    val steps = max(1, durationMillis * AX_LOOP_FPS / 1000)
    val stepped = Easing { f -> easing.transform(floor(f * steps) / steps) }
    return tween(durationMillis, delayMillis, stepped)
}
