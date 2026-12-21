/*
 * Copyright (C) 2026 The AxionOS Project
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

package com.android.systemui.qs.panels.ui.glass

import android.service.quicksettings.Tile.STATE_UNAVAILABLE
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.compose.modifiers.thenIf
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.composefragment.viewmodel.QSFragmentComposeViewModel
import com.android.systemui.qs.panels.ui.compose.AxGlassQsStatusRow
import com.android.systemui.qs.panels.ui.compose.AxHeaderButton
import com.android.systemui.qs.panels.ui.compose.AxTile
import com.android.systemui.qs.panels.ui.compose.AxTileListeningEffects
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.qsTouchBounds
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toolbar.ToolbarViewModel
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.qs.ui.composable.QuickSettingsTheme
import com.android.systemui.res.R
import com.android.systemui.statusbar.StatusBarState
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The iOS style control panel.
 *
 * The first page starts with a card of small switches and music on top, then two tiles and Focus next to the
 * brightness and volume sliders. The other tiles of the user follow in their own order. The second
 * page shows how the phone is doing. Holding something opens its sheet.
 */
@Composable
internal fun ContentScope.GlassQsPanel(
    viewModel: QSFragmentComposeViewModel,
    toolbarViewModel: ToolbarViewModel,
    mediaViewModel: AxMediaViewModel,
    brightnessSliderViewModel: BrightnessSliderViewModel,
    volumeSliderViewModel: AudioStreamSliderViewModel,
    volumeSliders: () -> List<Pair<Int, AudioStreamSliderViewModel>>,
    data: GlassQsData,
    cardTiles: List<String>?,
    onCardTilesChange: (List<String>) -> Unit,
    size: Float,
    progress: () -> Float,
    tracking: () -> Boolean,
    listening: () -> Boolean,
    scrollState: ScrollState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val scope = this
    val coroutineScope = rememberCoroutineScope()
    val motion =
        rememberGlassQsMotion(
            progress = progress,
            tracking = tracking,
            overPull = {
                if (viewModel.isEditing) 0f else viewModel.overScrollAmount.toFloat()
            },
        )
    val pager = remember(coroutineScope) { GlassQsPager(coroutineScope) }
    val sheets = remember(coroutineScope) { GlassQsSheetState(coroutineScope) }
    val picker = remember(coroutineScope) { GlassQsPickerState(coroutineScope) }
    val edit = remember { GlassQsEditState() }
    val editModeViewModel = viewModel.containerViewModel.editModeViewModel

    var fixedTiles by remember { mutableStateOf(emptyMap<String, TileViewModel>()) }
    val card = cardTiles ?: GlassQsTiles.DefaultCard
    LaunchedEffect(data, card) { fixedTiles = data.tiles.load(card) }
    val userTiles = viewModel.containerViewModel.tileGridViewModel.tileViewModels
    // A place that was emptied stays empty while the panel is edited.
    val cardSpecs: List<String?> = edit.card ?: card
    val cardPlaces =
        remember(cardSpecs, fixedTiles, userTiles) {
            List(GlassQsTiles.CARD_PLACES) { place ->
                cardSpecs.getOrNull(place)?.let { name ->
                    fixedTiles[name] ?: userTiles.find { it.spec.spec == name }
                }
            }
        }
    val fixedSpecs = remember(cardSpecs) { GlassQsTiles.fixedSpecs(cardSpecs.filterNotNull()) }
    val setCardPlace: (Int, String?) -> Unit = { place, name ->
        val places =
            List(GlassQsTiles.CARD_PLACES) { if (it == place) name else cardSpecs.getOrNull(it) }
        if (edit.active) edit.card = places
        onCardTilesChange(places.filterNotNull())
    }
    val order = edit.order
    val tiles =
        remember(userTiles, order, fixedSpecs) {
            val shown = userTiles.filter { it.spec.spec !in fixedSpecs }
            if (order == null) shown
            else shown.sortedBy { tile -> order.indexOf(tile.spec).let { if (it < 0) order.size else it } }
        }
    // Quick Settings has the new order now.
    LaunchedEffect(userTiles) { if (edit.dragged == null) edit.order = null }
    val listenedTiles = remember(tiles, fixedTiles) { tiles + fixedTiles.values }
    val canRemove = userTiles.size > integerResource(R.integer.quick_settings_min_num_tiles)

    ResetWhenClosed(progress, pager, sheets, picker, edit)
    BackHandler(enabled = picker.isOpen || sheets.isOpen || edit.active || pager.page != 0) {
        when {
            picker.isOpen -> picker.close()
            sheets.isOpen -> sheets.close()
            edit.active -> edit.finish()
            else -> pager.settle(0)
        }
    }

    val backdrop = rememberGlassQsBackdrop { scrollState.value }
    QuickSettingsTheme {
        CompositionLocalProvider(
            LocalGlassQsBackdrop provides backdrop,
            LocalGlassQsSheets provides sheets,
        ) {
            BoxWithConstraints(modifier.fillMaxSize()) {
                val panelWidth = maxWidth
                val panelWidthPx = constraints.maxWidth
                val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
                val configuration = LocalConfiguration.current
                val landscape = configuration.screenWidthDp > configuration.screenHeightDp
                val grid =
                    remember(panelWidth, topPadding, mirrored, landscape, size) {
                        GlassQsGrid(panelWidth, topPadding, mirrored, landscape, size)
                    }
                val density = LocalDensity.current
                val openSheet: (GlassQsSheet, GlassQsCell) -> Unit = { sheet, place ->
                    if (!edit.active) {
                        val locked = viewModel.statusBarState != StatusBarState.SHADE
                        data.lists.runUnlocked(locked && sheet.needsUnlock) {
                            sheets.open(sheet, grid.bounds(place, density, scrollState.value), place)
                        }
                    }
                }
                val openPicker: (Int?) -> Unit = { place ->
                    val locked = viewModel.statusBarState != StatusBarState.SHADE
                    data.lists.runUnlocked(locked) { picker.open(place) }
                }
                val shownTiles = tiles.size + if (edit.active) 1 else 0
                val rows = maxOf(grid.tileRows(shownTiles), grid.statsRows)
                val contentHeight = grid.bottom(rows) + DotsHeight
                val pickerHeight = maxHeight * if (landscape) 0.7f else 0.5f
                val addsBelow = picker.visible && picker.slot == null
                if (addsBelow) {
                    // Keeps the place of the next tile in view, above the list.
                    val limit =
                        with(density) {
                            if (picker.isOpen) {
                                val end = grid.bottom(grid.tileRows(shownTiles)) + 14.dp
                                (end - (maxHeight - pickerHeight)).roundToPx()
                            } else {
                                (contentHeight - maxHeight).roundToPx()
                            }
                        }
                    val isOpen = picker.isOpen
                    LaunchedEffect(isOpen, limit) {
                        val end = limit.coerceAtLeast(0)
                        scrollState.animateScrollTo(
                            if (isOpen) end else minOf(scrollState.value, end),
                            spring(1f, SCROLL_STIFFNESS),
                        )
                    }
                }

                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            // Only what was held swings past its place.
                            val covered = sheets.progress.coerceAtLeast(0f)
                            alpha = (1f - covered * 1.25f).coerceIn(0f, 1f)
                            scaleX = 1f - 0.07f * covered
                            scaleY = 1f - 0.07f * covered
                        }
                        .qsTouchBounds()
                        .pageSwipe(pager, panelWidthPx, mirrored, enabled = !edit.active)
                        .thenIf(!edit.active) { Modifier.nestedScroll(motion) }
                        .verticalScroll(scrollState, overscrollEffect = null)
                ) {
                    Spacer(
                        Modifier.fillMaxWidth()
                            .height(contentHeight + if (addsBelow) pickerHeight else 0.dp)
                    )
                    // These buttons have no backdrop that draws their edge.
                    CompositionLocalProvider(
                        LocalLunarisQsRim provides LocalGlassQsLook.current.sheetRim
                    ) {
                        GlassQsTopRow(
                            toolbarViewModel,
                            editing = edit.active,
                            onEdit = {
                                val locked = viewModel.statusBarState != StatusBarState.SHADE
                                data.lists.runUnlocked(locked) {
                                    pager.settle(0)
                                    if (edit.active) {
                                        edit.finish()
                                        picker.close()
                                    } else {
                                        edit.active = true
                                    }
                                }
                            },
                            modifier =
                                Modifier.glassPlace(
                                    grid,
                                    motion,
                                    grid.contentStart,
                                    grid.topPadding,
                                    grid.contentWidth,
                                    GlassQsGrid.TopRowHeight,
                                    moves = false,
                                ),
                        )
                    }
                    if (!landscape) {
                        GlassQsIsland(
                            mediaViewModel,
                            Modifier.glassPlace(
                                grid,
                                motion,
                                grid.islandStart,
                                grid.islandTop,
                                GlassQsGrid.IslandWidth,
                                GlassQsGrid.IslandHeight,
                                moves = false,
                            ),
                        )
                    }
                    AxGlassQsStatusRow(
                        viewModel = viewModel.containerViewModel.shadeHeaderViewModel,
                        modifier =
                            Modifier.glassPlace(
                                grid,
                                motion,
                                grid.contentStart + grid.statusInset,
                                grid.statusTop,
                                grid.contentWidth - grid.statusInset * 2,
                                GlassQsGrid.StatusRowHeight,
                            ),
                    )
                    GlassQsPage(index = 0, pager = pager, mirrored = mirrored, height = contentHeight) {
                        scope.GlassQsConnectionsCard(
                            places = cardPlaces,
                            scale = grid.scale,
                            editing = edit.active,
                            listening = listening,
                            onOpen = { openSheet(it, grid.connections) },
                            onAdd = { openPicker(it) },
                            onRemove = { setCardPlace(it, null) },
                            modifier = Modifier.glassCell(grid, motion, grid.connections),
                        )
                        GlassQsMediaCard(
                            viewModel = mediaViewModel,
                            scale = grid.scale,
                            visible = { listening() && pager.position < 1f && !sheets.isOpen },
                            onOpenOutputs = { openSheet(GlassQsSheet.OUTPUT, grid.media) },
                            modifier = Modifier.glassCell(grid, motion, grid.media),
                        )
                        tiles.forEachIndexed { index, tile ->
                            key(tile.spec.spec) {
                                scope.GlassQsUserTile(
                                    tile = tile,
                                    index = index,
                                    tiles = tiles,
                                    grid = grid,
                                    motion = motion,
                                    edit = edit,
                                    canRemove = canRemove,
                                    listening = listening,
                                    onOpen = { openSheet(it, grid.tile(index)) },
                                    onRemove = { editModeViewModel.removeTile(tile.spec) },
                                    onReordered = {
                                        editModeViewModel.setTiles(
                                            mergeOrder(userTiles, it, fixedSpecs)
                                        )
                                    },
                                )
                            }
                        }
                        if (edit.active) {
                            val place = grid.tile(tiles.size)
                            AddTileButton(
                                onClick = { openPicker(null) },
                                modifier = Modifier.glassCell(grid, motion, place),
                            )
                        }
                        fixedTiles[GlassQsTiles.FOCUS]?.let { tile ->
                            GlassQsFocusTile(
                                tile,
                                scale = grid.scale,
                                onOpenModes = { openSheet(GlassQsSheet.FOCUS, grid.focus) },
                                modifier = Modifier.glassCell(grid, motion, grid.focus),
                            )
                        }
                        GlassQsBrightnessSlider(
                            brightnessSliderViewModel,
                            Modifier.glassCell(grid, motion, grid.brightness, shape = null),
                            backdrop = Modifier.glassBackdrop(grid, grid.brightness),
                            onLongPress = { openSheet(GlassQsSheet.BRIGHTNESS, grid.brightness) },
                        )
                        GlassQsVolumeSlider(
                            volumeSliderViewModel,
                            Modifier.glassCell(grid, motion, grid.volume, shape = null),
                            backdrop = Modifier.glassBackdrop(grid, grid.volume),
                            onLongPress = { openSheet(GlassQsSheet.VOLUME, grid.volume) },
                        )
                    }
                    if (rememberSecondPageReady(progress, pager)) {
                        GlassQsPage(
                            index = 1,
                            pager = pager,
                            mirrored = mirrored,
                            height = contentHeight,
                        ) {
                            GlassQsStatsPage(
                                stats = data.stats,
                                grid = grid,
                                motion = motion,
                                visible = { pager.position > 0f && listening() },
                                onScreen = { pager.position > 0f },
                                onOpenBattery = { openSheet(GlassQsSheet.BATTERY, grid.battery) },
                            )
                        }
                    }
                    PageDots(
                        pager,
                        Modifier.glassPlace(
                            grid,
                            motion,
                            grid.contentStart + (grid.contentWidth - DotsWidth) / 2,
                            contentHeight - DotsHeight,
                            DotsWidth,
                            DotsHeight,
                        ),
                    )
                }
                scope.GlassQsSheetHost(
                    state = sheets,
                    data = data,
                    brightnessSliderViewModel = brightnessSliderViewModel,
                    volumeSliders = volumeSliders,
                    connections = cardPlaces.filterNotNull(),
                    listening = listening,
                    modifier = Modifier.graphicsLayer { alpha = motion.tailAlpha() },
                )
                val placeInCard = picker.slot
                val hidden =
                    remember(fixedSpecs, userTiles, placeInCard) {
                        // A tile from below can move up into the first card.
                        if (placeInCard != null) fixedSpecs
                        else fixedSpecs + userTiles.map { it.spec.spec }
                    }
                GlassQsPicker(
                    state = picker,
                    lists = data.lists,
                    hidden = hidden,
                    height = pickerHeight,
                    onAdd = { spec, place ->
                        if (place == null) {
                            editModeViewModel.addTile(spec)
                        } else if (picker.isOpen) {
                            // Tiles of other apps only work as part of the user's tiles.
                            if (
                                spec is TileSpec.CustomTileSpec && userTiles.none { it.spec == spec }
                            ) {
                                editModeViewModel.addTile(spec)
                            }
                            setCardPlace(place, spec.spec)
                            picker.close()
                        }
                    },
                    modifier = Modifier.graphicsLayer { alpha = motion.tailAlpha() },
                )
            }
        }
    }
    AxTileListeningEffects(visibleTiles = listenedTiles, enabled = true, listening = listening)
}

