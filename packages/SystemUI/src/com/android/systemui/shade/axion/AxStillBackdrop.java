/*
 * Copyright (C) 2027 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.WindowManagerGlobal;

import java.util.function.Consumer;

/**
 * One blurred picture of a part of the screen, for a small surface that is shown for a moment.
 *
 * <p>A live blur region makes SurfaceFlinger put its window and everything below together with the
 * GPU, on every frame of the app behind. The display hardware can do that alone without it.
 */
public final class AxStillBackdrop {
    private static final String TAG = "AxStillBackdrop";
    /** From this radius on the screen is captured at a quarter of its size. */
    private static final int SMALL_CAPTURE_RADIUS = 16;

    /** A blurred picture of {@link #area}, in pixels of the screen. */
    public static final class Picture {
        public final Bitmap bitmap;
        public final Rect area;

        Picture(Bitmap bitmap, Rect area) {
            this.bitmap = bitmap;
            this.area = area;
        }
    }

    private static Handler sBg;

    private AxStillBackdrop() {}

    /**
     * Main thread only. Takes the picture on another thread, without the given layers.
     *
     * @param radius blur radius in pixels of the screen, as SurfaceFlinger takes it; 0 is no blur
     * @param callback called on the main thread, with null if there is no picture
     */
    public static void capture(Rect area, int radius, SurfaceControl[] without,
            Consumer<Picture> callback) {
        if (sBg == null) {
            final HandlerThread thread = new HandlerThread(TAG);
            thread.start();
            sBg = new Handler(thread.getLooper());
        }
        final Rect bounds = new Rect(area);
        sBg.post(() -> {
            final Picture picture = take(bounds, radius, without);
            new Handler(Looper.getMainLooper()).post(() -> callback.accept(picture));
        });
    }

    private static Picture take(Rect area, int radius, SurfaceControl[] without) {
        try {
            final int scale = radius >= SMALL_CAPTURE_RADIUS ? 4 : radius > 0 ? 2 : 1;
            final Bitmap screen = AxScreenCapture.captureWithout(
                    WindowManagerGlobal.getWindowManagerService(), area, 1f / scale, without);
            if (screen == null) return null;
            if (radius <= 0) return new Picture(screen, area);
            // SurfaceFlinger turns a blur radius into a gaussian sigma like this.
            final float sigma = 0.57735f * ((float) radius / scale) + 0.5f;
            final Bitmap[] blurred = AxBlur.blurAndTint(screen, sigma, 0, 256, 0f, 0f, 0);
            screen.recycle();
            return blurred == null ? null : new Picture(blurred[0], area);
        } catch (Throwable t) {
            Log.w(TAG, "no picture", t);
            return null;
        }
    }
}
