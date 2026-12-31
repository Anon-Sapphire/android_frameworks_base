/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import com.android.compose.lifecycle.LaunchedEffectWithLifecycle
import com.android.systemui.qs.MiuiQsMotion
import com.android.systemui.util.InteractionBoost
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val MIUI_QS_BOOST_DURATION_MS = 750
private const val MIUI_QS_BOOST_REFRESH_MS = 500L

internal class MiuiQsMotionController {
    private val panels = mutableStateListOf<MiuiQsPanelMotion>()
    private var interacting = false
    val animationsRunning by derivedStateOf {
        panels.any { it.animationsRunning && !it.interacting }
    }

    fun registerPanel(motion: MiuiQsPanelMotion) {
        if (motion in panels) return
        panels.add(motion)
        if (interacting) motion.beginInteraction()
    }

    fun removePanel(motion: MiuiQsPanelMotion) {
        if (panels.remove(motion)) motion.endInteraction()
    }

    fun beginInteraction() {
        interacting = true
        panels.forEach { it.beginInteraction() }
    }

    fun endInteraction() {
        interacting = false
        panels.forEach { it.endInteraction() }
    }
}

internal val LocalMiuiQsMotionController = staticCompositionLocalOf<MiuiQsMotionController?> { null }

@Composable
internal fun MiuiQsAnimationBoost(controller: MiuiQsMotionController) {
    LaunchedEffectWithLifecycle(controller) {
        snapshotFlow { controller.animationsRunning }
            .collectLatest { running ->
                if (running) {
                    while (true) {
                        InteractionBoost.request(MIUI_QS_BOOST_DURATION_MS)
                        delay(MIUI_QS_BOOST_REFRESH_MS)
                    }
                }
            }
    }
}

internal class MiuiQsPanelMotion(
    val expansion: () -> Float,
    val visible: () -> Boolean,
    val swiping: () -> Boolean,
    val gestureFromLeft: () -> Boolean,
    val viewportSize: () -> Size,
    val resetSequence: () -> Int,
) {
    val initialResetSequence = resetSequence()
    var bounds by mutableStateOf(Rect.Zero)
    var headerY by mutableFloatStateOf(0f)
        private set
    var showing by mutableStateOf(visible() && expansion() >= 1f)
    var fromLeft by mutableStateOf(gestureFromLeft())
    private var interactionResetSequence by mutableStateOf<Int?>(null)
    val interacting: Boolean
        get() = interactionResetSequence == resetSequence()
    private val grids = mutableMapOf<MiuiQsGridGeometry, Pair<Int, Float>>()

    /** Moves the tiles and header buttons of this panel. */
    val elements = MiuiQsSharedMotion(this)
    val animationsRunning by derivedStateOf {
        elements.running && !swiping() && visible() && expansion() > 0f
    }

    /**
     * Whether the elements need room around them for their way to the corner. The room also stays
     * while the panel is closed, so the pages are not measured again when it starts to open.
     */
    val keepsEntranceRoom by derivedStateOf {
        !swiping() && (elements.shut || (elements.running && visible() && expansion() > 0f))
    }

    fun beginInteraction() {
        if (interacting || !visible() || expansion() <= 0f || swiping()) return
        interactionResetSequence = resetSequence()
    }

    fun endInteraction() {
        interactionResetSequence = null
    }

    fun updateBounds(value: Rect) {
        if (bounds == value) return
        bounds = value
        updateHeader()
    }

    fun updateGrid(geometry: MiuiQsGridGeometry, row: Int, origin: Offset) {
        val entry = row to origin.y
        if (geometry.placed && geometry.origin == origin && grids[geometry] == entry) return
        geometry.origin = origin
        geometry.placed = true
        grids[geometry] = entry
        updateHeader()
    }

    fun removeGrid(geometry: MiuiQsGridGeometry) {
        grids.remove(geometry)
        updateHeader()
    }

    private fun updateHeader() {
        headerY = grids.values.minByOrNull { it.first }?.second ?: bounds.top
    }
}

internal class MiuiQsGridGeometry {
    var origin by mutableStateOf(Offset.Zero)
    var placed by mutableStateOf(false)
    var itemBounds by mutableStateOf<Map<String, Rect>>(emptyMap())

    /** Changes when the elements of this grid have to be placed again. */
    var motionFrame by mutableIntStateOf(0)
    var motionChanged = false
}

private data class MiuiQsHeaderGeometryElement(
    val geometry: MiuiQsGridGeometry,
) : ModifierNodeElement<MiuiQsHeaderGeometryNode>() {
    override fun create() = MiuiQsHeaderGeometryNode(geometry)

    override fun update(node: MiuiQsHeaderGeometryNode) {
        node.updateGeometry(geometry)
    }
}

