/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.app.ActivityThread;
import android.app.Application;
import android.provider.Settings;
import android.util.Log;
import android.view.AxShadeBlurGate;

import com.android.internal.os.BackgroundThread;

/**
 * No blur behind the shade, SystemUI side (from the Axion Shade Lite module).
 *
 * On every shade expansion event (NotificationShadeDepthController.onPanelExpansionChanged) the shade counts
 * as open when fraction > 0 or expanded. Settings.Global ax_shade_lite_open is written (1 / 0) only when that
 * changes, off the main thread; the launcher process then stops sending its blur to SurfaceFlinger
 * (android.view.AxShadeBlurGate). Secure no_blur_behind_shade (default 1) = 0: 1 is never written, 0 is.
 */
public final class AxNoBlurBehindShade {
    private static final String TAG = "AxNoBlurBehindShade";

    /** Last value written, -1 = nothing yet. Main thread. */
    private static int sLastOpen = -1;

    private AxNoBlurBehindShade() {}

    /** Main thread, from every shade expansion event. */
    public static void onPanelExpansionChanged(float fraction, boolean expanded) {
        final Application app = ActivityThread.currentApplication();
        if (app == null) return;
        boolean open = fraction > 0f || expanded;
        if (open && Settings.Secure.getInt(app.getContentResolver(), AxShadeBlurGate.SWITCH_KEY, 1) == 0) {
            open = false;
        }
        final int v = open ? 1 : 0;
        if (v == sLastOpen) return;
        sLastOpen = v;
        BackgroundThread.getHandler().post(() -> {
            try {
                Settings.Global.putInt(app.getContentResolver(), AxShadeBlurGate.OPEN_KEY, v);
            } catch (Throwable t) {
                Log.w(TAG, "shade state: write failed", t);
            }
        });
    }
}
