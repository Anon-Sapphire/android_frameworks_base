/*
 * SPDX-FileCopyrightText: 2027 Axion
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.clocks

import android.graphics.HardwareBufferRenderer
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.os.Handler
import android.view.SurfaceControl
import android.view.View
import android.view.ViewGroup
import kotlin.math.abs

/**
 * The flying clock cut into its texts (hours, minutes, date, weather), each drawn once into a small
 * layer of its own. Turning one clock design into another only moves and scales these texts, so the
 * layers can do it without any drawing. They sit on the layer of the flying window and move along
 * with it.
 */
internal class HomeClockParts private constructor(private val main: Handler) {
    private class Part(val alpha: Float) {
        val from = RectF()
        val to = RectF()
        var layer: SurfaceControl? = null
        var buffer: HardwareBuffer? = null
        var renderer: HardwareBufferRenderer? = null
        var result: HardwareBufferRenderer.RenderResult? = null
    }

    private val parts = mutableListOf<Part>()
    private var waiting = 0
    private var closed = false

    /** From the moment the layers stand in for the window's own picture. Main thread only. */
    var shown = false
        private set

    private fun draw(part: Part, text: View, window: View, clock: View, surface: SurfaceControl) {
        val width = text.width + 2 * PADDING
        val height = text.height + 2 * PADDING
        val node = RenderNode("HomeClockPart").apply { setPosition(0, 0, width, height) }
        val canvas = node.beginRecording(width, height)
        try {
            canvas.translate(PADDING.toFloat(), PADDING.toFloat())
            text.draw(canvas)
        } finally {
            node.endRecording()
        }
        val buffer = HardwareBuffer.create(
            width, height, HardwareBuffer.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                HardwareBuffer.USAGE_COMPOSER_OVERLAY,
        )
        part.buffer = buffer
        part.layer = SurfaceControl.Builder().setName("HomeClockPart").setParent(surface)
            .setFormat(PixelFormat.TRANSLUCENT).setHidden(true).build()
        val renderer = HardwareBufferRenderer(buffer)
        part.renderer = renderer
        renderer.setContentRoot(node)
        renderer.obtainRenderRequest().draw({ it.run() }) { result ->
            main.postAtFrontOfQueue {
                // The window keeps its own picture if one of them was not drawn.
                if (!closed && result.status == HardwareBufferRenderer.RenderResult.SUCCESS) {
                    part.result = result
                    if (--waiting == 0) show(window, clock)
                }
            }
        }
    }

    /** Shows the layers in the very frame in which the window's own clock goes away. */
    private fun show(window: View, clock: View) {
        val root = window.rootSurfaceControl ?: return
        val transaction = SurfaceControl.Transaction()
        parts.forEachIndexed { index, part ->
            val layer = part.layer ?: return
            transaction.setBuffer(layer, part.buffer, part.result?.fence)
                .setAlpha(layer, part.alpha)
                .setLayer(layer, index + 1)
                .setVisibility(layer, true)
        }
        move(transaction, 0f)
        if (!root.applyTransactionOnDraw(transaction)) return
        clock.alpha = 0f
        window.invalidate()
        shown = true
    }

    /** On any thread, as long as [close] cannot run at the same time. */
    fun move(transaction: SurfaceControl.Transaction, progress: Float) {
        for (part in parts) {
            val layer = part.layer ?: continue
            val buffer = part.buffer ?: continue
            val from = part.from
            val to = part.to
            val width = from.width() + (to.width() - from.width()) * progress
            val height = from.height() + (to.height() - from.height()) * progress
            transaction
                .setPosition(
                    layer,
                    from.left + (to.left - from.left) * progress,
                    from.top + (to.top - from.top) * progress,
                )
                .setScale(layer, width / buffer.width, height / buffer.height)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        shown = false
        SurfaceControl.Transaction().use { transaction ->
            parts.forEach { part -> part.layer?.let { transaction.reparent(it, null) } }
            transaction.apply()
        }
        parts.forEach {
            it.layer?.release()
            it.renderer?.close()
            it.buffer?.close()
        }
        parts.clear()
    }

    companion object {
        /** Room for the shadow of a text. */
        private const val PADDING = 48
        private const val MAX_PARTS = 6

        /**
         * Returns null when this clock cannot be cut into parts.
         *
         * @param look gives [clock] its design at a point between the first (0) and the last (1) one
         */
        fun cut(
            window: View,
            clock: View,
            face: ViewGroup,
            surface: SurfaceControl,
            main: Handler,
            look: (Float) -> Unit,
        ): HomeClockParts? {
            val texts = (0 until face.childCount).map(face::getChildAt).filter {
                it.visibility == View.VISIBLE && it.alpha > 0f && it.width > 0 && it.height > 0
            }
            if (texts.isEmpty() || texts.size > MAX_PARTS) return null
            val all = HomeClockParts(main)
            var fits = true
            for (text in texts) {
                val part = Part(text.alpha * face.alpha)
                fits = place(text, window, part.from) && fits
                all.parts.add(part)
            }
            look(1f)
            texts.forEachIndexed { index, text ->
                fits = place(text, window, all.parts[index].to) && fits
            }
            look(0f)
            if (!fits) return null
            try {
                all.waiting = texts.size
                texts.forEachIndexed { index, text ->
                    all.draw(all.parts[index], text, window, clock, surface)
                }
            } catch (e: RuntimeException) {
                all.close()
                throw e
            }
            return all
        }

        /**
         * Finds where [view], with its padding, is inside [window]. Returns false when it is turned
         * or tilted.
         */
        private fun place(view: View, window: View, result: RectF): Boolean {
            val all = Matrix()
            val own = Matrix()
            var at = view
            while (at !== window) {
                val parent = at.parent as? View ?: return false
                own.setTranslate(
                    (at.left - parent.scrollX).toFloat(), (at.top - parent.scrollY).toFloat(),
                )
                at.animationMatrix?.let(own::preConcat)
                own.preConcat(at.matrix)
                all.postConcat(own)
                at = parent
            }
            val values = FloatArray(9)
            all.getValues(values)
            result.set(
                -PADDING.toFloat(), -PADDING.toFloat(),
                (view.width + PADDING).toFloat(), (view.height + PADDING).toFloat(),
            )
            all.mapRect(result)
            return abs(values[Matrix.MSKEW_X]) < 0.001f && abs(values[Matrix.MSKEW_Y]) < 0.001f &&
                abs(values[Matrix.MPERSP_0]) < 1e-6f && abs(values[Matrix.MPERSP_1]) < 1e-6f &&
                values[Matrix.MSCALE_X] > 0f && values[Matrix.MSCALE_Y] > 0f && !result.isEmpty
        }
    }
}
