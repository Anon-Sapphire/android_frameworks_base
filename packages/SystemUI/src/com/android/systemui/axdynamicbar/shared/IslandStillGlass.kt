/*
 * Copyright (C) 2027 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axdynamicbar.shared

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.SurfaceControl
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import com.android.axion.blur.LocalAxBlurEnabled
import com.android.internal.graphics.drawable.AxBlurRimPainter
import com.android.systemui.axion.blurrim.GlassStyle
import com.android.systemui.shade.axion.AxStillBackdrop
import java.lang.ref.WeakReference
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** The popup has grown to its full size after this time. */
private const val SETTLE_MILLIS = 350L

/** Blur of [com.android.systemui.statusbar.featurepods.popups.ui.view.IslandBlurRenderer]. */
private const val BLUR_RADIUS_DP = 20f

/**
 * The backdrop of a notification popup and of the chip that shows it in the status bar. Both start
 * with the live blur. When the popup stands still, one picture takes its place, so that the app
 * behind scrolls as if there was no popup.
 *
 * Main thread only.
 */
internal object AlertStillGlass {
    var picture by mutableStateOf<AxStillBackdrop.Picture?>(null)
        private set

    private var barView = WeakReference<View>(null)
    private var generation = 0

    /** The window of the chip, it is left out of the picture. */
    fun setBarView(view: View) {
        if (barView.get() !== view) barView = WeakReference(view)
    }

    fun clear() {
        generation++
        picture = null
    }

    fun take(view: View) {
        val own = ++generation
        // Without the surface the popup would see itself: keep the live blur then.
        val popup = surfaceOf(view) ?: return
        val without = listOfNotNull(popup, surfaceOf(barView.get())).toTypedArray()
        val metrics = view.resources.displayMetrics
        val bounds = view.context.resources.configuration.windowConfiguration.maxBounds
        val area = Rect(0, 0, bounds.width(), bounds.height() / 2)
        val radius =
            GlassStyle.radius(view.context, (BLUR_RADIUS_DP * metrics.density).roundToInt())
        AxStillBackdrop.capture(area, radius, without) { if (own == generation) picture = it }
    }

    private fun surfaceOf(view: View?): SurfaceControl? =
        view?.viewRootImpl?.surfaceControl?.takeIf { it.isValid }
}

/** Takes the picture for the popup with this [key], and drops it with the popup. */
@Composable
internal fun AlertStillGlassEffect(key: Any, active: Boolean) {
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val enabled = active && LocalAxBlurEnabled.current
    LaunchedEffect(key, enabled, configuration) {
        AlertStillGlass.clear()
        if (!enabled) return@LaunchedEffect
        delay(SETTLE_MILLIS)
        AlertStillGlass.take(view)
    }
    DisposableEffect(key) { onDispose { AlertStillGlass.clear() } }
}

/** Draws a part of the picture as the same glass that the live blur region shows. */
internal class StillGlassPainter(private val context: Context) {
    private val picturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val radii = FloatArray(8)
    private val rim by lazy { AxBlurRimPainter() }
    private val lens: RuntimeShader by lazy { GlassStyle.createLens() }
    private var source: AxStillBackdrop.Picture? = null
    private var shader: BitmapShader? = null

    fun draw(
        canvas: Canvas,
        picture: AxStillBackdrop.Picture,
        coordinates: LayoutCoordinates,
        width: Float,
        height: Float,
        cornerRadius: Float,
        overlayColor: Int,
    ): Boolean {
        if (!coordinates.isAttached || picture.bitmap.isRecycled) return false
        val topLeft = coordinates.localToScreen(Offset.Zero)
        val bottomRight = coordinates.localToScreen(Offset(width, height))
        // Screen pixels of one pixel here: less than 1 while the popup grows or shrinks.
        val scaleX = (bottomRight.x - topLeft.x) / width
        val scaleY = (bottomRight.y - topLeft.y) / height
        if (!(scaleX > 0f) || !(scaleY > 0f)) return false

        val image =
            shader?.takeIf { source === picture }
                ?: BitmapShader(picture.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    .also {
                        shader = it
                        source = picture
                    }
        val area = picture.area
        matrix.setScale(
            area.width().toFloat() / picture.bitmap.width,
            area.height().toFloat() / picture.bitmap.height,
        )
        matrix.postTranslate(area.left - topLeft.x, area.top - topLeft.y)
        matrix.postScale(1f / scaleX, 1f / scaleY)
        image.setLocalMatrix(matrix)

        val density = context.resources.displayMetrics.density
        val radius = cornerRadius.coerceAtMost(minOf(width, height) / 2f)
        radii.fill(radius)
        if (GlassStyle.hasLens(context)) {
            GlassStyle.setLens(context, lens, density, 0f, 0f, width, height, radii)
            lens.setInputShader("uContent", image)
            picturePaint.shader = lens
        } else {
            picturePaint.shader = image
        }
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, picturePaint)
        tintPaint.color = GlassStyle.tintLike(context, overlayColor)
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, tintPaint)
        if (GlassStyle.hasRim(context)) {
            GlassStyle.drawRim(context, rim, canvas, density, 0f, 0f, width, height, radii, 255)
        }
        return true
    }
}
