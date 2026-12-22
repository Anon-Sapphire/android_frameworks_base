/*
 * Copyright (C) 2024 The Android Open Source Project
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

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import kotlin.math.roundToInt

/** A place in the grid of the panel. */
@Immutable
internal data class GlassQsCell(
    val column: Int,
    val row: Int,
    val columns: Int = 1,
    val rows: Int = 1,
)

/**
 * Where everything in the panel goes, relative to its top left corner.
 *
 * Portrait has four columns. Landscape has eight, so that the same cards fit next to each other.
 */
@Immutable
internal class GlassQsGrid(
    private val width: Dp,
    val topPadding: Dp,
    val mirrored: Boolean,
    val landscape: Boolean,
    private val size: Float,
    /** Moves the cards down, below the date, so that a short page sits in the middle like on iOS. */
    val pageShift: Dp = 0.dp,
) {
    val columns = if (landscape) 8 else 4

    /** Landscape is already limited by its height. */
    private val gap: Dp = if (landscape) CellGap else CellGap * size

    private val cell: Dp =
        ((width - MinSideMargin * 2 - CellGap * (columns - 1)) / columns).let {
            if (landscape) min(it, DesignCell) else it * size
        }

    /** Everything inside a cell grows and shrinks with it. */
    val scale = cell / DesignCell

    val contentWidth = cell * columns + gap * (columns - 1)
    val contentStart = (width - contentWidth) / 2

    /** The date and the status icons: below the buttons, or between them in landscape. */
    val statusTop =
        if (landscape) topPadding + (TopRowHeight - StatusRowHeight) / 2
        else topPadding + TopRowHeight + StatusRowGap
    val statusInset = if (landscape) 60.dp else 6.dp

    private val gridTop =
        if (landscape) topPadding + TopRowHeight + StatusRowGap
        else statusTop + StatusRowHeight + StatusRowGap + pageShift

    /** The top right corner of the tiles: right of the middle, and below the top edge. */
    val corner = DpOffset(contentWidth / 2, gridTop)

    /** What distances from [corner] are measured in: four columns. */
    val cornerUnit: Dp = cell * 4 + gap * 3

    val connections = GlassQsCell(0, 0, 2, 2)
    val media = GlassQsCell(2, 0, 2, 2)
    val brightness = if (landscape) GlassQsCell(4, 0, 1, 2) else GlassQsCell(2, 2, 1, 2)
    val volume = if (landscape) GlassQsCell(5, 0, 1, 2) else GlassQsCell(3, 2, 1, 2)
    val focus = if (landscape) GlassQsCell(6, 1, 2, 1) else GlassQsCell(0, 3, 2, 1)

    val battery = GlassQsCell(0, 0, 4, 1)
    val memory = if (landscape) GlassQsCell(4, 0, 2, 1) else GlassQsCell(0, 1, 2, 1)
    val internet = if (landscape) GlassQsCell(6, 0, 2, 1) else GlassQsCell(2, 1, 2, 1)
    val apps = if (landscape) GlassQsCell(0, 1, 4, 2) else GlassQsCell(0, 2, 4, 2)
    val refreshRate = if (landscape) GlassQsCell(4, 1, 2, 1) else GlassQsCell(0, 4, 2, 1)
    val processor = if (landscape) GlassQsCell(6, 1, 2, 1) else GlassQsCell(2, 4, 2, 1)
    val statsRows = if (landscape) 3 else 5

    /** The large music player of the second page. */
    val musicCard = GlassQsCell(0, 0, 4, 6)

    /** The card of the third page, with [rows] rows. */
    fun connectivityCard(rows: Int) = GlassQsCell(0, 0, 4, rows)

    private val firstFreeRow = if (landscape) 2 else 4

    /** The first two tiles lie above Focus, the others in rows of their own. */
    fun tile(index: Int): GlassQsCell {
        val extra = index - TOP_TILES
        return when {
            extra >= 0 -> GlassQsCell(extra % columns, firstFreeRow + extra / columns)
            landscape -> GlassQsCell(6 + index, 0)
            else -> GlassQsCell(index, 2)
        }
    }

    fun tileRows(tiles: Int): Int {
        val extra = (tiles - TOP_TILES).coerceAtLeast(0)
        return firstFreeRow + (extra + columns - 1) / columns
    }

    /** The place among [count] tiles that is closest to [x] and [y], a distance from the start. */
    fun nearestTile(x: Dp, y: Dp, count: Int): Int =
        (0 until count).minByOrNull { index ->
            val place = tile(index)
            val dx = (start(place.column) + cell / 2 - x).value
            val dy = (top(place.row) + cell / 2 - y).value
            dx * dx + dy * dy
        } ?: 0

    fun start(column: Int): Dp = contentStart + (cell + gap) * column

    fun top(row: Int): Dp = gridTop + (cell + gap) * row

    fun length(cells: Int): Dp = cell * cells + gap * (cells - 1)

    /**
     * How far a page of [rows] rows moves down so that its middle is the middle of a screen of
     * [screenHeight], level with the page buttons on the side, like on iOS. It never goes above
     * the date nor below [endSpace] at the end: a card too long for that moves down only as far as
     * it fits. Landscape has no room to spare.
     */
    fun middleShift(rows: Int, screenHeight: Dp, endSpace: Dp): Dp {
        if (landscape || rows <= 0) return 0.dp
        val centered = screenHeight / 2 - length(rows) / 2 - top(0)
        val fits = screenHeight - endSpace - top(0) - length(rows)
        return minOf(centered, fits).coerceAtLeast(0.dp)
    }

    /** The same grid with the cards moved down by [shift]. */
    fun shifted(shift: Dp): GlassQsGrid =
        if (shift == pageShift) this
        else GlassQsGrid(width, topPadding, mirrored, landscape, size, shift)

    /** How far [centre], a distance from the start, is right of the middle of the panel. */
    fun fromMiddle(centre: Dp): Dp = if (mirrored) width / 2 - centre else centre - width / 2

    /** The bottom of a page with [rows] rows, without the gap below the last one. */
    fun bottom(rows: Int): Dp = top(rows) - gap

    /** Around the camera, between the two buttons. */
    val islandTop = 5.dp
    val islandStart = (width - IslandWidth) / 2

    /** The place of [place] on screen, in pixels, when the panel is scrolled by [scroll]. */
    fun bounds(place: GlassQsCell, density: Density, scroll: Int): Rect =
        with(density) {
            val size = Offset(length(place.columns).toPx(), length(place.rows).toPx())
            val start = start(place.column).toPx()
            val left = if (mirrored) width.toPx() - start - size.x else start
            val top = top(place.row).toPx() - scroll
            Rect(left, top, left + size.x, top + size.y)
        }

    companion object {
        const val TOP_TILES = 2
        private val CellGap = 19.dp
        val TopRowHeight = 40.dp
        val IslandWidth = 140.dp
        val IslandHeight = 32.dp
        val StatusRowHeight = 26.dp
        private val DesignCell = 80.dp
        private val MinSideMargin = 26.dp
        private val StatusRowGap = 14.dp
    }
}

