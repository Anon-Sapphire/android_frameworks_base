/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.ArraySet;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewRootImpl;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import com.android.internal.graphics.ColorUtils;
import com.android.internal.graphics.cam.Cam;
import com.android.internal.graphics.drawable.BackgroundBlurDrawable;
import com.android.systemui.axion.blurrim.GlassStyle;
import com.android.systemui.keyguard.ui.blur.KeyguardStaticBlur;
import com.android.systemui.qs.panels.shared.model.LunarisQsRimOption;
import com.android.systemui.qs.panels.shared.model.LunarisQsRimSettings;
import com.android.systemui.statusbar.notification.collection.EntryAdapter;
import com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * Lunaris notification blur for the rows Lunaris shouldUseAxBlurBackground() picks (lockscreen
 * rows, heads-up while the shade is closed): NotificationBackgroundView then draws like Lunaris
 * (onDraw + drawAxBlurBackground with AxViewBackdropBlur), with one framework
 * BackgroundBlurDrawable per row from ViewRootImpl.createBackgroundBlurDrawable(), radius
 * Secure system_blur_radius, the row's corner radii, the surface bright expressive tint and the
 * transient blur fraction cross-fade into the 0.72x fallback fill. Everything else keeps the
 * Axion blur.
 *
 * Smooth swipe: the blur only fades on the user's own swipe. A changed row translation on a
 * keyguard row (drag, snap back, swipe dismiss) marks the stack as moving; a removal counts only
 * within 600 ms of the last swipe; content and height updates never start a fade. Per row the
 * blur fades 1 -> 0 over the first 48 dp of translation in 1/16 steps, and all keyguard rows fade
 * to the fallback while the stack moves and come back 150 ms after it is still. A Choreographer
 * tick runs only while busy or fading.
 *
 * Settings.Secure: lunaris_notif_blur (default 1), smooth_swipe_blur (default 1),
 * system_blur_radius (px, default 34), notification_row_transparency (default 1),
 * notification_row_transparency_lockscreen (default 1). Also the switches of the shade rim
 * (lunaris_notif_rim), the shade row colour (lunaris_shade_row_color) and the heads-up reply fix
 * (headsup_reply_blur_fix), all default 1.
 *
 * The System blur page (Settings.Global ax_blur_*, see GlassStyle) can replace radius and tint and
 * add the lens and rim. With the lens the cards do not fade while they move, and on the lock screen
 * they are drawn from one picture of the wallpaper.
 *
 * Main thread only.
 */
public final class LunarisNotifEffects {
    static final String KEY_BLUR = "lunaris_notif_blur";
    static final String KEY_SMOOTH_SWIPE = "smooth_swipe_blur";
    static final String KEY_RIM = "lunaris_notif_rim";
    static final String KEY_SHADE_COLOR = "lunaris_shade_row_color";
    static final String KEY_REPLY_FIX = "headsup_reply_blur_fix";
    /** Settings.System (Lunaris), default 0. */
    private static final String KEY_ALT_COLOR = "notification_bg_alternate_color";
    /** MistQsMode.SETTING (System, == 1) and QsCosTileBackground.SETTING (Secure, != 0). */
    private static final String KEY_MIST = "qs_mist_enabled";
    private static final String KEY_COS_TILE = "ax_qs_cos_tile_bg";
    private static final String KEY_BLUR_RADIUS = "system_blur_radius";
    private static final String KEY_ROW_TRANSPARENCY = "notification_row_transparency";
    private static final String KEY_ROW_TRANSPARENCY_LS = "notification_row_transparency_lockscreen";
    private static final int DEFAULT_BLUR_RADIUS_PX = 34;
    /** ax_blur_surface_bright_expressive_tint: system_neutral1_900 / _50 at 0.64. */
    private static final int TINT_ALPHA = Math.round(0.64f * 255f);

