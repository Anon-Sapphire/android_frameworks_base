/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.ContentResolver;
import android.os.SystemProperties;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewRootImpl;
import android.view.ViewTreeObserver;

import com.android.systemui.qs.flags.MistQsMode;
import com.android.systemui.shade.ShadeExpansionChangeEvent;
import com.android.systemui.shade.ShadeExpansionListener;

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
 *   - first event that is already large (fast pull)                         -> screenshot without the shade
 *   - lock screen, or the shade cannot be left out of the capture           -> do nothing for that pull
 *
 * The background view is inserted below the scrims (index 0).
 */
public final class AxShadeScreenshotBlur implements ShadeExpansionListener {
    private static final String TAG = "AxShotBlur";
    /** How often the opaque mark is set again while the shade draws. */
    private static final long OPAQUE_REPEAT_MILLIS = 250L;
    private static final String KEY = "ax_shade_screenshot_blur";
    /** Fast pulls get a picture too, with the shade left out of it. Default on. */
    private static final String SHOT_EVERY_PULL_KEY = "shot_every_pull";
    /** A real pull starts small. A first event at or above this is not a pull (lock screen, expand command). */
    private static final float MAX_START_FRACTION = 0.5f;
    /** NotificationPanelExpandController.expandThresh. */
    private static final float EXPAND_THRESH = 200f;

    /** The iOS style shade gets soft together with the panel: part of the way that it takes. */
    private static final float IOS_BLUR_SPAN = 0.15f;

    /** How long a picture that comes late takes to get as strong as the blur is by then. */
    private static final long ARRIVAL_MILLIS = 100L;

    /** The spring swings around its target a little. From here on the picture covers the screen. */
    private static final float FULL_RATIO = 0.995f;

    private static volatile View sShadeView;
    /** The picture covered the screen in this pull: the live blur is not needed any more. */
    private static volatile boolean sActive;
    private static volatile boolean sEnabled;
    private static AxShadeScreenshotBlur sInstance;
    /** The cards are gone, while the panel itself still closes. */
    private static boolean sContentGone;
    /** How much of the iOS style panel is seen while it closes, or -1 while it does not close. */
    private static float sPanelAlpha = -1f;
    /** The brightness slider is held: only the slider shows, over the live screen. */
    private static boolean sMirrorShowing;
    /** Runs when the picture covers the screen, so that the live blur behind it ends. */
    private static Runnable sOnCovered;

    private final Context mContext;
    private final ScreenshotDrawableHelper mHelper;
    private final View mBackgroundView;
    private final int[] mLocation = new int[2];
    private RenderEffect mRenderEffect;
    private boolean mEnabled;
    private float mLastFraction;
    private boolean mCaptured;
    private boolean mSkipThisPull;
    /** The panel is closed: the ratio springs to 0, then the screenshot is destroyed. */
    private boolean mReleaseWhenSettled;
    private final AxBlurSpring mSpring;
    private final View mShadeView;
    /** The blur ratio that the spring asks for, and how far a new picture has come in, 0 to 1. */
    private float mRatio;
    private float mArrival = 1f;
    private final ValueAnimator mArrivalAnimator;
    /** The window is marked as opaque. */
    private boolean mOpaque;
    /** The surface that was marked as opaque, and when it was marked last. */
    private SurfaceControl mOpaqueSurface;
    private long mOpaqueMillis;
    private boolean mOpaqueRepeatLogged;
    private String mUncoveredReason;
    private boolean mMarksOpaque;
    private final ViewTreeObserver.OnPreDrawListener mOpaqueUpdater = () -> {
        updateOpaque();
        return true;
    };

