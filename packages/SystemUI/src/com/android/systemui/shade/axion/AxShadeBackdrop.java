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
        /** The same screen without tint and almost without blur, or null. */
        public final Picture sharp;
        /** The same without tint and with some blur, for small surfaces, or null. */
        public final Picture drops;

        Picture(Bitmap bitmap, float left, float top, float width, float height) {
            this(bitmap, left, top, width, height, null, null);
        }

        Picture(Bitmap bitmap, float left, float top, float width, float height, Picture sharp,
                Picture drops) {
            this.bitmap = bitmap;
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            this.sharp = sharp;
            this.drops = drops;
        }
    }

    private static Picture sQsPicture;
    private static final ArrayList<Runnable> sQsListeners = new ArrayList<>();

    private AxShadeBackdrop() {}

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
}
