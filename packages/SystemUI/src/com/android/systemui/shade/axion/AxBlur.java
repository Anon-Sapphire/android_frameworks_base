/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.graphics.Bitmap;

/**
 * Blurs and tints the screenshot ONCE, on a small copy of it, so nothing has to be blurred on the GPU while the shade
 * moves. Replaces a per-frame RenderEffect (same look: blur radius RATIO in view pixels,
 * then the SRC_ATOP tint), which was heavy on the first frame of every pull.
 *
 * Three box-blur passes approximate a gaussian; edges are clamped like TileMode.CLAMP.
 */
final class AxBlur {
    /** Blur of the light bitmap, in its own pixels. */
    static final float LIGHT_SIGMA = 1.5f;

    /**
     * The picture for the clear tiles is this much smaller than the screenshot, and blurred this much
     * in its own pixels. The tiles bend it, and squeeze it at their edges. Fine patterns of a wallpaper
     * would turn into rings there. Shapes and colours stay clear.
     */
    static final int CLEAR_SHRINK = 2;
    /** The same for the small round tiles, made from the picture above. Only soft colours are left. */
    private static final int DROP_SHRINK = 2;
    private static final float DROP_SIGMA = 2f;

    private AxBlur() {}

    /** How much the screenshot is shrunk again before blurring, so the kernel stays small. */
    static int shrinkFor(float sigma) {
        return Math.max(1, Math.min(8, Math.round(sigma / 12f)));
    }

    /**
     * @param source   the screenshot (may be a hardware bitmap)
     * @param sigma    blur radius measured in pixels of {@code source}
     * @param tintArgb color blended over the result (BlendMode.SRC_ATOP on an opaque image)
     * @param saturation how much stronger the colours of the result get before the tint, 256 is no change
     * @param light    also make a second bitmap without the tint, of the same size and with this blur,
     *                 if it is more than 0
     * @param clearSigma if more than 0, also make a third bitmap for the clear tiles with this blur, in
     *                 pixels of {@code source}, see {@link #CLEAR_SHRINK}, and a fourth one for the
     *                 small ones, of the same area
     * @param clearTint  color blended over the third bitmap
     * @return a new, small, already blurred and tinted bitmap and, or null, the light one and the two
     *         for the clear tiles; null on failure
     */
    static Bitmap[] blurAndTint(Bitmap source, float sigma, int tintArgb, int saturation,
            float light, float clearSigma, int clearTint) {
        final boolean clear = clearSigma > 0f;
        Bitmap soft = null;
        Bitmap small = null;
        try {
            soft = source.copy(Bitmap.Config.ARGB_8888, false);
            if (soft == null) return null;
            final int shrink = shrinkFor(sigma);
            final int w = Math.max(1, soft.getWidth() / shrink);
            final int h = Math.max(1, soft.getHeight() / shrink);
            small = shrink == 1 ? soft : Bitmap.createScaledBitmap(soft, w, h, true);
            final int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            Bitmap lightBitmap = null;
            if (light > 0f) {
                final int[] copy = px.clone();
                boxBlur3(copy, w, h, light);
                lightBitmap = Bitmap.createBitmap(copy, w, h, Bitmap.Config.ARGB_8888);
            }
            boxBlur3(px, w, h, sigma / shrink);
            if (saturation != 256) saturate(px, saturation);
            tint(px, tintArgb);
            final Bitmap clearBitmap = clear
                    ? smallCopy(soft, CLEAR_SHRINK, clearSigma / CLEAR_SHRINK, 256, clearTint) : null;
            return new Bitmap[] {Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), lightBitmap,
                    clearBitmap, clear ? smallCopy(clearBitmap, DROP_SHRINK, DROP_SIGMA, 256, 0)
                            : null};
        } catch (Throwable t) {
            return null;
        } finally {
            if (small != null && small != soft) small.recycle();
            if (soft != null) soft.recycle();
        }
    }

    /** Leaves {@code source} as it is. {@code sigma} is measured in pixels of the copy. */
    private static Bitmap smallCopy(Bitmap source, int shrink, float sigma, int saturation,
            int tintArgb) {
        final int w = Math.max(1, source.getWidth() / shrink);
        final int h = Math.max(1, source.getHeight() / shrink);
        final Bitmap small = Bitmap.createScaledBitmap(source, w, h, true);
        final int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != source) small.recycle();
        boxBlur3(px, w, h, sigma);
        if (saturation != 256) saturate(px, saturation);
        if (tintArgb != 0) tint(px, tintArgb);
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static void saturate(int[] px, int amount) {
        for (int i = 0; i < px.length; i++) {
            final int c = px[i];
            final int r = (c >> 16) & 255;
            final int g = (c >> 8) & 255;
            final int b = c & 255;
            final int grey = (r * 54 + g * 183 + b * 19) >> 8;
            px[i] = 0xFF000000
                    | (channel(grey + (((r - grey) * amount) >> 8)) << 16)
                    | (channel(grey + (((g - grey) * amount) >> 8)) << 8)
                    | channel(grey + (((b - grey) * amount) >> 8));
        }
    }

    private static int channel(int value) {
        return value < 0 ? 0 : Math.min(value, 255);
    }

    private static void boxBlur3(int[] px, int w, int h, float sigma) {
        int width = Math.max(1, Math.round((float) Math.sqrt(4f * sigma * sigma + 1f)));
        if (width % 2 == 0) width++;
        final int r = width / 2;
        final int[] line = new int[Math.max(w, h)];
        for (int pass = 0; pass < 3; pass++) {
            for (int y = 0; y < h; y++) blurLine(px, y * w, 1, w, r, line);
            for (int x = 0; x < w; x++) blurLine(px, x, w, h, r, line);
        }
    }

    /** Running-sum box blur of one row or column; indices outside the line are clamped to its ends. */
    private static void blurLine(int[] px, int start, int stride, int n, int r, int[] line) {
        for (int i = 0; i < n; i++) line[i] = px[start + i * stride];
        int sa = 0, sr = 0, sg = 0, sb = 0;
        for (int k = -r; k <= r; k++) {
            final int c = line[clamp(k, n)];
            sa += c >>> 24;
            sr += (c >> 16) & 255;
            sg += (c >> 8) & 255;
            sb += c & 255;
        }
        final int div = 2 * r + 1;
        for (int i = 0; i < n; i++) {
            px[start + i * stride] = ((sa / div) << 24) | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
            final int add = line[clamp(i + r + 1, n)];
            final int sub = line[clamp(i - r, n)];
            sa += (add >>> 24) - (sub >>> 24);
            sr += ((add >> 16) & 255) - ((sub >> 16) & 255);
            sg += ((add >> 8) & 255) - ((sub >> 8) & 255);
            sb += (add & 255) - (sub & 255);
        }
    }

    private static int clamp(int i, int n) {
        return i < 0 ? 0 : (i >= n ? n - 1 : i);
    }

    /** BlendMode.SRC_ATOP of the tint over an opaque image: result = tint * a + image * (1 - a). */
    private static void tint(int[] px, int tintArgb) {
        final int a = tintArgb >>> 24;
        final int tr = (tintArgb >> 16) & 255;
        final int tg = (tintArgb >> 8) & 255;
        final int tb = tintArgb & 255;
        for (int i = 0; i < px.length; i++) {
            final int c = px[i];
            final int r = (((c >> 16) & 255) * (255 - a) + tr * a) / 255;
            final int g = (((c >> 8) & 255) * (255 - a) + tg * a) / 255;
            final int b = ((c & 255) * (255 - a) + tb * a) / 255;
            px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }
}