    /** Smooth blur while swiping: blur fades out over the first 48dp of row translation. */
    private static final float SWIPE_FADE_DP = 48f;
    /** Swipe fraction steps, so a moving row redraws at most 16 times while fading. */
    private static final float SWIPE_STEPS = 16f;
    private static final long GLOBAL_FADE_OUT_MS = 100L;
    private static final long GLOBAL_FADE_IN_MS = 150L;
    private static final long GLOBAL_SETTLE_MS = 150L;
    /** A move counts as "now" for this long (two frames), so a drag keeps it busy. */
    private static final long GLOBAL_MOVE_HOLD_MS = 34L;
    /** Rows shifting after a swipe dismiss count as moving this long after the last swipe. */
    private static final long GLOBAL_SWIPE_AFTER_MS = 600L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean sLoaded;
    private static boolean sBlurOn = true;
    private static boolean sSmoothSwipeOn = true;
    private static int sBlurRadius = DEFAULT_BLUR_RADIUS_PX;
    private static boolean sRowTransparency = true;
    private static boolean sRowTransparencyLs = true;
    private static int sTintDark;
    private static int sTintLight;
    private static boolean sTintReady;
    private static WindowManager sWm;
    @Nullable private static Context sAppContext;
    private static boolean sHighEndGfx;
    private static boolean sRimOn = true;
    private static boolean sRimSettingsOn;
    @Nullable private static LunarisQsRimSettings sRimSettings;
    private static int sRimGen;
    private static boolean sShadeColorOn = true;
    private static boolean sReplyFixOn = true;
    private static boolean sAltColor;
    private static boolean sCosTile;
    private static int sColorCacheMode = -1;
    private static int sColorCacheBase;
    private static int sColorCacheResult;
    private static final Runnable RETINT_ALL = LunarisNotifEffects::retintAll;

    /** Backgrounds drawn with the Lunaris blur now. */
    private static final ArraySet<View> BLURS = new ArraySet<>();
    /** Every attached background, redrawn when a setting changes. */
    private static final ArraySet<View> ATTACHED = new ArraySet<>();
    private static final Runnable INVALIDATE_ALL = LunarisNotifEffects::invalidateAll;

    private static boolean sStackAnimating;
    private static long sLastMoveMs = -100000L;
    private static long sQuietSinceMs;
    private static long sLastFrameMs;
    private static float sGlobal = 1f;
    /** Quantized global fraction used by onDraw. */
    private static float sGlobalQ = 1f;
    private static boolean sTicking;
    private static final Choreographer.FrameCallback GLOBAL_TICK = t -> globalTick();

    private LunarisNotifEffects() {}

    // ---------------------------------------------------------------- settings

