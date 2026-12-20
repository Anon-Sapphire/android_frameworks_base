/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.glass

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.android.systemui.shade.axion.AxShadeBackdrop

/**
 * The blurred picture behind the panel, for the elements that show their part of it in stronger
 * colours. It was blurred once for the whole shade. Here it is only drawn again, with one texture
 * read per pixel of the elements.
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
 * Draws what is behind [place] in stronger colours, below the glass, and a thin light edge. Each
 * element keeps its part while it moves in, so the animation does not draw it again. While there is
 * no still picture only the edge is drawn, and nothing in the dark look, which has its own.
 */
@Composable
internal fun Modifier.glassBackdrop(
    grid: GlassQsGrid,
    place: GlassQsCell,
    shape: RoundedCornerShape = GlassShape,
): Modifier {
    val backdrop = LocalGlassQsBackdrop.current
    if (backdrop == null || !LocalGlassQsLook.current.clear) return this
    val painter = remember { GlassQsBackdropPainter() }
    return drawWithCache {
        val picture = backdrop.picture
        val radius = minOf(shape.topStart.toPx(size, this), size.minDimension / 2f)
        val rest = grid.bounds(place, this, 0)
        val edgeWidth = EdgeWidth.toPx()
        val edge = Brush.linearGradient(EdgeColors, Offset.Zero, Offset(size.width, size.height))
        val edgeSize = Size(size.width - edgeWidth, size.height - edgeWidth)
        val edgeRadius = CornerRadius((radius - edgeWidth / 2f).coerceAtLeast(0f))
        onDrawBehind {
            if (picture != null) {
                val left = rest.left - picture.left
                val top = rest.top - backdrop.scroll() - picture.top
                drawIntoCanvas {
                    painter.draw(
                        it.nativeCanvas,
                        picture,
                        left,
                        top,
                        size.width,
                        size.height,
                        radius,
                    )
                }
            }
            drawRoundRect(
                edge,
                topLeft = Offset(edgeWidth / 2f, edgeWidth / 2f),
                size = edgeSize,
                cornerRadius = edgeRadius,
                style = Stroke(edgeWidth),
            )
        }
    }
}

/** Draws the part of the picture behind one element. */
private class GlassQsBackdropPainter {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = StrongColors }
    private val matrix = Matrix()
    private var bitmap: Bitmap? = null
    private var shader: BitmapShader? = null

    /** [left] and [top] are the place of the element in the picture, in screen pixels. */
    fun draw(
        canvas: android.graphics.Canvas,
        picture: AxShadeBackdrop.Picture,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        radius: Float,
    ) {
        if (picture.bitmap.isRecycled || width <= 0f || height <= 0f) return
        if (bitmap !== picture.bitmap) {
            bitmap = picture.bitmap
            shader = BitmapShader(picture.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        matrix.setScale(
            picture.width / picture.bitmap.width,
            picture.height / picture.bitmap.height,
        )
        matrix.postTranslate(-left, -top)
        shader?.setLocalMatrix(matrix)
        paint.shader = shader
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, paint)
    }
}

/** A thin light edge, brightest at the top left and the bottom right. */
private val EdgeColors =
    listOf(
        Color.White.copy(alpha = 0.6f),
        Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.45f),
    )
private val EdgeWidth = 1.dp

/*
 * The grey tint of the shade (0x4D555555, see HyperScreenshotBlurConfig) is taken out of the picture
 * and its colours are made stronger.
 */
private const val SATURATION = 3f
private const val GAIN = 0.95f
private const val OFFSET = -20f

private val StrongColors =
    ColorMatrixColorFilter(
        ColorMatrix().apply {
            setSaturation(SATURATION)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        GAIN, 0f, 0f, 0f, OFFSET,
                        0f, GAIN, 0f, 0f, OFFSET,
                        0f, 0f, GAIN, 0f, OFFSET,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
        }
    )
