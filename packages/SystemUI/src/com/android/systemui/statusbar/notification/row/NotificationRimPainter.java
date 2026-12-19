/*
 * Copyright (C) 2026 Lunaris AOSP
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;

import java.util.Arrays;

/**
 * Paints the glass rim of a rounded rect: a thin edge line and a glow that fades inwards, brighter
 * at the bottom than at the top.
 *
 * This is the classic style of the Lunaris AxBlurRimPainter with its default values. It is slow,
 * {@link NotificationRim} only uses it to render small bitmaps that are then reused.
 */
final class NotificationRimPainter {
    private static final float[] EDGE_DEPTHS = {0f, 0.2f, 0.5f, 0.8f, 1f};
    private static final float[] EDGE_ALPHAS = {0f, 0.7f, 1f, 0.5f, 0f};
    private static final float[] GLOW_DEPTHS = {0f, 0.08f, 0.2f, 0.4f, 0.65f, 1f};
    private static final float[] GLOW_ALPHAS = {0f, 1f, 0.72f, 0.38f, 0.12f, 0f};

    private static final float TOP_ALPHA = 0.14f;
    private static final float BOTTOM_ALPHA = 0.5f;
    private static final float SIDE_ALPHA = 0f;
    private static final float EDGE_WIDTH_DP = 0.8f;
    static final float GLOW_DEPTH_DP = 12.5f;
    private static final float GLOW_ALPHA = 0.3f;
    private static final float CORNER_ALPHA_SCALE = 0.8f;
    private static final float CORNER_TAPER_POWER = 6.8f;

    private final Paint mPaint = new Paint();
    private final Paint mLayerPaint = new Paint();

    void draw(Canvas canvas, RectF rect, float radius, float density) {
        final Path outline = new Path();
        outline.addRoundRect(rect, radius, radius, Path.Direction.CW);
        final PathMeasure measure = new PathMeasure(outline, true);
        final float length = measure.getLength();
        if (length <= 0f) return;

        // The outline runs clockwise, so this is always the inward normal.
        final int count = Math.max(16, Math.min(2048, (int) Math.ceil(length / 2f)));
        final float[] points = new float[count * 2];
        final float[] normals = new float[count * 2];
        final float[] position = new float[2];
        final float[] tangent = new float[2];
        for (int i = 0; i < count; i++) {
            measure.getPosTan(length * i / count, position, tangent);
            points[i * 2] = position[0];
            points[i * 2 + 1] = position[1];
            normals[i * 2] = -tangent[1];
            normals[i * 2 + 1] = tangent[0];
        }

        final float maxDepth = Math.min(rect.width(), rect.height()) * 0.45f;
        canvas.save();
        canvas.clipPath(outline);
        drawMesh(canvas, rect, points, normals, Math.min(GLOW_DEPTH_DP * density, maxDepth),
                GLOW_DEPTHS, GLOW_ALPHAS, GLOW_ALPHA);
        drawMesh(canvas, rect, points, normals, Math.min(EDGE_WIDTH_DP * density, maxDepth),
                EDGE_DEPTHS, EDGE_ALPHAS, 1f);
        canvas.restore();
    }

    private void drawMesh(Canvas canvas, RectF rect, float[] points, float[] normals,
            float depth, float[] depths, float[] alphas, float opacity) {
        final int count = points.length / 2;
        final float[] vertices = new float[count * depths.length * 2];
        final int[] colors = new int[count * depths.length];
        final short[] indices = new short[count * (depths.length - 1) * 6];

        // Do not let the mesh fold over itself where the corner is tighter than the glow is deep.
        final float[] depthLimits = new float[count];
        final float[] normalChanges = new float[count];
        Arrays.fill(depthLimits, depth);
        for (int i = 0; i < count; i++) {
            final int previous = (i + count - 1) % count;
            final int next = (i + 1) % count;
            final float change = (float) Math.hypot(
                    normals[next * 2] - normals[previous * 2],
                    normals[next * 2 + 1] - normals[previous * 2 + 1]);
            normalChanges[i] = change;
            if (change > 0.0001f) {
                final float distance = (float) Math.hypot(
                        points[next * 2] - points[previous * 2],
                        points[next * 2 + 1] - points[previous * 2 + 1]);
                depthLimits[i] = Math.min(depth, distance / change * 0.95f);
            }
        }

        // Use the full 8 bits inside the layer and bring the rim down to its alpha afterwards.
        final float maxAlpha = 255f * Math.max(TOP_ALPHA, Math.max(BOTTOM_ALPHA, SIDE_ALPHA))
                * opacity;
        final float normalization = 255f / maxAlpha;
        for (int i = 0; i < count; i++) {
            final float nx = normals[i * 2];
            final float ny = normals[i * 2 + 1];
            final float curvature = Math.min(1f, normalChanges[i] / 0.002f);
            final float diagonal = Math.min(1f, 2f * Math.abs(nx * ny));
            final float corner = (float) Math.pow(diagonal, CORNER_TAPER_POWER) * curvature;
            final float alphaScale = 1f - corner * (1f - CORNER_ALPHA_SCALE);
            final float edgeAlpha = SIDE_ALPHA
                    + Math.abs(ny) * ((ny >= 0f ? TOP_ALPHA : BOTTOM_ALPHA) - SIDE_ALPHA);
            final float peakAlpha = 255f * edgeAlpha * alphaScale * opacity * normalization;
            for (int level = 0; level < depths.length; level++) {
                final int vertex = level * count + i;
                final float inset = depthLimits[i] * depths[level];
                vertices[vertex * 2] = points[i * 2] + nx * inset;
                vertices[vertex * 2 + 1] = points[i * 2 + 1] + ny * inset;
                final int alpha = Math.max(0, Math.min(255, Math.round(peakAlpha * alphas[level])));
                colors[vertex] = Color.argb(alpha, 255, 255, 255);
            }
        }

        int index = 0;
        for (int level = 0; level < depths.length - 1; level++) {
            for (int i = 0; i < count; i++) {
                final int outer = level * count + i;
                final int outerNext = level * count + (i + 1) % count;
                final int inner = outer + count;
                final int innerNext = outerNext + count;
                indices[index++] = (short) outer;
                indices[index++] = (short) outerNext;
                indices[index++] = (short) inner;
                indices[index++] = (short) inner;
                indices[index++] = (short) outerNext;
                indices[index++] = (short) innerNext;
            }
        }

        mPaint.setColor(Color.WHITE);
        mLayerPaint.setAlpha(Math.round(maxAlpha));
        final int layer = canvas.saveLayer(rect, mLayerPaint);
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, vertices.length, vertices, 0, null, 0,
                colors, 0, indices, 0, indices.length, mPaint);
        canvas.restoreToCount(layer);
    }
}
