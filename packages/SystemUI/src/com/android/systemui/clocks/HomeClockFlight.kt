/*
 * SPDX-FileCopyrightText: 2027 Axion
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.clocks

import android.animation.ValueAnimator
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import android.view.SurfaceControl
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Takes the lock clock home without drawing it again. The clock is drawn once, and then only the
 * surface of its window is moved and scaled, which costs the GPU no drawing at all. That happens on
 * a thread of its own, because the main thread is busy with the lock screen during an unlock.
 *
 * On its way the clock lifts off, then drops into place with one small bounce. All functions are for
 * the main thread.
 */
internal class HomeClockFlight(private val window: HomeClockTransitionOverlay) {
    /** One flight as the flying thread sees it. A new course is a new object. */
    private class Course(
        val surface: SurfaceControl,
        val parts: HomeClockParts?,
        /** Where the drawn clock is in the surface. */
        val drawn: RectF,
        val from: RectF,
        val to: RectF,
        /** How far the clock was on its way at [from]. */
        val skipped: Float,
        /** The progress of the unlock in time, 0 to 1, at [time]. */
        val amount: Float,
        val time: Long,
        val end: Long,
        val firstAmount: Float,
        val firstTime: Long,
    ) {
        private val place = RectF()

        private fun amountAt(now: Long): Float =
            if (end <= time) 1f
            else minOf(
                1f, amount + (1f - amount) * maxOf(0L, now - time).toFloat() / (end - time),
            )

        /** Seconds into the drop. In real time, but never later than the swap to the home clock. */
        fun secondsAt(now: Long): Float {
            val left = SWAP_AMOUNT - firstAmount
            val byAmount =
                if (left <= 0f) DROP_SECONDS else (amountAt(now) - firstAmount) / left * DROP_SECONDS
            return maxOf(0f, (now - firstTime) / 1000f, byAmount)
        }

        /** Where the clock is on its way home, without the lift and the bounce. */
        fun placeAt(seconds: Float, result: RectF) {
            val fraction =
                if (skipped >= 0.999f) 1f else (travel(seconds) - skipped) / (1f - skipped)
            result.set(
                from.left + (to.left - from.left) * fraction,
                from.top + (to.top - from.top) * fraction,
                from.right + (to.right - from.right) * fraction,
                from.bottom + (to.bottom - from.bottom) * fraction,
            )
        }

        /** Returns whether the clock has arrived. */
        fun move(now: Long): Boolean {
            val seconds = secondsAt(now)
            placeAt(seconds, place)
            val arrived = seconds >= DROP_SECONDS
            val unit = drawn.width() / DESIGN_WIDTH
            val grow = if (arrived) 1f else 1f + 0.05f * bump(seconds / 0.30f)
            val lift =
                if (arrived) 0f
                else (-170f * bump(seconds / 0.34f) + 26f * bump((seconds - 0.34f) / 0.22f)) * unit
            val scale = place.width() / drawn.width() * grow
            SurfaceControl.Transaction().use {
                it.setIgnoreDestinationFrame(surface, true)
                    .setScale(surface, scale, scale)
                    .setPosition(
                        surface,
                        place.centerX() - drawn.centerX() * scale,
                        place.centerY() + lift - drawn.centerY() * scale,
                    )
                parts?.move(it, travel(seconds))
                it.apply()
            }
            return arrived
        }
    }

    private val start = RectF()
    private val destination = RectF()
    private val shape = RectF()
    private val partsStart = RectF()
    private var parts: HomeClockParts? = null
    private var triedParts = false
    private var animation: ValueAnimator? = null
    private var blended = 0f

    /** Whether the surface is moved instead of drawing the clock in new places. */
    var flying = false
        private set

    /** Whether this clock has to be drawn on its way. */
    var refused = false
        private set

    val showsParts: Boolean
        get() = parts?.shown == true

    private val surface: SurfaceControl?
        get() = window.viewRootImpl?.surfaceControl?.takeIf { it.isValid }

    /**
     * Before the flight, once the window shows the clock at [bounds]: cuts it into parts, for a
     * clock that turns into another design.
     */
    fun prepareParts(bounds: RectF) {
        if (triedParts) return
        triedParts = true
        val face = window.clock.clockJellyContent ?: return
        val surface = surface ?: return
        partsStart.set(bounds)
        parts = HomeClockParts.cut(window, window.clock, face, surface, window.handler ?: return) {
            window.clock.setHomeClockTransition(it)
        }
    }

    fun dropParts() {
        val current = parts ?: return
        land()
        current.close()
        parts = null
    }

    fun begin(bounds: RectF) {
        start.set(bounds)
        shape.set(bounds)
        animation = null
        flying = true
        if (parts != null && !(showsParts && partsStart == start)) dropParts()
    }

    /** Whether the flight already follows this animation to this place. */
    fun follows(next: ValueAnimator, to: RectF): Boolean = animation === next && destination == to

