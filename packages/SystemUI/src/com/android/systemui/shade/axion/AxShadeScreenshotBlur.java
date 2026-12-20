/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.os.SystemProperties;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewRootImpl;

import com.android.systemui.shade.ShadeExpansionChangeEvent;
import com.android.systemui.shade.ShadeExpansionListener;
import com.android.systemui.statusbar.notification.row.AxNotificationStyle;

/**
 * Glue between the shade window and the screenshot blur (ScreenshotDrawableHelper).
 *
 * ON by default; it follows the ROM blur switch and slider. Extra off switch (root):
 *   settings put secure ax_shade_screenshot_blur 0
 * Do NOT turn Settings.Global disable_window_blurs on: it makes BlurUtils.supportsBlursOnWindows() return false
 * and modules that follow it (for example Modular QS tiles and sliders) switch to their no-blur style. Instead,
 * while the screenshot is showing, {@link #liveBlurRadius} makes BlurUtils.applyBlur() use radius 0 for the shade
 * window, so the live blur is off but "blur is supported" stays true.
 *
 * The screenshot drawable is the shade background; the RenderEffect fallback (blur radius RATIO, then the SRC_ATOP
 * tint) is used when SurfaceFlinger does not blur the snapshot (always on AOSP).
 *
 * Design:
 *   - first expansion event of a pull (small fraction, keyguard not locked) -> take one screenshot, show it
 *   - every expansion event                                                 -> background alpha = fraction
 *   - fraction back to 0 and not expanded                                   -> drop the bitmap
 *   - lock screen, or a first event that is already large                   -> do nothing for that pull
 *
 * Known limits: on AOSP the shade window cannot be excluded from the capture, so the first pixels of the panel may
 * be in the snapshot. The background view is inserted below the scrims (index 0).
 */
public final class AxShadeScreenshotBlur implements ShadeExpansionListener {
    private static final String TAG = "AxShotBlur";
    private static final String KEY = "ax_shade_screenshot_blur";
    /** A real pull starts small. A first event at or above this is not a pull (lock screen, expand command). */
    private static final float MAX_START_FRACTION = 0.5f;
    /** NotificationPanelExpandController.expandThresh. */
    private static final float EXPAND_THRESH = 200f;

    private static volatile View sShadeView;
    private static volatile boolean sActive;

    private final Context mContext;
    private final ScreenshotDrawableHelper mHelper;
    private final View mBackgroundView;
    /** iOS style notifications: the sharp wallpaper, instead of the screenshot, behind them. */
    private final View mWallpaperView;
    private final AxShadeWallpaper mWallpaper;
    private final AxNotificationStyle mStyle;
    private final int[] mLocation = new int[2];
    /** The screenshot that is showing, null while there is none. */
    private ScreenshotDrawable mShot;
    private RenderEffect mRenderEffect;
    private volatile boolean mEnabled;
    private boolean mCaptured;
    private boolean mSkipThisPull;
    /** The panel is closed: the ratio springs to 0, then the screenshot is destroyed. */
    private boolean mReleaseWhenSettled;
    private final AxBlurSpring mSpring;