/** Like zIndex, but no cell is composed again when a sheet closes. */
private fun Modifier.sheetOrder(sheets: GlassQsSheetState?, place: GlassQsCell): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            placeable.place(0, 0, zIndex = sheets?.order(place) ?: 0f)
        }
    }

/**
 * @param shape of the glass in the cell, or null if that draws its own backdrop
 * @param onScreen whether the page of the cell is shown
 */
@Composable
internal fun Modifier.glassCell(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    place: GlassQsCell,
    shape: RoundedCornerShape? = GlassShape,
    onScreen: () -> Boolean = { true },
): Modifier {
    val sheets = LocalGlassQsSheets.current
    val placed =
        sheetOrder(sheets, place).glassPlace(
            grid,
            motion,
            grid.start(place.column),
            grid.top(place.row),
            grid.length(place.columns),
            grid.length(place.rows),
            inPlace = Modifier.graphicsLayer { sheets?.transform(place, this) },
            asPicture = onScreen,
        )
    return if (shape == null) placed else placed.glassBackdrop(grid, place, shape)
}

internal fun Modifier.glassPlace(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    x: Dp,
    y: Dp,
    width: Dp,
    height: Dp,
    moves: Boolean = true,
    inPlace: Modifier = Modifier,
    asPicture: () -> Boolean = { false },
): Modifier =
    offset(x, y)
        .size(width, height)
        .then(inPlace)
        .glassQsElement(
            motion,
            grid,
            fromMiddle = grid.fromMiddle(x + width / 2),
            fromTop = y + height / 2,
            moves = moves,
            asPicture = asPicture,
        )

/** Like [glassCell], but slides to a new place, and follows the finger while it is dragged. */
@Composable
internal fun Modifier.glassMovingCell(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    place: GlassQsCell,
    dragged: () -> Offset?,
): Modifier {
    val x = grid.start(place.column)
    val y = grid.top(place.row)
    val size = grid.length(1)
    val currentX by animateDpAsState(x, label = "GlassTileX")
    val currentY by animateDpAsState(y, label = "GlassTileY")
    val sheets = LocalGlassQsSheets.current
    return sheetOrder(sheets, place)
        .offset {
            dragged()?.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
                ?: IntOffset(currentX.roundToPx(), currentY.roundToPx())
        }
        .size(size)
        .graphicsLayer { sheets?.transform(place, this) }
        .glassQsElement(
            motion,
            grid,
            fromMiddle = grid.fromMiddle(x + size / 2),
            fromTop = y + size / 2,
            asPicture = { true },
        )
        .glassBackdrop(grid, place)
}
