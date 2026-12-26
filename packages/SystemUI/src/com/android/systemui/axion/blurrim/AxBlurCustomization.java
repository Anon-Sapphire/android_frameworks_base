/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.axion.blurrim;

/** Rim part of Lunaris AxBlurCustomization (constants + Rim), copied 1:1. Values come from AxBlurRimController. */
public final class AxBlurCustomization {
    public static final String RIM_ENABLED = "ax_blur_rim_enabled";
    public static final String RIM_COLOR = "ax_blur_rim_color";
    public static final String RIM_STRENGTH = "ax_blur_rim_strength";
    public static final String RIM_TOP_ALPHA = "ax_blur_rim_top_alpha";
    public static final String RIM_BOTTOM_ALPHA = "ax_blur_rim_bottom_alpha";
    public static final String RIM_SIDE_ALPHA = "ax_blur_rim_side_alpha";
    public static final String RIM_EDGE_WIDTH = "ax_blur_rim_edge_width";
    public static final String RIM_GLOW_DEPTH = "ax_blur_rim_glow_depth";
    public static final String RIM_GLOW_ALPHA = "ax_blur_rim_glow_alpha";
    public static final String RIM_CORNER_WIDTH_SCALE = "ax_blur_rim_corner_width_scale";
    public static final String RIM_CORNER_ALPHA_SCALE = "ax_blur_rim_corner_alpha_scale";
    public static final String RIM_CORNER_TAPER_POWER = "ax_blur_rim_corner_taper_power";
    public static final String RIM_STYLE = "ax_blur_rim_style";
    public static final String RIM_LIGHT_ANGLE = "ax_blur_rim_light_angle";
    public static final String RIM_LIGHT_INTENSITY = "ax_blur_rim_light_intensity";
    public static final String RIM_OPPOSITE_INTENSITY = "ax_blur_rim_opposite_intensity";
    public static final String RIM_LIGHT_ANGLE_RANGE = "ax_blur_rim_light_angle_range";
    public static final String RIM_GLASS_EDGE_WIDTH = "ax_blur_rim_glass_edge_width";
    public static final String RIM_GLASS_EDGE_POW = "ax_blur_rim_glass_edge_pow";
    public static final String RIM_LIQUID_REFRACTION = "ax_blur_rim_liquid_refraction";
    public static final String RIM_LIQUID_BEVEL_WIDTH = "ax_blur_rim_liquid_bevel_width";
    public static final String RIM_LIQUID_CHROMA = "ax_blur_rim_liquid_chroma";
    public static final int RIM_STYLE_CLASSIC = 0;
    public static final int RIM_STYLE_DIRECTIONAL_GLASS = 1;
    public static final int RIM_STYLE_LIQUID_GLASS = 2;

    public static final int DEFAULT_RIM_COLOR = 0xffffffff;
    public static final int DEFAULT_RIM_STRENGTH = 100;
    public static final int DEFAULT_RIM_TOP_ALPHA = 14;
    public static final int DEFAULT_RIM_BOTTOM_ALPHA = 50;
    public static final int DEFAULT_RIM_SIDE_ALPHA = 0;
    public static final int DEFAULT_RIM_EDGE_WIDTH_TENTHS = 8;
    public static final int DEFAULT_RIM_GLOW_DEPTH_TENTHS = 125;
    public static final int DEFAULT_RIM_GLOW_ALPHA = 30;
    public static final int DEFAULT_RIM_CORNER_WIDTH_SCALE = 100;
    public static final int DEFAULT_RIM_CORNER_ALPHA_SCALE = 80;
    public static final int DEFAULT_RIM_CORNER_TAPER_POWER_TENTHS = 68;
    public static final int DEFAULT_RIM_STYLE = RIM_STYLE_CLASSIC;
    public static final int DEFAULT_RIM_LIGHT_ANGLE = 131;
    public static final int DEFAULT_RIM_LIGHT_INTENSITY = 180;
    public static final int DEFAULT_RIM_OPPOSITE_INTENSITY = 120;
    public static final int DEFAULT_RIM_LIGHT_ANGLE_RANGE = 70;
    public static final int DEFAULT_RIM_GLASS_EDGE_WIDTH_TENTHS = 80;
    public static final int DEFAULT_RIM_GLASS_EDGE_POW_TENTHS = 30;
    public static final int DEFAULT_RIM_LIQUID_REFRACTION = 100;
    public static final int DEFAULT_RIM_LIQUID_BEVEL_WIDTH_TENTHS = 180;
    public static final int DEFAULT_RIM_LIQUID_CHROMA = 40;

