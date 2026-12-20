/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.graphics.Bitmap;

import java.util.ArrayList;

/**
 * What is behind the open shade right now, for surfaces that show a part of it themselves. The
 * pictures are prepared once, nothing is blurred while the shade moves.
 *
 * Main thread only.
 */
public final class AxShadeBackdrop {
    /** A small, soft picture and the area of the shade window that it covers, in pixels. */
    public static final class Picture {
        public final Bitmap bitmap;
        public final float left;
        public final float top;
        public final float width;
        public final float height;

        Picture(Bitmap bitmap, float left, float top, float width, float height) {
            this.bitmap = bitmap;
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
        }
    }

    private static Picture sPicture;
    private static float sAlpha;
    private static boolean sNotificationsSide;
    private static Runnable sSideListener;
    private static Picture sQsPicture;
    private static final ArrayList<Runnable> sQsListeners = new ArrayList<>();

    private AxShadeBackdrop() {}

    /** Null while the shade is closed, or when there is no still picture behind it. */
    public static Picture getPicture() {
        return sPicture;
    }

    /** How far the backdrop has faded in, 0 to 1. */
    public static float getAlpha() {
        return sAlpha;
    }

    /** Whether the shade is on the notifications and not on Quick Settings, if they are apart. */
    public static void setNotificationsSide(boolean notificationsSide) {
        if (sNotificationsSide == notificationsSide) return;
        sNotificationsSide = notificationsSide;
        if (sSideListener != null) sSideListener.run();
    }

    static boolean isNotificationsSide() {
        return sNotificationsSide;
    }

    static void setSideListener(Runnable listener) {
        sSideListener = listener;
    }

    /** The blurred screenshot, for Quick Settings. Null while the shade is closed or has none. */
    public static Picture getQsPicture() {
        return sQsPicture;
    }

    /** The listener runs whenever {@link #getQsPicture} changes. */
    public static void addQsListener(Runnable listener) {
        sQsListeners.add(listener);
    }

    public static void removeQsListener(Runnable listener) {
        sQsListeners.remove(listener);
    }

    static void setQsPicture(Picture picture) {
        if (sQsPicture == picture) return;
        sQsPicture = picture;
        for (Runnable listener : new ArrayList<>(sQsListeners)) {
            listener.run();
        }
    }

    static void setPicture(Picture picture) {
        sPicture = picture;
    }

    static void setAlpha(float alpha) {
        sAlpha = alpha;
    }
}
