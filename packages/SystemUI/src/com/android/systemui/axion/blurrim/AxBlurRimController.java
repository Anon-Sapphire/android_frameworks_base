/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axion.blurrim;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;

import androidx.annotation.NonNull;

import com.android.axion.blur.BlurEngine;
import com.android.systemui.CoreStartable;
import com.android.systemui.dagger.SysUISingleton;

import java.util.WeakHashMap;

import javax.inject.Inject;

/**
 * Lunaris blur rim on the Axion SystemUI blur surfaces (power menu, lockscreen buttons, popups,
 * compose surfaces). Axion draws them through {@link BlurEngine}; after a blur is drawn the rim is
 * painted with the Lunaris AxBlurRimPainter, like Lunaris AxDialogBlurController does after its
 * blur background. Settings are the Lunaris Settings.Global ax_blur_rim_* keys; off by default.
 *
 * Notification rows are left out: they already draw their own Lunaris rim
 * (NotificationRimPainter). Replaces the RimHook of the LSPosed Axion Lunaris Lite module.
 *
 * With the liquid glass style the blur also gets the Lunaris lens: SurfaceFlinger refracts the
 * backdrop at the edge of the blur region (frameworks_native lens shader, Lunaris 48fbc9f57dca and
 * db3f5ed506e0) and BlurEngine bends its in-window blur the same way, like Lunaris
 * AxDialogBlurController / AxViewBackdropBlur do. Notification rows get no lens either.
 */
