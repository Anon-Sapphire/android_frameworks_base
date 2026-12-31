/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axion.blurrim;

import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RuntimeShader;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.ArraySet;

import com.android.internal.graphics.ColorUtils;
import com.android.internal.graphics.drawable.AxBlurCustomization;
import com.android.internal.graphics.drawable.AxBlurRimPainter;
import com.android.internal.graphics.drawable.BackgroundBlurDrawable;

/**
 * One glass for the notification cards, the lock screen pills, shortcuts and music card, and the
 * island: the System blur values of Lunaris (Settings.Global ax_blur_*), read by the framework
 * {@link AxBlurCustomization}. Every value falls back to the one of the surface while its override
 * is off.
 *
 * <p>Main thread only.
 */
public final class GlassStyle {
    /** Settings.Global: percent of white under a tint in light mode, for the dark text on it. */
    private static final String KEY_LIGHT_WHITE = "ax_blur_light_white";
    private static final int DEFAULT_LIGHT_WHITE = 40;

    /** The Lunaris in-window lens (axion-sdk 52f8ab28d36f), unchanged. */
    private static final String LENS = """
            uniform shader uContent;
            uniform float4 uRect;
            uniform float4 uCornerRadii;
            uniform float uBevelWidth;
            uniform float uRefraction;
            uniform float uChromatic;
            uniform float uEdgePow;
            half4 disperse(float2 at, float2 split) {
                half4 p0 = uContent.eval(at + split);
                half4 p1 = uContent.eval(at + split * 0.6667);
                half4 p2 = uContent.eval(at + split * 0.3333);
                half4 p3 = uContent.eval(at);
                half4 p4 = uContent.eval(at - split * 0.3333);
                half4 p5 = uContent.eval(at - split * 0.6667);
                half4 p6 = uContent.eval(at - split);
                return half4((p0.r + p1.r + p2.r) / 3.5 + p6.r / 7.0,
                             p1.g / 7.0 + (p2.g + p3.g + p4.g) / 3.5,
                             (p4.b + p5.b + p6.b) / 3.0,
                             (p0.a + p1.a + p2.a + p3.a + p4.a + p5.a + p6.a) / 7.0);
            }
            half4 main(float2 xy) {
                float2 hs = (uRect.zw - uRect.xy) * 0.5;
                float2 c = xy - uRect.xy - hs;
                float minHalf = max(min(hs.x, hs.y), 0.0);
                float r = c.y < 0.0 ? (c.x < 0.0 ? uCornerRadii.x : uCornerRadii.y)
                                    : (c.x < 0.0 ? uCornerRadii.w : uCornerRadii.z);
                r = clamp(r, 0.0, minHalf);
                float2 k = abs(c) - hs + r;
                float sd = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - r;
                if (sd > 0.5) return uContent.eval(xy);
                float h = min(uBevelWidth, minHalf * 0.5);
                half4 color;
                if (h < 1.0 || -sd >= h) {
                    color = uContent.eval(xy);
                } else {
                    float x = clamp(1.0 + min(sd, 0.0) / h, 0.0, 1.0);
                    float bend = 1.0 - pow(max(1.0 - pow(x, uEdgePow), 0.0), 1.0 / uEdgePow);
                    float2 q = abs(c) - hs + min(r * 1.5, minHalf);
                    float2 n = (q.x >= 0.0 || q.y >= 0.0)
                        ? normalize(max(q, 0.0) + 0.0001)
                        : (q.x >= q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
                    n *= float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
                    float2 dir = normalize(n + c / max(length(c), 0.001));
                    float disp = min(bend * uRefraction * h / uBevelWidth, minHalf + min(sd, 0.0));
                    float2 at = xy - dir * disp;
                    float spread = bend * uChromatic * 0.3 * h;
                    color = spread > 0.5 ? disperse(at, dir * spread) : uContent.eval(at);
                }
                half luma = dot(color.rgb, half3(0.2126, 0.7152, 0.0722));
                color.rgb = clamp(mix(half3(luma), color.rgb, half(1.5)), half3(0.0), half3(color.a));
                return color;
            }
            """;

    private static final ArraySet<Runnable> sListeners = new ArraySet<>();
    private static Context sContext;
    private static AxBlurCustomization.State sState;
    private static int sLightWhite = DEFAULT_LIGHT_WHITE;

    private GlassStyle() {}

    private static AxBlurCustomization.State state(Context context) {
        if (sState == null) load(context);
        return sState;
    }

