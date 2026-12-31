/*
 * SPDX-FileCopyrightText: AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axdynamicbar.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
