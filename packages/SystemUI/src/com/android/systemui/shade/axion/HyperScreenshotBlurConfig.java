/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.content.Context;
import android.os.SystemProperties;
import android.provider.Settings;

import com.android.systemui.qs.flags.MistQsMode;

/** Values of the screenshot blur. */
final class HyperScreenshotBlurConfig {
    /** The iOS style shade is at least this soft, so that only colours are left of the icons. */
    private static final float IOS_MIN_RADIUS_DP = 46f;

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
     * The iOS style shade has a lower limit.
     * debug.sysui.screenshot_blur.ratio (original default 150) overrides it when set, for testing.
     */
    static int ratio(Context context) {
        final int override = SystemProperties.getInt("debug.sysui.screenshot_blur.ratio", 0);
        if (override > 0) return override;
        try {
            final float max = com.android.axion.blur.AxBlurConfig.getMaxBlurRadiusPx(context.getResources());
            final float pct = Settings.Secure.getFloat(context.getContentResolver(), "system_blur_radius_pct", 100f);
            final int radius = Math.max(1, Math.round(max * Math.max(0f, Math.min(100f, pct)) / 100f));
            if (!MistQsMode.isGlass()) return radius;
            final float density = context.getResources().getDisplayMetrics().density;
            // The clear glass has its own lighter picture, see clearRatio(). Behind the notifications
            // the shade stays as soft as without it, or the app behind them can be read.
            return Math.max(radius, Math.round(IOS_MIN_RADIUS_DP * density));
        } catch (Throwable t) {
            return 60;
        }
    }

    /** Clear glass shows the screenshot itself, so that one is larger. The blur does not cost more. */
    static final int CLEAR_SCALE = 2;

    /** Whether the iOS style Quick Settings show the sharp screen through their tiles. */
    static boolean isClearGlass(Context context) {
        return MistQsMode.isGlass()
                && Settings.Secure.getInt(context.getContentResolver(), "ax_glass_qs_water", 1) != 0
                && Settings.Secure.getInt(context.getContentResolver(), "ax_glass_qs_dark", 0) == 0;
    }

    /** Tint blended over the blur: BlendMode.SRC_ATOP with this color. */
    static final int BLEND_COLOR = 0x4D555555;

    /** Behind the clear glass the screen is only a little darker, with its own colours. */
    private static final int CLEAR_BLEND_COLOR = 0x33000000;

    /** The blur radius behind the clear glass, in dp. */
    private static final float CLEAR_RADIUS_DP = 16f;

    /** The blur radius of the picture inside the clear tiles, in pixels like {@link #ratio}. */
    static int clearRatio(Context context) {
        return Math.round(CLEAR_RADIUS_DP * context.getResources().getDisplayMetrics().density);
    }

    /** The tint of the picture inside the clear tiles. */
    static int clearBlendColor() {
        return CLEAR_BLEND_COLOR;
    }

    /** The tint of the shade, see {@link #BLEND_COLOR}. The same with the clear tiles. */
    static int blendColor(Context context) {
        return BLEND_COLOR;
    }

    private HyperScreenshotBlurConfig() {}
}