@SysUISingleton
public class AxBlurRimController implements CoreStartable, BlurEngine.Decorator,
        BlurEngine.LiquidGlass {
    private static final String[] KEYS = {
            AxBlurCustomization.RIM_ENABLED,
            AxBlurCustomization.RIM_COLOR,
            AxBlurCustomization.RIM_STRENGTH,
            AxBlurCustomization.RIM_TOP_ALPHA,
            AxBlurCustomization.RIM_BOTTOM_ALPHA,
            AxBlurCustomization.RIM_SIDE_ALPHA,
            AxBlurCustomization.RIM_EDGE_WIDTH,
            AxBlurCustomization.RIM_GLOW_DEPTH,
            AxBlurCustomization.RIM_GLOW_ALPHA,
            AxBlurCustomization.RIM_CORNER_WIDTH_SCALE,
            AxBlurCustomization.RIM_CORNER_ALPHA_SCALE,
            AxBlurCustomization.RIM_CORNER_TAPER_POWER,
            AxBlurCustomization.RIM_STYLE,
            AxBlurCustomization.RIM_LIGHT_ANGLE,
            AxBlurCustomization.RIM_LIGHT_INTENSITY,
            AxBlurCustomization.RIM_OPPOSITE_INTENSITY,
            AxBlurCustomization.RIM_LIGHT_ANGLE_RANGE,
            AxBlurCustomization.RIM_GLASS_EDGE_WIDTH,
            AxBlurCustomization.RIM_GLASS_EDGE_POW,
            AxBlurCustomization.RIM_LIQUID_REFRACTION,
            AxBlurCustomization.RIM_LIQUID_BEVEL_WIDTH,
            AxBlurCustomization.RIM_LIQUID_CHROMA,
    };

    private final Context mContext;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final WeakHashMap<Object, AxBlurRimPainter> mPainters = new WeakHashMap<>();
    /** Every view that drew a blur, so a settings change can redraw them at once. */
    private final WeakHashMap<View, Boolean> mViews = new WeakHashMap<>();
    private final Runnable mInvalidateAll = this::invalidateAll;
    private volatile AxBlurCustomization.Rim mRim = AxBlurCustomization.Rim.NONE;

    @Inject
    public AxBlurRimController(Context context) {
        mContext = context;
    }

    @Override
    public void start() {
        final ContentResolver resolver = mContext.getContentResolver();
        final ContentObserver observer = new ContentObserver(mMainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                reload();
            }
        };
        for (String key : KEYS) {
            resolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer);
        }
        reload();
        BlurEngine.setDecorator(this);
        BlurEngine.setLiquidGlass(this);
    }

    @Override
    public void onBlurDrawn(@NonNull BlurEngine engine, @NonNull Canvas canvas, int left, int top,
            int right, int bottom, float[] cornerRadii, float cornerRadius, int alpha,
            @NonNull Object key) {
        final View view = engine.getView();
        synchronized (mViews) {
            if (!mViews.containsKey(view)) mViews.put(view, Boolean.TRUE);
        }
        final AxBlurCustomization.Rim rim = mRim;
        if (!rim.enabled || alpha <= 0 || right <= left || bottom <= top) return;
        if (isNotification(view)) return;
        AxBlurRimPainter painter;
        synchronized (mPainters) {
            painter = mPainters.get(key);
            if (painter == null) {
                painter = new AxBlurRimPainter();
                mPainters.put(key, painter);
            }
        }
        final float[] radii = cornerRadii != null && cornerRadii.length >= 8 ? cornerRadii : null;
        painter.draw(canvas, rim, view.getResources().getDisplayMetrics().density,
                left, top, right, bottom, cornerRadius, radii, alpha);
    }

    /** Lens of a blur surface: the values Lunaris gives BackgroundBlurDrawable.setLiquidGlass. */
    @Override
    public boolean resolve(@NonNull BlurEngine engine, @NonNull Object key, @NonNull float[] out) {
        final AxBlurCustomization.Rim rim = mRim;
        if (!rim.isLiquidGlass() || out.length < 4) return false;
        final View view = engine.getView();
        if (isNotification(view)) return false;
        final float density = view.getResources().getDisplayMetrics().density;
        out[0] = rim.resolveLiquidRefractionPx(density);
        out[1] = rim.resolveLiquidBevelWidthPx(density);
        out[2] = rim.resolveLiquidChroma();
        out[3] = rim.resolveLiquidEdgePower();
        return out[0] > 0f && out[1] > 0f;
    }

    private static boolean isNotification(View v) {
        final String n = v.getClass().getName();
        return n.endsWith(".NotificationBackgroundView") || n.endsWith(".BundleHeaderBlurView");
    }

    /** Main thread: redraw every tracked blur view so slider and switch changes show at once. */
    private void invalidateAll() {
        final Object[] views;
        synchronized (mViews) {
            views = mViews.keySet().toArray();
        }
        for (Object v : views) {
            if (v instanceof View && ((View) v).isAttachedToWindow()) ((View) v).invalidate();
        }
    }

    private void reload() {
        mRim = readRim();
        mMainHandler.removeCallbacks(mInvalidateAll);
        mMainHandler.post(mInvalidateAll);
    }

    /** Same mapping as Lunaris AxBlurCustomization.readRim(). */
    private AxBlurCustomization.Rim readRim() {
        if (getInt(AxBlurCustomization.RIM_ENABLED, 0) == 0) {
            return AxBlurCustomization.Rim.NONE;
        }
        final int style = Math.max(AxBlurCustomization.RIM_STYLE_CLASSIC,
                Math.min(AxBlurCustomization.RIM_STYLE_LIQUID_GLASS, getInt(
                        AxBlurCustomization.RIM_STYLE, AxBlurCustomization.DEFAULT_RIM_STYLE)));
        final int rawAngle = getInt(AxBlurCustomization.RIM_LIGHT_ANGLE,
                AxBlurCustomization.DEFAULT_RIM_LIGHT_ANGLE);
        final float lightAngleDeg = ((rawAngle % 360) + 360) % 360;
        return new AxBlurCustomization.Rim(true,
                getInt(AxBlurCustomization.RIM_COLOR, AxBlurCustomization.DEFAULT_RIM_COLOR),
                percent(AxBlurCustomization.RIM_STRENGTH, AxBlurCustomization.DEFAULT_RIM_STRENGTH),
                percent(AxBlurCustomization.RIM_TOP_ALPHA,
                        AxBlurCustomization.DEFAULT_RIM_TOP_ALPHA),
                percent(AxBlurCustomization.RIM_BOTTOM_ALPHA,
                        AxBlurCustomization.DEFAULT_RIM_BOTTOM_ALPHA),
                percent(AxBlurCustomization.RIM_SIDE_ALPHA,
                        AxBlurCustomization.DEFAULT_RIM_SIDE_ALPHA),
                tenths(AxBlurCustomization.RIM_EDGE_WIDTH,
                        AxBlurCustomization.DEFAULT_RIM_EDGE_WIDTH_TENTHS, 0, 200),
                tenths(AxBlurCustomization.RIM_GLOW_DEPTH,
                        AxBlurCustomization.DEFAULT_RIM_GLOW_DEPTH_TENTHS, 0, 300),
                percent(AxBlurCustomization.RIM_GLOW_ALPHA,
                        AxBlurCustomization.DEFAULT_RIM_GLOW_ALPHA),
                percent(AxBlurCustomization.RIM_CORNER_WIDTH_SCALE,
                        AxBlurCustomization.DEFAULT_RIM_CORNER_WIDTH_SCALE),
                percent(AxBlurCustomization.RIM_CORNER_ALPHA_SCALE,
                        AxBlurCustomization.DEFAULT_RIM_CORNER_ALPHA_SCALE),
                tenths(AxBlurCustomization.RIM_CORNER_TAPER_POWER,
                        AxBlurCustomization.DEFAULT_RIM_CORNER_TAPER_POWER_TENTHS, 1, 80),
                style,
                lightAngleDeg,
                percentRange(AxBlurCustomization.RIM_LIGHT_INTENSITY,
                        AxBlurCustomization.DEFAULT_RIM_LIGHT_INTENSITY, 0, 250),
                percentRange(AxBlurCustomization.RIM_OPPOSITE_INTENSITY,
                        AxBlurCustomization.DEFAULT_RIM_OPPOSITE_INTENSITY, 0, 250),
                percentRange(AxBlurCustomization.RIM_LIGHT_ANGLE_RANGE,
                        AxBlurCustomization.DEFAULT_RIM_LIGHT_ANGLE_RANGE, 15, 100),
                tenths(AxBlurCustomization.RIM_GLASS_EDGE_WIDTH,
                        AxBlurCustomization.DEFAULT_RIM_GLASS_EDGE_WIDTH_TENTHS, 10, 240),
                tenths(AxBlurCustomization.RIM_GLASS_EDGE_POW,
                        AxBlurCustomization.DEFAULT_RIM_GLASS_EDGE_POW_TENTHS, 5, 80),
                percentRange(AxBlurCustomization.RIM_LIQUID_REFRACTION,
                        AxBlurCustomization.DEFAULT_RIM_LIQUID_REFRACTION, 0, 200),
                tenths(AxBlurCustomization.RIM_LIQUID_BEVEL_WIDTH,
                        AxBlurCustomization.DEFAULT_RIM_LIQUID_BEVEL_WIDTH_TENTHS, 20, 400),
                percent(AxBlurCustomization.RIM_LIQUID_CHROMA,
                        AxBlurCustomization.DEFAULT_RIM_LIQUID_CHROMA));
    }

    private int getInt(String key, int fallback) {
        return Settings.Global.getInt(mContext.getContentResolver(), key, fallback);
    }

    private float percent(String key, int fallback) {
        return percentRange(key, fallback, 0, 100);
    }

    private float percentRange(String key, int fallback, int min, int max) {
        return Math.max(min, Math.min(max, getInt(key, fallback))) / 100f;
    }

    private float tenths(String key, int fallback, int min, int max) {
        return Math.max(min, Math.min(max, getInt(key, fallback))) / 10f;
    }
}
