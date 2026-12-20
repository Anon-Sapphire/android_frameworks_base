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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import com.android.compose.theme.PlatformTheme
import com.android.systemui.qs.panels.shared.model.AxQsTileStyle
import com.android.systemui.qs.panels.shared.model.LunarisQsRimOption
import com.android.systemui.qs.panels.shared.model.LunarisQsRimSettings
import com.android.systemui.qs.panels.ui.compose.LocalAxQsSliderFixedIconSize
import com.android.systemui.qs.panels.ui.compose.LocalAxQsTileStyle
import com.android.systemui.qs.panels.ui.compose.LocalFluidSliderAnimation
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsCosTileBackground
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsIconOnlyActiveColor
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsSliderStrokeStyle
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileStrokeStyle
import com.android.systemui.qs.panels.ui.compose.LocalShowQsSliderPercentage
import com.android.systemui.qs.panels.ui.compose.lunarisQsActiveFill
import com.android.systemui.qs.panels.ui.compose.lunarisQsTileFill

internal object GlassQsColors {
    private val GlassTop = Color(0xA80C0F15)
    private val GlassBottom = Color(0x8006080C)
    private val Inset = Color(0x2BFFFFFF)
    private val Row = Color(0x1AFFFFFF)
    private val SmokeTop = Color(0x42FFFFFF)
    private val SmokeBottom = Color(0x1AFFFFFF)
    private val BlueTop = Color(0xFF3D9BFF)
    private val BlueBottom = Color(0xFF0A6CF5)
    private val DarkContent = Color(0xFF12161D)

    /** Darkens what is behind the panel. */
    val Backdrop = Color(0x9E04060A)

    /** Dark glass of the cards, the tiles that are off and the empty part of the sliders. */
    val glass = lunarisQsTileFill(GlassTop, GlassBottom, Color.White, rotation = 65)

    /** Round buttons that lie on a glass card. */
    val inset = lunarisQsTileFill(Inset, Inset, Color.White, rotation = 0)

    /** Lines of a list that are not selected. */
    val row = lunarisQsTileFill(Row, Row, Color.White, rotation = 0)

    /** Filled part of the sliders. */
    val smoke = lunarisQsActiveFill(SmokeTop, SmokeBottom, Color.White, rotation = 90)

    /** Light edge around everything that is made of glass. */
    val rim =
        LunarisQsRimSettings(
            mapOf(
                LunarisQsRimOption.ENABLED to 1,
                LunarisQsRimOption.RADIUS to 40,
                LunarisQsRimOption.THICKNESS to 13,
                LunarisQsRimOption.GLOW_DEPTH to 60,
                LunarisQsRimOption.GLOW_OPACITY to 12,
                LunarisQsRimOption.TOP_OPACITY to 38,
                LunarisQsRimOption.BOTTOM_OPACITY to 16,
                LunarisQsRimOption.SIDE_OPACITY to 8,
                LunarisQsRimOption.INTENSITY to 100,
            )
        )

    val noRim = LunarisQsRimSettings()

    /** Blue, or the accent of the wallpaper. Its icons turn dark when the wallpaper is pale. */
    fun accent(wallpaper: Color, blue: Boolean) =
        if (blue) {
            lunarisQsActiveFill(BlueTop, BlueBottom, Color.White, rotation = 90)
        } else {
            lunarisQsActiveFill(
                startColor = Color.White.copy(alpha = 0.12f).compositeOver(wallpaper),
                endColor = Color.Black.copy(alpha = 0.12f).compositeOver(wallpaper),
                contentColor = if (wallpaper.luminance() > 0.42f) DarkContent else Color.White,
                rotation = 90,
            )
        }
}

/** What marks the things that are on. */
@Composable
internal fun glassAccent(): Brush =
    LocalLunarisQsGradient.current?.tileBrush() ?: SolidColor(MaterialTheme.colorScheme.primary)

/** Dark glass in every system theme: the accent only marks what is on. */
@Composable
internal fun GlassQsTheme(blueAccent: Boolean, content: @Composable () -> Unit) {
    val wallpaper = colorResource(android.R.color.system_accent1_400)
    val accent = remember(wallpaper, blueAccent) { GlassQsColors.accent(wallpaper, blueAccent) }
    PlatformTheme(isDarkTheme = true) {
        val scheme = MaterialTheme.colorScheme
        val glassScheme =
            remember(scheme, accent) {
                scheme.copy(
                    primary = accent.startColor,
                    onPrimary = accent.contentColor,
                    onSurface = Color.White,
                )
            }
        MaterialTheme(colorScheme = glassScheme) {
            CompositionLocalProvider(
                LocalLunarisQsGradient provides accent,
                LocalLunarisQsTileBackgroundGradient provides GlassQsColors.glass,
                LocalLunarisQsRim provides GlassQsColors.rim,
                LocalAxQsTileStyle provides AxQsTileStyle.PILL,
                LocalLunarisQsCosTileBackground provides false,
                LocalLunarisQsIconOnlyActiveColor provides false,
                LocalLunarisQsTileStrokeStyle provides false,
                LocalLunarisQsSliderStrokeStyle provides false,
                LocalFluidSliderAnimation provides false,
                LocalShowQsSliderPercentage provides false,
                LocalAxQsSliderFixedIconSize provides 38.dp,
                content = content,
            )
        }
    }
}
