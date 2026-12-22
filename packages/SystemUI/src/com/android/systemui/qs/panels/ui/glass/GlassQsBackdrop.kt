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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.android.systemui.shade.axion.AxShadeBackdrop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The blurred picture behind the panel, for the elements that show their part of it in stronger
 * colours. It was blurred once for the whole shade. Here it is only drawn again, with one texture
 * read per pixel of the elements.
 */
@Stable
internal class GlassQsBackdrop(val scroll: () -> Int, private val source: GlassQsBackdrop? = null) {
    private var own: AxShadeBackdrop.Picture? by
        mutableStateOf(if (source == null) AxShadeBackdrop.getQsPicture() else null)

    val picture: AxShadeBackdrop.Picture?
        get() = source?.picture ?: own

    fun update() {
        own = AxShadeBackdrop.getQsPicture()
    }

    /** The same picture, for elements that stay in place however far the panel is scrolled. */
    fun pinned(): GlassQsBackdrop = GlassQsBackdrop({ 0 }, this)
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
 * Draws what is behind [place] in stronger colours, below the glass, and the light on it above. Each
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
    val look = LocalGlassQsLook.current
    if (backdrop == null || !look.clear) return this
    val water = look.water
    val painter = remember(water) { GlassQsBackdropPainter(water) }
    return drawWithCache {
        // The same soft, colourful picture as around the glass: it is only bent at the edge.
        val picture = backdrop.picture
        val small = size.maxDimension <= SmallSize.toPx()
        val radius = cornerRadius(shape, size)
        val lens =
            if (water) {
                GlassQsLens(size.width, size.height, radius, small, LightWidth.toPx())
            } else {
                null
            }
        val rest = grid.bounds(place, this, 0)
        val edgeWidth = EdgeWidth.toPx()
        val edgeColors = if (water) WaterEdgeColors else EdgeColors
        val edge = Brush.linearGradient(edgeColors, Offset.Zero, Offset(size.width, size.height))
        val edgeSize = Size(size.width - edgeWidth, size.height - edgeWidth)
        val edgeRadius = CornerRadius((radius - edgeWidth / 2f).coerceAtLeast(0f))
        onDrawWithContent {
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
                        lens,
                    )
                }
            } else if (water) {
                drawRoundRect(NoPictureFill, cornerRadius = CornerRadius(radius))
            }
            // The light lies on the glass, also where a tile is on.
            drawContent()
            if (lens != null) drawIntoCanvas { painter.drawLight(it.nativeCanvas, lens) }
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

private fun Density.cornerRadius(shape: RoundedCornerShape, size: Size) =
    minOf(shape.topStart.toPx(size, this), size.minDimension / 2f)

/**
 * A net of triangles over one element. Its points know where in the picture they take their colour
 * from, which is further inside the closer they are to the edge. So the picture is bent in a thin
 * band along the edge, like at the rim of thick glass, and still costs one texture read per pixel
 * and no shader. The middle shows the picture as it is.
 */