    static void ensureLoaded(Context context) {
        if (sLoaded) return;
        sLoaded = true;
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        sAppContext = app;
        GlassStyle.addListener(app, () -> {
            MAIN.removeCallbacks(INVALIDATE_ALL);
            MAIN.post(INVALIDATE_ALL);
        });
        sHighEndGfx = ActivityManager.isHighEndGfx();
        sWm = app.getSystemService(WindowManager.class);
        updateTint(context);
        final ContentResolver cr = app.getContentResolver();
        final ContentObserver observer = new ContentObserver(MAIN) {
            @Override
            public void onChange(boolean selfChange) {
                readSettings(cr);
            }
        };
        for (String key : new String[] {KEY_BLUR, KEY_SMOOTH_SWIPE, KEY_BLUR_RADIUS,
                KEY_ROW_TRANSPARENCY, KEY_ROW_TRANSPARENCY_LS, KEY_RIM}) {
            cr.registerContentObserver(Settings.Secure.getUriFor(key), false, observer);
        }
        for (LunarisQsRimOption option : LunarisQsRimOption.values()) {
            cr.registerContentObserver(Settings.Secure.getUriFor(option.getKey()), false,
                    observer);
        }
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_SHADE_COLOR), false, observer);
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_REPLY_FIX), false, observer);
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY_COS_TILE), false, observer);
        cr.registerContentObserver(Settings.System.getUriFor(KEY_ALT_COLOR), false, observer);
        cr.registerContentObserver(Settings.System.getUriFor(KEY_MIST), false, observer);
        readSettings(cr);
    }

    private static void readSettings(ContentResolver cr) {
        sBlurOn = Settings.Secure.getInt(cr, KEY_BLUR, 1) != 0;
        sSmoothSwipeOn = Settings.Secure.getInt(cr, KEY_SMOOTH_SWIPE, 1) != 0;
        sBlurRadius = Math.max(0, Settings.Secure.getInt(cr, KEY_BLUR_RADIUS,
                DEFAULT_BLUR_RADIUS_PX));
        sRowTransparency = Settings.Secure.getInt(cr, KEY_ROW_TRANSPARENCY, 1) != 0;
        sRowTransparencyLs = Settings.Secure.getInt(cr, KEY_ROW_TRANSPARENCY_LS, 1) != 0;
        sRimOn = Settings.Secure.getInt(cr, KEY_RIM, 1) != 0;
        sReplyFixOn = Settings.Secure.getInt(cr, KEY_REPLY_FIX, 1) != 0;
        // AxQsSettingsRepository: every LunarisQsRimOption from its ax_qs_tile_rim_* key.
        final Map<LunarisQsRimOption, Integer> values = new HashMap<>();
        for (LunarisQsRimOption option : LunarisQsRimOption.values()) {
            values.put(option, Settings.Secure.getInt(cr, option.getKey(), option.getDefault()));
        }
        final LunarisQsRimSettings rim = new LunarisQsRimSettings(values);
        sRimSettings = rim;
        // LunarisQsRimSettings.enabled && it[NOTIFICATIONS] != 0 (NotificationListViewBinder).
        sRimSettingsOn = rim.getEnabled() && rim.get(LunarisQsRimOption.NOTIFICATIONS) != 0;
        sRimGen++;
        // Lunaris NotificationRowSettingsCache.refreshValues (colour part).
        final boolean color = Settings.Secure.getInt(cr, KEY_SHADE_COLOR, 1) != 0;
        final boolean alt = Settings.System.getInt(cr, KEY_ALT_COLOR, 0) != 0;
        final boolean cosTile = Settings.System.getInt(cr, KEY_MIST, 0) == 1
                && Settings.Secure.getInt(cr, KEY_COS_TILE, 0) != 0;
        if (color != sShadeColorOn || alt != sAltColor || cosTile != sCosTile) {
            sShadeColorOn = color;
            sAltColor = alt;
            sCosTile = cosTile;
            sColorCacheMode = -1;
            MAIN.removeCallbacks(RETINT_ALL);
            MAIN.post(RETINT_ALL);
        }
        MAIN.removeCallbacks(INVALIDATE_ALL);
        MAIN.post(INVALIDATE_ALL);
    }

    static void updateTint(Context c) {
        sTintDark = (c.getColor(android.R.color.system_neutral1_900) & 0x00ffffff)
                | (TINT_ALPHA << 24);
        sTintLight = (c.getColor(android.R.color.system_neutral1_50) & 0x00ffffff)
                | (TINT_ALPHA << 24);
        sTintReady = true;
    }

    /**
     * Blur radius of the cards in px, for other lock screen surfaces that should match them. The
     * System blur page can set one radius for every surface.
     */
    public static int cardBlurRadius(Context context) {
        ensureLoaded(context);
        return GlassStyle.radius(context, sBlurRadius);
    }

    /** Whether the edge of the cards bends what is behind them. */
    private static boolean hasLens() {
        return sAppContext != null && GlassStyle.hasLens(sAppContext);
    }

    /** Clear glass has no solid colour it could fade into, so it stays while a card is swiped. */
    private static boolean smoothSwipe() {
        return sSmoothSwipeOn && !hasLens();
    }

    /** Opaque colour for the moments without blur, or 0 to keep the fill of the card. */
    static int glassFill(View v) {
        if (!GlassStyle.hasTint(v.getContext())) return 0;
        final int tint = overlayColor(v);
        final boolean night = (v.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        return ColorUtils.compositeColors(tint, 0xFF000000 | (night ? sTintDark : sTintLight));
    }

    /** Tint of the cards over their blur. */
    public static int overlayColor(View v) {
        if (!sTintReady) updateTint(v.getContext());
        final int night = v.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return GlassStyle.tint(v.getContext(),
                night == Configuration.UI_MODE_NIGHT_YES ? sTintDark : sTintLight);
    }

    /** Colour for a part of such a surface that has no blur; a clear tint alone would not do. */
    public static int solidColor(View v) {
        final int fill = glassFill(v);
        return fill != 0 ? fill : overlayColor(v);
    }

    static boolean isBlurOn() {
        return sBlurOn;
    }

    /** Settings.Secure headsup_reply_blur_fix, default 1. */
    static boolean isReplyFixOn() {
        return sReplyFixOn;
    }

    // ---------------------------------------------------------------- shade row colour

    static boolean isShadeRowColorOn() {
        return sShadeColorOn;
    }

    /**
     * Lunaris usesTransparentBackground() for shade rows: the colour is on and cross-window blur
     * is available (WindowRootViewBlurInteractor.isBlurCurrentlySupported).
     */
    static boolean useShadeRowColor(Context context) {
        ensureLoaded(context);
        if (!sShadeColorOn) return false;
        return sWm == null || sWm.isCrossWindowBlurEnabled();
    }

    /**
     * Lunaris mNormalColor of a transparent row, from the Lunaris framework colours:
     * surface_effect_1 = neutral1_500 lStar 98 alpha 0.54 (light), lStar 4 alpha 0.56 (night);
     * surface_effect_2 (System notification_bg_alternate_color, or the Mist COS tile background)
     * = accent1_0 alpha 0.32 (light), accent1_100 alpha 0.15 (night).
     */
    static int shadeRowColor(Context c) {
        final boolean night = (c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        final boolean effect2 = sAltColor || sCosTile;
        final int base;
        if (effect2) {
            base = c.getColor(night ? android.R.color.system_accent1_100
                    : android.R.color.system_accent1_0);
        } else {
            base = c.getColor(android.R.color.system_neutral1_500);
        }
        final int mode = (night ? 1 : 0) | (effect2 ? 2 : 0);
        if (mode == sColorCacheMode && base == sColorCacheBase) return sColorCacheResult;
        final int result;
        if (effect2) {
            result = modulateAlpha(base, night ? 0.15f : 0.32f);
        } else {
            // ColorStateList.modulateColor lStar: CAMToColor(hue, chroma, lStar) of the base.
            final Cam cam = ColorUtils.colorToCAM(base);
            final int lstar = ColorUtils.CAMToColor(cam.getHue(), cam.getChroma(),
                    night ? 4f : 98f);
            result = modulateAlpha(lstar, night ? 0.56f : 0.54f);
        }
        sColorCacheMode = mode;
        sColorCacheBase = base;
        sColorCacheResult = result;
        return result;
    }

    /** ColorStateList.modulateColor alpha part. */
    private static int modulateAlpha(int color, float alphaMod) {
        final int a = Math.max(0, Math.min(255,
                (int) (Color.alpha(color) * alphaMod + 0.5f)));
        return (color & 0xFFFFFF) | (a << 24);
    }

    /** ActivatableNotificationView.updateBackgroundTint() on every attached row. */
    private static void retintAll() {
        for (int i = ATTACHED.size() - 1; i >= 0; i--) {
            final ViewParent p = ATTACHED.valueAt(i).getParent();
            if (p instanceof ExpandableNotificationRow row) {
                row.updateBackgroundTint();
            }
        }
    }

    /** Rim settings, or null when the Lunaris rim is not drawn on notifications. */
    @Nullable
    static LunarisQsRimSettings rimSettings() {
        return sRimOn && sRimSettingsOn ? sRimSettings : null;
    }

    /** Bumped on every settings read, painters are rebuilt when it changes. */
    static int rimGeneration() {
        return sRimGen;
    }

    /**
     * Lunaris drawTileRim gate: the row uses the tile appearance (in the shade, not on the
     * lockscreen, not dozing, no tint, not colorized).
     */
    static boolean rowShowsRim(ExpandableNotificationRow row) {
        return !row.isOnKeyguard() && !row.mIsDozing && !row.hasAxBlurBlockingTint()
                && !isColorized(row);
    }

    static void onAttached(View nbv) {
        ensureLoaded(nbv.getContext());
        updateTint(nbv.getContext());
        ATTACHED.add(nbv);
    }

    static void onDetached(View nbv) {
        ATTACHED.remove(nbv);
    }

    static void onBlurStarted(View nbv) {
        BLURS.add(nbv);
    }

    static void onBlurReleased(View nbv) {
        BLURS.remove(nbv);
    }

    private static void invalidateAll() {
        for (int i = ATTACHED.size() - 1; i >= 0; i--) {
            final View v = ATTACHED.valueAt(i);
            if (v.isAttachedToWindow()) v.invalidate();
        }
    }

    // ---------------------------------------------------------------- row state

    /**
     * Lunaris mShadeExpanded: the real panel expansion (AmbientState expansion fraction > 0),
     * NotificationStackScrollLayout.mIsExpanded stays true while a heads-up is pinned.
     */
    static boolean shadeExpanded(View row) {
        ViewParent p = row.getParent();
        while (p != null) {
            if (p instanceof NotificationStackScrollLayout) {
                return ((NotificationStackScrollLayout) p).getAxPanelExpansionFraction() > 0f;
            }
            p = p.getParent();
        }
        return false;
    }

    /** Heads-up state of the row, or of its parent for a child row inside a heads-up group. */
    private static boolean headsUp(ExpandableNotificationRow row) {
        if (row.isHeadsUpState()) return true;
        final ExpandableNotificationRow parent = row.getNotificationParent();
        return parent != null && parent.isHeadsUpState();
    }

    private static boolean isColorized(ExpandableNotificationRow row) {
        final EntryAdapter adapter = row.getEntryAdapter();
        return adapter != null && adapter.isColorized();
    }

    /** Lunaris ActivatableNotificationView / ExpandableNotificationRow.shouldUseAxBlurBackground. */
    static boolean shouldUseBlur(ExpandableNotificationRow row, View bg) {
        if (!sBlurOn) return false;
        final boolean keyguard = row.isAxBlurKeyguardVisible();
        final boolean hun = headsUp(row);
        final boolean shadeOpen = hun && shadeExpanded(row);
        final boolean keyguardAllowed = sRowTransparencyLs && keyguard;
        final boolean headsUpAllowed = sRowTransparency && hun && !shadeOpen;
        return (keyguardAllowed || headsUpAllowed)
                && bg.getVisibility() == View.VISIBLE
                && !row.mIsDozing
                && !row.hasAxBlurBlockingTint()
                && !isColorized(row);
    }

    /** AxBlurSupport.supportsCrossWindowBlur + blur radius > 0 (isCrossWindowBlurActive). */
    static boolean isCrossWindowBlurActive() {
        if (!sHighEndGfx || sWm == null || sAppContext == null) return false;
        if (GlassStyle.radius(sAppContext, sBlurRadius) <= 0 && !hasLens()) return false;
        return sWm.isCrossWindowBlurEnabled();
    }

    // ---------------------------------------------------------------- smooth swipe

    /** Quantized fraction all keyguard rows share while the stack moves after a swipe. */
    static float globalFraction() {
        return sGlobalQ;
    }

    /** NotificationStackScrollLayout.setAnimationRunning: state only, never a trigger. */
    public static void setStackAnimating(boolean animating) {
        sStackAnimating = animating;
    }

    /**
     * The only trigger: a user swipe. A changed translation of a keyguard row (drag, snap back,
     * swipe dismiss). Notification updates never move a row sideways, so they cannot start the
     * fade.
     */
    static void markMoving() {
        if (!smoothSwipe() || BLURS.isEmpty()) return;
        final long now = SystemClock.uptimeMillis();
        sLastMoveMs = now;
        if (sTicking) return;
        sTicking = true;
        sLastFrameMs = now;
        Choreographer.getInstance().postFrameCallback(GLOBAL_TICK);
    }

    private static void globalTick() {
        final long now = SystemClock.uptimeMillis();
        final long dt = Math.max(0L, Math.min(50L, now - sLastFrameMs));
        sLastFrameMs = now;
        final boolean smooth = smoothSwipe();
        final boolean busy = smooth
                && (now - sLastMoveMs < GLOBAL_MOVE_HOLD_MS
                        || (sStackAnimating && now - sLastMoveMs < GLOBAL_SWIPE_AFTER_MS));
        if (busy) sQuietSinceMs = now;
        final boolean wantBlur = !smooth
                || (!busy && now - sQuietSinceMs >= GLOBAL_SETTLE_MS);
        float g = sGlobal;
        if (wantBlur) {
            g = Math.min(1f, g + dt / (float) GLOBAL_FADE_IN_MS);
        } else {
            g = Math.max(0f, g - dt / (float) GLOBAL_FADE_OUT_MS);
        }
        sGlobal = g;
        final float q = Math.round(g * SWIPE_STEPS) / SWIPE_STEPS;
        if (q != sGlobalQ) {
            sGlobalQ = q;
            for (int i = BLURS.size() - 1; i >= 0; i--) {
                final View v = BLURS.valueAt(i);
                if (v.isAttachedToWindow()) v.invalidate();
            }
        }
        if (busy || g < 1f || !wantBlur) {
            Choreographer.getInstance().postFrameCallback(GLOBAL_TICK);
        } else {
            sTicking = false;
        }
    }

    /**
     * 1 while the row rests, 0 once it is swiped 48dp or more, or being removed right after a
     * swipe. Quantized to 1/16 steps.
     */
    static float swipeFraction(ExpandableNotificationRow row, View nbv) {
        if (!smoothSwipe() || row == null) return 1f;
        // Removal counts only right after a user swipe (not app updates / group changes).
        if (SystemClock.uptimeMillis() - sLastMoveMs < GLOBAL_SWIPE_AFTER_MS
                && (row.isRemoved() || row.inRemovalAnimation()
                        || row.getTransientContainer() != null)) {
            return 0f;
        }
        final float tx = Math.abs(row.getTranslation()) + Math.abs(row.getTranslationX());
        if (tx <= 0.5f) return 1f;
        final float fade = SWIPE_FADE_DP * nbv.getResources().getDisplayMetrics().density;
        final float f = 1f - Math.min(1f, tx / fade);
        return Math.round(f * SWIPE_STEPS) / SWIPE_STEPS;
    }

    // ---------------------------------------------------------------- blur drawable

    private static int resolvedAlpha(View view, int alpha, Rect tmp) {
        if (alpha <= 0) return 0;
        if (!view.getGlobalVisibleRect(tmp)) return 0;
        float a = 1f;
        View current = view;
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE) return 0;
            a *= sanitize(current.getAlpha() * current.getTransitionAlpha());
            final ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        final ViewGroup.LayoutParams lp = view.getRootView().getLayoutParams();
        if (lp instanceof WindowManager.LayoutParams) {
            a *= sanitize(((WindowManager.LayoutParams) lp).alpha);
        }
        return Math.max(0, Math.min(255, Math.round(alpha * sanitize(a))));
    }

    private static float sanitize(float f) {
        return Float.isFinite(f) ? Math.max(0f, Math.min(1f, f)) : 0f;
    }

    /**
     * One AxViewBackdropBlur key of a row: a framework BackgroundBlurDrawable created from the
     * row's ViewRootImpl, plus the pre-draw alpha tracking of AxViewBackdropBlur.
     */
    static final class RowBlur implements ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<NotificationBackgroundView> mView;
        private final Rect mTmp = new Rect();
        private final RectF mRect = new RectF();
        private final Path mPath = new Path();
        private final float[] mPathRadii = new float[8];
        private boolean mPathValid;
        private BackgroundBlurDrawable mDrawable;
        @Nullable private KeyguardStaticBlur.Painter mStill;
        private ViewTreeObserver mObserver;
        private int mRequestedAlpha;
        int lastCrossWindowAlpha;
        private int mAppliedAlpha = -1;
        private int mAppliedRadius = -1;
        private int mAppliedColor;
        private boolean mColorApplied;
        private boolean mVisibleApplied;
        private float mTl = -1f, mTr = -1f, mBl = -1f, mBr = -1f;
        /** Axion's own blur of this row was cleared when the Lunaris blur took over. */
        boolean takenOver;
        /** Swipe fraction used by the last onDraw. */
        float drawnSwipe = 1f;

        RowBlur(NotificationBackgroundView view) {
            mView = new WeakReference<>(view);
        }

        /** AxViewBackdropBlur.drawInternalWithoutRim + drawCrossWindowBlur. */
        boolean draw(Canvas canvas, int left, int top, int right, int bottom, float[] radii,
                int color, int alpha, boolean onKeyguard) {
            final View view = mView.get();
            if (view == null) return false;
            if (drawStill(view, canvas, left, top, right, bottom, radii, color, alpha,
                    onKeyguard)) {
                clearDrawable();
                return true;
            }
            final int requested = Math.max(0, Math.min(255, alpha));
            mRequestedAlpha = requested;
            final int crossWindowAlpha = resolvedAlpha(view, requested, mTmp);
            lastCrossWindowAlpha = crossWindowAlpha;
            if (crossWindowAlpha <= 0) {
                clearDrawable();
                return true;
            }
            final Context context = view.getContext();
            final int radius = GlassStyle.radius(context, sBlurRadius);
            if ((radius <= 0 && !GlassStyle.hasLens(context)) || !canvas.isHardwareAccelerated() || left >= right || top >= bottom) {
                clearDrawable();
                return false;
            }
            BackgroundBlurDrawable d = mDrawable;
            if (d == null) {
                final ViewRootImpl vri = view.getViewRootImpl();
                if (vri == null) return false;
                d = vri.createBackgroundBlurDrawable();
                if (d == null) return false;
                mDrawable = d;
                mAppliedAlpha = -1;
                mAppliedRadius = -1;
                mColorApplied = false;
                mVisibleApplied = false;
                mTl = mTr = mBl = mBr = -1f;
                observe(view);
            }
            // Every setter only on change: each change re-sends the blur region to SurfaceFlinger.
            if (!mVisibleApplied) {
                d.setVisible(true, false);
                mVisibleApplied = true;
            }
            if (mAppliedRadius != radius) {
                d.setBlurRadius(radius);
                mAppliedRadius = radius;
            }
            GlassStyle.applyLens(context, d, view.getResources().getDisplayMetrics().density);
            if (mAppliedAlpha != crossWindowAlpha) {
                d.setAlpha(crossWindowAlpha);
                mAppliedAlpha = crossWindowAlpha;
            }
            if (!mColorApplied || mAppliedColor != color) {
                d.setColor(color);
                mAppliedColor = color;
                mColorApplied = true;
            }
            final float ntl = (radii[0] + radii[1]) * 0.5f;
            final float ntr = (radii[2] + radii[3]) * 0.5f;
            final float nbl = (radii[6] + radii[7]) * 0.5f;
            final float nbr = (radii[4] + radii[5]) * 0.5f;
            if (ntl != mTl || ntr != mTr || nbl != mBl || nbr != mBr) {
                d.setCornerRadius(ntl, ntr, nbl, nbr);
                mTl = ntl;
                mTr = ntr;
                mBl = nbl;
                mBr = nbr;
            }
            final Rect cur = d.getBounds();
            if (cur.left != left || cur.top != top || cur.right != right || cur.bottom != bottom) {
                d.setBounds(left, top, right, bottom);
            }
            // Clip path rebuilt only when the bounds or radii changed.
            boolean pathOk = mPathValid && mRect.left == left && mRect.top == top
                    && mRect.right == right && mRect.bottom == bottom;
            for (int i = 0; pathOk && i < 8; i++) pathOk = mPathRadii[i] == radii[i];
            if (!pathOk) {
                mRect.set(left, top, right, bottom);
                System.arraycopy(radii, 0, mPathRadii, 0, 8);
                mPath.rewind();
                mPath.addRoundRect(mRect, mPathRadii, Path.Direction.CW);
                mPathValid = true;
            }
            final int save = canvas.save();
            try {
                canvas.clipPath(mPath);
                d.draw(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
            return true;
        }

        /**
         * The same glass from one picture of the lock screen wallpaper. A live region makes
         * SurfaceFlinger draw the whole lock screen on the GPU for every frame. Over the home
         * screen or an app the backdrop moves, there the region stays live.
         */
        private boolean drawStill(View view, Canvas canvas, int left, int top, int right,
                int bottom, float[] radii, int color, int alpha, boolean onKeyguard) {
            if (!onKeyguard || !hasLens()) {
                releaseStill();
                return false;
            }
            if (mStill == null) {
                mStill = new KeyguardStaticBlur.Painter(view, /* underScrim= */ false);
                mStill.onViewAttachedToWindow(view);
                mStill.onVisibilityAggregated(true);
            }
            return mStill.drawLens(canvas, left, top, right, bottom, radii,
                    GlassStyle.radius(view.getContext(), sBlurRadius), color, alpha);
        }

        private void releaseStill() {
            if (mStill == null) return;
            mStill.release();
            mStill = null;
        }

        /** The row is not drawn with this blur any more. */
        void release() {
            clear();
            unobserve();
            releaseStill();
        }

        void observe(View view) {
            final ViewTreeObserver vto = view.getViewTreeObserver();
            if (mObserver == vto) return;
            unobserve();
            vto.addOnPreDrawListener(this);
            mObserver = vto;
        }

        void unobserve() {
            if (mObserver != null) {
                if (mObserver.isAlive()) mObserver.removeOnPreDrawListener(this);
                mObserver = null;
            }
        }

        /**
         * AxViewBackdropBlur.updateDrawableAlphas from its pre-draw listener, plus the swipe
         * fraction: a translated row moves without onDraw, so redraw only when the quantized
         * fraction changes (the blur fades out, and comes back when the row snaps back).
         */
        @Override
        public boolean onPreDraw() {
            final View view = mView.get();
            if (view == null) {
                unobserve();
                return true;
            }
            final ViewParent parent = view.getParent();
            if (parent instanceof ExpandableNotificationRow row
                    && swipeFraction(row, view) != drawnSwipe) {
                view.invalidate();
            }
            final BackgroundBlurDrawable d = mDrawable;
            if (d == null) return true;
            final int a = resolvedAlpha(view, mRequestedAlpha, mTmp);
            if (a <= 0) {
                clearDrawable();
                view.invalidate();
            } else if (a != mAppliedAlpha) {
                d.setAlpha(a);
                mAppliedAlpha = a;
                view.invalidate();
            }
            return true;
        }

        /** AxViewBackdropBlur.deactivateCrossWindowBlurDrawable. */
        void clearDrawable() {
            final BackgroundBlurDrawable d = mDrawable;
            mDrawable = null;
            mVisibleApplied = false;
            if (d == null) return;
            d.setAlpha(0);
            d.setColor(0);
            d.setBounds(0, 0, 0, 0);
            d.setVisible(false, false);
            d.setBlurRadius(0);
        }

        void clear() {
            clearDrawable();
            lastCrossWindowAlpha = 0;
        }
    }
}