    /** Synchronized for the views that are inflated on another thread. */
    private static synchronized void load(Context context) {
        if (sState == null) {
            final Context app = context.getApplicationContext();
            sContext = app != null ? app : context;
            final AxBlurCustomization values = AxBlurCustomization.getInstance(sContext);
            sState = values.getState();
            values.addListener(() -> {
                sState = values.getState();
                notifyListeners();
            });
            final ContentObserver observer = new ContentObserver(
                    new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange) {
                    readLightWhite();
                    notifyListeners();
                }
            };
            sContext.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(KEY_LIGHT_WHITE), false, observer);
            readLightWhite();
        }
    }

    private static void readLightWhite() {
        sLightWhite = Math.max(0, Math.min(100, Settings.Global.getInt(
                sContext.getContentResolver(), KEY_LIGHT_WHITE, DEFAULT_LIGHT_WHITE)));
    }

    private static void notifyListeners() {
        for (Runnable listener : sListeners.toArray(new Runnable[0])) {
            if (sListeners.contains(listener)) listener.run();
        }
    }

    /** Called when a value changed; the surface then has to draw again. */
    public static void addListener(Context context, Runnable listener) {
        state(context);
        sListeners.add(listener);
    }

    public static void removeListener(Runnable listener) {
        sListeners.remove(listener);
    }

    /** Whether the edge of the glass bends what is behind it. Such glass needs no blur. */
    public static boolean hasLens(Context context) {
        return state(context).rim.isLiquidGlass();
    }

    public static boolean hasRim(Context context) {
        return state(context).rim.enabled;
    }

    public static boolean hasTint(Context context) {
        return state(context).tintEnabled;
    }

    /** Blur in px. 0 only for a surface without blur, or for clear glass with a lens. */
    public static int radius(Context context, int original) {
        final AxBlurCustomization.State state = state(context);
        if (!state.radiusEnabled) return original;
        final int radius = Math.round(state.resolveRadius(sContext, original));
        return state.rim.isLiquidGlass() ? radius : Math.max(2, radius);
    }

    /** Tint of a surface whose text follows the theme. */
    public static int tint(Context context, int original) {
        if (!hasTint(context)) return original;
        final boolean night = (sContext.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return night ? tintUnderLightText(context, original) : tintUnderDarkText(context, original);
    }

    /** Tint of a surface with white text. */
    public static int tintUnderLightText(Context context, int original) {
        return state(context).resolveTint(sContext, original);
    }

    private static int tintUnderDarkText(Context context, int original) {
        final AxBlurCustomization.State state = state(context);
        if (!state.tintEnabled) return original;
        final int white = ColorUtils.setAlphaComponent(
                sContext.getColor(android.R.color.system_neutral1_50),
                Math.round(sLightWhite * 2.55f));
        return ColorUtils.compositeColors(state.resolveTint(sContext, original), white);
    }

    /** Tint for a surface that brings its own colour: the brightness tells which text is on it. */
    public static int tintLike(Context context, int original) {
        return Color.luminance(original) > 0.4f
                ? tintUnderDarkText(context, original) : tintUnderLightText(context, original);
    }

    /** Lens of a blur region. Values the drawable already has cost nothing. */
    public static void applyLens(Context context, BackgroundBlurDrawable drawable, float density) {
        final AxBlurCustomization.Rim rim = state(context).rim;
        drawable.setLiquidGlass(rim.resolveLiquidRefractionPx(density),
                rim.resolveLiquidBevelWidthPx(density), rim.resolveLiquidChroma(),
                rim.resolveLiquidEdgePower());
    }

    /** The lens for a surface that draws its own backdrop, see {@link #setLens}. */
    public static RuntimeShader createLens() {
        return new RuntimeShader(LENS);
    }

    public static void setLens(Context context, RuntimeShader shader, float density, float left,
            float top, float right, float bottom, float[] radii) {
        final AxBlurCustomization.Rim rim = state(context).rim;
        shader.setFloatUniform("uRect", left, top, right, bottom);
        shader.setFloatUniform("uCornerRadii", radii[0], radii[2], radii[4], radii[6]);
        shader.setFloatUniform("uRefraction", rim.resolveLiquidRefractionPx(density));
        shader.setFloatUniform("uBevelWidth", rim.resolveLiquidBevelWidthPx(density));
        shader.setFloatUniform("uChromatic", rim.resolveLiquidChroma());
        shader.setFloatUniform("uEdgePow", rim.resolveLiquidEdgePower());
    }

    /** The highlight on the edge. Each surface keeps its own painter, it caches its meshes. */
    public static void drawRim(Context context, AxBlurRimPainter painter, Canvas canvas,
            float density, float left, float top, float right, float bottom, float[] radii,
            int alpha) {
        final AxBlurCustomization.Rim rim = state(context).rim;
        if (!rim.enabled || alpha <= 0 || right <= left || bottom <= top) return;
        painter.draw(canvas, rim, density, left, top, right, bottom, radii[0], radii, alpha);
    }
}
