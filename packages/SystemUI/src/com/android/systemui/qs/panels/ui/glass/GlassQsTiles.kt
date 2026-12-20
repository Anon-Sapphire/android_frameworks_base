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

import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.pipeline.domain.interactor.CurrentTilesInteractor
import com.android.systemui.qs.pipeline.shared.TileSpec
import javax.inject.Inject

/**
 * The tiles that have a fixed place in the glass panel.
 *
 * They are shown whether or not the user has them in the list of tiles, so the ones used here are
 * separate instances that live as long as the process. SystemUI restarts when the user changes.
 */
@SysUISingleton
class GlassQsTiles @Inject constructor(private val tilesInteractor: CurrentTilesInteractor) {
    private val tiles: Map<String, TileViewModel> by lazy {
        Specs.mapNotNull { name -> create(name)?.let { name to it } }.toMap()
    }
    private val displayTiles: List<TileViewModel> by lazy { DisplaySpecs.mapNotNull(::create) }

    /** Creates the tiles on first use. Must be called on the main thread. */
    fun load(): Map<String, TileViewModel> = tiles

    /** The tiles below the large brightness slider. Must be called on the main thread. */
    fun loadDisplayTiles(): List<TileViewModel> = displayTiles

    private fun create(name: String): TileViewModel? {
        val spec = TileSpec.create(name)
        val tile = tilesInteractor.createTileSync(spec) ?: return null
        if (!tile.isAvailable) {
            tile.destroy()
            return null
        }
        return TileViewModel(tile, spec)
    }

    companion object {
        const val WIFI = "wifi"
        const val BLUETOOTH = "bt"
        const val FOCUS = "dnd"
        const val FLASHLIGHT = "flashlight"
        const val BATTERY_SAVER = "battery"
        private const val INTERNET = "internet"
        val LargeConnections = listOf("airplane", "hotspot", WIFI)
        val SmallConnections = listOf("cell", BLUETOOTH, "sync")
        val Connections = LargeConnections + SmallConnections
        private val Specs = Connections + FOCUS
        private val DisplaySpecs = listOf("dark", "night", "rotation")

        /** The combined network tile would only repeat the connections card. */
        val FixedSpecs = Specs.toSet() + INTERNET
    }
}
