/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Trace;
import android.provider.Settings;
import android.util.Log;
import android.view.IWindowManager;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;

import com.android.systemui.qs.flags.MistQsMode;

/**
 * Creates / destroys the screenshot drawable: capture on a bg or main context, then swap the drawable on main (done
 * with a Handler). A generation counter drops a late bg result after a newer create/destroy.
 */
final class ScreenshotDrawableHelper {
    private static final String TAG = "ScreenshotHelper";

    interface Listener {
        /** Called on the main thread. Null means "no screenshot". */
        void onDrawable(ScreenshotDrawable drawable);
    }

    private static final class Result {
        final Bitmap bitmap;
        /** The same picture with little blur, for the first part of a pull, or null. */
        final Bitmap light;
        final int rotation;
        /** The bitmap is already blurred (by SurfaceFlinger or AxBlur). */
        final boolean blurred;
        /** View pixels covered by one bitmap pixel. */
        final int drawScale;

        Result(Bitmap bitmap, int rotation, boolean blurred, int drawScale) {
            this(bitmap, null, rotation, blurred, drawScale);
        }

        Result(Bitmap bitmap, Bitmap light, int rotation, boolean blurred, int drawScale) {
            this.bitmap = bitmap;
            this.light = light;
            this.rotation = rotation;
            this.blurred = blurred;
            this.drawScale = drawScale;
        }
    }

    private interface Block {
        Result run();
    }

    private final Context mContext;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final WindowManager mWindowManager;
    private final IWindowManager mWindowManagerService = WindowManagerGlobal.getWindowManagerService();
    private Handler mBg;
    private ScreenshotDrawable mDrawable;
    private Listener mListener;
    private int mGeneration;

    ScreenshotDrawableHelper(Context context) {
        mContext = context;
        mWindowManager = context.getSystemService(WindowManager.class);
    }

    void setListener(Listener listener) {
        mListener = listener;
    }

    /** True when SurfaceFlinger itself blurs the snapshot (vendor builds only). */
    boolean supportsBlurBySf() {
        return AxScreenCapture.supportsBlurBySf();
    }

    void createScreenshot(final boolean screenshotInBgThread) {
        Log.d(TAG, "create screenshot drawable");
        update(screenshotInBgThread, new Block() {
            @Override
            public Result run() {
                return capture(screenshotInBgThread);
            }
        });
    }

    void destroyScreenshot() {
        Log.d(TAG, "destroy screenshot drawable");
        update(false, new Block() {
            @Override
            public Result run() {
                return new Result(null, 0, false, 1);
            }
        });
    }

    /** Original: updateScreenshot(Z, Function1). Capture on bg (or main), then swap the drawable on main. */
    private void update(boolean inBg, final Block block) {
        final int generation = ++mGeneration;
        if (inBg || HyperScreenshotBlurConfig.CAPTURE_IN_BG) {
            bgHandler().post(new Runnable() {
                @Override
                public void run() {
                    final Result result = block.run();
                    mMain.post(new Runnable() {
                        @Override
                        public void run() {
                            if (generation == mGeneration) {
                                apply(result);
                            } else if (result.bitmap != null) {
                                result.bitmap.recycle();
                                if (result.light != null) result.light.recycle();
                            }
                        }
                    });
                }
            });
        } else {
            apply(block.run());
        }
    }

    private Handler bgHandler() {
        if (mBg == null) {
            final HandlerThread thread = new HandlerThread("AxShotBlur");
            thread.start();
            mBg = new Handler(thread.getLooper());
        }
        return mBg;
    }

    private void apply(Result result) {
        final ScreenshotDrawable old = mDrawable;
        mDrawable = result.bitmap == null
                ? null
                : new ScreenshotDrawable(mContext, result.bitmap, result.light, result.rotation, result.blurred,
                        result.drawScale);
        if (mListener != null) mListener.onDrawable(mDrawable);
        if (old != null) {
            if (!old.bitmap.isRecycled()) old.bitmap.recycle();
            if (old.light != null && !old.light.isRecycled()) old.light.recycle();
        }
    }

    /** Original: createScreenshot$1$1.invoke(). Returns (bitmap, display rotation at capture time). */
    private Result capture(boolean screenshotInBgThread) {
        Trace.beginSection("ScreenshotHelper:capture");
        int rotation = 0;
        try {
            final Rect bounds = new Rect(mWindowManager.getCurrentWindowMetrics().getBounds());
            if (screenshotInBgThread
                    && Settings.Secure.getInt(mContext.getContentResolver(), "one_handed_mode_activated", 0) == 1) {
                // One-handed mode moves the screen down by 40% of its height: shift both edges by the same amount.
                final int shift = Math.round(bounds.height() * 0.4f);
                bounds.top += shift;
                bounds.bottom += shift;
                Log.i(TAG, "capture screenshot in oneHandMode");
            }
            rotation = mContext.getDisplay() != null ? mContext.getDisplay().getRotation() : 0;
            final int scale = HyperScreenshotBlurConfig.scale();
            final Bitmap bitmap = AxScreenCapture.capture(
                    mWindowManagerService,
                    bounds,
                    1f / scale,
                    HyperScreenshotBlurConfig.ratio(mContext) / scale,
                    HyperScreenshotBlurConfig.BLEND_COLOR);
            if (bitmap == null) return new Result(null, rotation, false, scale);
            if (supportsBlurBySf()) return new Result(bitmap, rotation, true, scale);
            // AOSP: blur and tint ONCE on a small copy instead of a RenderEffect on every frame.
            // SurfaceFlinger turns a blur RADIUS into a gaussian sigma like this; the blur ratio is a radius.
            final float sigma = 0.57735f * ((float) HyperScreenshotBlurConfig.ratio(mContext) / scale) + 0.5f;
            final Bitmap[] blurred = AxBlur.blurAndTint(
                    bitmap, sigma, HyperScreenshotBlurConfig.BLEND_COLOR, MistQsMode.isGlass());
            if (blurred != null) {
                bitmap.recycle();
                return new Result(blurred[0], blurred[1], rotation, true, scale * AxBlur.shrinkFor(sigma));
            }
            return new Result(bitmap, rotation, false, scale); // fallback: facade uses the RenderEffect
        } catch (Throwable t) {
            Log.e(TAG, "capture screenshot failed.", t);
            return new Result(null, rotation, false, 1);
        } finally {
            Trace.endSection();
        }
    }
}