/** Lists that name networks, devices or modes stay behind the lock screen. */
private val GlassQsSheet.needsUnlock: Boolean
    get() =
        when (this) {
            GlassQsSheet.CONNECTIONS,
            GlassQsSheet.BRIGHTNESS,
            GlassQsSheet.VOLUME,
            GlassQsSheet.FLASHLIGHT -> false
            else -> true
        }

/** The panel always opens on its first page, with nothing on top. */
@Composable
private fun ResetWhenClosed(
    progress: () -> Float,
    pager: GlassQsPager,
    sheets: GlassQsSheetState,
    picker: GlassQsPickerState,
    edit: GlassQsEditState,
) {
    val currentProgress by rememberUpdatedState(progress)
    LaunchedEffect(pager, sheets, picker, edit) {
        snapshotFlow { currentProgress() < CLOSING_PROGRESS }
            .collect { closing ->
                if (closing) {
                    sheets.close()
                    picker.close()
                    edit.finish()
                }
            }
    }
    LaunchedEffect(pager) {
        snapshotFlow { currentProgress() <= 0f }.collect { closed -> if (closed) pager.reset() }
    }
}

/**
 * The second page is built once the panel rests, so that it costs neither the opening animation nor
 * the first swipe a frame.
 */
@Composable
private fun rememberSecondPageReady(progress: () -> Float, pager: GlassQsPager): Boolean {
    val currentProgress by rememberUpdatedState(progress)
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { currentProgress() >= 1f }.first { it }
        delay(SECOND_PAGE_DELAY_MS)
        ready = true
    }
    val moved by remember(pager) { derivedStateOf { pager.position != 0f } }
    return ready || moved
}

