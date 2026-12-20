/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Trace;
import android.util.Log;
import android.view.Display;

/**
 * Draws the screenshot as the shade background. {@code drawScale} is how many view pixels one bitmap pixel covers (the
 * bitmap can be shrunk further by AxBlur), and {@code blurred} says the bitmap is already blurred, so no black base
 * and no RenderEffect are needed.
 */
final class ScreenshotDrawable extends Drawable {
    final Bitmap bitmap;
    /** True when the bitmap is already blurred (by SurfaceFlinger or by AxBlur). */
    final boolean blurred;
    private final Context mContext;
    private final int mInitRotation;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    // The bitmap is drawn drawScale times bigger and bleeds drawScale px over every edge, so edges stay filled.
    private final Rect mRect;
    private final float mBitmapCenterX;
    private final float mBitmapCenterY;

    ScreenshotDrawable(Context context, Bitmap bitmap, int initRotation, boolean blurred, int drawScale) {
        this.mContext = context;
        this.bitmap = bitmap;
        this.mInitRotation = initRotation;
        this.blurred = blurred;
        final int s = Math.max(1, drawScale);
        mRect = new Rect(-s, -s, bitmap.getWidth() * s + s, bitmap.getHeight() * s + s);
        mBitmapCenterX = bitmap.getWidth() * s / 2f;
        mBitmapCenterY = bitmap.getHeight() * s / 2f;
    }

    /** The blurred screenshot for surfaces above it, if it is drawn at left and top of the window. */
    AxShadeBackdrop.Picture getPicture(int left, int top) {
        if (!blurred) return null;
        return new AxShadeBackdrop.Picture(bitmap, left + mRect.left, top + mRect.top,
                mRect.width(), mRect.height());
    }

    @Override
    public void draw(Canvas canvas) {
        Trace.beginSection("ScreenshotHelper:draw");
        try {
            // Rotation of the display now versus when the screenshot was taken.
            final Display display = mContext.getDisplay();
            final int rotation = display != null ? display.getRotation() : mInitRotation;
            final float degrees = (rotation - mInitRotation) * 90f;
            // Blur done in the app (RenderEffect) leaves transparent edges, so start from black.
            if (!blurred) canvas.drawColor(Color.BLACK);
            if (bitmap.isRecycled()) return;
            if (degrees == 0f) {
                canvas.drawBitmap(bitmap, null, mRect, mPaint);
            } else {
                canvas.save();
                final Rect b = getBounds();
                canvas.translate(b.width() / 2f, b.height() / 2f);
                canvas.rotate(-degrees);
                canvas.translate(-mBitmapCenterX, -mBitmapCenterY);
                canvas.drawBitmap(bitmap, null, mRect, mPaint);
                canvas.restore();
            }
        } catch (Throwable t) {
            Log.e("ScreenshotHelper", "draw failed", t);
        } finally {
            Trace.endSection();
        }
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }

    @Override
    public void setAlpha(int alpha) {}

    @Override
    public void setColorFilter(ColorFilter colorFilter) {}
}