    public static final class Rim {
        public static final Rim NONE = new Rim(false, DEFAULT_RIM_COLOR,
                DEFAULT_RIM_STRENGTH / 100f, DEFAULT_RIM_TOP_ALPHA / 100f,
                DEFAULT_RIM_BOTTOM_ALPHA / 100f, DEFAULT_RIM_SIDE_ALPHA / 100f,
                DEFAULT_RIM_EDGE_WIDTH_TENTHS / 10f, DEFAULT_RIM_GLOW_DEPTH_TENTHS / 10f,
                DEFAULT_RIM_GLOW_ALPHA / 100f, DEFAULT_RIM_CORNER_WIDTH_SCALE / 100f,
                DEFAULT_RIM_CORNER_ALPHA_SCALE / 100f,
                DEFAULT_RIM_CORNER_TAPER_POWER_TENTHS / 10f,
                DEFAULT_RIM_STYLE, DEFAULT_RIM_LIGHT_ANGLE,
                DEFAULT_RIM_LIGHT_INTENSITY / 100f, DEFAULT_RIM_OPPOSITE_INTENSITY / 100f,
                DEFAULT_RIM_LIGHT_ANGLE_RANGE / 100f,
                DEFAULT_RIM_GLASS_EDGE_WIDTH_TENTHS / 10f,
                DEFAULT_RIM_GLASS_EDGE_POW_TENTHS / 10f,
                DEFAULT_RIM_LIQUID_REFRACTION / 100f,
                DEFAULT_RIM_LIQUID_BEVEL_WIDTH_TENTHS / 10f,
                DEFAULT_RIM_LIQUID_CHROMA / 100f);

        public final boolean enabled;
        public final int color;
        public final float strength;
        public final float topAlpha;
        public final float bottomAlpha;
        public final float sideAlpha;
        public final float edgeWidthDp;
        public final float glowDepthDp;
        public final float glowAlpha;
        public final float cornerWidthScale;
        public final float cornerAlphaScale;
        public final float cornerTaperPower;
        public final int style;
        public final float lightAngleDeg;
        public final float lightIntensity;
        public final float oppositeLightIntensity;
        public final float lightAngleRange;
        public final float glassEdgeWidthDp;
        public final float glassEdgePower;
        public final float liquidRefraction;
        public final float liquidBevelWidthDp;
        public final float liquidChroma;

        public Rim(boolean enabled, int color, float strength, float topAlpha,
                float bottomAlpha, float sideAlpha, float edgeWidthDp, float glowDepthDp,
                float glowAlpha, float cornerWidthScale, float cornerAlphaScale,
                float cornerTaperPower) {
            this(enabled, color, strength, topAlpha, bottomAlpha, sideAlpha, edgeWidthDp,
                    glowDepthDp, glowAlpha, cornerWidthScale, cornerAlphaScale, cornerTaperPower,
                    DEFAULT_RIM_STYLE, DEFAULT_RIM_LIGHT_ANGLE,
                    DEFAULT_RIM_LIGHT_INTENSITY / 100f, DEFAULT_RIM_OPPOSITE_INTENSITY / 100f,
                    DEFAULT_RIM_LIGHT_ANGLE_RANGE / 100f,
                    DEFAULT_RIM_GLASS_EDGE_WIDTH_TENTHS / 10f,
                    DEFAULT_RIM_GLASS_EDGE_POW_TENTHS / 10f,
                    DEFAULT_RIM_LIQUID_REFRACTION / 100f,
                    DEFAULT_RIM_LIQUID_BEVEL_WIDTH_TENTHS / 10f,
                    DEFAULT_RIM_LIQUID_CHROMA / 100f);
        }