    /** Returns false when the surface is gone. */
    fun steer(next: ValueAnimator, amount: Float, to: RectF): Boolean {
        val surface = surface ?: return false
        val now = SystemClock.uptimeMillis()
        // The play time means nothing until the animation has had its first frame.
        val played =
            (if (amount > 0f) next.currentPlayTime else 0L).takeIf { it in 0..next.duration } ?: 0L
        val remaining = ((next.duration - played) * ValueAnimator.getDurationScale()).toLong()
        val before = if (animation == null) null else synchronized(lock) { course }
        val from = RectF(start)
        var skipped = 0f
        if (before != null) {
            // Off from where the clock is on the screen right now.
            val seconds = before.secondsAt(now)
            before.placeAt(seconds, from)
            skipped = travel(seconds)
        }
        animation = next
        destination.set(to)
        follow(Course(
            surface, parts, RectF(start), from, RectF(to), skipped, amount, now,
            now + remaining.coerceAtLeast(1), before?.firstAmount ?: amount, before?.firstTime ?: now,
        ))
        return true
    }

    /**
     * Turns the flying clock into the design of the home clock. Only its look is drawn here, always
     * around the same middle and equally wide; the flying thread takes care of place and size.
     *
     * @param draw places the clock in the window and returns the bounds that its design has by itself
     */
    fun blend(finished: Boolean, draw: (RectF) -> RectF) {
        if (blended >= 1f || parts != null) return
        val current = synchronized(lock) { course }
        if (!finished && current == null) return
        val progress =
            if (finished || current == null) 1f
            else minOf(1f, current.secondsAt(SystemClock.uptimeMillis()) / BLEND_SECONDS)
        if (progress <= blended) return
        blended = progress
        window.clock.setHomeClockTransition(progress)
        val own = draw(shape)
        if (own.isEmpty) return
        val half = start.width() * own.height() / own.width() / 2f
        if (abs(half * 2f - shape.height()) < 0.5f) return
        shape.set(start.left, start.centerY() - half, start.right, start.centerY() + half)
        draw(shape)
    }

    /**
     * How far a picture on its way has turned into the home clock, 0 to 1. Only this is drawn here,
     * the flying thread takes care of place and size.
     */
    fun dissolve(finished: Boolean): Float {
        if (finished) return 1f
        val current = synchronized(lock) { course } ?: return 0f
        val seconds = current.secondsAt(SystemClock.uptimeMillis())
        val part = ((seconds - DISSOLVE_START) / DISSOLVE_SECONDS).coerceIn(0f, 1f)
        return part * part * (3f - 2f * part)
    }

    /** From here on the clock is drawn on its way. */
    fun refuse() {
        land()
        dropParts()
        if (flying) resetSurface()
        flying = false
        refused = true
    }

    /** The surface stays where it is, as it may still be seen for a moment. */
    fun close() {
        land()
        dropParts()
        flying = false
        refused = true
    }

    /** The window is used again for each unlock, so its surface has to go back. */
    fun resetSurface() {
        val surface = surface ?: return
        SurfaceControl.Transaction().use {
            it.setScale(surface, 1f, 1f).setPosition(surface, 0f, 0f).apply()
        }
    }

    companion object {
        /** Length of the drop. */
        private const val DROP_SECONDS = 0.6f
        /** The drop is over by then: the home clock takes over at 0.8. */
        private const val SWAP_AMOUNT = 0.78f
        private const val BLEND_SECONDS = 0.3f
        /** Two different clocks are seen at once while they dissolve, so this is short. */
        private const val DISSOLVE_START = 0.03f
        private const val DISSOLVE_SECONDS = 0.16f
        /** Lift and bounce were made for a clock this wide. */
        private const val DESIGN_WIDTH = 1092f
        private const val RESPONSE_SECONDS = 0.42
        private const val DAMPING_RATIO = 0.9

        private val lock = Any()
        /** Guarded by [lock]. */
        private var course: Course? = null
        private val flyer: Handler by lazy(LazyThreadSafetyMode.NONE) {
            Handler(
                HandlerThread("HomeClockFlight", Process.THREAD_PRIORITY_URGENT_DISPLAY)
                    .apply { start() }.looper,
            )
        }
        /** Flying thread only. */
        private var ticking = false
        private val tick: Choreographer.FrameCallback = Choreographer.FrameCallback { onFrame(it) }

        private fun onFrame(nanos: Long) {
            synchronized(lock) {
                ticking = false
                val current = course ?: return
                if (!current.surface.isValid || current.move(nanos / 1_000_000L)) return
                ticking = true
            }
            Choreographer.getInstance().postFrameCallback(tick)
        }

        private fun follow(next: Course) {
            synchronized(lock) { course = next }
            flyer.post {
                if (!ticking) {
                    ticking = true
                    Choreographer.getInstance().postFrameCallback(tick)
                }
            }
        }

        /** After this returns the flying thread does not touch the surface any more. */
        private fun land() {
            synchronized(lock) { course = null }
        }

        /** A spring from 0 to 1. */
        private fun travel(seconds: Float): Float {
            if (seconds <= 0f) return 0f
            if (seconds >= DROP_SECONDS) return 1f
            val speed = 2.0 * PI / RESPONSE_SECONDS
            val decay = DAMPING_RATIO * speed
            val swing = speed * sqrt(1.0 - DAMPING_RATIO * DAMPING_RATIO)
            return (1.0 - exp(-decay * seconds) *
                (cos(swing * seconds) + decay / swing * sin(swing * seconds))).toFloat()
        }

        private fun bump(fraction: Float): Float =
            if (fraction <= 0f || fraction >= 1f) 0f else sin(PI.toFloat() * fraction)
    }
}
