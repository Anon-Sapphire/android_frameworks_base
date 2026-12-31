/*
 * SPDX-FileCopyrightText: AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.keyguard.ui.blur;

import android.app.KeyguardManager;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseArray;
import android.view.Display;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewRootImpl;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import android.window.ScreenCaptureInternal;

import com.android.internal.graphics.ColorUtils;
import com.android.internal.os.BackgroundThread;
import com.android.systemui.axion.blurrim.GlassStyle;
import com.android.systemui.res.R;
import com.android.systemui.scrim.ScrimView;
import com.android.systemui.statusbar.LightRevealScrim;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * One blurred picture of the lockscreen wallpaper, shared by the small frosted surfaces on it.
 *
 * <p>A live window blur is redone by SurfaceFlinger for every frame of the shade window, even when
 * only an icon next to it moves. The lockscreen wallpaper does not move, so it is captured once per
 * wake at a low resolution, blurred on a background thread, and drawn as a plain bitmap. Whenever
 * there is no valid picture (first use, live wallpaper, rotation, blur turned off) {@link
 * Painter#draw} returns false and the caller keeps its live blur.
 *
 * <p>Everything except the capture and the blur runs on the main thread.
 */
public final class KeyguardStaticBlur {
    private static final String TAG = "KeyguardStaticBlur";

    /** Secure setting, on by default. Read again on every wake. */
    private static final String KEY_ENABLED = "ax_keyguard_static_blur";

    private static final float CAPTURE_SCALE = 0.2f;
    /** For clear glass, which shows the wallpaper with little or no blur. */
    private static final float SHARP_CAPTURE_SCALE = 0.5f;
    private static final int SHARP_BELOW_RADIUS_PX = 24;
    /** Same radius to sigma factor as the blur filters of RenderEngine. */
    private static final float RADIUS_TO_SIGMA = 0.57735f;
    /** Lets the wake animation finish before the capture. */
    private static final long WAKE_DELAY_MS = 1200;
    private static final long FIRST_DELAY_MS = 700;
    /** The keyguard must still be there this long after the capture, else an app may be in it. */
    private static final long COMMIT_DELAY_MS = 300;
    private static final long RETRY_MS = 3000;

    private static KeyguardStaticBlur sInstance;
    private static boolean sCovered;
    /** The shader does not work on this device: do not try again. */
    private static boolean sLensFailed;

    private final Context mContext;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final KeyguardManager mKeyguardManager;
    private final PowerManager mPowerManager;
    private final WallpaperManager mWallpaperManager;
    private final WindowManager mWindowManager;
    private final ArrayList<Painter> mVisiblePainters = new ArrayList<>();
    private final Runnable mCapture = this::capture;

    private Backdrop mBackdrop;
    private int mGeneration;
    private boolean mCapturePending;
    private long mRetryAfter;
    private boolean mSharp;

    /**
     * True while a window that is not the wallpaper lies between it and the shade window, for
     * example the pocket warning. It would end up in the picture.
     */
    public static void setCovered(boolean covered) {
        if (sCovered == covered) return;
        sCovered = covered;
        if (sInstance == null) return;
        if (covered) {
            sInstance.cancelCapture();
        } else {
            sInstance.requestCapture(WAKE_DELAY_MS);
        }
    }

    private static KeyguardStaticBlur get(Context context) {
        if (sInstance == null) {
            sInstance = new KeyguardStaticBlur(context.getApplicationContext());
        }
        return sInstance;
    }

