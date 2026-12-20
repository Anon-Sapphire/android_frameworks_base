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
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.util.Log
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
 * Draws what is behind [place] in stronger colours, below the glass, with a light edge that bends
 * it. Each element keeps its part while it moves in, so the animation does not draw it again.
 * Nothing is drawn in the dark look, or while there is no still picture; the glass then looks as it
 * does without this.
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
                        1.dp.toPx(),
                    )
                }
            }
        }
    }
}

/** Draws one element. Keeps its shader, which is slow to make. */
private class GlassQsBackdropPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val lens: RuntimeShader? = createLens()
    private var bitmap: Bitmap? = null
    private var input: BitmapShader? = null

    /** [left] and [top] are the place of the element in the picture, in screen pixels. */
    fun draw(
        canvas: android.graphics.Canvas,
        picture: AxShadeBackdrop.Picture,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        radius: Float,
        dp: Float,
    ) {
        if (picture.bitmap.isRecycled || width <= 0f || height <= 0f) return
        if (bitmap !== picture.bitmap) {
            bitmap = picture.bitmap
            input =
                BitmapShader(picture.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    filterMode = BitmapShader.FILTER_MODE_LINEAR
                }
            lens?.setInputShader("picture", input!!)
        }
        val scaleX = picture.bitmap.width / picture.width
        val scaleY = picture.bitmap.height / picture.height
        if (lens == null) {
            val matrix = Matrix()
            matrix.setScale(1f / scaleX, 1f / scaleY)
            matrix.postTranslate(-left, -top)
            input?.setLocalMatrix(matrix)
            paint.shader = input
            paint.colorFilter = StrongColors
            canvas.drawRoundRect(0f, 0f, width, height, radius, radius, paint)
            return
        }
        lens.setFloatUniform("size", width, height)
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("pictureScale", scaleX, scaleY)
        lens.setFloatUniform("pictureOffset", left * scaleX, top * scaleY)
        lens.setFloatUniform("dp", dp)
        paint.shader = lens
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private companion object {
        const val TAG = "GlassQsBackdrop"

        /** The shader does not work on this device: do not try again. */
        var failed = false

        fun createLens(): RuntimeShader? {
            if (failed) return null
            return try {
                RuntimeShader(LENS)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Drawing the glass without its edge", e)
                failed = true
                null
            }
        }
    }
}

/*
 * The grey tint of the shade (0x4D555555, see HyperScreenshotBlurConfig) is taken out of the picture
 * and its colours are made stronger.
 */
private const val SATURATION = 2.1f
private const val GAIN = 1.1f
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

/**
 * The same colours, and an edge that bends the picture and glows in its own colour. It is brightest
 * at the top left and the bottom right. Only the edge needs more than the one colour.
 */
private const val LENS =
    """
    uniform shader picture;
    uniform float2 size;
    uniform float radius;
    uniform float2 pictureScale;
    uniform float2 pictureOffset;
    uniform float dp;

    float3 strong(float3 color) {
        float grey = dot(color, float3(0.213, 0.715, 0.072));
        return clamp((float3(grey) + (color - float3(grey)) * $SATURATION) * $GAIN
            + float3($OFFSET / 255.0), float3(0.0), float3(1.0));
    }

    half4 main(float2 xy) {
        float2 center = size * 0.5;
        float2 p = xy - center;
        float2 q = abs(p) - center + float2(radius);
        float2 outer = max(q, float2(0.0));
        float reach = length(outer);
        float inside = radius - reach - min(max(q.x, q.y), 0.0);

        float near = 1.0 - clamp(inside / (10.0 * dp), 0.0, 1.0);
        near *= near;
        float2 normal = float2(0.0, 1.0);
        if (q.x > 0.0 && q.y > 0.0) {
            normal = outer / max(reach, 0.001);
        } else if (q.x > q.y) {
            normal = float2(1.0, 0.0);
        }
        normal *= sign(p);

        float2 at = (xy - normal * near * 18.0 * dp) * pictureScale + pictureOffset;
        float3 color = strong(float3(picture.eval(at).rgb));

        float facing = -dot(normal, float2(0.7071, 0.7071));
        float light = 0.3 + 0.7 * abs(facing) * (facing > 0.0 ? 1.0 : 0.7);
        float line = 1.0 - clamp(inside / (2.7 * dp), 0.0, 1.0);
        float glow = clamp(line * sqrt(line) * light + near * 0.16, 0.0, 1.0);
        color = mix(color, min(color * 1.25 + float3(0.3), float3(1.0)), glow);
        return half4(half3(color), 1.0) * half(clamp(inside + 0.5, 0.0, 1.0));
    }
    """
