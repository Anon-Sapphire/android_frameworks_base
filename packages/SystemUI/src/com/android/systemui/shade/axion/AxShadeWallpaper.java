/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.app.ActivityManager;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.android.internal.os.BackgroundThread;

/**
 * The lock screen wallpaper in the size of the screen, and a small soft copy of it. Both are made
 * once per wallpaper on a background thread. There are none for a live wallpaper.
 *
 * Main thread only, except for the loading.
 */
final class AxShadeWallpaper {
    private static final String TAG = "AxShadeWallpaper";
    /** The soft copy is this much smaller, which also makes most of the softness. */
    private static final int SOFT_SHRINK = 4;
    private static final float SOFT_SIGMA = 1.6f;

    private final Context mContext;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Runnable mOnChanged;
    private Bitmap mSharp;
    private Bitmap mSoft;
    private int mGeneration;
    /** Loading, loaded, or known to have no picture. */
    private boolean mSettled;

    AxShadeWallpaper(Context context, Runnable onChanged) {
        mContext = context;
        mOnChanged = onChanged;
    }

    /** Null until it is loaded, and for a live wallpaper. */
    Bitmap getSharp() {
        return mSharp;
    }

    Bitmap getSoft() {
        return mSoft;
    }

    /** Forgets the pictures. They are not recycled: a frame that is being drawn may use them. */
    void clear() {
        mGeneration++;
        mSettled = false;
        if (mSharp == null) return;
        mSharp = null;
        mSoft = null;
        mOnChanged.run();
    }

    void loadIfNeeded(int width, int height) {
        if (mSettled || width <= 0 || height <= 0) return;
        mSettled = true;
        final int generation = ++mGeneration;
        BackgroundThread.getExecutor().execute(() -> load(width, height, generation));
    }

    private void load(int width, int height, int generation) {
        Bitmap sharp = null;
        Bitmap soft = null;
        boolean failed = false;
        try {
            final Bitmap screen = loadScreen(width, height);
            if (screen != null) {
                final Bitmap small = Bitmap.createScaledBitmap(screen,
                        Math.max(1, width / SOFT_SHRINK), Math.max(1, height / SOFT_SHRINK), true);
                soft = AxBlur.blurAndTint(small, SOFT_SIGMA, 0);
                sharp = screen.copy(Bitmap.Config.HARDWARE, false);
                failed = soft == null || sharp == null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "could not load the wallpaper", t);
            failed = true;
        }
        final Bitmap newSharp = sharp;
        final Bitmap newSoft = soft;
        final boolean retry = failed;
        mMain.post(() -> {
            if (generation != mGeneration) return;
            if (retry) {
                // Tried again when the shade closes.
                mSettled = false;
                return;
            }
            mSharp = newSharp;
            mSoft = newSoft;
            mOnChanged.run();
        });
    }

    /** Fills the screen with the middle of the wallpaper. Null for a live wallpaper. */
    private Bitmap loadScreen(int width, int height) {
        final WallpaperManager manager = mContext.getSystemService(WallpaperManager.class);
        final int user = ActivityManager.getCurrentUser();
        // A negative id means that the lock screen shows the home wallpaper.
        final int which = manager.getWallpaperIdForUser(WallpaperManager.FLAG_LOCK, user) < 0
                ? WallpaperManager.FLAG_SYSTEM : WallpaperManager.FLAG_LOCK;
        if (manager.getWallpaperInfo(which, user) != null) return null;
        final Bitmap source = manager.getBitmapAsUser(user, false, which, true);
        if (source == null || source.isRecycled()) {
            throw new IllegalStateException("no bitmap");
        }
        final float scale = Math.max((float) width / source.getWidth(),
                (float) height / source.getHeight());
        final float left = (width - source.getWidth() * scale) / 2f;
        final float top = (height - source.getHeight() * scale) / 2f;
        final Bitmap screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(screen).drawBitmap(source, null,
                new RectF(left, top, width - left, height - top),
                new Paint(Paint.FILTER_BITMAP_FLAG));
        // Not recycled: the manager hands out a shared bitmap.
        manager.forgetLoadedWallpaper();
        return screen;
    }
}
