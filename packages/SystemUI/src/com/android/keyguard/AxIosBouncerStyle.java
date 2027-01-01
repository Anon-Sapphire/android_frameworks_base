/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.keyguard;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Color;
import android.os.UserHandle;
import android.provider.Settings;
import android.view.View;
import android.view.animation.PathInterpolator;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;

import com.android.app.animation.Interpolators;
import com.android.systemui.res.R;

/**
 * Axion iOS 26 "liquid glass" bouncer: the settings and the shared motion.
 *
 * <p>Off by default; with {@code secure/ax_ios26_bouncer = 0} every bouncer view keeps the stock
 * look. All motion here is one-shot (springs or short animators); nothing runs while the
 * bouncer sits idle.
 */
public final class AxIosBouncerStyle {
    public static final String KEY_ENABLED = "ax_ios26_bouncer";
    public static final String KEY_GLASS = "ax_ios26_bouncer_glass";
    public static final String KEY_KEY_SIZE = "ax_ios26_bouncer_key_size";
    public static final String KEY_DIM = "ax_ios26_bouncer_dim";
    public static final String KEY_SCRAMBLE = "ax_ios26_bouncer_scramble";

    public static final int GLASS_CLEAR = 0;
    public static final int GLASS_LIGHT = 1;
    public static final int GLASS_DARK = 2;

    public static final int DEFAULT_KEY_SIZE_DP = 93;
    public static final int DEFAULT_DIM_PERCENT = 36;

    public static final AxIosBouncerStyle OFF =
            new AxIosBouncerStyle(false, GLASS_CLEAR, DEFAULT_KEY_SIZE_DP, 0, false);

    public final boolean enabled;
    public final int glass;
    public final int keySizeDp;
    public final int dimPercent;
    public final boolean scramble;

    private AxIosBouncerStyle(boolean enabled, int glass, int keySizeDp, int dimPercent,
            boolean scramble) {
        this.enabled = enabled;
        this.glass = glass;
        this.keySizeDp = keySizeDp;
        this.dimPercent = dimPercent;
        this.scramble = scramble;
    }