private class MiuiQsHeaderGeometryNode(
    private var geometry: MiuiQsGridGeometry,
) : Modifier.Node(), LayoutAwareModifierNode {
    private var lastSize = IntSize.Zero
    private var lastOrigin = Offset.Unspecified

    fun updateGeometry(value: MiuiQsGridGeometry) {
        if (geometry === value) return
        value.origin = geometry.origin
        value.itemBounds = geometry.itemBounds
        value.placed = geometry.placed
        clearGeometry()
        geometry = value
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        if (!coordinates.isAttached) {
            clearGeometry()
            return
        }
        val origin = coordinates.positionInRoot()
        val size = coordinates.size
        if (origin != lastOrigin) {
            lastOrigin = origin
            geometry.origin = origin
        }
        if (size != lastSize || geometry.itemBounds.isEmpty()) {
            lastSize = size
            geometry.itemBounds =
                mapOf(
                    "header" to
                        Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                )
        }
        if (!geometry.placed) {
            geometry.placed = true
        }
    }

    override fun onRemeasured(size: IntSize) {
        if (size.width <= 0 || size.height <= 0) {
            if (lastSize != IntSize.Zero || geometry.placed || geometry.itemBounds.isNotEmpty()) {
                lastSize = IntSize.Zero
                geometry.placed = false
                geometry.itemBounds = emptyMap()
            }
        } else if (size != lastSize) {
            lastSize = size
            geometry.itemBounds =
                mapOf(
                    "header" to
                        Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                )
        }
    }

    override fun onDetach() {
        clearGeometry()
    }

    private fun clearGeometry() {
        lastSize = IntSize.Zero
        lastOrigin = Offset.Unspecified
        geometry.placed = false
        geometry.itemBounds = emptyMap()
    }
}

internal val LocalMiuiQsHeaderMotion = staticCompositionLocalOf<MiuiQsPanelMotion?> { null }

internal fun Modifier.miuiQsMotionBounds(motion: MiuiQsPanelMotion?): Modifier =
    if (motion == null) this
    else onPlaced {
        if (!it.isAttached) return@onPlaced
        val origin = it.positionInRoot()
        motion.updateBounds(
            Rect(origin.x, origin.y, origin.x + it.size.width, origin.y + it.size.height)
        )
    }

private data class MiuiQsAppearanceInput(
    val expansion: Float,
    val visible: Boolean,
    val swiping: Boolean,
    val fromLeft: Boolean,
    val resetSequence: Int,
)

@Composable
internal fun rememberMiuiQsPanelMotion(
    expansion: () -> Float,
    visible: () -> Boolean,
    swiping: () -> Boolean,
    fromLeft: () -> Boolean,
    resetSequence: () -> Int = { 0 },
): MiuiQsPanelMotion {
    val currentExpansion by rememberUpdatedState(expansion)
    val currentVisible by rememberUpdatedState(visible)
    val currentSwiping by rememberUpdatedState(swiping)
    val currentFromLeft by rememberUpdatedState(fromLeft)
    val currentResetSequence by rememberUpdatedState(resetSequence)
    val view = LocalView.current
    val motion = remember(view) {
        MiuiQsPanelMotion(
            expansion = { currentExpansion() },
            visible = { currentVisible() },
            swiping = { currentSwiping() },
            gestureFromLeft = { currentFromLeft() },
            viewportSize = {
                val metrics = view.resources.displayMetrics
                Size(
                    (if (view.width > 0) view.width else metrics.widthPixels).toFloat(),
                    maxOf(view.height, metrics.heightPixels).toFloat(),
                )
            },
            resetSequence = { currentResetSequence() },
        )
    }
    val controller = LocalMiuiQsMotionController.current
    DisposableEffect(motion, controller) {
        controller?.registerPanel(motion)
        onDispose { controller?.removePanel(motion) }
    }
    LaunchedEffect(motion) {
        val appearance = MiuiQsMotion.Appearance()
        var lastResetSequence = motion.initialResetSequence
        snapshotFlow {
                MiuiQsAppearanceInput(
                    motion.expansion(), motion.visible(), motion.swiping(),
                    motion.gestureFromLeft(),
                    motion.resetSequence(),
                )
            }
            .collect { input ->
                if (input.resetSequence != lastResetSequence) {
                    appearance.update(0f, false, false)
                    motion.fromLeft = input.fromLeft
                    motion.showing = false
                    motion.endInteraction()
                    lastResetSequence = input.resetSequence
                }
                val showing =
                    appearance.update(
                        input.expansion, input.visible, input.swiping
                    )
                if (!showing || input.swiping) motion.endInteraction()
                if (input.expansion <= 0f || (showing && !motion.showing)) {
                    motion.fromLeft = input.fromLeft
                }
                motion.showing = showing
            }
    }
    return motion
}

@Composable
internal fun Modifier.miuiQsElementMotion(
    motion: MiuiQsPanelMotion,
    geometry: MiuiQsGridGeometry,
    itemId: String,
    canAnimate: () -> Boolean,
    rowTranslationX: () -> Float,
    rowTranslationY: () -> Float = { 0f },
    originY: () -> Float = { motion.headerY },
): Modifier {
    val item =
        remember(motion, geometry, itemId) {
            motion.elements.Item(
                geometry, itemId, canAnimate, rowTranslationX, rowTranslationY, originY
            )
        }
    SideEffect { item.update(canAnimate, rowTranslationX, rowTranslationY, originY) }
    return graphicsLayer(item.layerBlock)
}

@Composable
internal fun Modifier.miuiQsHeaderMotion(
    motion: MiuiQsPanelMotion? =
        LocalMiuiQsHeaderMotion.current ?: LocalLunarisQsElementMotion.current?.miuiAnimation,
): Modifier {
    if (motion == null) return this
    val geometry = remember(motion) { MiuiQsGridGeometry() }
    return then(MiuiQsHeaderGeometryElement(geometry))
        .then(
            Modifier.miuiQsElementMotion(
                motion = motion,
                geometry = geometry,
                itemId = "header",
                canAnimate = { true },
                rowTranslationX = { 0f },
                originY = { motion.bounds.top },
            )
        )
}