@Composable
private fun GlassQsPage(
    index: Int,
    pager: GlassQsPager,
    mirrored: Boolean,
    height: Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().height(height).graphicsLayer {
            val offset = index - pager.position
            translationX = offset * size.width * if (mirrored) -1f else 1f
            alpha = if (abs(offset) >= 1f) 0f else 1f
        },
        content = content,
    )
}

/** Battery, memory, network, app volume, refresh rate and processor. */
@Composable
private fun GlassQsStatsPage(
    stats: GlassQsStats,
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    visible: () -> Boolean,
    onScreen: () -> Boolean,
    onOpenBattery: () -> Unit,
) {
    var info by remember { mutableStateOf(GlassQsInfo()) }
    val currentVisible by rememberUpdatedState(visible)
    val shown by remember { derivedStateOf { currentVisible() } }
    LaunchedEffect(stats, shown) { if (shown) stats.info.collect { info = it } }
    GlassQsBatteryCard(
        info,
        scale = grid.scale,
        onClick = onOpenBattery,
        modifier = Modifier.glassCell(grid, motion, grid.battery, WideShape, onScreen),
    )
    GlassQsStatCard(
        title = stringResource(R.string.glass_qs_memory),
        value = info.memory,
        scale = grid.scale,
        fraction = { info.memoryFraction },
        modifier = Modifier.glassCell(grid, motion, grid.memory, StatShape, onScreen),
    )
    GlassQsStatCard(
        title = stringResource(R.string.glass_qs_internet),
        value = info.speed,
        detail = info.dataToday,
        scale = grid.scale,
        modifier = Modifier.glassCell(grid, motion, grid.internet, StatShape, onScreen),
    )
    GlassQsAppVolumeCard(
        apps = info.apps,
        scale = grid.scale,
        onVolumeChange = stats::setAppVolume,
        modifier = Modifier.glassCell(grid, motion, grid.apps, WideShape, onScreen),
    )
    GlassQsStatCard(
        title = stringResource(R.string.glass_qs_refresh_rate),
        value = info.refreshRate,
        detail = info.refreshMode,
        scale = grid.scale,
        modifier = Modifier.glassCell(grid, motion, grid.refreshRate, StatShape, onScreen),
    )
    GlassQsStatCard(
        title = stringResource(R.string.glass_qs_processor),
        value = info.processor,
        detail = info.processorState,
        scale = grid.scale,
        modifier = Modifier.glassCell(grid, motion, grid.processor, StatShape, onScreen),
    )
}

