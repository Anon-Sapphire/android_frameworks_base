/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.content.Context;
import android.os.SystemProperties;
import android.provider.Settings;

/** Values of the screenshot blur. */
final class HyperScreenshotBlurConfig {
    /** debug.sysui.screenshot_blur.scale, capture at 1/scale size. 4 measured faster here. */
    static int scale() {
        return Math.max(1, SystemProperties.getInt("debug.sysui.screenshot_blur.scale", 4));
    }

    /**
     * debug.sysui.screenshot_blur.capture_in_bg: take the screenshot and blur it on a background thread instead of the UI
     * thread (default true: the worst frame of a shade pull was ~30% shorter in a 10-pull test).
     */
    static final boolean CAPTURE_IN_BG =
            SystemProperties.getBoolean("debug.sysui.screenshot_blur.capture_in_bg", true);

    /**
     * Blur radius in full-size pixels, read on every pull. Same radius the ROM's own live blur uses, so the look follows
     * the ROM's blur strength slider: AxBlurConfig max radius * system_blur_radius_pct / 100.
     * debug.sysui.screenshot_blur.ratio (original default 150) overrides it when set, for testing.
     */
    static int ratio(Context context) {
        final int override = SystemProperties.getInt("debug.sysui.screenshot_blur.ratio", 0);
        if (override > 0) return override;
        try {
            final float max = com.android.axion.blur.AxBlurConfig.getMaxBlurRadiusPx(context.getResources());
            final float pct = Settings.Secure.getFloat(context.getContentResolver(), "system_blur_radius_pct", 100f);
            return Math.max(1, Math.round(max * Math.max(0f, Math.min(100f, pct)) / 100f));
        } catch (Throwable t) {
            return 60;
        }
    }

    /** Tint blended over the blur: BlendMode.SRC_ATOP with this color. */
    static final int BLEND_COLOR = 0x4D555555;

    private HyperScreenshotBlurConfig() {}
}
