/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.keyguard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;

/**
 * Paints one iOS 26 style glass key: a very clear round fill, a soft sheen at the top and a
 * thin conic rim that is bright on two opposite edges.
 *
 * <p>Shaders are only rebuilt when the key size changes, so drawing allocates nothing and the
 * key is recorded once into its RenderNode; it costs nothing while the bouncer is idle. The
 * wallpaper behind it is already blurred by Axion's own bouncer blur, so no per-key blur is
 * needed (keeps Adreno 610 smooth).
 */
final class AxGlassKeyPainter {
    private static final int[] RIM_COLORS = {
            0xFFFFFFFF, 0x59FFFFFF, 0x2EFFFFFF, 0xD9FFFFFF, 0x40FFFFFF, 0x2EFFFFFF, 0xFFFFFFFF};
    private static final float[] RIM_STOPS = {0f, 0.22f, 0.38f, 0.52f, 0.70f, 0.86f, 1f};
    // CSS "conic-gradient(from 200deg ...)" starts at 12 o'clock, Android sweeps from 3 o'clock.
    private static final float RIM_ROTATION = 110f;

    private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mCx = Float.NaN;
    private float mCy = Float.NaN;
    private float mRadius = -1f;

    AxGlassKeyPainter(Context context) {
        final float density = context.getResources().getDisplayMetrics().density;
        mFill.setStyle(Paint.Style.FILL);
        mSheen.setStyle(Paint.Style.FILL);
        mEdge.setStyle(Paint.Style.FILL);
        mRim.setStyle(Paint.Style.STROKE);
        mRim.setStrokeWidth(1.1f * density);
    }

    void setTint(int argb) {
        mFill.setColor(argb);
    }

    /** Places the key; cheap when nothing changed. */
    void setCircle(float cx, float cy, float radius) {
        if (cx == mCx && cy == mCy && radius == mRadius) {
            return;
        }
        mCx = cx;
        mCy = cy;
        mRadius = radius;
        if (radius <= 0f) {
            mSheen.setShader(null);
            mEdge.setShader(null);
            mRim.setShader(null);
            return;
        }
        mSheen.setShader(new RadialGradient(cx - 0.4f * radius, cy - radius, 1.5f * radius,
                new int[] {0x29FFFFFF, 0x00FFFFFF}, new float[] {0f, 0.6f},
                Shader.TileMode.CLAMP));
        // The thick edge of the glass: clear in the middle, lighter towards the rim.
        mEdge.setShader(new RadialGradient(cx, cy, radius,
                new int[] {0x00FFFFFF, 0x00FFFFFF, 0x12FFFFFF, 0x38FFFFFF},
                new float[] {0f, 0.66f, 0.88f, 1f}, Shader.TileMode.CLAMP));
        SweepGradient rim = new SweepGradient(cx, cy, RIM_COLORS, RIM_STOPS);
        Matrix m = new Matrix();
        m.setRotate(RIM_ROTATION, cx, cy);
        rim.setLocalMatrix(m);
        mRim.setShader(rim);
    }

    void draw(Canvas canvas) {
        if (mRadius <= 0f) {
            return;
        }
        canvas.drawCircle(mCx, mCy, mRadius, mFill);
        canvas.drawCircle(mCx, mCy, mRadius, mEdge);
        canvas.drawCircle(mCx, mCy, mRadius, mSheen);
        canvas.drawCircle(mCx, mCy, mRadius - mRim.getStrokeWidth() / 2f, mRim);
    }
}
