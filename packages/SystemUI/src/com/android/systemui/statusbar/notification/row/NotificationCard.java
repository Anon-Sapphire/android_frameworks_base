/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.View;

import com.android.internal.graphics.ColorUtils;

/**
 * Draws a One UI style notification card: one flat, translucent colour over the soft picture that the
 * shade already has behind it. There is no blur and no shader, and the card is never drawn again
 * only because it moved.
 *
 * Main thread only.
 */
final class NotificationCard implements AxNotificationStyle.Listener {
    private final View mView;
    private final AxNotificationStyle mStyle;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final float[] mRadii = new float[8];

    private boolean mAllowed;
    private boolean mOnKeyguard;

    NotificationCard(View view) {
        mView = view;
        mStyle = AxNotificationStyle.get(view.getContext());
    }

    /** Whether the card may be drawn in this style at all. */
    boolean isActive() {
        return mAllowed && mStyle.isOneUiStyle();
    }

    /**
     * @param allowed false for a card with a color of its own, a heads up and the always-on display
     * @param onKeyguard whether the card is on the lock screen, where it keeps its blur
     */
    void setState(boolean allowed, boolean onKeyguard) {
        if (mAllowed == allowed && mOnKeyguard == onKeyguard) return;
        mAllowed = allowed;
        mOnKeyguard = onKeyguard;
        if (mStyle.isOneUiStyle()) mView.invalidate();
    }

    void onAttached() {
        mStyle.addListener(this);
    }

    void onDetached() {
        mStyle.removeListener(this);
    }

    @Override
    public void onNotificationStyleChanged() {
        mView.invalidate();
    }

    /** Returns false, and draws nothing, if the card has to be drawn without this style. */
    boolean draw(Canvas canvas, Rect bounds, float topRadius, float bottomRadius, int alpha) {
        if (!isActive() || mOnKeyguard || alpha <= 0 || bounds.isEmpty()) return false;
        mPaint.setColor(getColor(alpha));
        if (topRadius == bottomRadius) {
            canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    topRadius, topRadius, mPaint);
            return true;
        }
        for (int i = 0; i < mRadii.length; i++) {
            mRadii[i] = i < 4 ? topRadius : bottomRadius;
        }
        mPath.rewind();
        mPath.addRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, mRadii,
                Path.Direction.CW);
        canvas.drawPath(mPath, mPaint);
        return true;
    }

    /** The colour of a card that has this alpha, 0 to 255. */
    int getColor(int alpha) {
        final int color =
                AxNotificationStyle.getCardColor(mView.getResources().getConfiguration());
        return ColorUtils.setAlphaComponent(color,
                Color.alpha(color) * Math.max(0, Math.min(255, alpha)) / 255);
    }
}