    private final ContentObserver mObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            mEnabled = readEnabled();
            Log.d(TAG, "setting changed, enabled=" + mEnabled);
            if (!mEnabled) {
                sActive = false;
                mReleaseWhenSettled = false;
                release();
            }
        }
    };

    public AxShadeScreenshotBlur(Context context, ViewGroup shadeView) {
        mContext = context;
        mHelper = new ScreenshotDrawableHelper(context);
        mBackgroundView = new View(context);
        mBackgroundView.setVisibility(View.GONE);
        mWallpaperView = new View(context);
        mWallpaperView.setVisibility(View.INVISIBLE);
        mStyle = AxNotificationStyle.get(context);
        mWallpaper = new AxShadeWallpaper(context, this::onWallpaperChanged);
        mSpring = new AxBlurSpring(new AxBlurSpring.Callback() {
            @Override
            public void onValue(float value) {
                final float alpha = Math.max(0f, Math.min(1f, value));
                mBackgroundView.setAlpha(alpha);
                mWallpaperView.setAlpha(alpha);
                AxShadeBackdrop.setAlpha(alpha);
            }

            @Override
            public void onSettled(float value) {
                if (mReleaseWhenSettled) {
                    mReleaseWhenSettled = false;
                    release();
                }
            }
        });
        mEnabled = readEnabled();
        shadeView.addView(mBackgroundView, insertIndex(context, shadeView),
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        shadeView.addView(mWallpaperView, shadeView.indexOfChild(mBackgroundView) + 1,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        followWallpaper(context);
        sShadeView = shadeView;
        context.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(KEY), false, mObserver);
        context.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor("system_blur_radius_pct"), false, mObserver);
        context.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor("disable_window_blurs"), false, mObserver);
        mHelper.setListener(new ScreenshotDrawableHelper.Listener() {
            @Override
            public void onDrawable(ScreenshotDrawable drawable) {
                onScreenshot(drawable);
            }
        });
        Log.d(TAG, "created, enabled=" + mEnabled);
    }

    private void followWallpaper(Context context) {
        mWallpaperView.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop,
                oldRight, oldBottom) -> {
            if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) return;
            // Another size or rotation: what was made for the old one does not fit.
            reloadWallpaper();
            AxShadeBackdrop.setPicture(null);
            AxShadeBackdrop.setQsPicture(null);
        });
        final IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_WALLPAPER_CHANGED);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                reloadWallpaper();
            }
        }, filter, null, new Handler(Looper.getMainLooper()), Context.RECEIVER_NOT_EXPORTED);
        mStyle.addListener(this::reloadWallpaper);
        AxShadeBackdrop.setSideListener(this::updateLayers);
    }

    private void reloadWallpaper() {
        mWallpaper.clear();
        loadWallpaper();
    }

    private void loadWallpaper() {
        if (mStyle.isIosStyle()) {
            mWallpaper.loadIfNeeded(mWallpaperView.getWidth(), mWallpaperView.getHeight());
        }
    }

    private void onWallpaperChanged() {
        final Bitmap sharp = mWallpaper.getSharp();
        mWallpaperView.setBackground(
                sharp == null ? null : new BitmapDrawable(mContext.getResources(), sharp));
        updateLayers();
    }

    /** Shows either the screenshot or the wallpaper, never both on top of each other. */
    private void updateLayers() {
        final boolean shown = mShot != null;
        final boolean iosStyle = mStyle.isIosStyle();
        final boolean wallpaper = shown && iosStyle && AxShadeBackdrop.isNotificationsSide()
                && mWallpaper.getSharp() != null;
        mBackgroundView.setVisibility(
                !shown ? View.GONE : wallpaper ? View.INVISIBLE : View.VISIBLE);
        mWallpaperView.setVisibility(wallpaper ? View.VISIBLE : View.INVISIBLE);
        AxShadeBackdrop.Picture picture = null;
        if (shown && iosStyle) {
            mWallpaperView.getLocationInWindow(mLocation);
            picture = wallpaper
                    ? new AxShadeBackdrop.Picture(mWallpaper.getSoft(), mLocation[0], mLocation[1],
                            mWallpaperView.getWidth(), mWallpaperView.getHeight())
                    : mShot.getPicture(mLocation[0], mLocation[1]);
        }
        AxShadeBackdrop.setPicture(picture);
    }

    /**
     * Called from BlurUtils.applyBlur() (hook at the start of the method). While the screenshot is showing the
     * shade window gets no live blur. Never throws.
     */
    public static int liveBlurRadius(ViewRootImpl root, int radius) {
        try {
            if (sActive && radius > 0 && root != null && root.getView() == sShadeView) return 0;
        } catch (Throwable ignored) {
            // Keep the original radius.
        }
        return radius;
    }

    @Override
    public void onPanelExpansionChanged(ShadeExpansionChangeEvent event) {
        if (!mEnabled) return;
        try {
            final float fraction = AxShadeEventAccess.fraction(event);
            if (fraction == 0f && !AxShadeEventAccess.expanded(event)) {
                mSkipThisPull = false;
                if (mCaptured) {
                    // No panel expanded: the ratio springs to 0 first, then the screenshot is destroyed.
                    mReleaseWhenSettled = true;
                    mSpring.animateTo(0f);
                }
                return;
            }
            if (mReleaseWhenSettled) {
                // A new pull while the old one is still fading out: start over with a fresh screenshot.
                mReleaseWhenSettled = false;
                release();
            }
            if (!mCaptured && !mSkipThisPull) {
                if (fraction >= MAX_START_FRACTION || isKeyguardLocked()) {
                    mSkipThisPull = true;
                    Log.d(TAG, "not a shade pull, skipping (fraction=" + fraction + ")");
                } else {
                    mCaptured = true;
                    Log.d(TAG, "pull started, capturing (fraction=" + fraction + ")");
                    mSpring.setTo(0f);
                    mHelper.createScreenshot(HyperScreenshotBlurConfig.CAPTURE_IN_BG);
                }
            }
            if (mCaptured) {
                mSpring.animateTo(blurRatio(fraction));
            }
        } catch (Throwable t) {
            failSafe(t);
        }
    }

    /**
     * NotificationPanelExpandController.getCalculateBlurRatio(): coerceIn(expandHeight, 0, expandThresh) / expandThresh
     * with expandThresh = 200. expandHeight is how far the panel has been pulled; here that is the shade expansion
     * fraction times the screen height (ASSUMPTION: this equals the finger travel in pixels).
     */
    private float blurRatio(float fraction) {
        final float pulledPx = fraction * mContext.getResources().getDisplayMetrics().heightPixels;
        return Math.max(0f, Math.min(1f, pulledPx / EXPAND_THRESH));
    }

    private void onScreenshot(ScreenshotDrawable drawable) {
        try {
            if (drawable == null) {
                sActive = false;
                mShot = null;
                AxShadeBackdrop.setQsPicture(null);
                mBackgroundView.setBackground(null);
                mBackgroundView.setRenderEffect(null);
                updateLayers();
            } else {
                mBackgroundView.setBackground(drawable);
                // Normally the bitmap is already blurred once (AxBlur / SurfaceFlinger); RenderEffect is only the fallback.
                mBackgroundView.setRenderEffect(drawable.blurred ? null : renderEffect());
                mShot = drawable;
                mBackgroundView.getLocationInWindow(mLocation);
                AxShadeBackdrop.setQsPicture(drawable.getPicture(mLocation[0], mLocation[1]));
                updateLayers();
                sActive = true;
            }
        } catch (Throwable t) {
            failSafe(t);
        }
    }

    /** Any error: switch the feature off for this process and hide the view. Never crash SystemUI. */
    private void failSafe(Throwable t) {
        Log.e(TAG, "error, turning the screenshot blur off until SystemUI restarts", t);
        mEnabled = false;
        sActive = false;
        mReleaseWhenSettled = false;
        mSpring.cancel();
        mShot = null;
        AxShadeBackdrop.setPicture(null);
        AxShadeBackdrop.setQsPicture(null);
        try {
            mWallpaperView.setVisibility(View.INVISIBLE);
            mBackgroundView.setBackground(null);
            mBackgroundView.setRenderEffect(null);
            mBackgroundView.setVisibility(View.GONE);
            mCaptured = false;
        } catch (Throwable ignored) {
            // Nothing more to do.
        }
    }

    /** Original: ShadeSolidBackgroundController$renderEffect$2. Blur first (CLAMP), then the SRC_ATOP tint. */
    private RenderEffect renderEffect() {
        if (mRenderEffect == null) {
            final float radius = HyperScreenshotBlurConfig.ratio(mContext);
            final RenderEffect blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP);
            final RenderEffect tint = RenderEffect.createColorFilterEffect(
                    new BlendModeColorFilter(HyperScreenshotBlurConfig.BLEND_COLOR, BlendMode.SRC_ATOP));
            mRenderEffect = RenderEffect.createChainEffect(tint, blur); // (outer, inner): inner = blur runs first
        }
        return mRenderEffect;
    }

    /**
     * Index of the background view in the shade window. Index 0 = below the scrims, so the theme-aware scrim tint
     * (light in light mode, dark in dark mode) is drawn over the blurred screenshot. This only works while the system
     * still reports "blur supported" (we never touch disable_window_blurs): then the scrims stay translucent.
     * (Above the scrims the screenshot hid that tint and looked wrong in light mode.)
     */
    private static int insertIndex(Context context, ViewGroup shadeView) {
        Log.d(TAG, "background view index=0 of " + shadeView.getChildCount());
        return 0;
    }

    private boolean isKeyguardLocked() {
        final KeyguardManager km = mContext.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private void release() {
        mSpring.cancel();
        if (!mCaptured) return;
        mCaptured = false;
        Log.d(TAG, "shade hidden, releasing screenshot");
        mHelper.destroyScreenshot();
        loadWallpaper();
    }

    /**
     * The screenshot blur runs only while the ROM's own blur is on (disable_window_blurs == 0, same rule as the ROM's
     * AxBackdropBlurInteractor) and its strength slider is above 0. ax_shade_screenshot_blur is an extra off switch
     * (default on; the watchdog sets it to 0 after repeated SystemUI crashes).
     */
    private boolean readEnabled() {
        final ContentResolver cr = mContext.getContentResolver();
        final boolean romDefaultOn = SystemProperties.getBoolean("ro.custom.blur.enable", true);
        final boolean romBlurOn = Settings.Global.getInt(cr, "disable_window_blurs", romDefaultOn ? 0 : 1) == 0
                && !SystemProperties.getBoolean("persist.sysui.disableBlur", false)
                && Settings.Secure.getFloat(cr, "system_blur_radius_pct", 100f) > 0f;
        return romBlurOn && Settings.Secure.getInt(cr, KEY, 1) != 0;
    }
}
