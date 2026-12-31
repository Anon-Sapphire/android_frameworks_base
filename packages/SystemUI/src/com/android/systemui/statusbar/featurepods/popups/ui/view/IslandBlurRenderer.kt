/*
 * Copyright (C) 2025-2026 AxionOS Project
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

package com.android.systemui.statusbar.featurepods.popups.ui.view

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.WindowManager
import com.android.internal.graphics.drawable.AxBlurRimPainter
import com.android.internal.graphics.drawable.BackgroundBlurDrawable
import com.android.systemui.axion.blurrim.GlassStyle
import kotlin.math.roundToInt

/**
 * Cross-window background blur for Dynamic Island surfaces.
 *
 * Lunaris draws these surfaces with the view-backdrop blur of its newer ax_blur library, which
 * Axion's ax_blur does not have. This renderer keeps the same call surface but uses the platform
 * [BackgroundBlurDrawable] of the hosting window. When cross-window blur is unavailable the draw
 * calls return false so callers paint their solid fallback, like Lunaris does.
 *
 * Tint, radius, lens and rim follow the System blur page, see [GlassStyle]. A caller that already
 * has the tint of the page and draws the rim itself passes [ownStyle].
 */
class IslandBlurRenderer(private val view: View, private val ownStyle: Boolean = false) {
    private val rim by lazy { AxBlurRimPainter() }
    private val rimRadii by lazy { FloatArray(8) }
    private val onStyleChanged = Runnable { view.invalidate() }

    private var drawable: BackgroundBlurDrawable? = null
    private var attached = false
    private var visible = true
    private var enabled = true
    private var surfaceAlpha = 255
    private var blurRadiusPx =
        (BLUR_RADIUS_DP * view.resources.displayMetrics.density).roundToInt()
    /** Alpha passed to the last draw, before the fade of the parents. */
    private var drawAlpha = 255
    private var appliedAlpha = -1

    // The blur is a window-level region: it does not follow the alpha of the views above it.
    // Follow it here, so a fading parent (lockscreen on unlock) takes the blur with it.
    private val fadeListener = android.view.ViewTreeObserver.OnPreDrawListener {
        drawable?.let { d ->
            if (appliedAlpha >= 0) {
                val a = (drawAlpha * parentsAlpha()).roundToInt().coerceIn(0, 255)
                if (a != appliedAlpha) { appliedAlpha = a; d.alpha = a }
            }
        }
        true
    }

    private fun parentsAlpha(): Float {
        var a = 1f
        var v: View? = view
        while (v != null) {
            if (v.visibility != View.VISIBLE) return 0f
            a *= v.alpha * v.transitionAlpha
            if (a <= 0f) return 0f
            v = v.parent as? View
        }
        return a
    }

    fun onAttachedToWindow() {
        attached = true
        view.viewTreeObserver.addOnPreDrawListener(fadeListener)
        GlassStyle.addListener(view.context, onStyleChanged)
    }

    fun onDetachedFromWindow() {
        attached = false
        view.viewTreeObserver.removeOnPreDrawListener(fadeListener)
        GlassStyle.removeListener(onStyleChanged)
        clear()
        drawable?.callback = null
        drawable = null
    }

    fun onVisibilityAggregated(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) clear()
    }

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) clear()
    }

    fun setBlurRadius(radiusPx: Int) {
        blurRadiusPx = radiusPx
    }

    fun setSurfaceAlpha(alpha: Int) {
        surfaceAlpha = alpha.coerceIn(0, 255)
    }

    fun verifyDrawable(who: Drawable): Boolean = who === drawable

    fun clear() {
        drawable?.let {
            it.setBlurRadius(0)
            it.alpha = 0
            appliedAlpha = -1
            it.setBounds(0, 0, 0, 0)
        }
    }

    fun clearCrossWindowBlur() = clear()

    private fun isCrossWindowBlurEnabled(): Boolean =
        view.context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true

    private fun ensureDrawable(): BackgroundBlurDrawable? {
        if (!attached || !visible || !enabled || !isCrossWindowBlurEnabled()) return null
        drawable?.let { return it }
        val root = view.viewRootImpl ?: return null
        return root.createBackgroundBlurDrawable().also {
            it.callback = view
            drawable = it
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun draw(
        canvas: Canvas,
        bounds: RectF,
        path: Path,
        cornerRadius: Float,
        overlayColor: Int,
        alpha: Int = surfaceAlpha,
    ): Boolean =
        draw(
            canvas,
            bounds.left.roundToInt(),
            bounds.top.roundToInt(),
            bounds.right.roundToInt(),
            bounds.bottom.roundToInt(),
            cornerRadius,
            overlayColor,
            alpha,
        )

    fun draw(
        canvas: Canvas,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        cornerRadius: Float,
        overlayColor: Int,
        alpha: Int = surfaceAlpha,
    ): Boolean {
        if (right <= left || bottom <= top || alpha <= 0) return false
        val blur = ensureDrawable() ?: return false
        val context = view.context
        val density = view.resources.displayMetrics.density
        blur.setBlurRadius(GlassStyle.radius(context, blurRadiusPx))
        blur.setCornerRadius(cornerRadius)
        blur.setColor(if (ownStyle) overlayColor else GlassStyle.tintLike(context, overlayColor))
        GlassStyle.applyLens(context, blur, density)
        drawAlpha = alpha.coerceIn(0, 255)
        appliedAlpha = (drawAlpha * parentsAlpha()).roundToInt().coerceIn(0, 255)
        blur.alpha = appliedAlpha
        blur.setBounds(left, top, right, bottom)
        blur.draw(canvas)
        if (!ownStyle && GlassStyle.hasRim(context)) {
            rimRadii.fill(cornerRadius.coerceAtMost(minOf(right - left, bottom - top) / 2f))
            GlassStyle.drawRim(
                context, rim, canvas, density,
                left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(),
                rimRadii, drawAlpha,
            )
        }
        return true
    }

    private companion object {
        const val BLUR_RADIUS_DP = 20f
    }
}
