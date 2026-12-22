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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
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
import com.android.systemui.qs.panels.ui.compose.LocalAxTileIconOverride
import com.android.systemui.qs.panels.ui.compose.LocalFluidSliderAnimation
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsCosTileBackground
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsIconOnlyActiveColor
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsSliderStrokeStyle
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileStrokeStyle
import com.android.systemui.qs.panels.ui.compose.LocalShowQsSliderPercentage
import com.android.systemui.qs.panels.ui.compose.LunarisQsGradient
import com.android.systemui.qs.panels.ui.compose.LunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.compose.lunarisQsActiveFill
import com.android.systemui.qs.panels.ui.compose.lunarisQsTileFill
import com.android.systemui.res.R

/** The colours of the panel. */
@Immutable
internal class GlassQsLook(
    /** The cards, the tiles that are off and the empty part of the sliders. */
    val glass: LunarisQsTileBackgroundGradient,
    /** Round buttons that lie on a glass card. */
    val inset: LunarisQsTileBackgroundGradient,
    /** Lines of a list that are not selected. */
    val row: LunarisQsTileBackgroundGradient,
    /** Light edge around everything that is made of glass. */
    val rim: LunarisQsRimSettings,
    /** The same for what has no backdrop of its own. */
    val sheetRim: LunarisQsRimSettings = rim,
    /** Filled part of a slider. */
    val slider: LunarisQsGradient,
    val brightness: LunarisQsGradient = slider,
    val volume: LunarisQsGradient = slider,
    /** The level on top of a slider that is filled up to there. */
    val filledLevel: Color = Color.White,
    /** Focus while it is on, or null for the accent. */
    val focus: LunarisQsGradient? = null,
    /** White or coloured tiles, and music without a wave. */
    val clear: Boolean,
    /** The glass shows the sharp screen, bent at its edge. */
    val water: Boolean = false,
) {
    /** A tile of its own that is on, or null for the accent. */
    fun tile(spec: String): LunarisQsGradient? =
        when {
            water -> GlassQsColors.creamTile(spec)
            clear -> GlassQsColors.whiteTile(spec)
            else -> null
        }

    /** A round switch on a card that is on, or null for the accent. */
    fun switch(spec: String): LunarisQsGradient? =
        when {
            // Milky with a coloured icon, like the tiles.
            water -> GlassQsColors.creamTile(spec)
            clear && spec == MOBILE_DATA -> GlassQsColors.green
            else -> null
        }

    private companion object {
        const val MOBILE_DATA = "cell"
    }
}

internal object GlassQsColors {
    private val BlueTop = Color(0xFF3D9BFF)
    private val BlueBottom = Color(0xFF0A6CF5)
    private val DarkContent = Color(0xFF12161D)
    /** Lets a little of the colours behind through. */
    private val WhiteTop = Color(0xE6FFFFFF)
    private val WhiteBottom = Color(0xDEF3F5F8)

    private val Red = Color(0xFFFF4A3D)
    private val Orange = Color(0xFFFF9500)
    private val Amber = Color(0xFFFFB014)
    private val Green = Color(0xFF28B54D)
    private val Sky = Color(0xFF2FA9E6)
    private val Purple = Color(0xFF8A55D0)
    private val Indigo = Color(0xFF5E5CE6)

    private val IconColors =
        mapOf(
            "rotation" to Red,
            "screenrecord" to Red,
            "alarm" to Orange,
            "night" to Orange,
            "reduce_brightness" to Orange,
            "battery" to Amber,
            "flashlight" to Sky,
            "dark" to Color.Black,
            "inversion" to Color.Black,
            "wallet" to Green,
            "cell" to Green,
            "controls" to Purple,
            "vpn" to Purple,
        )

    /** Darkens what is behind the panel in the dark look. */
    val darkBackdrop = Color(0x9E04060A)

    /** Behind the panel without blur, where the shade has a light colour in the light theme. */
    val solidBackdrop = Color(0xFF26272D)

