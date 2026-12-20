/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.glass

import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.translate
import com.android.systemui.shade.axion.AxShadeBackdrop

/**
 * The blurred picture behind the panel, for the elements that show their part of it in stronger
 * colours. It was blurred once for the whole shade. Here it is only drawn again, through a colour
 * matrix, so it costs one texture read per pixel of the elements.
 */
@Stable
internal class GlassQsBackdrop(val scroll: () -> Int) {
    var picture: AxShadeBackdrop.Picture? by mutableStateOf(AxShadeBackdrop.getQsPicture())
        private set

    fun update() {
        picture = AxShadeBackdrop.getQsPicture()
    }
}

internal val LocalGlassQsBackdrop = staticCompositionLocalOf<GlassQsBackdrop?> { null }

/** [scroll] is how far the panel is scrolled, in pixels. */
@Composable
internal fun rememberGlassQsBackdrop(scroll: () -> Int): GlassQsBackdrop {
    val backdrop = remember { GlassQsBackdrop(scroll) }
    DisposableEffect(backdrop) {
        val listener = Runnable { backdrop.update() }
        AxShadeBackdrop.addQsListener(listener)
        backdrop.update()
        onDispose { AxShadeBackdrop.removeQsListener(listener) }
    }
    return backdrop
}

/**
 * Draws what is behind [place] in stronger colours, below the glass. Each element keeps its part
 * while it moves in, so the animation does not draw it again. Nothing is drawn in the dark look, or
 * while there is no still picture; the glass then looks as it does without this.
 */
@Composable
internal fun Modifier.glassBackdrop(
    grid: GlassQsGrid,
    place: GlassQsCell,
    shape: RoundedCornerShape = GlassShape,
): Modifier {
    val backdrop = LocalGlassQsBackdrop.current
    if (backdrop == null || !LocalGlassQsLook.current.clear) return this
    return drawWithCache {
        val picture = backdrop.picture
        if (picture == null) {
            onDrawBehind {}
        } else {
            val shader =
                BitmapShader(picture.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    filterMode = BitmapShader.FILTER_MODE_LINEAR
                    setLocalMatrix(
                        Matrix().apply {
                            setScale(
                                picture.width / picture.bitmap.width,
                                picture.height / picture.bitmap.height,
                            )
                            postTranslate(picture.left, picture.top)
                        }
                    )
                }
            val brush = ShaderBrush(shader)
            val corner = shape.topStart.toPx(size, this)
            val radius = CornerRadius(minOf(corner, size.minDimension / 2f))
            val unscrolled = grid.bounds(place, this, 0)
            onDrawBehind {
                val left = unscrolled.left
                val top = unscrolled.top - backdrop.scroll()
                translate(-left, -top) {
                    drawRoundRect(
                        brush = brush,
                        topLeft = Offset(left, top),
                        size = this@onDrawBehind.size,
                        cornerRadius = radius,
                        colorFilter = StrongColors,
                    )
                }
            }
        }
    }
}

/**
 * Takes the grey tint of the shade (0x4D555555, see HyperScreenshotBlurConfig) out of the picture
 * and makes its colours stronger.
 */
private val StrongColors =
    ColorFilter.colorMatrix(
        ColorMatrix().apply {
            setToSaturation(SATURATION)
            for (row in 0..2) {
                for (column in 0..2) this[row, column] *= GAIN
                this[row, 4] = OFFSET
            }
        }
    )

private const val SATURATION = 2.1f
private const val GAIN = 1.1f
private const val OFFSET = -20f