/** Moves between the two pages. [position] goes from 0 to 1. */
@Stable
private class GlassQsPager(private val scope: CoroutineScope) {
    var position by mutableFloatStateOf(0f)
        private set

    var page by mutableIntStateOf(0)
        private set

    private var job: Job? = null

    fun drag(pages: Float) {
        job?.cancel()
        position = (position + pages).coerceIn(-RUBBER_BAND, 1f + RUBBER_BAND)
    }

    fun settle(target: Int, velocity: Float = 0f) {
        page = target
        job?.cancel()
        if (position == target.toFloat()) return
        job =
            scope.launch {
                animate(
                    initialValue = position,
                    targetValue = target.toFloat(),
                    initialVelocity = velocity,
                    animationSpec = spring(PAGE_DAMPING, PAGE_STIFFNESS),
                ) { value, _ ->
                    position = value
                }
            }
    }

    fun reset() {
        job?.cancel()
        page = 0
        position = 0f
    }

    private companion object {
        const val RUBBER_BAND = 0.12f
        const val PAGE_DAMPING = 0.84f
        const val PAGE_STIFFNESS = 260f
    }
}

@Composable
private fun Modifier.pageSwipe(
    pager: GlassQsPager,
    width: Int,
    mirrored: Boolean,
    enabled: Boolean,
): Modifier {
    val view = LocalView.current
    val density = LocalDensity.current
    val pageWidth = width.coerceAtLeast(1).toFloat()
    val state = rememberDraggableState { delta -> pager.drag(-delta / pageWidth) }
    return draggable(
        state = state,
        orientation = Orientation.Horizontal,
        enabled = enabled,
        reverseDirection = mirrored,
        // The shade must not take the swipe over when the finger also moves up or down.
        onDragStarted = { view.parent?.requestDisallowInterceptTouchEvent(true) },
        onDragStopped = { velocity ->
            view.parent?.requestDisallowInterceptTouchEvent(false)
            val moved = pager.position - pager.page
            val threshold = with(density) { PageSwipeDistance.toPx() } / pageWidth
            val fling = with(density) { PageFlingVelocity.toPx() }
            val target =
                when {
                    velocity < -fling -> 1
                    velocity > fling -> 0
                    moved > threshold -> 1
                    moved < -threshold -> 0
                    else -> pager.page
                }
            pager.settle(target, -velocity / pageWidth)
        },
    )
}