    private fun tile(color: Color) = lunarisQsTileFill(color, color, Color.White, rotation = 0)

    private fun white(content: Color) =
        lunarisQsActiveFill(WhiteTop, WhiteBottom, content, rotation = 90)

    private val whiteTiles = HashMap<Color, LunarisQsGradient>()

    /** Called while composing, which happens on the main thread. */
    fun whiteTile(spec: String): LunarisQsGradient {
        val color = IconColors[spec] ?: Sky
        return whiteTiles.getOrPut(color) { white(color) }
    }

    /** Coloured glass with a white icon. */
    private fun colored(color: Color) =
        lunarisQsActiveFill(
            startColor = Color.White.copy(alpha = 0.2f).compositeOver(color).copy(alpha = 0.92f),
            endColor = Color.Black.copy(alpha = 0.07f).compositeOver(color).copy(alpha = 0.84f),
            contentColor = Color.White,
            rotation = 90,
        )

    private val colorTiles = HashMap<Color, LunarisQsGradient>()

    /** Milky cream with a coloured icon, for the tiles of the clear glass that are on. */
    private val CreamTop = Color(0xF7FBF8F0)
    private val CreamBottom = Color(0xF2EFEBE1)

    private fun cream(content: Color) =
        lunarisQsActiveFill(CreamTop, CreamBottom, content, rotation = 90)

    private val creamTiles = HashMap<Color, LunarisQsGradient>()

    /** Called while composing, which happens on the main thread. */
    fun creamTile(spec: String): LunarisQsGradient {
        val color = IconColors[spec] ?: Sky
        return creamTiles.getOrPut(color) { cream(color) }
    }

    /** Called while composing, which happens on the main thread. */
    fun colorTile(spec: String): LunarisQsGradient {
        val color = IconColors[spec] ?: Sky
        return colorTiles.getOrPut(color) { colored(if (color == Color.Black) Indigo else color) }
    }

    val green = lunarisQsActiveFill(Color(0xFF34D15F), Color(0xFF1FB84A), Color.White, rotation = 90)

    // Above the looks, which use it.
    val noRim = LunarisQsRimSettings()

    val clear =
        GlassQsLook(
            glass =
                lunarisQsTileFill(
                    Color(0x2EFFFFFF),
                    Color(0x1AFFFFFF),
                    Color.White,
                    rotation = 65,
                ),
            inset = tile(Color(0x33FFFFFF)),
            row = tile(Color(0x24FFFFFF)),
            // The backdrop of the elements draws a thin edge instead.
            rim = noRim,
            sheetRim = rim(top = 34, bottom = 20, side = 10, glow = 0),
            slider = white(Sky),
            brightness = white(Amber),
            volume = white(Sky),
            filledLevel = DarkContent,
            focus = white(Purple),
            clear = true,
        )

    /** Like [clear], but what is behind is not blurred, only darker for the white icons. */
    val water =
        GlassQsLook(
            // A light pink white veil, more at the top.
            glass = lunarisQsTileFill(Color(0x42FFFAFC), Color(0x29FFF0F8), Color.White, rotation = 65),
            inset = tile(Color(0x29FFFFFF)),
            row = clear.row,
            rim = noRim,
            sheetRim = clear.sheetRim,
            slider = clear.slider,
            brightness = clear.brightness,
            volume = clear.volume,
            filledLevel = clear.filledLevel,
            focus = cream(Purple),
            clear = true,
            water = true,
        )

    val dark =
        GlassQsLook(
            glass =
                lunarisQsTileFill(
                    Color(0xA80C0F15),
                    Color(0x8006080C),
                    Color.White,
                    rotation = 65,
                ),
            inset = tile(Color(0x2BFFFFFF)),
            row = tile(Color(0x1AFFFFFF)),
            rim = rim(top = 38, bottom = 16, side = 8),
            slider =
                lunarisQsActiveFill(
                    Color(0x42FFFFFF),
                    Color(0x1AFFFFFF),
                    Color.White,
                    rotation = 90,
                ),
            clear = false,
        )

