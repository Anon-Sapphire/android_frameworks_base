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
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Trace;
import android.util.Log;
import android.view.Display;

import com.android.systemui.qs.flags.MistQsMode;

/**
 * Draws the screenshot as the shade background. {@code drawScale} is how many view pixels one bitmap pixel covers (the
 * bitmap can be shrunk further by AxBlur), and {@code blurred} says the bitmap is already blurred, so no black base
 * and no RenderEffect are needed.
 */
final class ScreenshotDrawable extends Drawable {
    final Bitmap bitmap;
    /** The same picture with little blur and no tint, or null. */
    final Bitmap light;
    /** The screenshot for clear glass, only a little smoothed, or null. */
    final Bitmap sharp;
    /** The same for the small tiles, softer, or null. */
    final Bitmap drops;
    /** True when the bitmap is already blurred (by SurfaceFlinger or by AxBlur). */
    final boolean blurred;
    /**
     * Brings back the colours that the grey tint of the picture took (see HyperScreenshotBlurConfig),
     * and keeps the brightest parts dark enough for white text. Costs no extra layer.
     */
    private static final float SATURATION = 2.4f;
    private static final float GAIN = 0.68f;
    private static final float OFFSET = -14f;
    /** The light picture has no tint. It gets dark too, so that the screen does so from the start. */
    private static final float LIGHT_SATURATION = 1.2f;
    private static final float LIGHT_GAIN = 0.55f;
    /** Part of the way in which the light picture comes in. The soft one starts before that is done. */
    private static final float LIGHT_END = 0.35f;
    private static final float SOFT_START = 0.2f;

    private final Context mContext;
    private final int mInitRotation;
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    // The bitmap is drawn drawScale times bigger and bleeds drawScale px over every edge, so edges stay filled.
    private final Rect mRect;
    private final Paint mLightPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private float mRatio = 1f;
    private final int mSharpScale;
    private final float mBitmapCenterX;
    private final float mBitmapCenterY;

    ScreenshotDrawable(Context context, Bitmap bitmap, Bitmap light, Bitmap sharp, Bitmap drops,
            int initRotation, boolean blurred, int drawScale, int sharpScale) {
        this.mContext = context;
        this.bitmap = bitmap;
        this.light = light;
        this.sharp = sharp;
        this.drops = drops;
        mSharpScale = sharpScale;
        this.mInitRotation = initRotation;
        this.blurred = blurred;
        if (MistQsMode.isGlass()) {
            mPaint.setColorFilter(colors(SATURATION, GAIN, OFFSET));
            mLightPaint.setColorFilter(colors(LIGHT_SATURATION, LIGHT_GAIN, 0f));
        }
        final int s = Math.max(1, drawScale);
        mRect = new Rect(-s, -s, bitmap.getWidth() * s + s, bitmap.getHeight() * s + s);
        mBitmapCenterX = bitmap.getWidth() * s / 2f;
        mBitmapCenterY = bitmap.getHeight() * s / 2f;
    }

    /**
     * How far the blur has come, 0 to 1. With a light picture the blur grows: that one covers the sharp
     * screen first, and the soft one covers it. Each is drawn with its own alpha, without a layer.
     */
    void setRatio(float ratio) {
        if (mRatio == ratio) return;
        mRatio = ratio;
        invalidateSelf();
    }

    /** Whether nothing behind can be seen through the picture, drawn in an area of this size. */
    boolean covers(int width, int height) {
        if (!blurred || bitmap.isRecycled() || mRect.right < width || mRect.bottom < height) {
            return false;
        }
        if (light == null ? mRatio < 1f : mRatio < LIGHT_END || light.isRecycled()) return false;
        return fitsRotation();
    }

    /** Whether the display is turned the same way as when the picture was taken. */
    boolean fitsRotation() {
        final Display display = mContext.getDisplay();
        return display != null && display.getRotation() == mInitRotation;
    }

    private void drawPictures(Canvas canvas) {
        float soft = mRatio;
        if (light != null) {
            soft = Math.max(0f, (mRatio - SOFT_START) / (1f - SOFT_START));
            if (soft < 1f && !light.isRecycled()) {
                mLightPaint.setAlpha(Math.round(255f * Math.min(1f, mRatio / LIGHT_END)));
                canvas.drawBitmap(light, null, mRect, mLightPaint);
            }
        }
        if (soft <= 0f) return;
        mPaint.setAlpha(Math.round(255f * Math.min(1f, soft)));
        canvas.drawBitmap(bitmap, null, mRect, mPaint);
    }

    private static ColorFilter colors(float saturation, float gain, float offset) {
        final ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(saturation);
        matrix.postConcat(new ColorMatrix(new float[] {
                gain, 0f, 0f, 0f, offset,
                0f, gain, 0f, 0f, offset,
                0f, 0f, gain, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
        }));
        return new ColorMatrixColorFilter(matrix);
    }

    /** The blurred screenshot for surfaces above it, if it is drawn at left and top of the window. */
    AxShadeBackdrop.Picture getPicture(int left, int top) {
        if (!blurred) return null;
        AxShadeBackdrop.Picture clear = null;
        AxShadeBackdrop.Picture small = null;
        if (sharp != null) {
            final float width = sharp.getWidth() * mSharpScale;
            final float height = sharp.getHeight() * mSharpScale;
            clear = new AxShadeBackdrop.Picture(sharp, left, top, width, height);
            if (drops != null) {
                small = new AxShadeBackdrop.Picture(drops, left, top, width, height);
            }
        }
        return new AxShadeBackdrop.Picture(bitmap, left + mRect.left, top + mRect.top,
                mRect.width(), mRect.height(), clear, small);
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
                drawPictures(canvas);
            } else {
                canvas.save();
                final Rect b = getBounds();
                canvas.translate(b.width() / 2f, b.height() / 2f);
                canvas.rotate(-degrees);
                canvas.translate(-mBitmapCenterX, -mBitmapCenterY);
                drawPictures(canvas);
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
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void setAlpha(int alpha) {}

    @Override
    public void setColorFilter(ColorFilter colorFilter) {}
}
