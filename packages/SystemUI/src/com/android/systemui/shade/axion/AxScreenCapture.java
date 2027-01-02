/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.shade.axion;

import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.RemoteException;
import android.util.Log;
import android.view.IWindowManager;
import android.view.SurfaceControl;
import android.window.ScreenCapture;
import android.window.ScreenCaptureInternal;

import java.lang.reflect.Method;
import java.util.ArrayList;

/**
 * Screenshot capture for the shade blur. Written in Java on purpose: ScreenCaptureInternal.CaptureArgs.Builder
 * is a generic class and raw use is awkward in Kotlin.
 *
 * Captures the screen with a source crop, secure layers, protected content and a 1/scale frame scale, using the
 * Android 16 API (ScreenCaptureInternal.CaptureArgs with content policies instead of setCaptureSecureLayers /
 * setAllowProtected).
 *
 * Optional vendor builder methods (setCaptureBlurRadius, setCaptureBlends) are looked up by reflection and only used
 * when they exist, so on AOSP the snapshot is NOT blurred by SurfaceFlinger and the caller uses the RenderEffect
 * fallback. The layer-name exclusion and setCaptureMode(1) of some vendor builds are not used: the layer-name
 * exclusion does not exist on AOSP and setCaptureMode has a different meaning in Android 16.
 */
public final class AxScreenCapture {
    private static final String TAG = "ScreenshotHelper";

    private static boolean sLookedUp;
    private static Method sSetCaptureBlurRadius;
    private static Method sSetCaptureBlends;
    /** Shade surface to leave out of the next capture (set on the main thread, used on the capture thread). */
    private static volatile SurfaceControl sExcludeNext;
    /** A capture without the shade did not work: leaving it out is not tried again. */
    private static volatile boolean sExcludeFailed;

    private AxScreenCapture() {}

    /**
     * Leaves the given layer (the half open shade window of a fast pull) out of the next capture only.
     * Returns false when that did not work before, then the caller should not take that picture.
     */
    public static boolean excludeFromNextCapture(SurfaceControl layer) {
        if (sExcludeFailed || layer == null || !layer.isValid()) return false;
        sExcludeNext = layer;
        return true;
    }

    private static synchronized void lookUp() {
        if (sLookedUp) return;
        sLookedUp = true;
        try {
            sSetCaptureBlurRadius = ScreenCaptureInternal.CaptureArgs.Builder.class
                    .getMethod("setCaptureBlurRadius", int.class);
            sSetCaptureBlends = ScreenCaptureInternal.CaptureArgs.Builder.class
                    .getMethod("setCaptureBlends", java.util.List.class);
        } catch (Throwable t) {
            sSetCaptureBlurRadius = null;
            sSetCaptureBlends = null;
        }
    }

    /** True when SurfaceFlinger itself blurs the snapshot (vendor builds only). False on AOSP. */
    public static boolean supportsBlurBySf() {
        lookUp();
        return sSetCaptureBlurRadius != null && sSetCaptureBlends != null;
    }

    /** Captures a part of the display without the given layers. Returns null if that failed. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static Bitmap captureWithout(IWindowManager wm, Rect bounds, float frameScale,
            SurfaceControl[] without) {
        try {
            final ScreenCaptureInternal.CaptureArgs.Builder builder =
                    new ScreenCaptureInternal.CaptureArgs.Builder();
            builder.setSourceCrop(bounds);
            builder.setSecureContentPolicy(
                    ScreenCapture.ScreenCaptureParams.SECURE_CONTENT_POLICY_CAPTURE);
            builder.setProtectedContentPolicy(
                    ScreenCapture.ScreenCaptureParams.PROTECTED_CONTENT_POLICY_CAPTURE);
            builder.setFrameScale(frameScale);
            builder.setExcludeLayers(without);
            final ScreenCaptureInternal.CaptureArgs args = builder.build();
            final ScreenCaptureInternal.SynchronousScreenCaptureListener listener =
                    ScreenCaptureInternal.createSyncCaptureListener();
            wm.captureDisplay(0, args, listener);
            final ScreenCaptureInternal.ScreenshotHardwareBuffer buffer = listener.getBuffer();
            return buffer == null ? null : buffer.asBitmap();
        } catch (RemoteException | RuntimeException e) {
            Log.e(TAG, "capture without layers failed.", e);
            return null;
        }
    }

    /**
     * Captures the display. Returns null if the capture failed.
     *
     * @param frameScale  1 / SCALE
     * @param blurRadius  RATIO / SCALE, only used when supportsBlurBySf()
     * @param blendColor  0x4D555555, only used when supportsBlurBySf()
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static Bitmap capture(IWindowManager wm, Rect bounds, float frameScale,
            int blurRadius, int blendColor) {
        final SurfaceControl exclude = sExcludeNext;
        sExcludeNext = null;
        try {
            ScreenCaptureInternal.CaptureArgs.Builder builder = new ScreenCaptureInternal.CaptureArgs.Builder();
            builder.setSourceCrop(bounds);
            // Original: setCaptureSecureLayers(true) + setAllowProtected(true).
            builder.setSecureContentPolicy(ScreenCapture.ScreenCaptureParams.SECURE_CONTENT_POLICY_CAPTURE);
            builder.setProtectedContentPolicy(ScreenCapture.ScreenCaptureParams.PROTECTED_CONTENT_POLICY_CAPTURE);
            builder.setFrameScale(frameScale);
            if (exclude != null && exclude.isValid()) {
                builder.setExcludeLayers(new SurfaceControl[] {exclude});
            }

            if (supportsBlurBySf()) {
                sSetCaptureBlurRadius.invoke(builder, blurRadius);
                ArrayList<Point> blends = new ArrayList<>();
                blends.add(new Point(BlendMode.SRC_ATOP.ordinal(), blendColor));
                sSetCaptureBlends.invoke(builder, blends);
            }

            ScreenCaptureInternal.CaptureArgs args = builder.build();
            ScreenCaptureInternal.SynchronousScreenCaptureListener listener =
                    ScreenCaptureInternal.createSyncCaptureListener();
            wm.captureDisplay(0, args, listener);
            ScreenCaptureInternal.ScreenshotHardwareBuffer buffer = listener.getBuffer();
            if (buffer == null && exclude != null) {
                sExcludeFailed = true;
                Log.w(TAG, "capture without the shade failed, fast pulls are not captured any more");
            }
            return buffer == null ? null : buffer.asBitmap();
        } catch (RemoteException | ReflectiveOperationException | RuntimeException e) {
            Log.e(TAG, "capture screenshot failed.", e);
            if (exclude != null) sExcludeFailed = true;
            return null;
        }
    }
}