        public Rim(boolean enabled, int color, float strength, float topAlpha,
                float bottomAlpha, float sideAlpha, float edgeWidthDp, float glowDepthDp,
                float glowAlpha, float cornerWidthScale, float cornerAlphaScale,
                float cornerTaperPower, int style, float lightAngleDeg, float lightIntensity,
                float oppositeLightIntensity, float lightAngleRange, float glassEdgeWidthDp,
                float glassEdgePower) {
            this(enabled, color, strength, topAlpha, bottomAlpha, sideAlpha, edgeWidthDp,
                    glowDepthDp, glowAlpha, cornerWidthScale, cornerAlphaScale, cornerTaperPower,
                    style, lightAngleDeg, lightIntensity, oppositeLightIntensity, lightAngleRange,
                    glassEdgeWidthDp, glassEdgePower,
                    DEFAULT_RIM_LIQUID_REFRACTION / 100f,
                    DEFAULT_RIM_LIQUID_BEVEL_WIDTH_TENTHS / 10f,
                    DEFAULT_RIM_LIQUID_CHROMA / 100f);
        }

        public Rim(boolean enabled, int color, float strength, float topAlpha,
                float bottomAlpha, float sideAlpha, float edgeWidthDp, float glowDepthDp,
                float glowAlpha, float cornerWidthScale, float cornerAlphaScale,
                float cornerTaperPower, int style, float lightAngleDeg, float lightIntensity,
                float oppositeLightIntensity, float lightAngleRange, float glassEdgeWidthDp,
                float glassEdgePower, float liquidRefraction, float liquidBevelWidthDp,
                float liquidChroma) {
            this.enabled = enabled;
            this.color = color;
            this.strength = strength;
            this.topAlpha = topAlpha;
            this.bottomAlpha = bottomAlpha;
            this.sideAlpha = sideAlpha;
            this.edgeWidthDp = edgeWidthDp;
            this.glowDepthDp = glowDepthDp;
            this.glowAlpha = glowAlpha;
            this.cornerWidthScale = cornerWidthScale;
            this.cornerAlphaScale = cornerAlphaScale;
            this.cornerTaperPower = cornerTaperPower;
            this.style = style;
            this.lightAngleDeg = lightAngleDeg;
            this.lightIntensity = lightIntensity;
            this.oppositeLightIntensity = oppositeLightIntensity;
            this.lightAngleRange = lightAngleRange;
            this.glassEdgeWidthDp = glassEdgeWidthDp;
            this.glassEdgePower = glassEdgePower;
            this.liquidRefraction = liquidRefraction;
            this.liquidBevelWidthDp = liquidBevelWidthDp;
            this.liquidChroma = liquidChroma;
        }

        public boolean isLiquidGlass() {
            return enabled && style == RIM_STYLE_LIQUID_GLASS
                    && liquidRefraction > 0f && liquidBevelWidthDp > 0f;
        }

        public float resolveLiquidRefractionPx(float density) {
            return isLiquidGlass() && Float.isFinite(density) && density > 0f
                    ? liquidBevelWidthDp * density * liquidRefraction * 2f
                    : 0f;
        }

        public float resolveLiquidBevelWidthPx(float density) {
            return isLiquidGlass() && Float.isFinite(density) && density > 0f
                    ? Math.max(2f, liquidBevelWidthDp * density)
                    : 0f;
        }

        public float resolveLiquidChroma() {
            return isLiquidGlass() ? liquidChroma : 0f;
        }

        public float resolveLiquidEdgePower() {
            return isLiquidGlass()
                    ? Math.max(1f, Math.min(6f, glassEdgePower * 2f / 3f)) : 0f;
        }

        public boolean matches(Rim other) {
            if (other == null) return false;
            return enabled == other.enabled && color == other.color && strength == other.strength
                    && topAlpha == other.topAlpha && bottomAlpha == other.bottomAlpha
                    && sideAlpha == other.sideAlpha && edgeWidthDp == other.edgeWidthDp
                    && glowDepthDp == other.glowDepthDp && glowAlpha == other.glowAlpha
                    && cornerWidthScale == other.cornerWidthScale
                    && cornerAlphaScale == other.cornerAlphaScale
                    && cornerTaperPower == other.cornerTaperPower
                    && style == other.style && lightAngleDeg == other.lightAngleDeg
                    && lightIntensity == other.lightIntensity
                    && oppositeLightIntensity == other.oppositeLightIntensity
                    && lightAngleRange == other.lightAngleRange
                    && glassEdgeWidthDp == other.glassEdgeWidthDp
                    && glassEdgePower == other.glassEdgePower
                    && liquidRefraction == other.liquidRefraction
                    && liquidBevelWidthDp == other.liquidBevelWidthDp
                    && liquidChroma == other.liquidChroma;
        }
    }
}
