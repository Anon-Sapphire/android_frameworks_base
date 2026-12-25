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
import androidx.compose.ui.unit.Constraints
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

/** How many places a tile of the user takes: its round icon, a wide pill, or a large card. */
internal enum class GlassQsTileSize(val columns: Int, val rows: Int) {
    SMALL(1, 1),
    WIDE(2, 1),
    LARGE(2, 2);

    /** How it is written in the setting. */
    val setting: String
        get() = "${columns}x$rows"

    companion object {
        /** Past half of the next place the tile grows into it. */
        private const val GROW_AT = 1.5f

        /** The size for a corner that was dragged [across] and [down], in places from the start. */
        fun forCorner(across: Float, down: Float): GlassQsTileSize =
            when {
                down > GROW_AT -> LARGE
                across > GROW_AT -> WIDE
                else -> SMALL
            }

        /** Reads "spec:WxH,spec:WxH". What it does not know is left out. */
        fun parse(value: String?): Map<String, GlassQsTileSize> {
            if (value.isNullOrBlank()) return emptyMap()
            val sizes = LinkedHashMap<String, GlassQsTileSize>()
            for (entry in value.split(',')) {
                val split = entry.lastIndexOf(':')
                if (split <= 0) continue
                val spec = entry.substring(0, split).trim()
                val size = entry.substring(split + 1).trim()
                val known = GlassQsTileSize.entries.firstOrNull { it.setting == size } ?: continue
                if (spec.isNotEmpty() && known != SMALL) sizes[spec] = known
            }
            return sizes
        }

        /** Writes only the tiles that are larger than one place. */
        fun format(sizes: Map<String, GlassQsTileSize>): String =
            sizes.entries
                .filter { it.value != SMALL }
                .joinToString(",") { "${it.key}:${it.value.setting}" }
    }
}

/**
 * The places of the user's tiles, in their order.
 *
 * @param add the place of the button that adds a tile, while the panel is edited
 * @param rows how many rows the first page has with them
 */
@Immutable
internal class GlassQsTilePlaces(
    val tiles: List<GlassQsCell>,
    val add: GlassQsCell?,
    val rows: Int,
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

    /**
     * Places for tiles of [sizes], in their order. Each goes row by row into the first free place
     * that fits, so a larger tile pushes the next ones on and smaller ones fill the gaps it leaves.
     * The two places above Focus take tiles that fit there. A tile two places wide that would start
     * in the last column goes to the next row. With [withAdd] there is a place for one more small
     * tile after the last one, for the button that adds tiles.
     */
    fun tiles(sizes: List<GlassQsTileSize>, withAdd: Boolean): GlassQsTilePlaces {
        val used = ArrayList<BooleanArray>()
        fun cellsOf(index: Int): BooleanArray {
            while (used.size <= index) used.add(BooleanArray(columns))
            return used[index]
        }
        // The cards and sliders fill the rows above the first free one, but for the two places.
        for (index in 0 until firstFreeRow) cellsOf(index).fill(true)
        for (index in 0 until TOP_TILES) tile(index).let { cellsOf(it.row)[it.column] = false }

        fun fits(row: Int, column: Int, columns: Int, rows: Int): Boolean {
            if (column + columns > this.columns) return false
            for (y in row until row + rows) {
                val cells = cellsOf(y)
                for (x in column until column + columns) if (cells[x]) return false
            }
            return true
        }
        /** The first free place, row by row, that starts after the cell [after] in reading order. */
        fun firstFree(columns: Int, rows: Int, after: Int): GlassQsCell {
            val last = used.size
            for (y in 0..last) {
                for (x in 0..this.columns - columns) {
                    if (y * this.columns + x > after && fits(y, x, columns, rows)) {
                        return GlassQsCell(x, y, columns, rows)
                    }
                }
            }
            return GlassQsCell(0, last + 1, columns, rows)
        }
        fun take(place: GlassQsCell) {
            for (y in place.row until place.row + place.rows) {
                val cells = cellsOf(y)
                for (x in place.column until place.column + place.columns) cells[x] = true
            }
        }

        val places =
            sizes.map { size ->
                firstFree(minOf(size.columns, columns), size.rows, after = -1).also { take(it) }
            }
        val add =
            if (withAdd) {
                val last = places.maxOfOrNull { it.row * columns + it.column } ?: -1
                firstFree(1, 1, after = last).also { take(it) }
            } else {
                null
            }
        val rows = (places + listOfNotNull(add)).maxOfOrNull { it.row + it.rows } ?: 0
        return GlassQsTilePlaces(places, add, maxOf(rows, firstFreeRow))
    }

    /**
     * The one of [places] that [x] and [y], a distance from the start, lie in, or else the one whose
     * middle is closest to them.
     */
    fun nearestPlace(x: Dp, y: Dp, places: List<GlassQsCell>): Int {
        val inside =
            places.indexOfFirst { place ->
                x >= start(place.column) &&
                    x < start(place.column) + length(place.columns) &&
                    y >= top(place.row) &&
                    y < top(place.row) + length(place.rows)
            }
        if (inside >= 0) return inside
        return places.indices.minByOrNull { distance(places[it], x, y) } ?: 0
    }

    /** How far the middle of [place] is from [x] and [y], squared, in dp. */
    fun distance(place: GlassQsCell, x: Dp, y: Dp): Float {
        val dx = (start(place.column) + length(place.columns) / 2 - x).value
        val dy = (top(place.row) + length(place.rows) / 2 - y).value
        return dx * dx + dy * dy
    }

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

/**
 * Like [glassCell], but slides to a new place, and follows the finger while it is dragged. A tile
 * that gets larger or smaller grows to its new size. Both are only placed and measured again while
 * they change, nothing is composed again.
 */
@Composable
internal fun Modifier.glassMovingCell(
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    place: GlassQsCell,
    dragged: () -> Offset?,
): Modifier {
    val x = grid.start(place.column)
    val y = grid.top(place.row)
    val width = grid.length(place.columns)
    val height = grid.length(place.rows)
    val currentX by animateDpAsState(x, label = "GlassTileX")
    val currentY by animateDpAsState(y, label = "GlassTileY")
    val currentWidth by animateDpAsState(width, label = "GlassTileWidth")
    val currentHeight by animateDpAsState(height, label = "GlassTileHeight")
    val sheets = LocalGlassQsSheets.current
    return sheetOrder(sheets, place)
        .offset {
            dragged()?.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
                ?: IntOffset(currentX.roundToPx(), currentY.roundToPx())
        }
        .layout { measurable, _ ->
            val placeWidth = currentWidth.roundToPx()
            val placeHeight = currentHeight.roundToPx()
            val placeable = measurable.measure(Constraints.fixed(placeWidth, placeHeight))
            layout(placeWidth, placeHeight) { placeable.place(0, 0) }
        }
        .graphicsLayer { sheets?.transform(place, this) }
        .glassQsElement(
            motion,
            grid,
            fromMiddle = grid.fromMiddle(x + width / 2),
            fromTop = y + height / 2,
            asPicture = { true },
        )
        .glassBackdrop(grid, place)
}
