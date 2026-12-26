/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * GPU boost signal for the axion_gpuboost KSU module (from the Axion Shade Lite module).
 *
 * The module's boostd reads "AxBoost: on" / "AxBoost: off" from logcat (logcat -s AxBoost:I) and
 * raises the GPU minimum clock in between. "on" is logged when the shade or QS starts moving,
 * "off" once nothing moved for 300 ms or the shade is closed. Only state changes are logged, so
 * a whole pull is two log lines. Main thread only.
 */
public final class AxShadeGpuBoost {
    private static final String TAG = "AxBoost";
    private static final long IDLE_OFF_MS = 300;

    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static final Runnable sOff = AxShadeGpuBoost::off;
    private static boolean sOn;
    private static float sLastFraction = -1f;
    private static float sLastQs = -1f;

    private AxShadeGpuBoost() {}

    /** From NotificationShadeDepthController.onPanelExpansionChanged, every event. */
    public static void onPanelExpansionChanged(float fraction, boolean expanded) {
        final boolean open = fraction > 0f || expanded;
        if (!open) {
            off();
        } else if (fraction != sLastFraction) {
            activity();
        }
        sLastFraction = fraction;
    }

    /** From NotificationShadeDepthController.qsPanelExpansion when it changes. */
    public static void onQsExpansionChanged(float qsExpansion) {
        if (qsExpansion == sLastQs) return;
        sLastQs = qsExpansion;
        if (sLastFraction > 0f) activity();
    }

    private static void activity() {
        if (!sOn) {
            sOn = true;
            Log.i(TAG, "on");
        }
        sMain.removeCallbacks(sOff);
        sMain.postDelayed(sOff, IDLE_OFF_MS);
    }

    private static void off() {
        sMain.removeCallbacks(sOff);
        if (!sOn) return;
        sOn = false;
        Log.i(TAG, "off");
    }
}