    private KeyguardStaticBlur(Context context) {
        mContext = context;
        mKeyguardManager = context.getSystemService(KeyguardManager.class);
        mPowerManager = context.getSystemService(PowerManager.class);
        mWallpaperManager = context.getSystemService(WallpaperManager.class);
        mWindowManager = context.getSystemService(WindowManager.class);

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_WALLPAPER_CHANGED);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                onBroadcast(intent.getAction());
            }
        }, filter, null, mMain, Context.RECEIVER_NOT_EXPORTED);
        mSharp = GlassStyle.hasLens(context);
        GlassStyle.addListener(context, this::onGlassChanged);
    }

    /** Another blur radius, tint or lens. */
    private void onGlassChanged() {
        if (mBackdrop != null) {
            // Only the radii that are still in use are made again.
            mBackdrop.mBlurred.clear();
            mBackdrop.mRequested.clear();
        }
        final boolean sharp = GlassStyle.hasLens(mContext);
        if (mSharp != sharp) {
            mSharp = sharp;
            setBackdrop(null);
            requestCapture(FIRST_DELAY_MS);
        }
        invalidatePainters();
    }

    private void onBroadcast(String action) {
        if (Intent.ACTION_SCREEN_OFF.equals(action)) {
            cancelCapture();
            return;
        }
        if (!Intent.ACTION_SCREEN_ON.equals(action)) {
            // Another wallpaper or another user: the old picture is wrong.
            cancelCapture();
            setBackdrop(null);
        }
        requestCapture(WAKE_DELAY_MS);
    }

    private void cancelCapture() {
        mGeneration++;
        mCapturePending = false;
        mMain.removeCallbacks(mCapture);
    }

    private void requestCapture(long delayMs) {
        cancelCapture();
        mCapturePending = true;
        mRetryAfter = SystemClock.uptimeMillis() + delayMs + RETRY_MS;
        mMain.postDelayed(mCapture, delayMs);
    }

    private void setBackdrop(Backdrop backdrop) {
        if (mBackdrop == backdrop) return;
        mBackdrop = backdrop;
        invalidatePainters();
    }

    private void invalidatePainters() {
        for (int i = 0; i < mVisiblePainters.size(); i++) {
            mVisiblePainters.get(i).mView.invalidate();
        }
    }

    private void setPainterVisible(Painter painter, boolean visible) {
        if (!visible) {
            mVisiblePainters.remove(painter);
        } else if (!mVisiblePainters.contains(painter)) {
            mVisiblePainters.add(painter);
        }
    }

    /** The blurred picture for a view in the shade window, or null when there is none yet. */
    private Bitmap getBitmap(View view, int radiusPx) {
        View root = view.getRootView();
        Backdrop backdrop = mBackdrop;
        if (backdrop == null || backdrop.mDisplayWidth != root.getWidth()
                || backdrop.mDisplayHeight != root.getHeight()) {
            if (!mCapturePending && SystemClock.uptimeMillis() >= mRetryAfter) {
                requestCapture(FIRST_DELAY_MS);
            }
            return null;
        }
        Bitmap bitmap = backdrop.mBlurred.get(radiusPx);
        if (bitmap == null && !backdrop.mRequested.get(radiusPx, false)) {
            backdrop.mRequested.put(radiusPx, true);
            BackgroundThread.getExecutor().execute(() -> {
                Bitmap result = backdrop.blur(radiusPx);
                mMain.post(() -> {
                    backdrop.mBlurred.put(radiusPx, result);
                    if (mBackdrop == backdrop) invalidatePainters();
                });
            });
        }
        return bitmap;
    }

    private void capture() {
        mCapturePending = false;
        if (sCovered || mVisiblePainters.isEmpty() || !mPowerManager.isInteractive()) return;
        View host = mVisiblePainters.get(0).mView;
        ViewRootImpl viewRoot = host.getViewRootImpl();
        SurfaceControl surface = viewRoot == null ? null : viewRoot.getSurfaceControl();
        if (surface == null || !surface.isValid()) return;

        // Own copy: the window may release its surface before the request is sent.
        SurfaceControl shade = new SurfaceControl(surface, TAG);
        int generation = mGeneration;
        int displayId = host.getDisplay().getDisplayId();
        int width = host.getRootView().getWidth();
        int height = host.getRootView().getHeight();
        SparseArray<Boolean> radii = new SparseArray<>();
        if (mBackdrop != null) {
            for (int i = 0; i < mBackdrop.mRequested.size(); i++) {
                radii.put(mBackdrop.mRequested.keyAt(i), true);
            }
        }
        float scale = mSharp ? SHARP_CAPTURE_SCALE : CAPTURE_SCALE;
        BackgroundThread.getExecutor().execute(
                () -> sendCapture(shade, displayId, width, height, scale, radii, generation));
    }

    private void sendCapture(SurfaceControl shade, int displayId, int width, int height,
            float scale, SparseArray<Boolean> radii, int generation) {
        boolean enabled = Settings.Secure.getIntForUser(mContext.getContentResolver(),
                KEY_ENABLED, 1, UserHandle.USER_CURRENT) != 0;
        if (!enabled || isLiveWallpaper()) {
            shade.release();
            mMain.post(() -> {
                if (generation != mGeneration) return;
                // Nothing will change before the next wake or wallpaper.
                mRetryAfter = Long.MAX_VALUE;
                setBackdrop(null);
            });
            return;
        }
        if (!mKeyguardManager.isKeyguardLocked()) {
            shade.release();
            return;
        }
        ScreenCaptureInternal.CaptureArgs.Builder<?> builder =
                new ScreenCaptureInternal.CaptureArgs.Builder<>();
        builder.setFrameScale(scale);
        builder.setExcludeLayers(new SurfaceControl[] {shade});
        ScreenCaptureInternal.CaptureArgs args = builder.build();
        ScreenCaptureInternal.ScreenCaptureListener listener =
                new ScreenCaptureInternal.ScreenCaptureListener((buffer, status) ->
                        BackgroundThread.getExecutor().execute(() ->
                                onCaptured(buffer, width, height, radii, generation)));
        try {
            WindowManagerGlobal.getWindowManagerService()
                    .captureDisplay(displayId, args, listener);
        } catch (Exception e) {
            Log.w(TAG, "Wallpaper capture failed", e);
        } finally {
            args.release();
        }
    }

    private void onCaptured(ScreenCaptureInternal.ScreenshotHardwareBuffer buffer,
            int width, int height, SparseArray<Boolean> radii, int generation) {
        Backdrop backdrop = Backdrop.from(buffer, width, height);
        if (backdrop == null) return;
        for (int i = 0; i < radii.size(); i++) {
            int radius = radii.keyAt(i);
            backdrop.mRequested.put(radius, true);
            backdrop.mBlurred.put(radius, backdrop.blur(radius));
        }
        mMain.postDelayed(() -> {
            if (generation != mGeneration || !mKeyguardManager.isKeyguardLocked()) return;
            setBackdrop(backdrop);
        }, COMMIT_DELAY_MS);
    }

    private boolean isLiveWallpaper() {
        // A negative id means that the lockscreen shows the home wallpaper.
        int which = mWallpaperManager.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0
                ? WallpaperManager.FLAG_SYSTEM : WallpaperManager.FLAG_LOCK;
        return mWallpaperManager.getWallpaperInfo(which) != null;
    }

    /** The captured wallpaper and its blurred versions by radius. */
    private static final class Backdrop {
        private final int[] mPixels;
        private final int mWidth;
        private final int mHeight;
        private final ColorSpace mColorSpace;
        final int mDisplayWidth;
        final int mDisplayHeight;
        final SparseArray<Bitmap> mBlurred = new SparseArray<>();
        final SparseArray<Boolean> mRequested = new SparseArray<>();

        private Backdrop(int[] pixels, int width, int height, ColorSpace colorSpace,
                int displayWidth, int displayHeight) {
            mPixels = pixels;
            mWidth = width;
            mHeight = height;
            mColorSpace = colorSpace;
            mDisplayWidth = displayWidth;
            mDisplayHeight = displayHeight;
        }

        static Backdrop from(ScreenCaptureInternal.ScreenshotHardwareBuffer buffer,
                int displayWidth, int displayHeight) {
            if (buffer == null) return null;
            Bitmap hardware = buffer.asBitmap();
            Bitmap software = hardware == null
                    ? null : hardware.copy(Bitmap.Config.ARGB_8888, false);
            if (hardware != null) hardware.recycle();
            HardwareBuffer hardwareBuffer = buffer.getHardwareBuffer();
            if (hardwareBuffer != null) hardwareBuffer.close();
            if (software == null) return null;

            int width = software.getWidth();
            int height = software.getHeight();
            ColorSpace colorSpace = software.getColorSpace();
            int[] pixels = new int[width * height];
            // Raw copy, so the colors stay in the color space of the capture.
            software.copyPixelsToBuffer(IntBuffer.wrap(pixels));
            software.recycle();
            int any = 0;
            for (int i = 0; i < pixels.length; i++) {
                any |= pixels[i] & 0x00FFFFFF;
                pixels[i] |= 0xFF000000;
            }
            // All black: the wallpaper was still hidden by the always-on display.
            if (any == 0) return null;
            return new Backdrop(pixels, width, height,
                    colorSpace != null ? colorSpace : ColorSpace.get(ColorSpace.Named.SRGB),
                    displayWidth, displayHeight);
        }

        /** Three box blurs in each direction, close to a gaussian. */
        Bitmap blur(int radiusPx) {
            if (radiusPx <= 0) {
                Bitmap sharp = Bitmap.createBitmap(
                        mWidth, mHeight, Bitmap.Config.ARGB_8888, true, mColorSpace);
                sharp.copyPixelsFromBuffer(IntBuffer.wrap(mPixels));
                return sharp;
            }
            float sigma = radiusPx * RADIUS_TO_SIGMA * mWidth / mDisplayWidth;
            int[] source = mPixels.clone();
            int[] target = new int[source.length];
            for (int pass = 0; pass < 3; pass++) {
                int box = boxRadius(sigma, pass);
                boxBlurTransposed(source, target, mWidth, mHeight, box);
                boxBlurTransposed(target, source, mHeight, mWidth, box);
            }
            Bitmap result = Bitmap.createBitmap(
                    mWidth, mHeight, Bitmap.Config.ARGB_8888, true, mColorSpace);
            result.copyPixelsFromBuffer(IntBuffer.wrap(source));
            return result;
        }

        private static int boxRadius(float sigma, int pass) {
            int lower = (int) Math.sqrt(12f * sigma * sigma / 3f + 1f);
            if (lower % 2 == 0) lower--;
            int lowerPasses = Math.round((12f * sigma * sigma - 3f * lower * lower
                    - 12f * lower - 9f) / (-4f * lower - 4f));
            return ((pass < lowerPasses ? lower : lower + 2) - 1) / 2;
        }

        /** Blurs the rows of source and writes them as the columns of target. */
        private static void boxBlurTransposed(int[] source, int[] target, int width, int height,
                int radius) {
            int size = radius * 2 + 1;
            int half = size / 2;
            for (int y = 0; y < height; y++) {
                int row = y * width;
                int a = 0;
                int b = 0;
                int c = 0;
                for (int i = -radius; i <= radius; i++) {
                    int p = source[row + Math.min(width - 1, Math.max(0, i))];
                    a += p & 0xFF;
                    b += (p >> 8) & 0xFF;
                    c += (p >> 16) & 0xFF;
                }
                for (int x = 0; x < width; x++) {
                    target[x * height + y] = 0xFF000000 | ((c + half) / size) << 16
                            | ((b + half) / size) << 8 | ((a + half) / size);
                    int in = source[row + Math.min(width - 1, x + radius + 1)];
                    int out = source[row + Math.max(0, x - radius)];
                    a += (in & 0xFF) - (out & 0xFF);
                    b += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                    c += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                }
            }
        }
    }

    /** Draws the shared picture behind one view of the notification shade window. */
    public static final class Painter
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private final View mView;
        private final boolean mUnderScrim;
        private final Paint mBitmapPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint mColorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mMatrix = new Matrix();
        private final int[] mLocation = new int[2];
        private final int[] mDrawnLocation = new int[2];

        private ScrimView mScrim;
        private LightRevealScrim mRevealScrim;
        private Bitmap mShaderBitmap;
        private BitmapShader mShader;
        private RuntimeShader mLens;
        private Bitmap mLensBitmap;
        private BitmapShader mLensPicture;
        private Paint mLensPaint;
        private float[] mRadii;
        private Path mPath;
        private final Matrix mToWindow = new Matrix();
        private final Matrix mDrawnToWindow = new Matrix();
        private boolean mDrawnLens;
        private boolean mVisible;
        private boolean mDrawn;
        private int mDrawnScrimColor;
        private int mDrawnDarkness;

        /**
         * @param underScrim true if the scrim of the lockscreen darkens this surface; false if the
         *     surface replaces the scrim, as a window blur region does.
         */
        public Painter(View view, boolean underScrim) {
            mView = view;
            mUnderScrim = underScrim;
            view.addOnAttachStateChangeListener(this);
        }

        /** For a painter that is made and dropped while the view stays attached. */
        public void release() {
            mView.removeOnAttachStateChangeListener(this);
            mVisible = false;
            onViewDetachedFromWindow(mView);
        }

        /** Call from {@link View#onVisibilityAggregated}. */
        public void onVisibilityAggregated(boolean visible) {
            mVisible = visible;
            updateRegistration();
        }

        @Override
        public void onViewAttachedToWindow(View v) {
            // Only the shade window has this scrim; previews of the lockscreen do not.
            View scrim = mView.getRootView().findViewById(R.id.scrim_behind);
            mScrim = scrim instanceof ScrimView ? (ScrimView) scrim : null;
            View reveal = mView.getRootView().findViewById(R.id.light_reveal_scrim);
            mRevealScrim = reveal instanceof LightRevealScrim ? (LightRevealScrim) reveal : null;
            mView.getViewTreeObserver().addOnPreDrawListener(this);
            updateRegistration();
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            mView.getViewTreeObserver().removeOnPreDrawListener(this);
            mScrim = null;
            mRevealScrim = null;
            mDrawn = false;
            mShaderBitmap = null;
            mShader = null;
            mBitmapPaint.setShader(null);
            mLensBitmap = null;
            mLensPicture = null;
            mLens = null;
            mLensPaint = null;
            updateRegistration();
        }

        private void updateRegistration() {
            if (mScrim == null && !mDrawn && sInstance == null) return;
            get(mView.getContext()).setPainterVisible(this, mVisible && mScrim != null);
        }

        @Override
        public boolean onPreDraw() {
            if (!mDrawn || !mVisible) return true;
            if (mDrawnLens) {
                toWindow(mToWindow);
                if (!mToWindow.equals(mDrawnToWindow) || darkness() != mDrawnDarkness) {
                    mView.invalidate();
                }
                return true;
            }
            mView.getLocationInWindow(mLocation);
            if (mLocation[0] != mDrawnLocation[0] || mLocation[1] != mDrawnLocation[1]
                    || scrimColor() != mDrawnScrimColor || darkness() != mDrawnDarkness) {
                mView.invalidate();
            }
            return true;
        }

        /** The scrim to draw over the picture, or transparent. */
        private int scrimColor() {
            if (!mUnderScrim || mScrim.getVisibility() != View.VISIBLE) return Color.TRANSPARENT;
            int color = mScrim.getTint();
            if (mScrim.shouldBlendWithMainColor()) {
                color = ColorUtils.blendARGB(mScrim.getColors().getMainColor(), color,
                        Color.alpha(color) / 255f);
            }
            return ColorUtils.setAlphaComponent(color, Math.round(mScrim.getViewAlpha() * 255));
        }

        /**
         * The picture for a caller that draws it itself, or null if there is none. It covers the
         * whole window. The caller has to follow its own position and {@link #getShade}; the view
         * is invalidated when there is another picture.
         */
        public Bitmap getPicture(float blurRadiusPx) {
            if (mScrim == null || blurRadiusPx < 1f) return null;
            KeyguardStaticBlur shared = get(mView.getContext());
            if (!shared.mWindowManager.isCrossWindowBlurEnabled()) return null;
            return shared.getBitmap(mView, Math.round(blurRadiusPx));
        }

        /** The color that the lockscreen has over the picture now. */
        public int getShade() {
            if (mScrim == null) return Color.TRANSPARENT;
            return ColorUtils.compositeColors(Color.argb(darkness(), 0, 0, 0), scrimColor());
        }

        /** Alpha of the black over the picture, 255 when the wallpaper is hidden in doze. */
        private int darkness() {
            Display display = mView.getDisplay();
            if (display != null && display.getState() != Display.STATE_ON) return 255;
            if (mRevealScrim == null || mRevealScrim.getVisibility() != View.VISIBLE) return 0;
            float hidden = (1f - mRevealScrim.getRevealAmount()) * mRevealScrim.getAlpha();
            return Math.round(Math.max(0f, Math.min(1f, hidden)) * 255);
        }

        private void toWindow(Matrix matrix) {
            matrix.reset();
            mView.transformMatrixToGlobal(matrix);
        }

        /**
         * Like {@link #draw} for a view on the lock screen while the glass has a lens: the picture
         * is bent at the edge of the shape. Takes the place of the scrim, as a live blur region
         * does. Returns false, and draws nothing, if the caller has to use its live blur.
         */
        public boolean drawLens(Canvas canvas, float left, float top, float right, float bottom,
                float[] radii, float blurRadiusPx, int overlayColor, int alpha) {
            mDrawn = false;
            if (sLensFailed || mScrim == null || right <= left || bottom <= top || alpha <= 0
                    || !canvas.isHardwareAccelerated()) {
                return false;
            }
            KeyguardStaticBlur shared = get(mView.getContext());
            if (!shared.mWindowManager.isCrossWindowBlurEnabled()) return false;
            Bitmap bitmap = shared.getBitmap(mView, Math.max(0, Math.round(blurRadiusPx)));
            if (bitmap == null) return false;
            try {
                if (mLens == null) {
                    mLens = GlassStyle.createLens();
                    mLensPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
                    mPath = new Path();
                }
                if (bitmap != mLensBitmap) {
                    mLensBitmap = bitmap;
                    // Mirrored, so that the lens at the edge of the screen has something to bend.
                    mLensPicture = new BitmapShader(
                            bitmap, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR);
                    mLensPicture.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                }
                toWindow(mToWindow);
                if (!mToWindow.invert(mMatrix)) return false;
                View root = mView.getRootView();
                mMatrix.preScale((float) root.getWidth() / bitmap.getWidth(),
                        (float) root.getHeight() / bitmap.getHeight());
                mLensPicture.setLocalMatrix(mMatrix);
                mLens.setInputShader("uContent", mLensPicture);
                GlassStyle.setLens(mView.getContext(), mLens,
                        mView.getResources().getDisplayMetrics().density,
                        left, top, right, bottom, radii);
                mLensPaint.setShader(mLens);
            } catch (RuntimeException e) {
                Log.e(TAG, "No lens, the live glass stays", e);
                sLensFailed = true;
                return false;
            }
            mLensPaint.setAlpha(Math.min(255, alpha));
            mPath.rewind();
            mPath.addRoundRect(left, top, right, bottom, radii, Path.Direction.CW);
            canvas.drawPath(mPath, mLensPaint);
            mDrawnDarkness = darkness();
            fillPath(canvas, Color.argb(mDrawnDarkness, 0, 0, 0), alpha);
            fillPath(canvas, overlayColor, alpha);
            mDrawnToWindow.set(mToWindow);
            mDrawnLens = true;
            mDrawn = true;
            return true;
        }

        private void fillPath(Canvas canvas, int color, int alpha) {
            int a = Color.alpha(color) * Math.min(255, alpha) / 255;
            if (a == 0) return;
            mColorPaint.setColor(ColorUtils.setAlphaComponent(color, a));
            canvas.drawPath(mPath, mColorPaint);
        }

        /** Returns false, and draws nothing, if the caller has to use its live blur. */
        public boolean draw(Canvas canvas, int width, int height, float blurRadiusPx,
                float cornerRadius, int overlayColor) {
            if (GlassStyle.hasLens(mView.getContext())) {
                if (mRadii == null) mRadii = new float[8];
                Arrays.fill(mRadii, Math.min(cornerRadius, Math.min(width, height) / 2f));
                return drawLens(canvas, 0, 0, width, height, mRadii, blurRadiusPx, overlayColor,
                        255);
            }
            mDrawnLens = false;
            mDrawn = false;
            if (mScrim == null || width <= 0 || height <= 0 || blurRadiusPx < 1f) return false;
            KeyguardStaticBlur shared = get(mView.getContext());
            if (!shared.mWindowManager.isCrossWindowBlurEnabled()) return false;
            Bitmap bitmap = shared.getBitmap(mView, Math.round(blurRadiusPx));
            if (bitmap == null) return false;

            if (bitmap != mShaderBitmap) {
                mShaderBitmap = bitmap;
                mShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                mBitmapPaint.setShader(mShader);
            }
            View root = mView.getRootView();
            mView.getLocationInWindow(mDrawnLocation);
            mMatrix.setScale((float) root.getWidth() / bitmap.getWidth(),
                    (float) root.getHeight() / bitmap.getHeight());
            mMatrix.postTranslate(-mDrawnLocation[0], -mDrawnLocation[1]);
            mShader.setLocalMatrix(mMatrix);

            float corner = Math.min(cornerRadius, Math.min(width, height) / 2f);
            canvas.drawRoundRect(0, 0, width, height, corner, corner, mBitmapPaint);
            mDrawnScrimColor = scrimColor();
            mDrawnDarkness = darkness();
            drawColor(canvas, width, height, corner, mDrawnScrimColor);
            drawColor(canvas, width, height, corner, Color.argb(mDrawnDarkness, 0, 0, 0));
            drawColor(canvas, width, height, corner, overlayColor);
            mDrawn = true;
            return true;
        }

        private void drawColor(Canvas canvas, int width, int height, float corner, int color) {
            if (Color.alpha(color) == 0) return;
            mColorPaint.setColor(color);
            canvas.drawRoundRect(0, 0, width, height, corner, corner, mColorPaint);
        }
    }
}
