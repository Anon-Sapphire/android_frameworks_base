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

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.qs.composefragment.viewmodel.QSFragmentComposeViewModel
import com.android.systemui.qs.panels.ui.compose.AxGlassQsStatusRow
import com.android.systemui.qs.panels.ui.compose.AxHeaderButton
import com.android.systemui.qs.panels.ui.compose.AxTile
import com.android.systemui.qs.panels.ui.compose.AxTileListeningEffects
import com.android.systemui.qs.panels.ui.compose.qsTouchBounds
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toolbar.ToolbarViewModel
import com.android.systemui.qs.ui.composable.QuickSettingsTheme
import com.android.systemui.res.R
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel

/**
 * The glass control panel.
 *
 * The layout is fixed: connections and music on top, then two tiles and Focus next to the
 * brightness and volume sliders. The other tiles of the user follow in their own order.
 */
@Composable
internal fun ContentScope.GlassQsPanel(
    viewModel: QSFragmentComposeViewModel,
    toolbarViewModel: ToolbarViewModel,
    mediaViewModel: AxMediaViewModel,
    brightnessSliderViewModel: BrightnessSliderViewModel,
    volumeSliderViewModel: AudioStreamSliderViewModel,
    glassTiles: GlassQsTiles,
    progress: () -> Float,
    listening: () -> Boolean,
    scrollState: ScrollState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val scope = this
    val motion =
        rememberGlassQsMotion(
            progress = progress,
            overPull = {
                if (viewModel.isEditing) 0f else viewModel.overScrollAmount.toFloat()
            },
        )
    var fixedTiles by remember { mutableStateOf(emptyMap<String, TileViewModel>()) }
    LaunchedEffect(glassTiles) { fixedTiles = glassTiles.load() }
    val userTiles = viewModel.containerViewModel.tileGridViewModel.tileViewModels
    val tiles =
        remember(userTiles) { userTiles.filter { it.spec.spec !in GlassQsTiles.FixedSpecs } }
    val listenedTiles = remember(tiles, fixedTiles) { tiles + fixedTiles.values }

    QuickSettingsTheme {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val panelWidth = maxWidth
            val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
            val grid =
                remember(panelWidth, topPadding, mirrored) {
                    GlassQsGrid(panelWidth, topPadding, mirrored)
                }
            val extraTiles = (tiles.size - TOP_TILES).coerceAtLeast(0)
            val extraRows = (extraTiles + GRID_COLUMNS - 1) / GRID_COLUMNS
            Box(
                Modifier.fillMaxSize()
                    .qsTouchBounds()
                    .verticalScroll(scrollState, overscrollEffect = null)
            ) {
                Spacer(
                    Modifier.fillMaxWidth().height(grid.top(FIRST_EXTRA_ROW + extraRows) + 8.dp)
                )
                GlassQsTopRow(
                    toolbarViewModel,
                    Modifier.glassPlace(
                        grid,
                        motion,
                        SideMargin,
                        topPadding,
                        grid.contentWidth,
                        TopRowHeight,
                    ),
                )
                AxGlassQsStatusRow(
                    viewModel = viewModel.containerViewModel.shadeHeaderViewModel,
                    modifier =
                        Modifier.glassPlace(
                            grid,
                            motion,
                            SideMargin + 6.dp,
                            topPadding + TopRowHeight + StatusRowGap,
                            grid.contentWidth - 12.dp,
                            StatusRowHeight,
                        ),
                )
                scope.GlassQsConnectionsCard(
                    tiles = fixedTiles,
                    scale = grid.scale,
                    listening = listening,
                    modifier = Modifier.glassCell(grid, motion, 0, 0, 2, 2),
                )
                GlassQsMediaCard(
                    viewModel = mediaViewModel,
                    scale = grid.scale,
                    visible = listening,
                    modifier = Modifier.glassCell(grid, motion, 2, 0, 2, 2),
                )
                tiles.forEachIndexed { index, tile ->
                    val extra = index - TOP_TILES
                    val column = if (extra < 0) index else extra % GRID_COLUMNS
                    val row = if (extra < 0) 2 else FIRST_EXTRA_ROW + extra / GRID_COLUMNS
                    key(tile.spec.spec) {
                        scope.GlassQsTile(
                            tile,
                            iconSize = TileIconSize * grid.scale,
                            listening = listening,
                            modifier = Modifier.glassCell(grid, motion, column, row),
                        )
                    }
                }
                fixedTiles[GlassQsTiles.FOCUS]?.let { tile ->
                    GlassQsFocusTile(
                        tile,
                        scale = grid.scale,
                        modifier = Modifier.glassCell(grid, motion, 0, 3, 2, 1),
                    )
                }
                GlassQsBrightnessSlider(
                    brightnessSliderViewModel,
                    Modifier.glassCell(grid, motion, 2, 2, 1, 2),
                )
                GlassQsVolumeSlider(
                    volumeSliderViewModel,
                    Modifier.glassCell(grid, motion, 3, 2, 1, 2),
                )
            }
        }
    }
    AxTileListeningEffects(visibleTiles = listenedTiles, enabled = true, listening = listening)
}

