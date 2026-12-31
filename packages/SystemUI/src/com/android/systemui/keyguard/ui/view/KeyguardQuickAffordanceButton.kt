/*
 * Copyright (C) 2025-2026 AxionOS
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

package com.android.systemui.keyguard.ui.view

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import com.android.axion.blur.AxBlurConfig
import com.android.axion.blur.BlurEngine
import com.android.internal.R as AndroidR
import com.android.internal.graphics.drawable.AxBlurRimPainter
import com.android.systemui.animation.view.LaunchableImageView
import com.android.systemui.axion.blurrim.GlassStyle
import com.android.systemui.common.shared.colors.SurfaceEffectColors
import com.android.systemui.keyguard.ui.blur.KeyguardStaticBlur
import kotlin.math.roundToInt

class KeyguardQuickAffordanceButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LaunchableImageView(context, attrs, defStyleAttr) {
    private val blur = BlurEngine(this)
    // Blurred once per wake; the live blur above is only used until the picture is ready.
    private val stillBlur = KeyguardStaticBlur.Painter(this, /* underScrim= */ true)
    private var overlayColor = SurfaceEffectColors.surfaceEffect1(context)
    private val rim by lazy { AxBlurRimPainter() }
    private val rimRadii by lazy { FloatArray(8) }
    private val onGlassChanged = Runnable { updateThemeColors() }

    init {
        blur.setEnabled(true)
        updateThemeColors()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        GlassStyle.addListener(context, onGlassChanged)
        updateThemeColors()
    }

    override fun onDetachedFromWindow() {
        GlassStyle.removeListener(onGlassChanged)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        blur.onVisibilityAggregated(isVisible)
        stillBlur.onVisibilityAggregated(isVisible)
        if (isVisible) {
            updateThemeColors()
        }
    }

    override fun verifyDrawable(who: Drawable): Boolean =
        blur.verifyDrawable(who) || super.verifyDrawable(who)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateThemeColors()
    }

    override fun draw(canvas: Canvas) {
        drawBlurBackground(canvas)
        super.onDraw(canvas)
        onDrawForeground(canvas)
    }

    fun updateThemeColors() {
        overlayColor = backgroundOverlayColor()
        backgroundTintList = ColorStateList.valueOf(backgroundColor())
        drawable?.setTint(
            context.getColor(
                if (isActivated) {
                    AndroidR.color.materialColorOnPrimaryFixed
                } else {
                    AndroidR.color.materialColorOnSurface
                }
            )
        )
        foregroundTintList = textColorPrimary()
        invalidate()
    }

    private fun backgroundColor(): Int {
        if (usesActivatedBackground()) {
            return context.getColor(AndroidR.color.materialColorPrimaryFixed)
        }
        return SurfaceEffectColors.surfaceEffect1(context)
    }

    private fun backgroundOverlayColor(): Int {
        if (usesActivatedBackground()) {
            return context.getColor(AndroidR.color.materialColorPrimaryFixed)
        }
        return GlassStyle.tint(context, SurfaceEffectColors.surfaceEffect1(context))
    }

    private fun usesActivatedBackground(): Boolean = !isSelected && isActivated

    private fun drawBlurBackground(canvas: Canvas) {
        if (width <= 0 || height <= 0) {
            blur.clear()
            return
        }
        if (drawStillBlur(canvas)) {
            blur.setEnabled(false)
            return
        }
        blur.setEnabled(true)
        blur.setOverlayColor(overlayColor)
        if (!blur.draw(canvas, this, 255)) {
            background?.let { it.setBounds(0, 0, width, height); it.draw(canvas) }
        }
    }

    private fun drawStillBlur(canvas: Canvas): Boolean {
        val shape = background as? GradientDrawable ?: return false
        if (shape.cornerRadii != null) return false
        val drawn =
            stillBlur.draw(
                canvas,
                width,
                height,
                GlassStyle.radius(context, AxBlurConfig.getSystemBlurRadiusPx(context).roundToInt())
                    .toFloat(),
                shape.cornerRadius,
                overlayColor,
            )
        // The live blur gets its rim from the blur library.
        if (drawn && !usesActivatedBackground() && GlassStyle.hasRim(context)) {
            rimRadii.fill(shape.cornerRadius.coerceAtMost(minOf(width, height) / 2f))
            GlassStyle.drawRim(
                context, rim, canvas, resources.displayMetrics.density,
                0f, 0f, width.toFloat(), height.toFloat(), rimRadii, 255,
            )
        }
        return drawn
    }

    private fun textColorPrimary(): ColorStateList? {
        val typedArray = context.theme.obtainStyledAttributes(TEXT_COLOR_PRIMARY_ATTRS)
        return try {
            typedArray.getColorStateList(0)
        } finally {
            typedArray.recycle()
        }
    }

    companion object {
        private val TEXT_COLOR_PRIMARY_ATTRS = intArrayOf(AndroidR.attr.textColorPrimary)
    }
}
