/*
 * SPDX-FileCopyrightText: AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axdynamicbar.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember

/**
 * A pulse that plays [cycles] times when it first shows (or when [key] changes) and then rests
 * at [to]. By default it does not play at all and the value stays at [to].
 *
 * Use it for "attention" glows such as the charging bolt. An endless infinite transition keeps the
 * island and the blur below it redrawing for hours while charging; this one stops after a few
 * seconds, so the window goes idle. Charging uses no pulse, to keep
 * the moment right after the screen turns on light.
 */
@Composable
fun rememberAxPulse(
    from: Float,
    to: Float = 1f,
    halfCycleMillis: Int = 800,
    cycles: Int = 0,
    key: Any? = Unit,
): State<Float> {
    val value = remember(key) { Animatable(to) }
    LaunchedEffect(key) {
        repeat(cycles) {
            value.animateTo(from, tween(halfCycleMillis, easing = FastOutSlowInEasing))
            value.animateTo(to, tween(halfCycleMillis, easing = FastOutSlowInEasing))
        }
        value.snapTo(to)
    }
    return value.asState()
}

/** Full cycles an island glyph loop plays before it rests (like rememberAxPulse cycles = 3). */
const val AX_LOOP_CYCLES = 3

/**
 * Drop-in for rememberInfiniteTransition().animateFloat(initialValue, targetValue,
 * infiniteRepeatable(axLoopTween(durationMillis, easing = easing), repeatMode)) that ends.
 *
 * The island glyphs (bluetooth, hotspot, shield, download, ...) used endless transitions, so the
 * island window and the Axion blur below it redrew every frame for as long as the glyph was
 * shown, for hours. This plays [cycles] cycles when the glyph first shows (or when [key] changes)
 * and then rests on [targetValue], the value Compose parks an infinite animation on when
 * animations are off. Reverse counts each way as half a cycle and ends on a way to
 * [targetValue]; Restart ends after full cycles. Alarm, timer, call, recording and music glyphs
 * keep their endless loops.
 */
@Composable
fun rememberAxLoop(
    initialValue: Float,
    targetValue: Float,
    durationMillis: Int,
    easing: Easing = FastOutSlowInEasing,
    repeatMode: RepeatMode = RepeatMode.Reverse,
    cycles: Int = AX_LOOP_CYCLES,
    key: Any? = Unit,
): State<Float> {
    val value = remember(key) { Animatable(initialValue) }
    LaunchedEffect(key) {
        val spec = axLoopTween<Float>(durationMillis, easing = easing)
        if (repeatMode == RepeatMode.Reverse) {
            repeat(2 * cycles - 1) { half ->
                value.animateTo(if (half % 2 == 0) targetValue else initialValue, spec)
            }
        } else {
            repeat(cycles) {
                value.snapTo(initialValue)
                value.animateTo(targetValue, spec)
            }
        }
        value.snapTo(targetValue)
    }
    return value.asState()
}