    private fun rim(top: Int, bottom: Int, side: Int, glow: Int = 12) =
        LunarisQsRimSettings(
            mapOf(
                LunarisQsRimOption.ENABLED to 1,
                LunarisQsRimOption.RADIUS to 40,
                LunarisQsRimOption.THICKNESS to 13,
                LunarisQsRimOption.GLOW_DEPTH to 60,
                LunarisQsRimOption.GLOW_OPACITY to glow,
                LunarisQsRimOption.TOP_OPACITY to top,
                LunarisQsRimOption.BOTTOM_OPACITY to bottom,
                LunarisQsRimOption.SIDE_OPACITY to side,
                LunarisQsRimOption.INTENSITY to 100,
            )
        )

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

/** Icons in two tones. The tiles that are not here keep their own. */
private val GlassQsIcons: (String) -> Int? = { spec ->
    when (spec) {
        "flashlight" -> R.drawable.ax_qs_duo_flashlight
        "battery",
        "saver" -> R.drawable.ax_qs_duo_battery
        "rotation" -> R.drawable.ax_qs_duo_rotation
        "screenrecord" -> R.drawable.ax_qs_duo_screenrecord
        "screenshot" -> R.drawable.ax_qs_duo_screenshot
        "dark" -> R.drawable.ax_qs_duo_dark
        "night" -> R.drawable.ax_qs_duo_night
        "reduce_brightness" -> R.drawable.ax_qs_duo_dim
        "location" -> R.drawable.ax_qs_duo_location
        "alarm" -> R.drawable.ax_qs_duo_alarm
        "cast" -> R.drawable.ax_qs_duo_cast
        "caffeine" -> R.drawable.ax_qs_duo_caffeine
        else -> null
    }
}

internal val LocalGlassQsLook = staticCompositionLocalOf { GlassQsColors.clear }

/** Draws what is on inside [content] with [fill], or with the accent if that is null. */
@Composable
internal fun GlassActiveFill(fill: LunarisQsGradient?, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalLunarisQsGradient provides (fill ?: LocalLunarisQsGradient.current),
        content = content,
    )
}

/** What marks the things that are on. */
@Composable
internal fun glassAccent(): Brush =
    LocalLunarisQsGradient.current?.tileBrush() ?: SolidColor(MaterialTheme.colorScheme.primary)

/** The same glass in every system theme. The clear look always has blue as its accent. */
@Composable
internal fun GlassQsTheme(
    dark: Boolean,
    blueAccent: Boolean,
    water: Boolean,
    content: @Composable () -> Unit,
) {
    val wallpaper = colorResource(android.R.color.system_accent1_400)
    val look =
        when {
            dark -> GlassQsColors.dark
            water -> GlassQsColors.water
            else -> GlassQsColors.clear
        }
    val blue = blueAccent || look.clear
    val accent = remember(wallpaper, blue) { GlassQsColors.accent(wallpaper, blue) }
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
                LocalGlassQsLook provides look,
                LocalLunarisQsGradient provides accent,
                LocalLunarisQsTileBackgroundGradient provides look.glass,
                LocalLunarisQsRim provides look.rim,
                LocalAxQsTileStyle provides AxQsTileStyle.PILL,
                LocalLunarisQsCosTileBackground provides false,
                LocalLunarisQsIconOnlyActiveColor provides false,
                LocalLunarisQsTileStrokeStyle provides false,
                LocalLunarisQsSliderStrokeStyle provides false,
                LocalFluidSliderAnimation provides false,
                LocalShowQsSliderPercentage provides false,
                LocalAxQsSliderFixedIconSize provides 38.dp,
                LocalAxTileIconOverride provides GlassQsIcons,
                content = content,
            )
        }
    }
}
