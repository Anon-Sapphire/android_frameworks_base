/*
 * Copyright (C) 2027 Axion
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.qs.panels.ui.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * With separate quick settings, a pull on the notifications also moves the hidden tiles of the
 * panel in each frame. They rest until quick settings is opened. The header and the music player
 * above the notifications belong to the same panel and keep moving.
 */
object MiuiQsTileRest {
    private var lastExpansion = 0f

    /** Whether the hidden tiles stay closed although the shade opens. */
    var resting by mutableStateOf(false)
        private set

    /**
     * Has to run before the tiles hear of the new [expansion]. Tiles only go to rest while the shade
     * is closed, never when it closes after quick settings.
     */
    @JvmStatic
    fun onShadeExpansion(notificationsOnly: Boolean, expansion: Float) {
        if (!notificationsOnly) {
            wake()
        } else if (!resting && lastExpansion <= 0f && expansion > 0f) {
            resting = true
        }
        lastExpansion = expansion
    }

    /** The shade never reports a last step of 0 when it closes, only that it is closed. */
    fun onShadeClosed() {
        lastExpansion = 0f
    }

    fun wake() {
        if (resting) resting = false
    }
}
