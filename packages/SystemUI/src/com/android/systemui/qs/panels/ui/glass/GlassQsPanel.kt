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

import android.content.Context
import android.service.quicksettings.Tile.STATE_ACTIVE
import android.service.quicksettings.Tile.STATE_UNAVAILABLE
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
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
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.composefragment.viewmodel.QSFragmentComposeViewModel
import com.android.systemui.qs.panels.ui.compose.AxGlassQsStatusRow
import com.android.systemui.qs.panels.ui.compose.AxHeaderButton
import com.android.systemui.qs.panels.ui.compose.AxTile
import com.android.systemui.qs.panels.ui.compose.AxTileColorsDefaults
import com.android.systemui.qs.panels.ui.compose.AxTileListeningEffects
import com.android.systemui.qs.panels.ui.compose.LocalAxTileIconOverride
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.getAxTileIcon
import com.android.systemui.qs.panels.ui.compose.infinitegrid.SmallTileContent
import com.android.systemui.qs.panels.ui.compose.qsTouchBounds
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toIconProvider
import com.android.systemui.qs.panels.ui.viewmodel.toUiState
import com.android.systemui.qs.panels.ui.viewmodel.toolbar.ToolbarViewModel
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.qs.ui.composable.QuickSettingsTheme
import com.android.systemui.res.R
import com.android.systemui.statusbar.StatusBarState
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * The iOS style control panel.
 *
 * The first page starts with a card of small switches and music on top, then two tiles and Focus next to the
 * brightness and volume sliders. The other tiles of the user follow in their own order. Below lie
 * two more pages, like in the Control Center of iOS: the music that plays, large, and everything
 * that connects. Icons on the right edge show the page and go to one with a tap. Holding something
 * opens its sheet.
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
    tileSizes: String,
    onTileSizesChange: (String) -> Unit,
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
    var connectivityTiles by remember { mutableStateOf(emptyList<TileViewModel>()) }
    LaunchedEffect(data) {
        val loaded = data.tiles.load(GlassQsConnectivitySpecs)
        connectivityTiles = GlassQsConnectivitySpecs.mapNotNull { loaded[it] }
    }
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
    val savedSizes = remember(tileSizes) { GlassQsTileSize.parse(tileSizes) }
    // The setting has the new sizes now.
    LaunchedEffect(savedSizes) {
        if (edit.resized == null && edit.sizes == savedSizes) edit.sizes = null
    }
    val sizes = edit.sizes ?: savedSizes
    val sizeOf: (TileSpec) -> GlassQsTileSize = { sizes[it.spec] ?: GlassQsTileSize.SMALL }
    val tileSizeList = remember(tiles, sizes) { tiles.map { sizeOf(it.spec) } }
    val resize: (TileSpec, GlassQsTileSize) -> Unit = { spec, next ->
        val current = edit.sizes ?: savedSizes
        edit.sizes =
            if (next == GlassQsTileSize.SMALL) current - spec.spec else current + (spec.spec to next)
    }
    val saveSizes: () -> Unit = {
        // Tiles that were taken out are forgotten.
        val kept =
            (edit.sizes ?: savedSizes).filterKeys { name ->
                userTiles.any { it.spec.spec == name }
            }
        edit.sizes = if (kept == savedSizes) null else kept
        onTileSizesChange(GlassQsTileSize.format(kept))
    }
    val listenedTiles =
        remember(tiles, fixedTiles, connectivityTiles) {
            (tiles + fixedTiles.values + connectivityTiles).distinct()
        }
    val canRemove = userTiles.size > integerResource(R.integer.quick_settings_min_num_tiles)

    ResetWhenClosed(progress, pager, sheets, picker, edit)
    // The shade asks this whether a swipe up shows the next page or closes the panel.
    DisposableEffect(pager) {
        GlassQsPages.active = true
        onDispose {
            GlassQsPages.active = false
            pager.reset()
        }
    }
    LaunchedEffect(motion, pager, sheets) {
        snapshotFlow { pager.isBetweenPages || sheets.progress != 0f }
            .collectLatest { moves ->
                if (!moves) delay(CONTENT_REST_MS)
                motion.contentMoves = moves
            }
    }
    // Every page but the first starts at the top of the panel, with the date and the buttons.
    LaunchedEffect(pager.page) {
        if (pager.page > 0) scrollState.animateScrollTo(0, spring(1f, SCROLL_STIFFNESS))
    }
    BackHandler(enabled = picker.isOpen || sheets.isOpen || edit.active || pager.page != 0) {
        when {
            picker.isOpen -> picker.close()
            sheets.isOpen -> sheets.close()
            edit.active -> edit.finish()
            else -> pager.settle(0)
        }
    }

    val backdrop = rememberGlassQsBackdrop { scrollState.value }
    val pinnedBackdrop = remember(backdrop) { backdrop.pinned() }
    QuickSettingsTheme {
        CompositionLocalProvider(
            LocalGlassQsBackdrop provides backdrop,
            LocalGlassQsSheets provides sheets,
        ) {
            BoxWithConstraints(
                // While the notifications show, the closed panel is still laid out behind them, and
                // its glass and tiles were drawn in each frame of every notification swipe. A closed
                // panel draws nothing now, so neither do the pictures of its moving elements.
                modifier.fillMaxSize().drawWithContent { if (progress() > 0f) drawContent() }
            ) {
                val panelWidth = maxWidth
                val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
                val configuration = LocalConfiguration.current
                val landscape = configuration.screenWidthDp > configuration.screenHeightDp
                val baseGrid =
                    remember(panelWidth, topPadding, mirrored, landscape, size) {
                        GlassQsGrid(panelWidth, topPadding, mirrored, landscape, size)
                    }
                val tilePlaces =
                    remember(baseGrid, tileSizeList, edit.active) {
                        baseGrid.tiles(tileSizeList, withAdd = edit.active)
                    }
                val placesFor: (List<TileSpec>) -> List<GlassQsCell> = { order ->
                    baseGrid.tiles(order.map(sizeOf), withAdd = false).tiles
                }
                // The first page starts below the date. The music and connectivity pages sit in the
                // middle below it, like on iOS.
                val grid = baseGrid
                val musicGrid =
                    remember(baseGrid, maxHeight) {
                        baseGrid.shifted(
                            baseGrid.middleShift(baseGrid.musicCard.rows, maxHeight, PageEndSpace)
                        )
                    }
                val connectivityRows = glassQsConnectivityRows(connectivityTiles.size)
                val connectivityGrid =
                    remember(baseGrid, maxHeight, connectivityRows) {
                        baseGrid.shifted(
                            baseGrid.middleShift(connectivityRows, maxHeight, PageEndSpace)
                        )
                    }
                val density = LocalDensity.current
                val openSheetAt:
                    (GlassQsSheet, GlassQsGrid, GlassQsCell, Int) -> Unit =
                    { sheet, onGrid, place, scroll ->
                        if (!edit.active) {
                            val locked = viewModel.statusBarState != StatusBarState.SHADE
                            data.lists.runUnlocked(locked && sheet.needsUnlock) {
                                sheets.open(sheet, onGrid.bounds(place, density, scroll), place)
                            }
                        }
                    }
                val openSheet: (GlassQsSheet, GlassQsCell) -> Unit = { sheet, place ->
                    openSheetAt(sheet, grid, place, scrollState.value)
                }
                // The other pages do not scroll with the first.
                val openPinnedSheet: (GlassQsSheet, GlassQsGrid, GlassQsCell) -> Unit =
                    { sheet, onGrid, place ->
                        openSheetAt(sheet, onGrid, place, 0)
                    }
                val openPicker: (Int?) -> Unit = { place ->
                    val locked = viewModel.statusBarState != StatusBarState.SHADE
                    data.lists.runUnlocked(locked) { picker.open(place) }
                }
                val contentHeight = grid.bottom(tilePlaces.rows) + PageEndSpace
                val pageHeight = maxHeight
                val pageHeightPx = constraints.maxHeight
                val pagesReady = rememberPagesReady(progress, pager)
                val pickerHeight = maxHeight * if (landscape) 0.7f else 0.5f
                val addsBelow = picker.visible && picker.slot == null
                if (addsBelow) {
                    // Keeps the place of the next tile in view, above the list.
                    val limit =
                        with(density) {
                            if (picker.isOpen) {
                                val end = grid.bottom(tilePlaces.rows) + 14.dp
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
                            if (sheets.progress != 0f) {
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                        }
                        .qsTouchBounds()
                        .thenIf(!edit.active) { Modifier.nestedScroll(motion) }
                        .glassPageScroll(pager, pageHeightPx, enabled = !edit.active)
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
                                )
                                // The pages slide below the date while they move, so it fades out
                                // and comes back once a page is in place.
                                .graphicsLayer {
                                    val between = abs(pager.position - Math.round(pager.position))
                                    alpha = (1f - between * 5f).coerceIn(0f, 1f)
                                },
                    )
                    GlassQsPageLayer(
                        index = GlassQsPages.FAVORITES,
                        pager = pager,
                        pageHeight = contentHeight,
                        scroll = { scrollState.value },
                        ready = true,
                    ) {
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
                            val place = tilePlaces.tiles[index]
                            key(tile.spec.spec) {
                                scope.GlassQsUserTile(
                                    tile = tile,
                                    index = index,
                                    place = place,
                                    tileSize = tileSizeList[index],
                                    tiles = tiles,
                                    places = tilePlaces.tiles,
                                    placesFor = placesFor,
                                    grid = grid,
                                    motion = motion,
                                    edit = edit,
                                    canRemove = canRemove,
                                    listening = listening,
                                    onOpen = { openSheet(it, place) },
                                    onRemove = { editModeViewModel.removeTile(tile.spec) },
                                    onReordered = {
                                        editModeViewModel.setTiles(
                                            mergeOrder(userTiles, it, fixedSpecs)
                                        )
                                    },
                                    onResize = { resize(tile.spec, it) },
                                    onResized = saveSizes,
                                )
                            }
                        }
                        tilePlaces.add?.let { place ->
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
                    CompositionLocalProvider(LocalGlassQsBackdrop provides pinnedBackdrop) {
                        GlassQsPageLayer(
                            index = GlassQsPages.MUSIC,
                            pager = pager,
                            pageHeight = pageHeight,
                            scroll = { scrollState.value },
                            ready = pagesReady,
                        ) {
                            GlassQsMusicPage(
                                viewModel = mediaViewModel,
                                grid = musicGrid,
                                motion = motion,
                                visible = {
                                    listening() &&
                                        abs(GlassQsPages.MUSIC - pager.position) < 1f &&
                                        !sheets.isOpen
                                },
                                onOpenOutputs = {
                                    openPinnedSheet(
                                        GlassQsSheet.OUTPUT,
                                        musicGrid,
                                        musicGrid.musicCard,
                                    )
                                },
                            )
                        }
                        GlassQsPageLayer(
                            index = GlassQsPages.CONNECTIVITY,
                            pager = pager,
                            pageHeight = pageHeight,
                            scroll = { scrollState.value },
                            ready = pagesReady,
                        ) {
                            val place = connectivityGrid.connectivityCard(connectivityRows)
                            scope.GlassQsConnectivityPage(
                                tiles = connectivityTiles,
                                grid = connectivityGrid,
                                motion = motion,
                                listening = listening,
                                visible = {
                                    abs(GlassQsPages.CONNECTIVITY - pager.position) < 1f
                                },
                                onOpen = { openPinnedSheet(it, connectivityGrid, place) },
                            )
                        }
                    }
                }
                if (!edit.active) {
                    // The buttons gather with the tiles next to them, so they do not stay alone on
                    // the screen after the tiles went.
                    val railDistance =
                        hypot(
                            grid.corner.x.value -
                                grid.fromMiddle(panelWidth - grid.contentStart / 2).value,
                            (pageHeight / 2).value - grid.corner.y.value,
                        ) / grid.cornerUnit.value
                    GlassQsPageRail(
                        pager = pager,
                        onSelect = { pager.settle(it) },
                        modifier =
                            Modifier.align(Alignment.CenterEnd)
                                .padding(
                                    end =
                                        ((grid.contentStart - GlassQsRailWidth) / 2)
                                            .coerceAtLeast(0.dp)
                                )
                                .graphicsLayer {
                                    val covered = sheets.progress.coerceIn(0f, 1f)
                                    alpha =
                                        motion.appearanceAt(railDistance) *
                                            motion.tailAlpha() *
                                            (1f - covered)
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                },
                    )
                }
                scope.GlassQsSheetHost(
                    state = sheets,
                    data = data,
                    brightnessSliderViewModel = brightnessSliderViewModel,
                    volumeSliders = volumeSliders,
                    connections = cardPlaces.filterNotNull(),
                    listening = listening,
                    modifier =
                        Modifier.graphicsLayer {
                            alpha = motion.tailAlpha()
                            // A full-screen fade through an offscreen buffer costs a GPU pass per frame.
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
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
                    modifier =
                        Modifier.graphicsLayer {
                            alpha = motion.tailAlpha()
                            // A full-screen fade through an offscreen buffer costs a GPU pass per frame.
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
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
 * The other pages are built once the panel rests, so that they cost neither the opening animation
 * nor the first swipe a frame.
 */
@Composable
private fun rememberPagesReady(progress: () -> Float, pager: GlassQsPager): Boolean {
    val currentProgress by rememberUpdatedState(progress)
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { currentProgress() >= 1f }.first { it }
        delay(PAGES_DELAY_MS)
        ready = true
    }
    val moved by remember(pager) { derivedStateOf { pager.position != 0f } }
    return ready || moved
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

    /** The sizes that the finger made, until the setting has them. */
    var sizes by mutableStateOf<Map<String, GlassQsTileSize>?>(null)

    /** The tile whose corner is dragged. */
    var resized by mutableStateOf<TileSpec?>(null)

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

/**
 * A round tile with only an icon. The long name is read by TalkBack. A tile that the user made
 * larger also shows its name and state, the same way it is tapped and read.
 *
 * @param place where the tile is among the others, see [GlassQsGrid.tiles]
 * @param places the places of all [tiles]
 * @param placesFor the places the tiles would have in another order
 * @param onResize gets the size the corner was dragged to
 * @param onResized is called when the corner is let go
 */
@Composable
private fun ContentScope.GlassQsUserTile(
    tile: TileViewModel,
    index: Int,
    place: GlassQsCell,
    tileSize: GlassQsTileSize,
    tiles: List<TileViewModel>,
    places: List<GlassQsCell>,
    placesFor: (List<TileSpec>) -> List<GlassQsCell>,
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    edit: GlassQsEditState,
    canRemove: Boolean,
    listening: () -> Boolean,
    onOpen: (GlassQsSheet) -> Unit,
    onRemove: () -> Unit,
    onReordered: (List<TileSpec>) -> Unit,
    onResize: (GlassQsTileSize) -> Unit,
    onResized: () -> Unit,
) {
    val scope = this
    val spec = tile.spec
    val sheet =
        when (spec.spec) {
            GlassQsTiles.FLASHLIGHT -> GlassQsSheet.FLASHLIGHT
            GlassQsTiles.BATTERY_SAVER -> GlassQsSheet.BATTERY
            else -> null
        }
    val small = tileSize == GlassQsTileSize.SMALL
    Box(
        Modifier.zIndex(if (edit.dragged == spec || edit.resized == spec) 1f else 0f)
            .glassMovingCell(grid, motion, place) {
                if (edit.dragged == spec) edit.position else null
            }
    ) {
        val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
        // The tile itself draws only a faint icon then.
        if (state.state == STATE_UNAVAILABLE) Spacer(Modifier.matchParentSize().glassSurface())
        GlassActiveFill(LocalGlassQsLook.current.tile(spec.spec)) {
            // A larger tile is still the round tile below, for its touches, its colours and what
            // TalkBack reads, but without the icon in the middle: the labels draw their own.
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
                compactIconSize = if (small) TileIconSize * grid.scale else 0.dp,
                tileShapeOverride = if (small) null else GlassShape,
                onLongClickOverride = sheet?.let { { onOpen(it) } },
            )
            if (!small) GlassQsTileLabels(tile, tileSize, grid.scale)
        }
        if (edit.active) {
            EditOverlay(
                label = tile.currentState.label?.toString().orEmpty(),
                spec = spec,
                index = index,
                tileSize = tileSize,
                specs = tiles.map { it.spec },
                places = places,
                placesFor = placesFor,
                grid = grid,
                edit = edit,
                canRemove = canRemove,
                onRemove = onRemove,
                onReordered = onReordered,
                onResize = onResize,
                onResized = onResized,
            )
        }
    }
}

/**
 * The icon, name and state of a tile that is larger than its round icon: in a row on a wide tile,
 * and the icon above the name on a large one. Only drawn, the tile below takes the touches.
 */
@Composable
private fun BoxScope.GlassQsTileLabels(
    tile: TileViewModel,
    tileSize: GlassQsTileSize,
    scale: Float,
) {
    val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
    val resources = LocalResources.current
    val uiState = remember(state, resources) { state.toUiState(resources) }
    val icon = remember(state) { state.toIconProvider() }
    val iconOverride = LocalAxTileIconOverride.current(tile.spec.spec)
    val iconProvider: Context.() -> IconModel =
        remember(icon, iconOverride) {
            { iconOverride?.let { IconModel.Resource(it, null) } ?: getAxTileIcon(icon) }
        }
    // The same colours as the icon of the round tile. On the white tiles of the clear look the
    // icon keeps its colour and the text is dark.
    val colors = AxTileColorsDefaults.getColorForState(uiState, iconOnly = true)
    val onWhite = uiState.state == STATE_ACTIVE && LocalGlassQsLook.current.clear
    val labelColor = if (onWhite) LabelOnWhite else colors.label
    val stateColor = if (onWhite) LabelOnWhite else colors.secondaryLabel
    val labels: @Composable (Float, Float) -> Unit = { labelSize, stateSize ->
        GlassText(
            uiState.label,
            labelSize * scale,
            FontWeight.SemiBold,
            alpha = labelColor.alpha,
            color = labelColor,
        )
        if (uiState.secondaryLabel.isNotEmpty()) {
            GlassText(
                uiState.secondaryLabel,
                stateSize * scale,
                FontWeight.Normal,
                alpha = stateColor.alpha * 0.7f,
                color = stateColor,
            )
        }
    }
    val content = Modifier.matchParentSize().clearAndSetSemantics {}
    if (tileSize == GlassQsTileSize.LARGE) {
        Box(content.padding(18.dp * scale)) {
            SmallTileContent(
                iconProvider = iconProvider,
                color = colors.icon,
                size = { LargeTileIconSize * scale },
                modifier = Modifier.align(Alignment.TopStart),
            )
            Column(Modifier.align(Alignment.BottomStart)) { labels(16.5f, 13f) }
        }
    } else {
        Row(
            content.padding(horizontal = 18.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallTileContent(
                iconProvider = iconProvider,
                color = colors.icon,
                size = { WideTileIconSize * scale },
            )
            Spacer(Modifier.width(10.dp * scale))
            Column(Modifier.weight(1f)) { labels(15f, 12.5f) }
        }
    }
}

/**
 * Takes the touches of a tile: a tap removes it, a drag moves it, and a drag of the corner makes it
 * larger or smaller.
 */
@Composable
private fun BoxScope.EditOverlay(
    label: String,
    spec: TileSpec,
    index: Int,
    tileSize: GlassQsTileSize,
    specs: List<TileSpec>,
    places: List<GlassQsCell>,
    placesFor: (List<TileSpec>) -> List<GlassQsCell>,
    grid: GlassQsGrid,
    edit: GlassQsEditState,
    canRemove: Boolean,
    onRemove: () -> Unit,
    onReordered: (List<TileSpec>) -> Unit,
    onResize: (GlassQsTileSize) -> Unit,
    onResized: () -> Unit,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val currentIndex by rememberUpdatedState(index)
    val currentSpecs by rememberUpdatedState(specs)
    val currentPlaces by rememberUpdatedState(places)
    val currentPlacesFor by rememberUpdatedState(placesFor)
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
                        currentPlaces.getOrNull(currentIndex)?.let { place ->
                            edit.position = grid.position(place, density)
                            edit.dragged = spec
                        }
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
                    if (edit.dragged != spec) return@detectDragGestures
                    edit.position += Offset(if (grid.mirrored) -amount.x else amount.x, amount.y)
                    val index = currentIndex
                    val own = currentPlaces.getOrNull(index) ?: return@detectDragGestures
                    // The middle of the tile under the finger.
                    val x = with(density) { edit.position.x.toDp() } + grid.length(own.columns) / 2
                    val y = with(density) { edit.position.y.toDp() } + grid.length(own.rows) / 2
                    val target = grid.nearestPlace(x, y, currentPlaces)
                    if (target != index) {
                        val moved = currentSpecs.toMutableList()
                        moved.remove(spec)
                        moved.add(target.coerceAtMost(moved.size), spec)
                        // Tiles of other sizes take other places once they moved. The tile only
                        // moves where it then lies closer to the finger, so that two tiles do not
                        // keep swapping.
                        val next = currentPlacesFor(moved).getOrNull(moved.indexOf(spec))
                        if (next != null && grid.distance(next, x, y) < grid.distance(own, x, y)) {
                            edit.order = moved
                        }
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
        ResizeHandle(
            spec = spec,
            tileSize = tileSize,
            grid = grid,
            edit = edit,
            onResize = onResize,
            onResized = onResized,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

private fun GlassQsGrid.position(place: GlassQsCell, density: Density): Offset =
    with(density) { Offset(start(place.column).toPx(), top(place.row).toPx()) }

/** Where the handle of a tile is on the screen, since it moves while the tile changes its size. */
private class ResizeHandleState {
    var coordinates: LayoutCoordinates? = null
}

/**
 * The arc in the bottom end corner of a tile while the panel is edited. Dragging it changes the size
 * of the tile: past half of the next place to the side it is two places wide, past half of the next
 * one below it is two wide and two high.
 */
@Composable
private fun ResizeHandle(
    spec: TileSpec,
    tileSize: GlassQsTileSize,
    grid: GlassQsGrid,
    edit: GlassQsEditState,
    onResize: (GlassQsTileSize) -> Unit,
    onResized: () -> Unit,
    modifier: Modifier,
) {
    val view = LocalView.current
    val currentSize by rememberUpdatedState(tileSize)
    val currentOnResize by rememberUpdatedState(onResize)
    val currentOnResized by rememberUpdatedState(onResized)
    val handle = remember { ResizeHandleState() }
    Canvas(
        modifier
            .size(ResizeHandleSize)
            .onPlaced { handle.coordinates = it }
            .pointerInput(spec, grid) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val placed = handle.coordinates?.takeIf { it.isAttached }
                    if (placed == null) return@awaitEachGesture
                    // Neither removes nor moves the tile.
                    down.consume()
                    // The finger is followed on the screen: the handle moves with the corner.
                    val start = placed.localToRoot(down.position)
                    val cell = grid.length(1).toPx()
                    val across = grid.length(currentSize.columns).toPx()
                    val downwards = grid.length(currentSize.rows).toPx()
                    var shown = currentSize
                    edit.resized = spec
                    try {
                        drag(down.id) { change ->
                            change.consume()
                            val coordinates =
                                handle.coordinates?.takeIf { it.isAttached } ?: return@drag
                            val moved = coordinates.localToRoot(change.position) - start
                            val next =
                                GlassQsTileSize.forCorner(
                                    (across + if (grid.mirrored) -moved.x else moved.x) / cell,
                                    (downwards + moved.y) / cell,
                                )
                            if (next != shown) {
                                shown = next
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                currentOnResize(next)
                            }
                        }
                    } finally {
                        edit.resized = null
                        currentOnResized()
                    }
                }
            }
    ) {
        val width = ResizeArcWidth.toPx()
        val inset = ResizeArcInset.toPx() + width / 2f
        val radius = ResizeArcRadius.toPx()
        val arm = ResizeArcLength.toPx()
        val end = size.width - inset
        val bottom = size.height - inset
        val arc =
            Path().apply {
                moveTo(end, bottom - arm)
                lineTo(end, bottom - radius)
                arcTo(Rect(end - radius * 2f, bottom - radius * 2f, end, bottom), 0f, 90f, false)
                lineTo(end - arm, bottom)
            }
        scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
            // A soft dark edge keeps it seen on the white tiles.
            drawPath(arc, ResizeArcShadow, style = Stroke(width + 2.dp.toPx(), cap = StrokeCap.Round))
            drawPath(arc, Color.White, style = Stroke(width, cap = StrokeCap.Round))
        }
    }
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
private const val PAGES_DELAY_MS = 400L
private val TileIconSize = 41.dp
private val WideTileIconSize = 30.dp
private val LargeTileIconSize = 40.dp
/** Text on the white tiles of the clear look. */
private val LabelOnWhite = Color(0xFF12161D)
private val ResizeHandleSize = 34.dp
private val ResizeArcWidth = 3.dp
private val ResizeArcInset = 4.dp
private val ResizeArcRadius = 12.dp
private val ResizeArcLength = 20.dp
private val ResizeArcShadow = Color(0x59000000)
private val TopButtonSize = 32.dp
/** Room below the last tiles of the first page. */
private val PageEndSpace = 31.dp
private val DoneShape = RoundedCornerShape(20.dp)
private const val SCROLL_STIFFNESS = 260f
/** A page or a sheet that stops is moved as a picture for this much longer. */
private const val CONTENT_REST_MS = 250L