/** Two dots. The one of the current page is wider. */
@Composable
private fun PageDots(pager: GlassQsPager, modifier: Modifier) {
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    Spacer(
        modifier.drawBehind {
            val shift = pager.position.coerceIn(0f, 1f)
            val active = if (mirrored) 1f - shift else shift
            val dot = DotSize.toPx()
            val growth = DotLength.toPx() - dot
            val left = dot + growth * (1f - active)
            val right = dot + growth * active
            val top = (size.height - dot) / 2f
            val start = (size.width - left - dot - right) / 2f
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(start, top),
                size = Size(left, dot),
                cornerRadius = CornerRadius(dot / 2f),
                alpha = 0.4f + 0.6f * (1f - active),
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(start + left + dot, top),
                size = Size(right, dot),
                cornerRadius = CornerRadius(dot / 2f),
                alpha = 0.4f + 0.6f * active,
            )
        }
    )
}

/** Moving and removing tiles in place. */
@Stable
private class GlassQsEditState {
    var active by mutableStateOf(false)

    /** The places of the first card, once one was changed. Null is an empty place. */
    var card by mutableStateOf<List<String?>?>(null)

    /** The order that the finger made, until Quick Settings has taken it over. */
    var order by mutableStateOf<List<TileSpec>?>(null)

