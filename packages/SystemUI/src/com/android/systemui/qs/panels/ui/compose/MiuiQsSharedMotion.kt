/*
 * Copyright (C) 2027 Axion
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.compose

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import com.android.systemui.qs.MiuiQsMotion
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * One animation for all tiles and header buttons of a panel, in place of three Compose animations,
 * a set of derived states and a coroutine for each of them.
 *
 * The tiles are not composed again when the panel starts to open or close. In each frame one value
 * changes for each page that has something moving, and nothing runs at rest.
 */
internal class MiuiQsSharedMotion(private val panel: MiuiQsPanelMotion) {
    private val items = mutableListOf<Item>()
    private var updatePosted = false
    private var frameRequested = false
    private var lastFrameNanos = 0L
    private var closedOrClosing = false

    /** Whether something is on its way. */
    var running by mutableStateOf(false)
        private set

    /** Whether the panel is closed or closing. */
    var shut by mutableStateOf(false)
        private set

    private val changed: (MiuiQsSharedMotion) -> Unit = { it.update() }
    private val readInput: () -> Unit = { read() }
    private val postedUpdate = Runnable {
        updatePosted = false
        update()
    }
    private val frameCallback = Choreographer.FrameCallback { onFrame(it) }

    private fun updateLater() {
        if (updatePosted) return
        updatePosted = true
        mainHandler.post(postedUpdate)
    }

    /** Runs when the panel, a page or a place changed, not for each frame of the animation. */
    private fun update() {
        if (items.isEmpty()) return
        observer.observeReads(this, changed, readInput)
        show()
    }

    private fun read() {
        val expansion = panel.expansion()
        val closed = expansion <= 0f
        val fullyExpanded = expansion >= 1f
        val swiping = panel.swiping()
        val interacting = panel.interacting
        val showing = panel.showing
        val visible = panel.visible()
        val fromLeft = panel.fromLeft
        val gestureFromLeft = panel.gestureFromLeft()
        val sequence = panel.resetSequence()
        val bounds = panel.bounds
        val viewport = panel.viewportSize()
        val width = if (viewport.width > 0f) viewport.width else bounds.width
        val height = if (viewport.height > 0f) viewport.height else bounds.height
        closedOrClosing = !showing || closed || !visible

        for (index in items.indices) {
            val item = items[index]
            val canAnimate = item.canAnimate()
            item.place(bounds)
            val active = canAnimate && (!item.ready || item.withinViewport)
            val target =
                MiuiQsMotion.itemTarget(
                    closed, fullyExpanded, showing, active, canAnimate, swiping
                )
            val cycleChanged = item.sequence != sequence
            val left = if (cycleChanged) gestureFromLeft else fromLeft
            val cornerX = if (left) bounds.left else bounds.right
            val originY = item.originY()
            val spring = item.spring
            if (cycleChanged) {
                item.sequence = sequence
                if (!interacting && !swiping && canAnimate) spring.snapTo(0f)
            }
            if (closed || swiping || !active) {
                spring.snapTo(target)
            } else if (interacting || !item.ready) {
                spring.pause()
            } else if (if (spring.moving) spring.target != target else !spring.isAt(target)) {
                spring.animateTo(
                    target,
                    MiuiQsMotion.distance(
                        item.center.x, item.center.y, cornerX, originY, width, height
                    ),
                )
            }
            item.setCorner(cornerX, originY, holdExpanded = swiping || !active)
        }
    }

