/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.ArraySet;
import android.util.LruCache;
import android.view.View;

/**
 * Glass rim of the notification cards, on if secure/ax_notification_rim is 1.
 *
 * The rim only depends on the corner radius: between the corners it is the same in every column, and
 * there is none at the sides. So it is painted once per radius into a small alpha bitmap, and a card
 * of any size is made out of pieces of that. No layers, meshes or blurs while scrolling or resizing.
 *
 * Main thread only.
 */
final class NotificationRim {
    private static final String KEY = "ax_notification_rim";
    /** Corner radii are rounded to this, the corner itself is then off by less than half a pixel. */
    private static final int RADIUS_STEP_PX = 2;
    /** Keeps the stretched column away from the corners. */
    private static final int CORNER_PADDING_PX = 6;
    private static final int MAX_CACHED_RIMS = 48;

    private static NotificationRim sInstance;

    private final ContentResolver mResolver;
    private final ArraySet<View> mViews = new ArraySet<>();
    private final LruCache<Integer, Rim> mRims = new LruCache<>(MAX_CACHED_RIMS);
    private final NotificationRimPainter mPainter = new NotificationRimPainter();
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect mSrc = new Rect();
    private final Rect mDst = new Rect();
    private final ContentObserver mObserver =
            new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    updateEnabled();
                }
            };
    private boolean mEnabled;
    private float mDensity;

    private NotificationRim(Context context) {
        mResolver = context.getContentResolver();
        mPaint.setColor(Color.WHITE);
    }

    static NotificationRim getInstance(Context context) {
        if (sInstance == null) {
            sInstance = new NotificationRim(context);
        }
        return sInstance;
    }

    /** Redraw this view whenever the rim is switched on or off. */
    void addView(View view) {
        if (mViews.isEmpty()) {
            mResolver.registerContentObserver(Settings.Secure.getUriFor(KEY), false, mObserver,
                    UserHandle.USER_ALL);
            updateEnabled();
        }
        mViews.add(view);
    }

    void removeView(View view) {
        if (mViews.remove(view) && mViews.isEmpty()) {
            mResolver.unregisterContentObserver(mObserver);
        }
    }

    private void updateEnabled() {
        final boolean enabled = Settings.Secure.getIntForUser(mResolver, KEY, 0,
                UserHandle.USER_CURRENT) == 1;
        if (mEnabled == enabled) return;
        mEnabled = enabled;
        if (!enabled) {
            mRims.evictAll();
        }
        for (int i = 0; i < mViews.size(); i++) {
            mViews.valueAt(i).invalidate();
        }
    }

    void draw(Canvas canvas, Rect bounds, float topRadius, float bottomRadius, float density,
            int alpha) {
        if (!mEnabled || alpha <= 0 || bounds.isEmpty()) return;
        if (mDensity != density) {
            mDensity = density;
            mRims.evictAll();
        }
        mPaint.setAlpha(Math.min(255, alpha));

        // Each half takes at most half of a card that is too low for both.
        final float maxRadius = Math.min(bounds.width(), bounds.height()) / 2f;
        final Rim top = getRim(Math.min(topRadius, maxRadius));
        final int topHeight = Math.min(top.corner, bounds.height() / 2);
        drawStrip(canvas, top, 0, bounds.left, bounds.right, bounds.top, topHeight);

        final Rim bottom = getRim(Math.min(bottomRadius, maxRadius));
        final int bottomHeight = Math.min(bottom.corner, bounds.height() - topHeight);
        drawStrip(canvas, bottom, bottom.size - bottomHeight, bounds.left, bounds.right,
                bounds.bottom - bottomHeight, bottomHeight);
    }

    /** Draws the rows from srcTop on: left corner, stretched middle, right corner. */
    private void drawStrip(Canvas canvas, Rim rim, int srcTop, int left, int right, int top,
            int height) {
        final int corner = Math.min(rim.corner, (right - left) / 2);
        drawPiece(canvas, rim, 0, corner, srcTop, left, left + corner, top, height);
        final int middle = rim.size / 2;
        drawPiece(canvas, rim, middle, middle + 1, srcTop, left + corner, right - corner, top,
                height);
        drawPiece(canvas, rim, rim.size - corner, rim.size, srcTop, right - corner, right, top,
                height);
    }

    private void drawPiece(Canvas canvas, Rim rim, int srcLeft, int srcRight, int srcTop,
            int left, int right, int top, int height) {
        if (right <= left || height <= 0) return;
        mSrc.set(srcLeft, srcTop, srcRight, srcTop + height);
        mDst.set(left, top, right, top + height);
        canvas.drawBitmap(rim.bitmap, mSrc, mDst, mPaint);
    }

    private Rim getRim(float radius) {
        final int key = Math.max(0, Math.round(radius / RADIUS_STEP_PX)) * RADIUS_STEP_PX;
        Rim rim = mRims.get(key);
        if (rim == null) {
            rim = new Rim(mPainter, key, mDensity);
            mRims.put(key, rim);
        }
        return rim;
    }

    /** The rim of a square card that is just big enough for its corners. */
    private static final class Rim {
        final int corner;
        final int size;
        final Bitmap bitmap;

        Rim(NotificationRimPainter painter, int radius, float density) {
            final float glow = NotificationRimPainter.GLOW_DEPTH_DP * density;
            corner = (int) Math.ceil(Math.max(radius, glow)) + CORNER_PADDING_PX;
            // The painter limits the glow to 45% of the size.
            size = Math.max(corner * 2 + 1, (int) Math.ceil(glow / 0.45f) + 1);
            final Bitmap argb = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            painter.draw(new Canvas(argb), new RectF(0, 0, size, size), radius, density);
            bitmap = argb.extractAlpha();
            argb.recycle();
            bitmap.prepareToDraw();
        }
    }
}