    /** Reads the current user's settings. Cheap (cached by Settings), called once per show. */
    public static AxIosBouncerStyle read(Context context) {
        final ContentResolver cr = context.getContentResolver();
        final int user = UserHandle.USER_CURRENT;
        if (Settings.Secure.getIntForUser(cr, KEY_ENABLED, 0, user) != 1) {
            return OFF;
        }
        final int glass = clamp(
                Settings.Secure.getIntForUser(cr, KEY_GLASS, GLASS_CLEAR, user), 0, 2);
        final int keySize = clamp(Settings.Secure.getIntForUser(
                cr, KEY_KEY_SIZE, DEFAULT_KEY_SIZE_DP, user), 64, 96);
        final int dim = clamp(Settings.Secure.getIntForUser(
                cr, KEY_DIM, DEFAULT_DIM_PERCENT, user), 0, 80);
        final boolean scramble = Settings.Secure.getIntForUser(cr, KEY_SCRAMBLE, 0, user) == 1;
        return new AxIosBouncerStyle(true, glass, keySize, dim, scramble);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /** Fill of a glass key / lens / field: clear (6% white), light (16% white), dark (22%). */
    public int keyTint() {
        switch (glass) {
            case GLASS_LIGHT:
                return Color.argb(41, 255, 255, 255);
            case GLASS_DARK:
                return Color.argb(56, 0, 0, 0);
            default:
                return Color.argb(15, 255, 255, 255);
        }
    }

    /** Fill of the password pill, a little stronger than a key. */
    public int fieldTint() {
        switch (glass) {
            case GLASS_LIGHT:
                return Color.argb(56, 255, 255, 255);
            case GLASS_DARK:
                return Color.argb(72, 0, 0, 0);
            default:
                return Color.argb(31, 255, 255, 255);
        }
    }

    /**
     * Static scrim drawn behind the bouncer (on top of Axion's own blur): the darkest tone of
     * the wallpaper colour, so the page keeps the mood of the wallpaper.
     */
    public int dimColor(Context context) {
        if (!enabled) return Color.TRANSPARENT;
        final int tone = context.getColor(android.R.color.system_accent1_900);
        return Color.argb(Math.round(dimPercent * 2.55f),
                Color.red(tone), Color.green(tone), Color.blue(tone));
    }

    public float keySizePx(Context context) {
        return keySizeDp * context.getResources().getDisplayMetrics().density;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AxIosBouncerStyle)) return false;
        AxIosBouncerStyle s = (AxIosBouncerStyle) o;
        return enabled == s.enabled && glass == s.glass && keySizeDp == s.keySizeDp
                && dimPercent == s.dimPercent && scramble == s.scramble;
    }

    @Override
    public int hashCode() {
        int h = enabled ? 1 : 0;
        h = 31 * h + glass;
        h = 31 * h + keySizeDp;
        h = 31 * h + dimPercent;
        h = 31 * h + (scramble ? 1 : 0);
        return h;
    }

    // ---------------------------------------------------------------------------------------
    // Motion
    // ---------------------------------------------------------------------------------------

    private static final float BOUNCE_STIFFNESS = 230f;
    private static final float BOUNCE_DAMPING = 0.78f;
    private static final float BOUNCE_FROM_DP = 47f;
    private static final float BOUNCE_FROM_SCALE = 0.72f;
    private static final long FADE_IN_MS = 260L;
    private static final PathInterpolator SHAKE_INTERPOLATOR =
            new PathInterpolator(0.36f, 0.07f, 0.19f, 0.97f);

    /**
     * Key bounce-in: from 47dp lower, 72% size and transparent to rest with a spring that
     * overshoots a little. {@code delayMs} staggers rows.
     */
    public static void bounceIn(@Nullable View v, long delayMs) {
        if (v == null) return;
        cancel(v);
        final float density = v.getResources().getDisplayMetrics().density;
        v.setAlpha(0f);
        v.setTranslationY(BOUNCE_FROM_DP * density);
        v.setScaleX(BOUNCE_FROM_SCALE);
        v.setScaleY(BOUNCE_FROM_SCALE);
        final Motion m = new Motion(v);
        v.setTag(R.id.ax_ios26_motion, m);
        m.fade = ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f);
        m.fade.setStartDelay(delayMs);
        m.fade.setDuration(FADE_IN_MS);
        m.fade.setInterpolator(Interpolators.LINEAR_OUT_SLOW_IN);
        m.fade.start();
        m.springsPending = true;
        v.postOnAnimationDelayed(m, delayMs);
    }

    /** Like {@link #settle} but only if a bounce/fade of {@code v} is still running. */
    public static void settleIfMoving(@Nullable View v) {
        if (v == null) return;
        Object tag = v.getTag(R.id.ax_ios26_motion);
        if (tag instanceof Motion && ((Motion) tag).isRunning()) {
            settle(v);
        }
    }

    /** Plain fade-in for the message line, entry row and the bottom buttons. */
    public static void fadeIn(@Nullable View v, long delayMs) {
        if (v == null) return;
        cancel(v);
        v.setTranslationY(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setAlpha(0f);
        final Motion m = new Motion(v);
        v.setTag(R.id.ax_ios26_motion, m);
        m.fade = ObjectAnimator.ofFloat(v, View.ALPHA, 0f, 1f);
        m.fade.setStartDelay(delayMs);
        m.fade.setDuration(FADE_IN_MS);
        m.fade.setInterpolator(Interpolators.LINEAR_OUT_SLOW_IN);
        m.fade.start();
    }

    /** Stops any running bounce/fade/shake of {@code v} and puts it at rest. */
    public static void settle(@Nullable View v) {
        if (v == null) return;
        cancel(v);
        v.setAlpha(1f);
        v.setTranslationX(0f);
        v.setTranslationY(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
    }

    /** Stops any running motion of {@code v}, leaving it where it is. */
    public static void cancel(@Nullable View v) {
        if (v == null) return;
        Object tag = v.getTag(R.id.ax_ios26_motion);
        if (tag instanceof Motion) {
            ((Motion) tag).cancel();
        }
        v.setTag(R.id.ax_ios26_motion, null);
    }

    /** Wrong passcode: the dots (or the pattern / field) shake sideways, ~0.5s. */
    public static void shake(@Nullable View v) {
        if (v == null) return;
        Object tag = v.getTag(R.id.ax_ios26_shake);
        if (tag instanceof Animator) {
            ((Animator) tag).cancel();
        }
        final float d = v.getResources().getDisplayMetrics().density;
        PropertyValuesHolder x = PropertyValuesHolder.ofKeyframe(View.TRANSLATION_X,
                Keyframe.ofFloat(0f, 0f),
                Keyframe.ofFloat(0.15f, -16f * d),
                Keyframe.ofFloat(0.35f, 13f * d),
                Keyframe.ofFloat(0.55f, -9f * d),
                Keyframe.ofFloat(0.75f, 5f * d),
                Keyframe.ofFloat(0.90f, -2f * d),
                Keyframe.ofFloat(1f, 0f));
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(v, x);
        a.setDuration(500L);
        a.setInterpolator(SHAKE_INTERPOLATOR);
        v.setTag(R.id.ax_ios26_shake, a);
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                v.setTranslationX(0f);
                if (v.getTag(R.id.ax_ios26_shake) == animation) {
                    v.setTag(R.id.ax_ios26_shake, null);
                }
            }
        });
        a.start();
    }

    /**
     * Unlock: the bouncer comes towards the user (grows to 114%) and fades.
     * {@code end} runs exactly once, also when the animation is cancelled.
     */
    public static void dissolve(View v, long durationMs, @Nullable Runnable end,
            @Nullable AnimatorListenerAdapter extraListener) {
        cancel(v);
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        ObjectAnimator a = ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.14f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.14f));
        a.setDuration(durationMs);
        a.setInterpolator(Interpolators.FAST_OUT_SLOW_IN);
        if (extraListener != null) {
            a.addListener(extraListener);
        }
        a.addListener(new AnimatorListenerAdapter() {
            private boolean mDone;

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mDone) return;
                mDone = true;
                if (end != null) {
                    end.run();
                }
            }
        });
        final Motion m = new Motion(v);
        m.fade = a;
        v.setTag(R.id.ax_ios26_motion, m);
        a.start();
    }

    private static final class Motion implements Runnable {
        private final View mView;
        ObjectAnimator fade;
        private SpringAnimation mTy;
        private SpringAnimation mSx;
        private SpringAnimation mSy;
        private boolean mCancelled;
        boolean springsPending;

        Motion(View view) {
            mView = view;
        }

        boolean isRunning() {
            if (mCancelled) return false;
            return springsPending
                    || (fade != null && fade.isRunning())
                    || (mTy != null && mTy.isRunning())
                    || (mSx != null && mSx.isRunning())
                    || (mSy != null && mSy.isRunning());
        }

        @Override
        public void run() {
            springsPending = false;
            if (mCancelled) return;
            mTy = spring(mView, DynamicAnimation.TRANSLATION_Y, 0f);
            mSx = spring(mView, DynamicAnimation.SCALE_X, 1f);
            mSy = spring(mView, DynamicAnimation.SCALE_Y, 1f);
        }

        void cancel() {
            mCancelled = true;
            mView.removeCallbacks(this);
            if (fade != null) fade.cancel();
            if (mTy != null) mTy.cancel();
            if (mSx != null) mSx.cancel();
            if (mSy != null) mSy.cancel();
        }

        private static SpringAnimation spring(View v, DynamicAnimation.ViewProperty p,
                float target) {
            SpringAnimation s = new SpringAnimation(v, p, target);
            s.getSpring().setStiffness(BOUNCE_STIFFNESS).setDampingRatio(BOUNCE_DAMPING);
            s.setMinimumVisibleChange(p == DynamicAnimation.TRANSLATION_Y
                    ? DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS
                    : DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE);
            s.start();
            return s;
        }
    }
}
