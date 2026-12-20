/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;

import com.android.internal.graphics.ColorUtils;
import com.android.systemui.keyguard.ui.blur.KeyguardStaticBlur;
import com.android.systemui.res.R;
import com.android.systemui.scrim.ScrimView;
import com.android.systemui.shade.axion.AxShadeBackdrop;

/**
 * Draws an iOS style notification card: a clear pane that bends what is behind it at its edge.
 *
 * What is behind it comes from one small picture that was made before, so a card costs one texture
 * read per pixel and no blur. The card is only drawn again when it moved over the picture or when
 * the picture, its alpha or the scrim over it changed. Without a picture {@link #draw} returns
 * false, and the card looks like it does without this style.
 *
 * Main thread only.
 */
final class NotificationLens implements ViewTreeObserver.OnPreDrawListener,
        AxNotificationStyle.Listener {
    private static final String TAG = "NotificationLens";

    private static final float EDGE_DP = 15f;
    private static final float BEND_DP = 22f;
    private static final float LINE_DP = 0.9f;
    /** Only for the picture of the lock screen, that of the shade is soft already. */
    private static final float KEYGUARD_BLUR_DP = 6f;
    /** Keeps the text, which is light at night and dark by day, readable on any wallpaper. */
    private static final int WASH_NIGHT = 0x2E3A3F4A;
    private static final int WASH_DAY = 0x80FFFFFF;

    private static final String SHADER = """
            uniform shader picture;
            uniform float2 origin;
            uniform float2 size;
            uniform float2 radii;
            uniform float2 pictureScale;
            uniform float2 pictureOffset;
            uniform float edge;
            uniform float bend;
            uniform float line;
            uniform float4 scrim;
            uniform float4 wash;
            uniform float pictureAlpha;

            half4 main(float2 xy) {
                float2 center = size * 0.5;
                float2 p = xy - origin - center;
                float radius = p.y < 0.0 ? radii.x : radii.y;
                float2 q = abs(p) - center + float2(radius);
                float2 outer = max(q, float2(0.0));
                float reach = length(outer);
                float inside = radius - reach - min(max(q.x, q.y), 0.0);

                float2 normal = float2(0.0, 1.0);
                if (q.x > 0.0 && q.y > 0.0) {
                    normal = outer / max(reach, 0.001);
                } else if (q.x > q.y) {
                    normal = float2(1.0, 0.0);
                }
                normal *= sign(p);

                float near = 1.0 - clamp(inside / edge, 0.0, 1.0);
                near *= near;
                float2 at = (xy - normal * near * bend) * pictureScale + pictureOffset;
                float3 color = float3(picture.eval(at).rgb);
                color = color * (1.0 - scrim.a) + scrim.rgb;
                color = color * (1.0 - wash.a) + wash.rgb;
                float4 card = mix(wash, float4(color, 1.0), pictureAlpha);

                float rim = 1.0 - smoothstep(line * 0.6, line * 1.6, inside);
                rim *= 0.2 + 0.4 * abs(dot(normal, float2(0.6, 0.8)));
                rim += near * 0.06;
                card = card * (1.0 - rim) + float4(rim);
                return half4(card * clamp(inside + 0.5, 0.0, 1.0));
            }
            """;

    /** The shader does not work on this device: do not try again. */
    private static boolean sFailed;

    private final View mView;
    private final AxNotificationStyle mStyle;
    private final Paint mPaint = new Paint();
    private final int[] mLocation = new int[2];

    private boolean mAllowed;
    private boolean mOnKeyguard;
    private boolean mAggregatedVisible;
    private ViewTreeObserver mObserver;
    private KeyguardStaticBlur.Painter mKeyguardPainter;
    private ScrimView mScrimBehind;
    private ScrimView mScrimNotifications;
    private RuntimeShader mShader;
    private Bitmap mShaderBitmap;

    // What the card was last drawn with, or is about to be.
    private boolean mDrawn;
    private int mDrawnX;
    private int mDrawnY;
    private int mDrawnScrim;
    private float mDrawnAlpha;
    private AxShadeBackdrop.Picture mSeenPicture;

    NotificationLens(View view) {
        mView = view;
        mStyle = AxNotificationStyle.get(view.getContext());
    }

    /** Whether the card may be drawn in this style at all. */
    boolean isActive() {
        return mAllowed && mStyle.isIosStyle();
    }

    /**
     * @param allowed false for a card with a color of its own, a heads up and the always-on display
     * @param onKeyguard whether the card is on the lock screen
     */
    void setState(boolean allowed, boolean onKeyguard) {
        if (mAllowed == allowed && mOnKeyguard == onKeyguard) return;
        mAllowed = allowed;
        mOnKeyguard = onKeyguard;
        if (mStyle.isIosStyle()) mView.invalidate();
    }

    void onAttached() {
        mStyle.addListener(this);
        final View root = mView.getRootView();
        mScrimBehind = findScrim(root, R.id.scrim_behind);
        mScrimNotifications = findScrim(root, R.id.scrim_notifications);
        createKeyguardPainter();
        updateFollowing();
    }

    void onDetached() {
        mStyle.removeListener(this);
        stopFollowing();
        mScrimBehind = null;
        mScrimNotifications = null;
        mSeenPicture = null;
        mShaderBitmap = null;
        mShader = null;
        mPaint.setShader(null);
    }

    void onVisibilityAggregated(boolean visible) {
        mAggregatedVisible = visible;
        if (mKeyguardPainter != null) mKeyguardPainter.onVisibilityAggregated(visible);
    }

    @Override
    public void onNotificationStyleChanged() {
        if (createKeyguardPainter() && mView.isAttachedToWindow()) {
            mKeyguardPainter.onViewAttachedToWindow(mView);
            mKeyguardPainter.onVisibilityAggregated(mAggregatedVisible);
        }
        updateFollowing();
        mView.invalidate();
    }

    private static ScrimView findScrim(View root, int id) {
        final View view = root.findViewById(id);
        return view instanceof ScrimView ? (ScrimView) view : null;
    }

    /** Made while the view is being attached, the painter follows the view by itself. */
    private boolean createKeyguardPainter() {
        if (mKeyguardPainter != null || !mStyle.isIosStyle()) return false;
        mKeyguardPainter = new KeyguardStaticBlur.Painter(mView, /* underScrim= */ true);
        return true;
    }

    private void updateFollowing() {
        stopFollowing();
        if (!mStyle.isIosStyle()) return;
        mObserver = mView.getViewTreeObserver();
        mObserver.addOnPreDrawListener(this);
    }

    private void stopFollowing() {
        mDrawn = false;
        if (mObserver == null) return;
        if (mObserver.isAlive()) {
            mObserver.removeOnPreDrawListener(this);
        } else {
            mView.getViewTreeObserver().removeOnPreDrawListener(this);
        }
        mObserver = null;
    }

    /**
     * Every change is remembered here and not when it is drawn. A card that is clipped away is not
     * drawn at all, it must not ask for a new frame forever.
     */
    @Override
    public boolean onPreDraw() {
        if (!mAggregatedVisible || !mAllowed) return true;
        boolean changed = false;
        final AxShadeBackdrop.Picture picture = mOnKeyguard ? null : AxShadeBackdrop.getPicture();
        if (picture != mSeenPicture) {
            mSeenPicture = picture;
            changed = true;
        }
        if (mDrawn) {
            mView.getLocationInWindow(mLocation);
            final int scrim = getScrim();
            final float alpha = getPictureAlpha();
            if (mLocation[0] != mDrawnX || mLocation[1] != mDrawnY || scrim != mDrawnScrim
                    || alpha != mDrawnAlpha) {
                remember(scrim, alpha);
                changed = true;
            }
        }
        if (changed) mView.invalidate();
        return true;
    }

    private void remember(int scrim, float alpha) {
        mDrawnX = mLocation[0];
        mDrawnY = mLocation[1];
        mDrawnScrim = scrim;
        mDrawnAlpha = alpha;
    }

    private float getPictureAlpha() {
        return mOnKeyguard ? 1f : AxShadeBackdrop.getAlpha();
    }

    /** What lies between the picture and the card. */
    private int getScrim() {
        if (mOnKeyguard) {
            return mKeyguardPainter == null ? Color.TRANSPARENT : mKeyguardPainter.getShade();
        }
        final int behind = mScrimBehind == null
                ? Color.TRANSPARENT : KeyguardStaticBlur.getScrimColor(mScrimBehind);
        final int notifications = mScrimNotifications == null
                ? Color.TRANSPARENT : KeyguardStaticBlur.getScrimColor(mScrimNotifications);
        return ColorUtils.compositeColors(notifications, behind);
    }

    /** Returns false, and draws nothing, if the card has to be drawn without this style. */
    boolean draw(Canvas canvas, Rect bounds, float topRadius, float bottomRadius, int alpha) {
        mDrawn = false;
        if (sFailed || !isActive() || alpha <= 0 || bounds.isEmpty()
                || !canvas.isHardwareAccelerated()) {
            return false;
        }
        try {
            return drawCard(canvas, bounds, topRadius, bottomRadius, alpha);
        } catch (RuntimeException e) {
            Log.e(TAG, "Turning the iOS style cards off until SystemUI restarts", e);
            sFailed = true;
            return false;
        }
    }

    private boolean drawCard(Canvas canvas, Rect bounds, float topRadius, float bottomRadius,
            int alpha) {
        final float density = mView.getResources().getDisplayMetrics().density;
        final Bitmap bitmap;
        float left = 0f;
        float top = 0f;
        final float width;
        final float height;
        if (mOnKeyguard) {
            if (mKeyguardPainter == null) return false;
            bitmap = mKeyguardPainter.getPicture(KEYGUARD_BLUR_DP * density);
            width = mView.getRootView().getWidth();
            height = mView.getRootView().getHeight();
        } else {
            final AxShadeBackdrop.Picture picture = AxShadeBackdrop.getPicture();
            if (picture == null) return false;
            bitmap = picture.bitmap;
            left = picture.left;
            top = picture.top;
            width = picture.width;
            height = picture.height;
        }
        if (bitmap == null || bitmap.isRecycled() || width <= 0f || height <= 0f) return false;

        if (mShader == null) mShader = new RuntimeShader(SHADER);
        if (bitmap != mShaderBitmap) {
            final BitmapShader input =
                    new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            input.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            mShader.setInputShader("picture", input);
            mShaderBitmap = bitmap;
        }
        mView.getLocationInWindow(mLocation);
        final int scrim = getScrim();
        final float pictureAlpha = getPictureAlpha();
        final float scaleX = bitmap.getWidth() / width;
        final float scaleY = bitmap.getHeight() / height;
        final float half = Math.min(bounds.width(), bounds.height()) / 2f;
        mShader.setFloatUniform("origin", bounds.left, bounds.top);
        mShader.setFloatUniform("size", bounds.width(), bounds.height());
        mShader.setFloatUniform("radii", Math.min(topRadius, half), Math.min(bottomRadius, half));
        mShader.setFloatUniform("pictureScale", scaleX, scaleY);
        mShader.setFloatUniform("pictureOffset", (mLocation[0] - left) * scaleX,
                (mLocation[1] - top) * scaleY);
        mShader.setFloatUniform("edge", Math.max(1f, Math.min(EDGE_DP * density, half)));
        mShader.setFloatUniform("bend", BEND_DP * density);
        mShader.setFloatUniform("line", LINE_DP * density);
        setPremultiplied("scrim", scrim);
        setPremultiplied("wash", isNight() ? WASH_NIGHT : WASH_DAY);
        mShader.setFloatUniform("pictureAlpha", pictureAlpha);
        mPaint.setShader(mShader);
        mPaint.setAlpha(Math.min(255, alpha));
        canvas.drawRect(bounds, mPaint);
        remember(scrim, pictureAlpha);
        mDrawn = true;
        return true;
    }

    private void setPremultiplied(String name, int color) {
        final float alpha = Color.alpha(color) / 255f;
        mShader.setFloatUniform(name, Color.red(color) / 255f * alpha,
                Color.green(color) / 255f * alpha, Color.blue(color) / 255f * alpha, alpha);
    }

    private boolean isNight() {
        return (mView.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }
}