/** A round tile with only an icon. The long name is read by TalkBack. */
@Composable
private fun ContentScope.GlassQsTile(
    tile: TileViewModel,
    iconSize: Dp,
    listening: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = this
    Box(modifier) {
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
            compactIconSize = iconSize,
        )
    }
}

/** Edit on the left, power on the right. Holding power opens Settings. */
@Composable
private fun GlassQsTopRow(viewModel: ToolbarViewModel, modifier: Modifier) {
    val editViewModel =
        rememberViewModel("GlassQsTopRow") { viewModel.editModeButtonViewModelFactory.create() }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (editViewModel.isEditButtonVisible) {
            AxHeaderButton(
                onClick = { editViewModel.onButtonClick() },
                onLongClick = { editViewModel.onButtonLongClick() },
                buttonSize = TopRowHeight,
                minimumInteractiveSize = TopRowHeight,
                containerColor = Color.Transparent,
                modifier = Modifier.sysuiResTag("qs_edit_mode_button"),
            ) { tint ->
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.accessibility_quick_settings_edit),
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        AxHeaderButton(
            onClick = viewModel.powerButtonViewModel.onClick,
            onLongClick = { expandable ->
                viewModel.settingsButtonViewModel?.onClick?.invoke(expandable)
            },
            buttonSize = TopRowHeight,
            minimumInteractiveSize = TopRowHeight,
            containerColor = Color.Transparent,
            modifier = Modifier.sysuiResTag("pm_lite"),
        ) { tint ->
            SystemUiIcon(
                icon = viewModel.powerButtonViewModel.icon,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Positions of the panel, relative to its top left corner. */
@Immutable
private class GlassQsGrid(val width: Dp, topPadding: Dp, private val mirrored: Boolean) {
    val contentWidth = width - SideMargin * 2
    val cell = (contentWidth - CellGap * (GRID_COLUMNS - 1)) / GRID_COLUMNS

    /** Everything inside a cell grows and shrinks with it. */
    val scale = cell / DesignCell
    private val gridTop = topPadding + TopRowHeight + StatusRowGap + StatusRowHeight + 14.dp

    fun start(column: Int): Dp = SideMargin + (cell + CellGap) * column

    fun top(row: Int): Dp = gridTop + (cell + CellGap) * row

    fun length(cells: Int): Dp = cell * cells + CellGap * (cells - 1)

    /** The panel always opens from the top right corner, also in right to left languages. */
    fun fromRight(centre: Dp): Dp = if (mirrored) centre else width - centre
}

@Composable
private fun Modifier.glassCell(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    column: Int,
    row: Int,
    columns: Int = 1,
    rows: Int = 1,
): Modifier =
    glassPlace(
        grid,
        motion,
        grid.start(column),
        grid.top(row),
        grid.length(columns),
        grid.length(rows),
    )

@Composable
private fun Modifier.glassPlace(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    x: Dp,
    y: Dp,
    width: Dp,
    height: Dp,
): Modifier =
    offset(x, y)
        .size(width, height)
        .glassQsElement(motion, fromRight = grid.fromRight(x + width / 2), fromTop = y + height / 2)

private const val GRID_COLUMNS = 4
private const val TOP_TILES = 2
private const val FIRST_EXTRA_ROW = 4
private val SideMargin = 22.dp
private val CellGap = 16.dp
private val DesignCell = 80.dp
private val TileIconSize = 37.dp
private val TopRowHeight = 40.dp
private val StatusRowGap = 14.dp
private val StatusRowHeight = 26.dp
