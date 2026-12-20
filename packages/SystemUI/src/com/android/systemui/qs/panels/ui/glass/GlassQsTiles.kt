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
    private val tiles = HashMap<String, TileViewModel>()
    private val displayTiles: List<TileViewModel> by lazy { DisplaySpecs.mapNotNull(::create) }

    /**
     * Creates Focus and the tiles of the first card on first use. Tiles of other apps are left out:
     * they only work as part of the user's tiles. Must be called on the main thread.
     */
    fun load(card: List<String>): Map<String, TileViewModel> {
        val loaded = HashMap<String, TileViewModel>()
        for (name in card + FOCUS) {
            if (TileSpec.create(name) !is TileSpec.PlatformTileSpec) continue
            val tile = tiles[name] ?: create(name) ?: continue
            tiles[name] = tile
            loaded[name] = tile
        }
        return loaded
    }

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

        /** The first card has three large places, then four small ones. */
        const val LARGE_PLACES = 3
        const val CARD_PLACES = 7
        val DefaultCard = listOf("airplane", "hotspot", WIFI, "cell", BLUETOOTH, "sync")
        private val DisplaySpecs = listOf("dark", "night", "rotation")

        /** The tiles that have their place above the others, so they are not shown again. */
        fun fixedSpecs(card: List<String>): Set<String> {
            val fixed = card.toSet() + FOCUS
            // The combined network tile would only repeat Wi-Fi.
            return if (WIFI in fixed) fixed + INTERNET else fixed
        }
    }
}
