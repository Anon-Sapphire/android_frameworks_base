/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.stack;

/**
 * How One UI style notifications come and go with the shade. The cards keep their size and stay
 * where they are: they only slide a little and fade. The numbers are fitted to a recording of
 * One UI 9.
 *
 * A progress of 0 is hidden, {@link #TRAVEL_DP} above the place of the card, and 1 is at rest.
 */
public final class OneUiShadeMotion {
    static final float TRAVEL_DP = 50f;

    static final float SHOW_STIFFNESS = 144f;
    static final float SHOW_DAMPING_RATIO = 0.52f;
    /** Progress per second, for a card that starts hidden. */
    static final float SHOW_VELOCITY = 14.4f;

    static final float HIDE_STIFFNESS = 56f;
    static final float HIDE_DAMPING_RATIO = 0.9f;
    /** The card is gone before the spring gets there, so it leaves without slowing down. */
    static final float HIDE_TARGET = 1f - 140f / TRAVEL_DP;

    static final float CURVE_STIFFNESS = 100f;

    /** Long enough for a card to fade out before the panel is closed. */
    public static final long MIN_CLOSE_MILLIS = 170L;

    /** A card fades as soon as it starts to come, but only at the end of its way out. */
    private static final float FADE_FROM_DP = 20f;
    private static final float SHOW_FADE_DP = 40f;

    private OneUiShadeMotion() {}

    static float offsetDp(float progress) {
        return TRAVEL_DP * (progress - 1f);
    }

    /** @param leaving 0 for the curve of a card that comes, 1 for that of one that leaves */
    static float alpha(float progress, float leaving) {
        final float curve = Math.max(0f, Math.min(1f, leaving));
        final float from = FADE_FROM_DP * curve;
        final float to = SHOW_FADE_DP + (TRAVEL_DP - SHOW_FADE_DP) * curve;
        final float way = (-offsetDp(progress) - from) / (to - from);
        if (way <= 0f) return 1f;
        if (way >= 1f) return 0f;
        return 1f - (float) Math.pow(way, 1.5);
    }
}
