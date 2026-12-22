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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toUiState
import com.android.systemui.res.R

/** The tiles of the third page, in this order. The ones the phone does not have are left out. */
internal val GlassQsConnectivitySpecs =
    listOf(
        "airplane",
        GlassQsTiles.WIFI,
        GlassQsTiles.BLUETOOTH,
        "cell",
        "hotspot",
        "vpn",
        "location",
        "sync",
        "rotation",
    )

/** How many rows of the grid the card of the third page needs for [count] switches. */
internal fun glassQsConnectivityRows(count: Int): Int {
    val lines = (count + COLUMNS - 1) / COLUMNS
    // The title takes one row, each line of switches with their names a row and a quarter.
    return 1 + (lines * 5 + 3) / 4
}

/**
 * The third page: large round switches for everything that connects, three in a line, each with its
 * name and what it is doing below. Holding a switch opens its list like on the first page.
 */
@Composable
internal fun ContentScope.GlassQsConnectivityPage(
    tiles: List<TileViewModel>,
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    listening: () -> Boolean,
    visible: () -> Boolean,
    onOpen: (GlassQsSheet) -> Unit,
) {
    val scope = this
    val scale = grid.scale
    val place = grid.connectivityCard(glassQsConnectivityRows(tiles.size))
    Column(
        Modifier.glassCell(grid, motion, place, onScreen = visible)
            .glassSurface()
            .padding(horizontal = 14.dp * scale, vertical = 20.dp * scale)
    ) {
        GlassText(
            stringResource(R.string.glass_qs_page_connectivity),
            19f * scale,
            FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp * scale),
        )
        Spacer(Modifier.height(18.dp * scale))
        CompositionLocalProvider(
            LocalLunarisQsTileBackgroundGradient provides LocalGlassQsLook.current.inset,
            LocalLunarisQsRim provides GlassQsColors.noRim,
        ) {
            tiles.chunked(COLUMNS).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    line.forEach { tile ->
                        key(tile.spec.spec) {
                            scope.NamedSwitch(tile, scale, listening, onOpen)
                        }
                    }
                    // A short last line keeps the places of the lines above.
                    repeat(COLUMNS - line.size) { Spacer(Modifier.width(SwitchWidth * scale)) }
                }
                Spacer(Modifier.height(12.dp * scale))
            }
        }
    }
}

@Composable
private fun ContentScope.NamedSwitch(
    tile: TileViewModel,
    scale: Float,
    listening: () -> Boolean,
    onOpen: (GlassQsSheet) -> Unit,
) {
    val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
    val resources = LocalResources.current
    val uiState = remember(state, resources) { state.toUiState(resources) }
    val sheet =
        when (tile.spec.spec) {
            GlassQsTiles.WIFI -> GlassQsSheet.WIFI
            GlassQsTiles.BLUETOOTH -> GlassQsSheet.BLUETOOTH
            else -> null
        }
    Column(Modifier.width(SwitchWidth * scale), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassQsSwitch(
            tile,
            size = SwitchSize * scale,
            iconSize = 30.dp * scale,
            listening = listening,
            onLongClick = sheet?.let { { onOpen(it) } },
        )
        Spacer(Modifier.height(7.dp * scale))
        Box(Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                GlassText(state.label?.toString().orEmpty(), 13.5f * scale, FontWeight.Medium)
                if (uiState.secondaryLabel.isNotEmpty()) {
                    GlassText(uiState.secondaryLabel, 11.5f * scale, FontWeight.Normal, alpha = 0.6f)
                }
            }
        }
    }
}

private const val COLUMNS = 3
private val SwitchSize = 72.dp
private val SwitchWidth = 92.dp
