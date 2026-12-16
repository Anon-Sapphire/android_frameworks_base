/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import com.android.systemui.shade.ShadeExpansionChangeEvent;

/** Reads the fields of ShadeExpansionChangeEvent (a Kotlin data class: use its getters in the source tree). */
final class AxShadeEventAccess {
    private AxShadeEventAccess() {}

    static float fraction(ShadeExpansionChangeEvent event) {
        return event.getFraction();
    }

    static boolean expanded(ShadeExpansionChangeEvent event) {
        return event.getExpanded();
    }
}
