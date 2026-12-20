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
 * Draws a One UI style notification card: a light, translucent colour with a bright line at its edge,
 * over the soft picture that the shade already has behind it. There is no blur and no shader, and the
 * card is never drawn again only because it moved.
 *
 * Main thread only.
 */
final class NotificationCard implements AxNotificationStyle.Listener {
    private static final float EDGE_DP = 1.1f;
    private static final int EDGE_ALPHA = 0x80;

    private final View mView;
    private final AxNotificationStyle mStyle;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final float[] mRadii = new float[8];

    private boolean mAllowed;
    private boolean mOnKeyguard;

    NotificationCard(View view) {
        mView = view;
        mStyle = AxNotificationStyle.get(view.getContext());
        mEdgePaint.setStyle(Paint.Style.STROKE);
    }

    /** Whether the card may be drawn in this style at all. */
    boolean isActive() {
        return mAllowed && mStyle.isOneUiStyle();
    }

    /** Whether the card is drawn in this style now. */
    boolean isShown() {
        return isActive() && !mOnKeyguard;
    }

    /**
     * @param allowed false for a card with a color of its own, a heads up and the always-on display
     * @param onKeyguard whether the card is on the lock screen, see {@link NotificationLens}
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
        final int opacity = Math.min(255, alpha);
        final int color =
                AxNotificationStyle.getCardColor(mView.getResources().getConfiguration());
        mPaint.setColor(
                ColorUtils.setAlphaComponent(color, Color.alpha(color) * opacity / 255));
        drawShape(canvas, bounds, 0f, topRadius, bottomRadius, mPaint);

        if (!mStyle.hasEdge()) return true;
        final float width = EDGE_DP * mView.getResources().getDisplayMetrics().density;
        mEdgePaint.setColor(ColorUtils.setAlphaComponent(Color.WHITE, EDGE_ALPHA * opacity / 255));
        mEdgePaint.setStrokeWidth(width);
        drawShape(canvas, bounds, width / 2f, topRadius, bottomRadius, mEdgePaint);
        return true;
    }

    private void drawShape(Canvas canvas, Rect bounds, float inset, float topRadius,
            float bottomRadius, Paint paint) {
        final float left = bounds.left + inset;
        final float top = bounds.top + inset;
        final float right = bounds.right - inset;
        final float bottom = bounds.bottom - inset;
        final float topCorner = Math.max(0f, topRadius - inset);
        final float bottomCorner = Math.max(0f, bottomRadius - inset);
        if (topCorner == bottomCorner) {
            canvas.drawRoundRect(left, top, right, bottom, topCorner, topCorner, paint);
            return;
        }
        for (int i = 0; i < mRadii.length; i++) {
            mRadii[i] = i < 4 ? topCorner : bottomCorner;
        }
        mPath.rewind();
        mPath.addRoundRect(left, top, right, bottom, mRadii, Path.Direction.CW);
        canvas.drawPath(mPath, paint);
    }
}