private class GlassQsLens(
    width: Float,
    height: Float,
    radius: Float,
    small: Boolean,
    lightWidth: Float,
) {
    /** Pairs of x and y, in pixels of the element. */
    val points = FloatArray(OUTLINE * Rings.size * 2)
    val sources = FloatArray(points.size)
    /** What the colours of the picture are multiplied with. Dark where the icons and the text are. */
    val shades = IntArray(points.size / 2)
    /** White that lies over the picture: light on the edge, most at the top left, and a soft shine. */
    val lights = IntArray(points.size / 2)

    init {
        val outline = outline(width, height, radius)
        val centerX = width / 2f
        val centerY = height / 2f
        val half = minOf(centerX, centerY)
        val depth = half * DEPTH
        val power = if (small) SMALL_POWER else POWER
        val rim = minOf(half * 0.5f, lightWidth)
        val innerLight = if (small) SMALL_INNER_LIGHT else INNER_LIGHT
        var at = 0
        for (ring in Rings) {
            for (index in 0 until OUTLINE) {
                val x = (outline[index * 2] - centerX) * (1f - ring)
                val y = (outline[index * 2 + 1] - centerY) * (1f - ring)
                // Distance to the edge, and the direction towards the closest part of it.
                val overX = abs(x) - centerX + radius
                val overY = abs(y) - centerY + radius
                val outX = maxOf(overX, 0f)
                val outY = maxOf(overY, 0f)
                val reach = hypot(outX, outY)
                val inside = radius - reach - minOf(maxOf(overX, overY), 0f)
                val near = (1f - inside / depth).coerceIn(0f, 1f)
                val shift = (1f - sqrt(1f - near * near)) * depth * power
                var normalX = 0f
                var normalY = 0f
                if (reach > 0.01f) {
                    normalX = outX / reach
                    normalY = outY / reach
                } else if (overX > overY) {
                    normalX = 1f
                } else {
                    normalY = 1f
                }
                val inner = (inside / (half * SHADE_DEPTH)).coerceIn(0f, 1f)
                val light = lerp(EDGE_LIGHT, innerLight, inner * inner * (3f - 2f * inner))
                val grey = (light * 255f).roundToInt()
                shades[at / 2] = android.graphics.Color.rgb(grey, grey, grey)
                val towards =
                    (if (x < 0f) -normalX else normalX) * LIGHT_X +
                        (if (y < 0f) -normalY else normalY) * LIGHT_Y
                val facing = towards * towards * (if (towards > 0f) 1f else BACK_LIGHT)
                val fall = (1f - inside / rim).coerceIn(0f, 1f)
                val shine = (1f - (centerY + y) / (height * SHINE_HEIGHT)).coerceIn(0f, 1f)
                val white =
                    fall * fall * fall * (RIM_LIGHT + RIM_FACING * facing) + SHINE * shine * shine
                lights[at / 2] =
                    android.graphics.Color.argb(
                        (white.coerceIn(0f, 1f) * 255f).roundToInt(),
                        255,
                        255,
                        255,
                    )
                points[at] = centerX + x
                points[at + 1] = centerY + y
                sources[at] = centerX + x - (if (x < 0f) -normalX else normalX) * shift
                sources[at + 1] = centerY + y - (if (y < 0f) -normalY else normalY) * shift
                at += 2
            }
        }
    }

    /** Points along the edge, a little inside, where the light line covers their steps. */
    private fun outline(width: Float, height: Float, radius: Float): FloatArray {
        val points = FloatArray(OUTLINE * 2)
        var at = 0
        for (corner in 0 until 4) {
            val right = corner == 0 || corner == 3
            val bottom = corner < 2
            val x = if (right) width - radius else radius
            val y = if (bottom) height - radius else radius
            for (step in 0 until ARC) {
                val angle = (corner + step / (ARC - 1f)) * (PI.toFloat() / 2f)
                points[at++] = x + cos(angle) * (radius - INSET)
                points[at++] = y + sin(angle) * (radius - INSET)
            }
            // The side that follows, up to the next corner.
            val sideX = if (corner % 2 == 0) (width - 2f * radius) * (corner - 1) else 0f
            val sideY = if (corner % 2 == 1) (height - 2f * radius) * (corner - 2) else 0f
            val startX = points[at - 2]
            val startY = points[at - 1]
            for (step in 1..SIDE) {
                points[at++] = startX + sideX * step / (SIDE + 1)
                points[at++] = startY + sideY * step / (SIDE + 1)
            }
        }
        return points
    }

    companion object {
        /**
         * How deep the bend reaches, as a part of half the element, and how strong it is. Only a
         * thin band along the edge is bent, a quarter of half the element.
         */
        private const val DEPTH = 0.26f
        private const val POWER = 2.2f
        private const val SMALL_POWER = 1.8f
        private const val INSET = 0.5f
        /** The bent band is a little darker, like thick glass. The middle keeps its light. */
        private const val EDGE_LIGHT = 0.84f
        private const val INNER_LIGHT = 1f
        private const val SMALL_INNER_LIGHT = 1f
        private const val SHADE_DEPTH = 0.26f
        /** Where the light comes from, and how much of it gets through to the other side. */
        private const val LIGHT_X = -0.6f
        private const val LIGHT_Y = -0.8f
        private const val BACK_LIGHT = 0.55f
        /** A crisp light line right at the edge, brightest at the top left. */
        private const val RIM_LIGHT = 0.4f
        private const val RIM_FACING = 0.35f
        /** A faint white glaze over all of the glass, a little more at the top. */
        private const val SHINE = 0.1f
        private const val SHINE_HEIGHT = 1.6f
        private const val ARC = 17
        private const val SIDE = 7
        private const val OUTLINE = 4 * (ARC + SIDE)

        /** Closer to each other at the edge, where the bend changes fast. */
        private val Rings =
            floatArrayOf(
                0f, 0.008f, 0.02f, 0.04f, 0.065f, 0.1f, 0.14f, 0.19f, 0.25f, 0.32f, 0.4f, 0.5f,
                0.62f, 0.8f, 1f,
            )

        /** The same triangles for every element. */
        val Triangles =
            ShortArray((Rings.size - 1) * OUTLINE * 6).also { triangles ->
                var at = 0
                for (ring in 0 until Rings.size - 1) {
                    for (index in 0 until OUTLINE) {
                        val next = (index + 1) % OUTLINE
                        val a = ring * OUTLINE + index
                        val b = ring * OUTLINE + next
                        val c = a + OUTLINE
                        val d = b + OUTLINE
                        for (point in intArrayOf(a, b, c, b, d, c)) {
                            triangles[at++] = point.toShort()
                        }
                    }
                }
            }
    }
}