    /** Tells the layers which pages changed, and keeps going while something moves. */
    private fun show() {
        var moving = false
        for (index in items.indices) {
            val item = items[index]
            if (item.spring.moving) moving = true
            if (item.hasMoved()) item.geometry.motionChanged = true
        }
        if (moving != running) {
            running = moving
            for (index in items.indices) items[index].geometry.motionChanged = true
        }
        for (index in items.indices) {
            val geometry = items[index].geometry
            if (geometry.motionChanged) {
                geometry.motionChanged = false
                geometry.motionFrame++
            }
        }
        shut = closedOrClosing
        if (moving && !frameRequested) {
            frameRequested = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun onFrame(nanos: Long) {
        frameRequested = false
        if (!running) return
        val seconds =
            if (lastFrameNanos == 0L) FIRST_FRAME_SECONDS
            else ((nanos - lastFrameNanos) / 1e9f).coerceIn(0f, MAX_FRAME_SECONDS)
        for (index in items.indices) items[index].spring.step(seconds)
        show()
        lastFrameNanos = nanos
    }

    /** One tile or header button, and the block of its layer. */
    inner class Item(
        val geometry: MiuiQsGridGeometry,
        private val itemId: String,
        canAnimate: () -> Boolean,
        rowTranslationX: () -> Float,
        rowTranslationY: () -> Float,
        originY: () -> Float,
    ) : RememberObserver {
        var canAnimate = canAnimate
            private set

        var originY = originY
            private set

        private var rowTranslationX = rowTranslationX
        private var rowTranslationY = rowTranslationY

        val spring = MiuiQsElementSpring()
        var sequence = 0
        var ready = false
            private set

        var withinViewport = false
            private set

        var center = Offset.Zero
            private set

        private var cornerX = 0f
        private var cornerY = 0f
        private var holdExpanded = false
        private var startsShown = false
        private var shownAppearance = Float.NaN
        private var shownHorizontal = Float.NaN
        private var shownVertical = Float.NaN

        val layerBlock: GraphicsLayerScope.() -> Unit = { transform(this) }

        fun update(
            canAnimate: () -> Boolean,
            rowTranslationX: () -> Float,
            rowTranslationY: () -> Float,
            originY: () -> Float,
        ) {
            if (
                this.canAnimate === canAnimate && this.rowTranslationX === rowTranslationX &&
                    this.rowTranslationY === rowTranslationY && this.originY === originY
            ) return
            this.canAnimate = canAnimate
            this.rowTranslationX = rowTranslationX
            this.rowTranslationY = rowTranslationY
            this.originY = originY
            geometry.motionChanged = true
            updateLater()
        }

        fun place(bounds: Rect) {
            val item = geometry.itemBounds[itemId]
            val origin = geometry.origin
            val isReady =
                geometry.placed && item != null && item.width > 0f && item.height > 0f &&
                    bounds.width > 0f && bounds.height > 0f
            val isWithin =
                item != null &&
                    origin.x + item.left < bounds.right && origin.x + item.right > bounds.left &&
                    origin.y + item.top < bounds.bottom && origin.y + item.bottom > bounds.top
            val place = origin + (item?.center ?: Offset.Zero)
            if (ready == isReady && withinViewport == isWithin && center == place) return
            ready = isReady
            withinViewport = isWithin
            center = place
            geometry.motionChanged = true
        }

        fun setCorner(x: Float, y: Float, holdExpanded: Boolean) {
            if (cornerX == x && cornerY == y && this.holdExpanded == holdExpanded) return
            cornerX = x
            cornerY = y
            this.holdExpanded = holdExpanded
            geometry.motionChanged = true
        }

        /** Whether the layer has to be placed again. */
        fun hasMoved(): Boolean {
            if (
                spring.appearance == shownAppearance && spring.horizontal == shownHorizontal &&
                    spring.vertical == shownVertical
            ) return false
            shownAppearance = spring.appearance
            shownHorizontal = spring.horizontal
            shownVertical = spring.vertical
            return true
        }

        private fun transform(layer: GraphicsLayerScope) {
            // Read so that the layer is placed again after each step.
            geometry.motionFrame
            val hold = holdExpanded
            val scale = if (hold) 1f else MiuiQsMotion.scale(spring.appearance)
            layer.alpha =
                when {
                    ready && !withinViewport && running -> 0f
                    hold -> 1f
                    ready || startsShown -> MiuiQsMotion.clamp(spring.appearance)
                    else -> 0f
                }
            layer.scaleX = scale
            layer.scaleY = scale
            layer.translationX =
                (if (hold) 0f
                else MiuiQsMotion.translation(center.x, cornerX, spring.horizontal)) +
                    rowTranslationX()
            layer.translationY =
                (if (hold) 0f
                else MiuiQsMotion.translation(center.y, cornerY, spring.vertical)) +
                    rowTranslationY()
        }

        override fun onRemembered() {
            val expansion = panel.expansion()
            startsShown =
                expansion > 0f &&
                    (panel.interacting || panel.swiping() || !canAnimate() || expansion >= 1f)
            spring.snapTo(if (startsShown) 1f else 0f)
            sequence = panel.resetSequence()
            items.add(this)
            updateLater()
        }

        override fun onForgotten() {
            items.remove(this)
            if (items.isEmpty()) {
                observer.clear(this@MiuiQsSharedMotion)
                running = false
                shut = false
            } else {
                updateLater()
            }
        }

        override fun onAbandoned() {}
    }

    private companion object {
        const val FIRST_FRAME_SECONDS = 1f / 120f
        const val MAX_FRAME_SECONDS = 0.1f

        val mainHandler = Handler(Looper.getMainLooper())

        /** Does not wait for the next layout, so the animation starts without a late frame. */
        val inputHandler: Handler = Handler.createAsync(Looper.getMainLooper())

        /**
         * The callback must never run right away: Compose still walks through its own lists then,
         * and the values written by [update] would change them.
         */
        val observer: SnapshotStateObserver by lazy(LazyThreadSafetyMode.NONE) {
            SnapshotStateObserver { callback ->
                    inputHandler.postAtFrontOfQueue { callback() }
                }
                .also { it.start() }
        }
    }
}

/** The movement of one element with the springs of [MiuiQsMotion], in plain floats. */
internal class MiuiQsElementSpring {
    var appearance = 0f
        private set

    var horizontal = 0f
        private set

    var vertical = 0f
        private set

    var target = 0f
        private set

    var moving = false
        private set

    private var appearanceVelocity = 0f
    private var horizontalVelocity = 0f
    private var verticalVelocity = 0f
    private var delaySeconds = 0f
    private var appearanceStiffness = 0f
    private var appearanceDamping = 0f
    private var horizontalStiffness = 0f
    private var horizontalDamping = 0f
    private var verticalStiffness = 0f
    private var verticalDamping = 0f

    fun isAt(value: Float): Boolean =
        appearance == value && horizontal == value && vertical == value

    fun snapTo(value: Float) {
        appearance = value
        horizontal = value
        vertical = value
        target = value
        pause()
    }

    /** Stops where it is. */
    fun pause() {
        appearanceVelocity = 0f
        horizontalVelocity = 0f
        verticalVelocity = 0f
        moving = false
    }

    fun animateTo(value: Float, distance: Float) {
        val revealing = value == 1f
        delaySeconds =
            if (revealing && isAt(0f)) MiuiQsMotion.showDelayMillis(distance) / 1000f else 0f
        val appearanceSpring = MiuiQsMotion.appearanceSpring(distance, revealing)
        appearanceStiffness = appearanceSpring.stiffness
        appearanceDamping = damping(appearanceSpring)
        val horizontalSpring = MiuiQsMotion.horizontalSpring(distance)
        horizontalStiffness = horizontalSpring.stiffness
        horizontalDamping = damping(horizontalSpring)
        val verticalSpring = MiuiQsMotion.verticalSpring(distance)
        verticalStiffness = verticalSpring.stiffness
        verticalDamping = damping(verticalSpring)
        target = value
        moving = true
    }

    fun step(seconds: Float) {
        if (!moving) return
        var left = seconds
        if (delaySeconds > 0f) {
            delaySeconds -= left
            if (delaySeconds > 0f) return
            left = -delaySeconds
            delaySeconds = 0f
        }
        while (left > 0f) {
            val delta = minOf(left, STEP_SECONDS)
            left -= delta
            appearanceVelocity +=
                ((target - appearance) * appearanceStiffness -
                    appearanceVelocity * appearanceDamping) * delta
            appearance += appearanceVelocity * delta
            horizontalVelocity +=
                ((target - horizontal) * horizontalStiffness -
                    horizontalVelocity * horizontalDamping) * delta
            horizontal += horizontalVelocity * delta
            verticalVelocity +=
                ((target - vertical) * verticalStiffness - verticalVelocity * verticalDamping) *
                    delta
            vertical += verticalVelocity * delta
        }
        if (
            rests(appearance, appearanceVelocity) && rests(horizontal, horizontalVelocity) &&
                rests(vertical, verticalVelocity)
        ) snapTo(target)
    }

    private fun rests(value: Float, velocity: Float): Boolean =
        abs(target - value) < MiuiQsMotion.VISIBILITY_THRESHOLD &&
            abs(velocity) < REST_VELOCITY

    private fun damping(spring: MiuiQsMotion.SpringParameters): Float =
        2f * spring.dampingRatio * sqrt(spring.stiffness)

    private companion object {
        const val STEP_SECONDS = 1f / 960f
        const val REST_VELOCITY = 0.02f
    }
}
