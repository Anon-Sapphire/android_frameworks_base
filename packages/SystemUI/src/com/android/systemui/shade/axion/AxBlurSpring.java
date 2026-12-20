/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.view.Choreographer;

/**
 * Spring for the blur ratio: the ratio is not set straight from the finger, it moves to its target with a physics
 * spring (damping ratio 0.9, response 0.35 s), min visible change 0.001. The spring is integrated here with this
 * conversion: stiffness = (2*pi / response)^2, damping coefficient = 4*pi * dampingRatio / response, mass 1.
 *
 * Main thread only (Choreographer).
 */
final class AxBlurSpring {
    interface Callback {
        void onValue(float value);

        /** The spring came to rest at its target. */
        void onSettled(float value);
    }

    /** NotificationPanelBlurAnimator animConfig. */
    static final float DAMPING_RATIO = 0.9f;
    static final float RESPONSE_SECONDS = 0.35f;
    /** NotificationPanelBlurAnimator FloatProperty minimum visible change. */
    private static final float MIN_VISIBLE = 0.001f;

    private static final float STIFFNESS = (float) Math.pow(2.0 * Math.PI / RESPONSE_SECONDS, 2.0);
    private static final float DAMPING = (float) (4.0 * Math.PI * DAMPING_RATIO / RESPONSE_SECONDS);
    private static final float MAX_STEP_SECONDS = 1f / 240f;

    private final Callback mCallback;
    private final Choreographer mChoreographer = Choreographer.getInstance();
    private float mValue;
    private float mVelocity;
    private float mTarget;
    private long mLastFrameNanos;
    private boolean mRunning;

    private final Choreographer.FrameCallback mFrame = this::onFrame;

    AxBlurSpring(Callback callback) {
        mCallback = callback;
    }

    float value() {
        return mValue;
    }

    /** Jump to a value without animation. */
    void setTo(float value) {
        cancel();
        mValue = value;
        mTarget = value;
        mVelocity = 0f;
        mCallback.onValue(mValue);
    }

    /** Animate to a target value. The velocity is kept when the target changes. */
    void animateTo(float target) {
        mTarget = target;
        if (!mRunning) {
            mRunning = true;
            mLastFrameNanos = 0L;
            mChoreographer.postFrameCallback(mFrame);
        }
    }

    /** Goes to the same target again, from 0. */
    void restart() {
        final float target = mTarget;
        setTo(0f);
        animateTo(target);
    }

    void cancel() {
        if (mRunning) {
            mRunning = false;
            mChoreographer.removeFrameCallback(mFrame);
        }
        mVelocity = 0f;
    }

    private void onFrame(long frameTimeNanos) {
        if (!mRunning) return;
        float dt = mLastFrameNanos == 0L ? 1f / 60f : (frameTimeNanos - mLastFrameNanos) / 1e9f;
        mLastFrameNanos = frameTimeNanos;
        dt = Math.max(0f, Math.min(dt, 0.05f));
        final int steps = Math.max(1, (int) Math.ceil(dt / MAX_STEP_SECONDS));
        final float h = dt / steps;
        for (int i = 0; i < steps; i++) {
            final float accel = -STIFFNESS * (mValue - mTarget) - DAMPING * mVelocity;
            mVelocity += accel * h;
            mValue += mVelocity * h;
        }
        if (Math.abs(mValue - mTarget) < MIN_VISIBLE && Math.abs(mVelocity) < MIN_VISIBLE * 10f) {
            mRunning = false;
            mValue = mTarget;
            mVelocity = 0f;
            mCallback.onValue(mValue);
            mCallback.onSettled(mValue);
            return;
        }
        mCallback.onValue(mValue);
        mChoreographer.postFrameCallback(mFrame);
    }
}