    var dragged by mutableStateOf<TileSpec?>(null)

    /** Top start corner of the dragged tile, in pixels. */
    var position by mutableStateOf(Offset.Zero)

    fun finish() {
        active = false
        card = null
    }
}

/** Keeps the tiles with a fixed place where they are in the list and reorders the others. */
private fun mergeOrder(
    all: List<TileViewModel>,
    order: List<TileSpec>,
    fixed: Set<String>,
): List<TileSpec> {
    val next = order.iterator()
    return all.map { tile ->
        if (tile.spec.spec in fixed || !next.hasNext()) tile.spec else next.next()
    }
}

/** A round tile with only an icon. The long name is read by TalkBack. */
@Composable
private fun ContentScope.GlassQsUserTile(
    tile: TileViewModel,
    index: Int,
    tiles: List<TileViewModel>,
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    edit: GlassQsEditState,
    canRemove: Boolean,
    listening: () -> Boolean,
    onOpen: (GlassQsSheet) -> Unit,
    onRemove: () -> Unit,
    onReordered: (List<TileSpec>) -> Unit,
) {
    val scope = this
    val spec = tile.spec
    val sheet =
        when (spec.spec) {
            GlassQsTiles.FLASHLIGHT -> GlassQsSheet.FLASHLIGHT
            GlassQsTiles.BATTERY_SAVER -> GlassQsSheet.BATTERY
            else -> null
        }
    Box(
        Modifier.zIndex(if (edit.dragged == spec) 1f else 0f).glassMovingCell(
            grid,
            motion,
            grid.tile(index),
        ) {
            if (edit.dragged == spec) edit.position else null
        }
    ) {
        val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
        // The tile itself draws only a faint icon then.
        if (state.state == STATE_UNAVAILABLE) Spacer(Modifier.matchParentSize().glassSurface())
        GlassActiveFill(LocalGlassQsLook.current.tile(spec.spec)) {
            scope.AxTile(
                tile = tile,
                iconOnly = true,
                squishiness = { 1f },
                coroutineScope = rememberCoroutineScope(),
                bounceableInfo = null,
                interactionSource = null,
                modifier = Modifier.fillMaxSize(),
                isVisible = listening,
                detailsViewModel = null,
                fillHeight = true,
                compactIconSize = TileIconSize * grid.scale,
                onLongClickOverride = sheet?.let { { onOpen(it) } },
            )
        }
        if (edit.active) {
            EditOverlay(
                label = tile.currentState.label?.toString().orEmpty(),
                spec = spec,
                index = index,
                specs = tiles.map { it.spec },
                grid = grid,
                edit = edit,
                canRemove = canRemove,
                onRemove = onRemove,
                onReordered = onReordered,
            )
        }
    }
}