    private final ContentObserver mObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            setEnabled(readEnabled());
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
        mBackgroundView = new View(context) {
            @Override
            public boolean hasOverlappingRendering() {
                // Only the picture is drawn: fade it directly, not through a full-screen buffer.
                return false;
            }
        };
        // Not GONE: it has to keep its size, see the layout listener below.
        mBackgroundView.setVisibility(View.INVISIBLE);
        mSpring = new AxBlurSpring(new AxBlurSpring.Callback() {
            @Override
            public void onValue(float value) {
                mRatio = toRatio(value);
                showRatio(mRatio * mArrival);
            }

            @Override
            public void onSettled(float value) {
                if (mReleaseWhenSettled) {
                    mReleaseWhenSettled = false;
                    release();
                }
            }
        });
        mArrivalAnimator = ValueAnimator.ofFloat(0f, 1f);
        mArrivalAnimator.setDuration(ARRIVAL_MILLIS);
        mArrivalAnimator.addUpdateListener(animator -> {
            mArrival = (float) animator.getAnimatedValue();
            showRatio(mRatio * mArrival);
        });
        setEnabled(readEnabled());
        shadeView.addView(mBackgroundView, insertIndex(context, shadeView),
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        mBackgroundView.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop,
                oldRight, oldBottom) -> {
            // Another size or rotation: the picture for Quick Settings does not fit.
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                AxShadeBackdrop.setQsPicture(null);
            }
        });
        mShadeView = shadeView;
        mBackgroundView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                view.getViewTreeObserver().addOnPreDrawListener(mOpaqueUpdater);
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
                view.getViewTreeObserver().removeOnPreDrawListener(mOpaqueUpdater);
            }
        });
        if (mBackgroundView.isAttachedToWindow()) {
            mBackgroundView.getViewTreeObserver().addOnPreDrawListener(mOpaqueUpdater);
        }
        sShadeView = shadeView;
        sInstance = this;
        context.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(KEY), false, mObserver);
        context.getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor("system_blur_radius_pct"), false, mObserver);
        context.getContentResolver().registerContentObserver(
                Settings.Global.getUriFor("disable_window_blurs"), false, mObserver);
        context.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.QS_BLUR_ENABLED), false, mObserver);
        mHelper.setListener(new ScreenshotDrawableHelper.Listener() {
            @Override
            public void onDrawable(ScreenshotDrawable drawable) {
                onScreenshot(drawable);
            }
        });
        Log.d(TAG, "created, enabled=" + mEnabled);
    }

    private static float toRatio(float value) {
        return value >= FULL_RATIO ? 1f : Math.max(0f, value);
    }

    /** Main thread only. Set once by BlurUtils. */
    public static void setOnCovered(Runnable onCovered) {
        sOnCovered = onCovered;
    }

    /**
     * Main thread only. The lock screen came while the shade was open: the picture of the apps must
     * not stay behind it.
     */
    public static void onKeyguardState() {
        final AxShadeScreenshotBlur blur = sInstance;
        if (blur == null) return;
        blur.mReleaseWhenSettled = false;
        blur.release();
    }

    /** A picture that is blurred already fades itself. Fading the view would need a full-screen layer. */
    private void showRatio(float ratio) {
        if (mBackgroundView.getBackground() instanceof ScreenshotDrawable drawable && drawable.blurred) {
            // Alpha 0 makes the view skip drawing the full screen bitmap when there is no blur.
            mBackgroundView.setAlpha(ratio > 0f ? 1f : 0f);
            drawable.setRatio(ratio);
        } else {
            mBackgroundView.setAlpha(ratio);
        }
    }

    /** Main thread only. Lets the screen get sharp before the panel is closed to the end. */
    public static void setContentGone(boolean gone) {
        if (sContentGone == gone) return;
        sContentGone = gone;
        final AxShadeScreenshotBlur blur = sInstance;
        if (gone && blur != null && blur.mEnabled && blur.mCaptured
                && !blur.mReleaseWhenSettled) {
            blur.mSpring.animateTo(0f);
        }
    }

    /**
     * Main thread only. While the iOS style panel closes the picture fades with its tiles, so that
     * it is gone when they are and does not go in the last frames at once. -1 when it does not close.
     */
    public static void setPanelAlpha(float alpha) {
        if (sPanelAlpha == alpha) return;
        sPanelAlpha = alpha;
        final AxShadeScreenshotBlur blur = sInstance;
        if (blur != null && blur.mEnabled && blur.mCaptured && !blur.mReleaseWhenSettled
                && !sContentGone) {
            blur.mSpring.animateTo(blur.blurRatio(blur.mLastFraction));
        }
    }

    /**
     * Main thread only. While the brightness slider is held the shade hides and only the slider
     * shows. The picture goes too, so that the live screen is seen and not a black window.
     */
    public static void setBrightnessMirrorShowing(boolean showing) {
        if (sMirrorShowing == showing) return;
        sMirrorShowing = showing;
        final AxShadeScreenshotBlur blur = sInstance;
        if (blur == null) return;
        if (showing) blur.updateOpaque();
        if (blur.mEnabled && blur.mCaptured && !blur.mReleaseWhenSettled && !sContentGone) {
            blur.mSpring.animateTo(blur.blurRatio(blur.mLastFraction));
        }
    }

    /**
     * While the picture covers the whole screen the window is marked as opaque, together with the
     * frame that shows it. The windows behind are left out then. There are few enough windows left
     * for the display hardware to put them together, which the GPU had to do before in every frame.
     */
    private void updateOpaque() {
        final ViewRootImpl root = mBackgroundView.getViewRootImpl();
        final SurfaceControl surface = root == null ? null : root.getSurfaceControl();
        if (surface == null || !surface.isValid()) {
            mOpaque = false;
            mOpaqueSurface = null;
            return;
        }
        final boolean covered = mCaptured && !sMirrorShowing && isScreenCovered();
        // Only now: behind a picture that is still half clear, a running game or video was sharp.
        if (covered && !sActive) {
            sActive = true;
            // In the same frame, and SurfaceFlinger is told that no blur has to be drawn any more.
            try {
                if (sOnCovered != null) sOnCovered.run();
            } catch (Throwable t) {
                Log.w(TAG, "live blur could not be ended", t);
            }
        }
        final boolean opaque = mMarksOpaque && covered;
        if (!opaque && mMarksOpaque && mCaptured) logUncovered();
        final long now = SystemClock.uptimeMillis();
        if (opaque == mOpaque) {
            // The mark was seen to get lost in SurfaceFlinger while the window still said opaque,
            // and then the hidden launcher and wallpaper were composed by the GPU on every frame.
            // So while the shade draws, it is set again now and then, and at once on a new surface.
            if (!opaque || (surface == mOpaqueSurface
                    && now - mOpaqueMillis < OPAQUE_REPEAT_MILLIS)) {
                return;
            }
            if (!mOpaqueRepeatLogged) {
                mOpaqueRepeatLogged = true;
                Log.d(TAG, "window opaque set again" + (surface == mOpaqueSurface
                        ? "" : " on a new surface"));
            }
            mOpaqueSurface = surface;
            mOpaqueMillis = now;
            // The picture is on screen already: no need to wait for the next frame.
            new SurfaceControl.Transaction().setOpaque(surface, true).apply();
            return;
        }
        Log.d(TAG, "window opaque=" + opaque);
        mOpaque = opaque;
        mOpaqueSurface = opaque ? surface : null;
        mOpaqueMillis = now;
        if (!opaque) mOpaqueRepeatLogged = false;
        if (!opaque) {
            // Seeing through at once is safe: the picture still covers what is behind. Waiting for
            // the next frame of the shade left the window opaque over a hidden shade, all black.
            new SurfaceControl.Transaction().setOpaque(surface, false).apply();
            // The mark of the frame before may still wait for its buffer. This one comes after it.
            root.applyTransactionOnDraw(new SurfaceControl.Transaction().setOpaque(surface, false));
            return;
        }
        root.applyTransactionOnDraw(new SurfaceControl.Transaction().setOpaque(surface, true));
    }

    /**
     * Main thread only. Whether the window is marked as opaque here, or is in this frame. BlurUtils.applyBlur() must not
     * take the mark away then: it did so on every change of the blur, and the app behind was shown
     * and hidden in turn until the mark was set again.
     */
    public static boolean keepsOpaque(ViewRootImpl root) {
        final AxShadeScreenshotBlur blur = sInstance;
        return blur != null && root != null && blur.mCaptured && blur.mMarksOpaque
                && !sMirrorShowing && root.getView() == sShadeView && blur.isScreenCovered();
    }

    /** Says once per reason why the window is not marked as opaque, to find it on a device. */
    private void logUncovered() {
        final String reason;
        if (mBackgroundView.getVisibility() != View.VISIBLE) reason = "background hidden";
        else if (!(mBackgroundView.getBackground() instanceof ScreenshotDrawable drawable)) {
            reason = "no picture";
        } else if (mBackgroundView.getAlpha() != 1f) reason = "background alpha " + mBackgroundView.getAlpha();
        else if (mBackgroundView.getWidth() != mShadeView.getWidth()
                || mBackgroundView.getHeight() != mShadeView.getHeight()) {
            reason = "background " + mBackgroundView.getWidth() + "x" + mBackgroundView.getHeight()
                    + " shade " + mShadeView.getWidth() + "x" + mShadeView.getHeight();
        } else if (mShadeView.getVisibility() != View.VISIBLE) reason = "shade hidden";
        else if (mShadeView.getAlpha() != 1f) reason = "shade alpha " + mShadeView.getAlpha();
        else if (!mShadeView.getMatrix().isIdentity()) reason = "shade moved " + mShadeView.getMatrix();
        else if (!drawable.covers(mShadeView.getWidth(), mShadeView.getHeight())) {
            reason = "picture does not cover (blurred=" + drawable.blurred + ")";
        } else reason = "covered";
        if (!reason.equals(mUncoveredReason)) {
            mUncoveredReason = reason;
            Log.d(TAG, "window not opaque: " + reason);
        }
    }

    private boolean isScreenCovered() {
        return mBackgroundView.getVisibility() == View.VISIBLE
                && mBackgroundView.getBackground() instanceof ScreenshotDrawable drawable
                && mBackgroundView.getAlpha() == 1f
                && mBackgroundView.getWidth() == mShadeView.getWidth()
                && mBackgroundView.getHeight() == mShadeView.getHeight()
                && mShadeView.getVisibility() == View.VISIBLE
                && mShadeView.getAlpha() == 1f
                && mShadeView.getMatrix().isIdentity()
                && drawable.covers(mShadeView.getWidth(), mShadeView.getHeight());
    }

    private void setEnabled(boolean enabled) {
        mEnabled = enabled;
        sEnabled = enabled;
    }

    /**
     * Whether the unlocked shade shows the picture in its own colours. The picture is dark enough for
     * white text then, so nothing has to darken it again.
     */
    public static boolean keepsColors() {
        return sEnabled && MistQsMode.isGlass();
    }

    /**
     * Called from BlurUtils.applyBlur() (hook at the start of the method). Once the screenshot covered the screen
     * the shade window gets no live blur for the rest of the pull. Never throws.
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
            mLastFraction = fraction;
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
                mReleaseWhenSettled = false;
                // A new pull while the old picture is still fading out, a moment later: that one
                // comes back from where it is. Dropping it showed the sharp app for some frames.
                // Not on the lock screen, which opens the same panel when the phone is locked.
                if (!pictureFits() || isKeyguardLocked()) release();
            }
            if (!mCaptured && !mSkipThisPull) {
                // The picture is taken some frames later, on another thread. The panel and its blur
                // are on screen by then, so the shade is left out of every picture if possible.
                if (isKeyguardLocked() || (!excludeShadeFromCapture()
                        && fraction >= MAX_START_FRACTION)) {
                    mSkipThisPull = true;
                    Log.d(TAG, "not a shade pull, skipping (fraction=" + fraction + ")");
                } else {
                    mCaptured = true;
                    // Left over if the last panel went away before it was closed to the end.
                    sContentGone = false;
                    sPanelAlpha = -1f;
                    // For comparing with and without it on a device.
                    mMarksOpaque = SystemProperties.getBoolean(
                            "debug.sysui.screenshot_blur.opaque", true);
                    Log.d(TAG, "pull started, capturing (fraction=" + fraction + ")");
                    mSpring.setTo(0f);
                    // The live blur covers the screen until the picture is there (about 0.3 s).
                    // Without it the sharp app stood behind the notifications in those frames.
                    mHelper.createScreenshot(HyperScreenshotBlurConfig.CAPTURE_IN_BG,
                            fraction < MAX_START_FRACTION);
                }
            }
            if (mCaptured) {
                mSpring.animateTo(sContentGone ? 0f : blurRatio(fraction));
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
        if (sMirrorShowing) return 0f;
        if (MistQsMode.isGlass()) {
            final float ratio = Math.max(0f, Math.min(1f, fraction / IOS_BLUR_SPAN));
            return sPanelAlpha < 0f ? ratio : Math.min(ratio, sPanelAlpha);
        }
        final float pulledPx = fraction * mContext.getResources().getDisplayMetrics().heightPixels;
        return Math.max(0f, Math.min(1f, pulledPx / EXPAND_THRESH));
    }

    /** Whether the picture of the last pull is there and the screen was not turned since. */
    private boolean pictureFits() {
        return mCaptured
                && mBackgroundView.getBackground() instanceof ScreenshotDrawable drawable
                && drawable.fitsRotation();
    }

    private void onScreenshot(ScreenshotDrawable drawable) {
        try {
            if (drawable == null) {
                sActive = false;
                AxShadeBackdrop.setQsPicture(null);
                mBackgroundView.setBackground(null);
                mBackgroundView.setRenderEffect(null);
                mBackgroundView.setVisibility(View.INVISIBLE);
            } else {
                mBackgroundView.setBackground(drawable);
                // It comes a few frames late, when the live blur already softened the screen. It
                // fades in over that one, which stays until the picture covers the whole screen.
                mArrival = 0f;
                mRatio = toRatio(mSpring.value());
                showRatio(0f);
                mArrivalAnimator.start();
                // Normally the bitmap is already blurred once (AxBlur / SurfaceFlinger); RenderEffect is only the fallback.
                mBackgroundView.setRenderEffect(drawable.blurred ? null : renderEffect());
                mBackgroundView.getLocationInWindow(mLocation);
                AxShadeBackdrop.setQsPicture(drawable.getPicture(mLocation[0], mLocation[1]));
                mBackgroundView.setVisibility(View.VISIBLE);
                // The fallback never covers the screen, see ScreenshotDrawable.covers().
                sActive = !drawable.blurred;
            }
        } catch (Throwable t) {
            failSafe(t);
        }
    }

    /** Any error: switch the feature off for this process and hide the view. Never crash SystemUI. */
    private void failSafe(Throwable t) {
        Log.e(TAG, "error, turning the screenshot blur off until SystemUI restarts", t);
        setEnabled(false);
        sActive = false;
        mReleaseWhenSettled = false;
        mSpring.cancel();
        mArrivalAnimator.cancel();
        AxShadeBackdrop.setQsPicture(null);
        try {
            mBackgroundView.setBackground(null);
            mBackgroundView.setRenderEffect(null);
            mBackgroundView.setVisibility(View.INVISIBLE);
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
                    new BlendModeColorFilter(HyperScreenshotBlurConfig.blendColor(mContext), BlendMode.SRC_ATOP));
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

    /**
     * The picture is taken without the shade window (left out of the capture), so it shows only what
     * is behind. Secure shot_every_pull (default 1) turns this off. Returns false when the shade
     * cannot be left out. A pull that starts half open gets no picture then.
     */
    private boolean excludeShadeFromCapture() {
        if (Settings.Secure.getInt(mContext.getContentResolver(), SHOT_EVERY_PULL_KEY, 1) == 0) {
            return false;
        }
        final ViewRootImpl root = mShadeView.getViewRootImpl();
        final SurfaceControl surface = root == null ? null : root.getSurfaceControl();
        if (surface == null || !surface.isValid()) return false;
        return AxScreenCapture.excludeFromNextCapture(surface);
    }

    private boolean isKeyguardLocked() {
        final KeyguardManager km = mContext.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private void release() {
        mSpring.cancel();
        mArrivalAnimator.cancel();
        if (!mCaptured) return;
        mCaptured = false;
        // The picture goes a little later, on another thread. It must not show in a new pull.
        sActive = false;
        mBackgroundView.setVisibility(View.INVISIBLE);
        // Not with the next frame: a window that is hidden now draws none, and would stay black.
        updateOpaque();
        Log.d(TAG, "shade hidden, releasing screenshot");
        mHelper.destroyScreenshot();
    }

    /**
     * The screenshot blur runs only while the ROM's own blur is on (disable_window_blurs == 0, same rule as the ROM's
     * AxBackdropBlurInteractor) and its strength slider is above 0. ax_shade_screenshot_blur is an extra off switch
     * (default on; the watchdog sets it to 0 after repeated SystemUI crashes).
     */
    private boolean readEnabled() {
        if (Settings.System.getInt(mContext.getContentResolver(),
                Settings.System.QS_BLUR_ENABLED, 1) == 0) return false;
        final ContentResolver cr = mContext.getContentResolver();
        final boolean romDefaultOn = SystemProperties.getBoolean("ro.custom.blur.enable", true);
        final boolean romBlurOn = Settings.Global.getInt(cr, "disable_window_blurs", romDefaultOn ? 0 : 1) == 0
                && !SystemProperties.getBoolean("persist.sysui.disableBlur", false)
                && Settings.Secure.getFloat(cr, "system_blur_radius_pct", 100f) > 0f;
        return romBlurOn && Settings.Secure.getInt(cr, KEY, 1) != 0;
    }
}