/** Draws the part of the picture behind one element. */
private class GlassQsBackdropPainter(water: Boolean) {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = if (water) GlassColors else StrongColors
        }
    private val lightPaint = Paint().apply { color = android.graphics.Color.WHITE }
    private val matrix = Matrix()
    private var bitmap: Bitmap? = null
    private var shader: BitmapShader? = null

    /** Lays the light of the glass over the picture. One plain layer, no shader and no texture. */
    fun drawLight(canvas: android.graphics.Canvas, lens: GlassQsLens) {
        canvas.drawVertices(
            android.graphics.Canvas.VertexMode.TRIANGLES,
            lens.points.size,
            lens.points,
            0,
            null,
            0,
            lens.lights,
            0,
            GlassQsLens.Triangles,
            0,
            GlassQsLens.Triangles.size,
            lightPaint,
        )
    }

    /** [left] and [top] are the place of the element in the picture, in screen pixels. */
    fun draw(
        canvas: android.graphics.Canvas,
        picture: AxShadeBackdrop.Picture,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        radius: Float,
        lens: GlassQsLens?,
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
        if (lens == null) {
            canvas.drawRoundRect(0f, 0f, width, height, radius, radius, paint)
        } else {
            canvas.drawVertices(
                android.graphics.Canvas.VertexMode.TRIANGLES,
                lens.points.size,
                lens.points,
                0,
                lens.sources,
                0,
                lens.shades,
                0,
                GlassQsLens.Triangles,
                0,
                GlassQsLens.Triangles.size,
                paint,
            )
        }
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
private val WaterEdgeColors =
    listOf(
        Color.White.copy(alpha = 0.95f),
        Color.White.copy(alpha = 0.45f),
        Color.White.copy(alpha = 0.4f),
        Color.White.copy(alpha = 0.7f),
    )
private val EdgeWidth = 1.dp

/** How far the light on the edge reaches into the glass: a crisp line, not a glow. */
private val LightWidth = 3.dp

/** Elements up to this size show the softer picture. */
private val SmallSize = 90.dp

/** Instead of the picture, while there is none. */
private val NoPictureFill = Color.White.copy(alpha = 0.16f)

/*
 * The grey tint of the shade (0x4D555555, see HyperScreenshotBlurConfig) is taken out of the picture
 * and its colours are made stronger.
 */
private const val SATURATION = 3f
private const val GAIN = 0.95f
private const val OFFSET = -20f

/** The colours through the clear glass are much richer and lighter than around it. */
private const val GLASS_SATURATION = 2.2f
private const val GLASS_LIGHT = 1.15f

private val GlassColors =
    ColorMatrixColorFilter(
        ColorMatrix().apply {
            setSaturation(GLASS_SATURATION)
            postConcat(ColorMatrix().apply { setScale(GLASS_LIGHT, GLASS_LIGHT, GLASS_LIGHT, 1f) })
        }
    )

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