/** Takes the touches of a tile: a tap removes it, a drag moves it. */
@Composable
private fun BoxScope.EditOverlay(
    label: String,
    spec: TileSpec,
    index: Int,
    specs: List<TileSpec>,
    grid: GlassQsGrid,
    edit: GlassQsEditState,
    canRemove: Boolean,
    onRemove: () -> Unit,
    onReordered: (List<TileSpec>) -> Unit,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val currentIndex by rememberUpdatedState(index)
    val currentSpecs by rememberUpdatedState(specs)
    val currentCanRemove by rememberUpdatedState(canRemove)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReordered by rememberUpdatedState(onReordered)
    val removeLabel = stringResource(R.string.glass_qs_remove_tile, label)
    Box(
        Modifier.matchParentSize()
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = removeLabel
                onClick {
                    if (currentCanRemove) currentOnRemove()
                    currentCanRemove
                }
            }
            .pointerInput(view) {
                // Moving a tile up must not close the shade.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            .pointerInput(spec) { detectTapGestures { if (currentCanRemove) currentOnRemove() } }
            .pointerInput(spec, grid) {
                detectDragGestures(
                    onDragStart = {
                        edit.position = grid.tilePosition(currentIndex, density)
                        edit.dragged = spec
                    },
                    onDragEnd = {
                        edit.dragged = null
                        edit.order?.let { currentOnReordered(it) }
                    },
                    onDragCancel = {
                        edit.dragged = null
                        edit.order = null
                    },
                ) { change, amount ->
                    change.consume()
                    edit.position += Offset(if (grid.mirrored) -amount.x else amount.x, amount.y)
                    val target =
                        with(density) {
                            val half = grid.length(1) / 2
                            grid.nearestTile(
                                edit.position.x.toDp() + half,
                                edit.position.y.toDp() + half,
                                currentSpecs.size,
                            )
                        }
                    if (target != currentIndex) {
                        val moved = currentSpecs.toMutableList()
                        moved.remove(spec)
                        moved.add(target.coerceAtMost(moved.size), spec)
                        edit.order = moved
                    }
                }
            }
    ) {
        if (canRemove) {
            Box(
                Modifier.align(Alignment.TopStart)
                    .size(24.dp)
                    .background(RemoveBadgeColor, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Spacer(
                    Modifier.size(width = 11.dp, height = 2.5.dp)
                        .background(Color.White, CircleShape)
                )
            }
        }
    }
}

private fun GlassQsGrid.tilePosition(index: Int, density: Density): Offset {
    val place = tile(index)
    return with(density) { Offset(start(place.column).toPx(), top(place.row).toPx()) }
}

@Composable
private fun AddTileButton(onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier
            .glassSurface()
            .clip(GlassShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = stringResource(R.string.glass_qs_add_tile),
            tint = Color.White,
            modifier = Modifier.size(30.dp),
        )
    }
}

/**
 * Edit on the left, power on the right. Holding edit opens the full editor, holding power opens
 * Settings.
 */
@Composable
private fun GlassQsTopRow(
    viewModel: ToolbarViewModel,
    editing: Boolean,
    onEdit: () -> Unit,
    modifier: Modifier,
) {
    val editViewModel =
        rememberViewModel("GlassQsTopRow") { viewModel.editModeButtonViewModelFactory.create() }
    Row(
        modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (editing) {
            Box(
                Modifier.height(GlassQsGrid.TopRowHeight)
                    .background(glassAccent(), DoneShape)
                    .clip(DoneShape)
                    .clickable(role = Role.Button, onClick = onEdit)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassText(
                    stringResource(R.string.glass_qs_edit_done),
                    15f,
                    FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        } else if (editViewModel.isEditButtonVisible) {
            AxHeaderButton(
                onClick = { onEdit() },
                onLongClick = { editViewModel.onButtonClick() },
                buttonSize = TopButtonSize,
                minimumInteractiveSize = GlassQsGrid.TopRowHeight,
                containerColor = Color.Transparent,
                modifier = Modifier.sysuiResTag("qs_edit_mode_button"),
            ) { tint ->
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.accessibility_quick_settings_edit),
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Spacer(Modifier.size(GlassQsGrid.TopRowHeight))
        }
        AxHeaderButton(
            onClick = viewModel.powerButtonViewModel.onClick,
            onLongClick = { expandable ->
                viewModel.settingsButtonViewModel?.onClick?.invoke(expandable)
            },
            buttonSize = TopButtonSize,
            minimumInteractiveSize = GlassQsGrid.TopRowHeight,
            containerColor = Color.Transparent,
            modifier = Modifier.sysuiResTag("pm_lite"),
        ) { tint ->
            SystemUiIcon(
                icon = viewModel.powerButtonViewModel.icon,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private const val CLOSING_PROGRESS = 0.98f
private const val SECOND_PAGE_DELAY_MS = 400L
private val TileIconSize = 41.dp
private val TopButtonSize = 32.dp
private val PageSwipeDistance = 60.dp
private val PageFlingVelocity = 500.dp
private val DotsHeight = 31.dp
private val DotsWidth = 60.dp
private val DotSize = 7.dp
private val DotLength = 20.dp
private val DoneShape = RoundedCornerShape(20.dp)
private const val SCROLL_STIFFNESS = 260f
