/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.globalactions;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.android.axion.blur.AxWindowBlurController;
import com.android.systemui.globalactions.GlobalActionsDialogLite.Action;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * iOS 26 style power menu ("slide to power off") inside Axion's ActionsDialogLite, with the
 * Lunaris power menu screens (GlobalActionsComposeUI.kt, Lunaris 16.2, POWER_MENU_COMPOSE_STYLE 1)
 * rebuilt with plain Views for the restart options, users and confirmation cards.
 *
 * Axion keeps its own dialog, window, blur (AxWindowBlurController) and action objects; this class
 * hides the legacy grid layout, adds its screens on top and replaces the in-window enter/exit
 * animation:
 *  - iOS style: scrim fade + every block fades in while scaling 1.06 -> 1 (300 ms), the slider
 *    group and Cancel 60 ms later; close fades out in 200 ms while scaling to 1.04;
 *  - Lunaris grid style: AnimatedVisibility enter = fadeIn(tween 300) + scaleIn(0.95, spring
 *    MediumLow), exit = fadeOut(tween 250) + scaleOut(0.95), dismiss when both are done;
 *  - AnimatedContent between screens = fadeIn(tween 220) + scaleIn(0.9) togetherWith
 *    fadeOut(tween 200), default SizeTransform (size spring MediumLow, clip), TopStart alignment.
 * Every press goes through the original Action objects (onPress / onLongPress).
 *
 * Settings.Secure keys: lunaris_power_menu (1 = on, default 1), power_menu_style (1 = iOS
 * slide, 0 = Lunaris grid, default 1), power_menu_size (60..100 %, default 100).
 */
final class AxIosPowerMenu {
    private static final String TAG = "AxIosPowerMenu";

    /** Settings.Secure: this power menu on (1, default) or the Axion legacy menu (0). */
    static final String KEY_ENABLED = "lunaris_power_menu";
    /** Settings.Secure: 1 = iOS slide (default), 0 = Lunaris grid. */
    static final String KEY_STYLE = "power_menu_style";
    /** Settings.Secure: menu size in percent, 60..100, default 100. */
    static final String KEY_SIZE = "power_menu_size";

    private static final int VIVID_RED = 0xFFFA4141;
    private static final int MAIN = 0, RESTART_OPTIONS = 1, USERS = 2, CONFIRMATION = 3;
    static final int STYLE_GRID = 0, STYLE_IOS = 1;
    private static final int IOS_RED = 0xFFFF3B30, IOS_BLUE = 0xFF0A84FF;

    /** Compose tween default easing (FastOutSlowInEasing). */
    private static final PathInterpolator FAST_OUT_SLOW_IN = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    /** Spring.StiffnessMediumLow, DampingRatioNoBouncy: omega = sqrt(400). */
    private static final double SPRING_OMEGA = 20.0;

    // Material Icons Rounded path data (24x24 viewport).
    private static final String ICON_POWER = "M12 3c-.55 0-1 .45-1 1v8c0 .55.45 1 1 1s1-.45 1-1V4c0-.55-.45-1-1-1zm5.14 2.86c-.39.39-.38 1-.01 1.39 1.13 1.2 1.83 2.8 1.87 4.57.09 3.83-3.08 7.13-6.91 7.17C8.18 19.05 5 15.9 5 12c0-1.84.71-3.51 1.87-4.76.37-.39.37-1-.01-1.38-.4-.4-1.05-.39-1.43.02C3.98 7.42 3.07 9.47 3 11.74c-.14 4.88 3.83 9.1 8.71 9.25 5.1.16 9.29-3.93 9.29-9 0-2.37-.92-4.51-2.42-6.11-.38-.41-1.04-.42-1.44-.02z";
    private static final String ICON_REFRESH = "M17.65 6.35c-1.63-1.63-3.94-2.57-6.48-2.31-3.67.37-6.69 3.35-7.1 7.02C3.52 15.91 7.27 20 12 20c3.19 0 5.93-1.87 7.21-4.56.32-.67-.16-1.44-.9-1.44-.37 0-.72.2-.88.53-1.13 2.43-3.84 3.97-6.8 3.31-2.22-.49-4.01-2.3-4.48-4.52C5.31 9.44 8.26 6 12 6c1.66 0 3.14.69 4.22 1.78l-1.51 1.51c-.63.63-.18 1.71.71 1.71H19c.55 0 1-.45 1-1V6.41c0-.89-1.08-1.34-1.71-.71l-.64.65z";
    private static final String ICON_MEDICAL = "M20 6h-4V4c0-1.1-.9-2-2-2h-4c-1.1 0-2 .9-2 2v2H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zM10 4h4v2h-4V4zm5 11h-2v2c0 .55-.45 1-1 1s-1-.45-1-1v-2H9c-.55 0-1-.45-1-1s.45-1 1-1h2v-2c0-.55.45-1 1-1s1 .45 1 1v2h2c.55 0 1 .45 1 1s-.45 1-1 1z";
    private static final String ICON_SETTINGS = "M19.5 12c0-.23-.01-.45-.03-.68l1.86-1.41c.4-.3.51-.86.26-1.3l-1.87-3.23c-.25-.44-.79-.62-1.25-.42l-2.15.91c-.37-.26-.76-.49-1.17-.68l-.29-2.31c-.06-.5-.49-.88-.99-.88h-3.73c-.51 0-.94.38-1 .88l-.29 2.31c-.41.19-.8.42-1.17.68l-2.15-.91c-.46-.2-1-.02-1.25.42L2.41 8.62c-.25.44-.14.99.26 1.3l1.86 1.41c-.02.22-.03.44-.03.67s.01.45.03.68l-1.86 1.41c-.4.3-.51.86-.26 1.3l1.87 3.23c.25.44.79.62 1.25.42l2.15-.91c.37.26.76.49 1.17.68l.29 2.31c.06.5.49.88.99.88h3.73c.5 0 .93-.38.99-.88l.29-2.31c.41-.19.8-.42 1.17-.68l2.15.91c.46.2 1 .02 1.25-.42l1.87-3.23c.25-.44.14-.99-.26-1.3l-1.86-1.41c.03-.23.04-.45.04-.68zm-7.46 3.5c-1.93 0-3.5-1.57-3.5-3.5s1.57-3.5 3.5-3.5 3.5 1.57 3.5 3.5-1.57 3.5-3.5 3.5z";
    private static final String ICON_ADB = "M5 16c0 3.87 3.13 7 7 7s7-3.13 7-7v-4H5v4zM16.12 4.37l2.1-2.1-.82-.83-2.3 2.31C14.16 3.28 13.12 3 12 3s-2.16.28-3.09.75L6.6 1.44l-.82.83 2.1 2.1C6.14 5.64 5 7.68 5 10v1h14v-1c0-2.32-1.14-4.36-2.88-5.63zM9 9c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1zm6 0c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1z";

    /** True if the power menu replaces Axion's legacy layout (Secure lunaris_power_menu). */
    static boolean enabled(Context c) {
        return Settings.Secure.getInt(c.getContentResolver(), KEY_ENABLED, 1) != 0;
    }

    /**
     * Builds the menu inside {@code dialog} right after ActionsDialogLite.onCreate. Returns null
     * (legacy menu kept) if it is off or the build fails.
     */
    static AxIosPowerMenu create(Dialog dialog, GlobalActionsDialogLite ga) {
        if (dialog == null || ga == null || !enabled(dialog.getContext())) return null;
        AxIosPowerMenu ui = null;
        try {
            ui = new AxIosPowerMenu(dialog, ga);
            if (ui.style == STYLE_IOS) {
                try {
                    ui.buildIos();
                } catch (Throwable t) {
                    Log.w(TAG, "iOS build failed, Lunaris grid used", t);
                    ui.detach();
                    restoreLegacy(dialog);
                    ui = new AxIosPowerMenu(dialog, ga);
                    ui.style = STYLE_GRID;
                    ui.build();
                }
            } else {
                ui.build();
            }
            return ui;
        } catch (Throwable t) {
            Log.w(TAG, "build failed, Axion menu kept", t);
            if (ui != null) ui.detach();
            restoreLegacy(dialog);
            return null;
        }
    }

    private static void restoreLegacy(Dialog d) {
        ViewGroup content = d.findViewById(android.R.id.content);
        if (content == null) return;
        for (int i = content.getChildCount() - 1; i >= 0; i--) {
            View c = content.getChildAt(i);
            if (c instanceof Root) content.removeView(c);
            else c.setVisibility(View.VISIBLE);
        }
    }

    // ---------------------------------------------------------------------------------------------

    final Dialog dialog;
    final GlobalActionsDialogLite ga;
    final Context ctx;
    final float density;
    final float sizeScale;
    final float fontScale;
    final boolean dark;
    final boolean blur;

    // MaterialExpressiveTheme colours.
    final int primary, surfaceVariant, onSurface, onSurfaceVariant, surfaceDim, onError;

    final List<Action> actions = new ArrayList<>();
    final List<Action> restartItems = new ArrayList<>();
    final List<Action> userActions = new ArrayList<>();
    Action restart, shutdown;
    boolean advancedRestart;
    boolean hasRestartOptions;

    int currentView = MAIN;
    Action confirmation;
    boolean exiting;

    Root root;
    Host host;
    Screen current;
    ValueAnimator visAnim;
    OnBackInvokedCallback backCallback;

    // iOS slide style.
    int style;
    View scrim;
    IosLayout ios;
    FrameLayout safe;
    boolean overlayShown;
    ValueAnimator overlayAnim;
    Insets lastInsets = Insets.NONE;

    private AxIosPowerMenu(Dialog dialog, GlobalActionsDialogLite ga) {
        this.dialog = dialog;
        this.ga = ga;
        this.ctx = dialog.getContext();
        Resources res = ctx.getResources();
        int size = Settings.Secure.getInt(ctx.getContentResolver(), KEY_SIZE, 100);
        sizeScale = Math.max(60, Math.min(100, size)) / 100f;
        density = res.getDisplayMetrics().density * sizeScale;
        fontScale = res.getConfiguration().fontScale;
        dark = (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            primary = ctx.getColor(android.R.color.system_accent1_200);
            surfaceVariant = ctx.getColor(android.R.color.system_neutral2_800);
            onSurface = 0xFFFFFFFF;
            onSurfaceVariant = 0xFFCAC4D0;   // ColorDarkTokens.OnSurfaceVariant (default)
            surfaceDim = 0xFF141218;         // ColorDarkTokens.SurfaceDim (default)
            onError = 0xFF410002;
        } else {
            primary = ctx.getColor(android.R.color.system_accent1_600);
            surfaceVariant = ctx.getColor(android.R.color.system_neutral2_100);
            onSurface = 0xFF000000;
            onSurfaceVariant = 0xFF444444;   // Color.DarkGray
            surfaceDim = 0xFFDED8E1;         // ColorLightTokens.SurfaceDim (default)
            onError = 0xFFFFFFFF;
        }
        blur = isPowerMenuBlurEnabled(ctx) && supportsBlursOnWindows(ctx);
        style = Settings.Secure.getInt(ctx.getContentResolver(), KEY_STYLE, STYLE_IOS) == STYLE_GRID
                ? STYLE_GRID : STYLE_IOS;
        collectActions();
    }

    // ---- data ------------------------------------------------------------------------------

    private void collectActions() {
        List<Action> raw = new ArrayList<>();
        for (Action a : ga.mItems) {
            if (a instanceof GlobalActionsDialogLite.PowerOptionsAction) raw.addAll(ga.mPowerItems);
            else raw.add(a);
        }
        for (Action a : ga.mOverflowItems) {
            if (a instanceof GlobalActionsDialogLite.PowerOptionsAction) raw.addAll(ga.mPowerItems);
            else raw.add(a);
        }
        for (Action a : raw) {
            if (actions.contains(a) || !shouldShowAction(a)) continue;
            actions.add(a);
        }
        userActions.addAll(ga.mUsersItems);
        if (userActions.isEmpty()) {
            actions.removeIf(a -> a instanceof GlobalActionsDialogLite.UsersAction);
        }
        for (Action a : ga.mRestartItems) if (shouldShowAction(a)) restartItems.add(a);
        for (Action a : actions) {
            if (restart == null && a instanceof GlobalActionsDialogLite.RestartAction) restart = a;
            if (shutdown == null && a instanceof GlobalActionsDialogLite.ShutDownAction) shutdown = a;
        }
        advancedRestart = ga.axShouldShowRestartSubmenu();
        // GlobalActionsScreen: hasRestartOptions (grid style).
        for (Action a : availableRestartActions()) {
            if (!GlobalActionsDialogLite.axIsRestartSystem(a)) hasRestartOptions = true;
        }
    }

    private List<Action> availableRestartActions() {
        return advancedRestart && restart != null ? restartItems : Collections.emptyList();
    }

    private boolean shouldShowAction(Action a) {
        try {
            return ga.shouldShowAction(a);
        } catch (RuntimeException e) {
            return true;
        }
    }

    // ---- window ----------------------------------------------------------------------------

    /** GlobalActionsComposeUI.onCreate window setup (dim 0.5 with blur, 0.7 without). */
    void applyWindow() {
        Window w = dialog.getWindow();
        if (w == null) return;
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(blur ? 0.5f : 0.7f);
    }

    void build() {
        ViewGroup content = dialog.findViewById(android.R.id.content);
        if (content == null) throw new IllegalStateException("no content view");
        for (int i = 0; i < content.getChildCount(); i++) content.getChildAt(i).setVisibility(View.GONE);

        root = new Root(ctx, this);
        FrameLayout safe = new FrameLayout(ctx);
        root.addView(safe, new FrameLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets in = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            safe.setPadding(in.left, in.top, in.right, in.bottom);
            return insets;
        });
        host = new Host(ctx);
        safe.addView(host, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        // AnimatedVisibility starts invisible.
        host.setAlpha(0f);
        host.setScaleX(0.95f);
        host.setScaleY(0.95f);
        content.addView(root, new FrameLayout.LayoutParams(-1, -1));

        current = buildScreen(MAIN);
        current.active = true;
        host.setTarget(current);

        applyWindow();
        // Safety: if no in-window enter animation was started (dialog shown through another
        // path), show the menu instead of leaving it invisible.
        root.post(() -> {
            if (visAnim == null && !exiting) animateEnter();
        });
        registerBack();
    }

    private void registerBack() {
        try {
            OnBackInvokedDispatcher d = dialog.getOnBackInvokedDispatcher();
            backCallback = this::dismissOrGoBack;
            d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback);
        } catch (RuntimeException e) {
            Log.w(TAG, "back callback", e);
        }
    }

    void detach() {
        try {
            if (backCallback != null) {
                dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
                backCallback = null;
            }
        } catch (RuntimeException ignored) {
        }
        if (visAnim != null) visAnim.cancel();
        if (overlayAnim != null) overlayAnim.cancel();
        if (host != null) host.cancelAll();
        if (ios != null) ios.cancelAll();
    }

    // ---- animations ------------------------------------------------------------------------

    void animateEnter() {
        if (style == STYLE_IOS) iosVisibility(true, null);
        else runVisibility(true, null);
    }

    void animateExit(Runnable then) {
        exiting = true;
        if (style == STYLE_IOS) iosVisibility(false, then);
        else runVisibility(false, then);
    }

    /** AnimatedVisibility: fade tween (300 in / 250 out) + scale spring 0.95 <-> 1. */
    private void runVisibility(final boolean enter, final Runnable then) {
        if (visAnim != null) visAnim.cancel();
        final float a0 = host.getAlpha();
        final float a1 = enter ? 1f : 0f;
        final long fadeMs = enter ? 300 : 250;
        final Spring scale = new Spring(host.getScaleX(), enter ? 1f : 0.95f, 0.01f);
        // Fade + scale on a cached GPU layer (Compose graphicsLayer does the same); without it
        // the translucent card and tiles are re-rendered every frame.
        host.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        visAnim = drive(t -> {
            float f = Math.min(1f, (float) (t * 1000.0 / fadeMs));
            host.setAlpha(a0 + (a1 - a0) * FAST_OUT_SLOW_IN.getInterpolation(f));
            boolean sDone = scale.at(t);
            host.setScaleX(scale.value);
            host.setScaleY(scale.value);
            return f >= 1f && sDone;
        }, () -> {
            host.setAlpha(a1);
            host.setScaleX(scale.target);
            host.setScaleY(scale.target);
            host.setLayerType(View.LAYER_TYPE_NONE, null);
            if (then != null) then.run();
        });
    }

    // ---- GlobalActionsScreen logic ---------------------------------------------------------

    private void startExit() {
        if (exiting) return;
        exiting = true;
        dialog.dismiss();   // ActionsDialogLite dismiss override -> startAnimation(false, ...)
    }

    void dismissOrGoBack() {
        if (exiting) return;
        if (confirmation != null) {
            confirmation = null;
            show(currentView);
        } else if (currentView != MAIN) {
            currentView = MAIN;
            show(MAIN);
        } else {
            startExit();
        }
    }

    private boolean isActive(int view) {
        return !exiting && confirmation == null && currentView == view;
    }

    private void selectAction(Action action, int view) {
        if (!isActive(view)) return;
        if (action instanceof GlobalActionsDialogLite.ShutDownAction) {
            confirm(action);
        } else if (action instanceof GlobalActionsDialogLite.RestartAction) {
            if (!hasRestartOptions) confirm(action);
            else {
                currentView = RESTART_OPTIONS;
                show(RESTART_OPTIONS);
            }
        } else if (action instanceof GlobalActionsDialogLite.UsersAction) {
            currentView = USERS;
            show(USERS);
        } else {
            performAction(action);
        }
    }

    private void confirm(Action action) {
        confirmation = action;
        show(CONFIRMATION);
    }

    private void longPressAction(Action action, int view) {
        if (!isActive(view) || !GlobalActionsDialogLite.axIsLongPress(action)) return;
        try {
            if (!canRun(action)) return;
            disableExitAnimations();
            if (GlobalActionsDialogLite.axLongPress(action)) startExit();
        } catch (RuntimeException e) {
            Log.w(TAG, "long press", e);
        }
    }

    private void performAction(Action action) {
        if (exiting) return;
        try {
            if (!canRun(action)) return;
            disableExitAnimations();
            Action press = action;
            // On Axion RestartAction.onPress opens the legacy restart list when advanced
            // restart is on; Lunaris (Compose dialog) reboots. Press RestartSystemAction then.
            if (action instanceof GlobalActionsDialogLite.RestartAction && advancedRestart) {
                for (Action r : restartItems) {
                    if (GlobalActionsDialogLite.axIsRestartSystem(r)) {
                        press = r;
                        break;
                    }
                }
            }
            press.onPress();
        } catch (RuntimeException e) {
            Log.w(TAG, "press", e);
            return;
        }
        startExit();
    }

    /** GlobalActionsDialogLite.canRunComposeAction. */
    private boolean canRun(Action action) {
        boolean keyguard = ga.axKeyguardShowing();
        return action.isEnabled() && action.shouldShow()
                && (!keyguard || action.showDuringKeyguard());
    }

    private void disableExitAnimations() {
        try {
            ga.axDisableExitAnimations();
        } catch (RuntimeException ignored) {
        }
    }

    // ---- screens ---------------------------------------------------------------------------

    /** AnimatedContent target change. */
    private void show(int view) {
        if (style == STYLE_IOS) {
            // The Lunaris screens (restart options, users, confirmation) open as an overlay
            // card over the iOS layout; back to MAIN closes the overlay.
            if (view == MAIN) {
                hideOverlay();
                return;
            }
            if (!overlayShown) {
                showOverlay(view);
                return;
            }
        }
        Screen next = buildScreen(view);
        Screen old = current;
        current = next;
        if (old != null) old.active = false;
        next.active = true;
        host.transition(old, next);
    }

    void rebuildForConfig() {
        if (exiting) return;
        if (style == STYLE_IOS) {
            rebuildIos();
            return;
        }
        if (current == null) return;
        int view = confirmation != null ? CONFIRMATION : currentView;
        Screen next = buildScreen(view);
        next.active = true;
        Screen old = current;
        current = next;
        host.replaceNoAnim(old, next);
    }

    private Screen buildScreen(int view) {
        switch (view) {
            case CONFIRMATION:
                return confirmationScreen(confirmation);
            case RESTART_OPTIONS:
                return restartScreen();
            case USERS:
                return usersScreen();
            default:
                return mainScreen();
        }
    }

    /** PowerMenuCard (grid). */
    private Screen mainScreen() {
        Screen s = new Screen(ctx, Math.round(dp(300)));
        boolean landscape = ctx.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int columns = landscape ? 4 : 2;
        LinearLayout card = card(blur
                ? withAlpha(primary, 0.42f) : withAlpha(onSurface, 0.08f), blur ? 0f : 10f);
        card.setPadding(px(20), px(24), px(20), px(24));
        List<Action> grid = new ArrayList<>();
        List<Action> rows = new ArrayList<>();
        for (Action a : actions) (isGridAction(a) ? grid : rows).add(a);

        for (int i = 0; i < grid.size(); i += columns) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < columns; c++) {
                View cell = i + c < grid.size() ? tile(grid.get(i + c)) : new View(ctx);
                // Empty grid cell: a bare View with wrap_content takes the whole AT_MOST height.
                LinearLayout.LayoutParams lp =
                        new LinearLayout.LayoutParams(0, i + c < grid.size() ? -2 : 0, 1f);
                if (c > 0) lp.setMarginStart(px(16));
                row.addView(cell, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(20);
            card.addView(row, lp);
        }
        if (!grid.isEmpty() && !rows.isEmpty()) {
            View div = new View(ctx);
            div.setBackgroundColor(withAlpha(onSurface, 0.12f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
            lp.bottomMargin = px(16);
            card.addView(div, lp);
        }
        for (int i = 0; i < rows.size(); i++) {
            final Action a = rows.get(i);
            View v;
            if (GlobalActionsDialogLite.axIsSilentTri(a)) {
                v = silentModeView(a, card);
                if (v == null) continue;
            } else {
                v = pillRow(a, () -> selectAction(a, MAIN),
                        GlobalActionsDialogLite.axIsLongPress(a)
                                ? () -> longPressAction(a, MAIN) : null);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) lp.topMargin = px(12);
            card.addView(v, lp);
        }
        s.addCard(card, px(16));
        return s;
    }

    /** SquareActionTile. */
    private View tile(final Action action) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean emergency = action instanceof GlobalActionsDialogLite.EmergencyAction;

        SquareFrame square = new SquareFrame(ctx);
        square.setBackground(rounded(emergency ? VIVID_RED : menuRowColor(), dp(28), 0, 0));
        if (emergency) {
            View circle = new View(ctx);
            circle.setBackground(oval(0xFFFFFFFF));
            square.addView(circle, new FrameLayout.LayoutParams(px(52), px(52), Gravity.CENTER));
        }
        Drawable icon = icon(action);
        if (icon != null) {
            ImageView iv = iconView(icon, emergency ? VIVID_RED : onSurfaceVariant);
            square.addView(iv, new FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER));
        }
        col.addView(square, new LinearLayout.LayoutParams(-1, -2));

        String label = action instanceof GlobalActionsDialogLite.RestartAction
                ? (hasRestartOptions
                        ? ctx.getString(com.android.systemui.res.R.string.global_action_restart_more)
                        : ctx.getString(com.android.internal.R.string.global_action_restart))
                : actionLabel(action, false);
        TextView tv = text(label, 16, 24, 400, 0.5f, onSurface);
        tv.setMaxLines(1);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(10);
        col.addView(tv, lp);

        // combinedClickable on the whole Column: bounded ripple, LocalContentColor (black).
        col.setBackground(ripple(0xFF000000, null, -1f));
        col.setEnabled(action.isEnabled());
        col.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            selectAction(action, MAIN);
        });
        if (GlobalActionsDialogLite.axIsLongPress(action)) {
            col.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                longPressAction(action, MAIN);
                return true;
            });
        }
        return col;
    }

    /** PillActionRow. */
    private View pillRow(Action action, final Runnable onClick, final Runnable onLongClick) {
        int bg = blur ? withAlpha(surfaceVariant, 0.45f) : surfaceVariant;
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setMinimumHeight(px(64));
        row.setPadding(px(16), px(8), px(16), px(8));
        row.setBackground(ripple(blur ? 0xFF000000 : onSurfaceVariant,
                rounded(bg, dp(32), 0, 0), dp(32)));
        row.setClipToOutline(true);
        Drawable icon = icon(action);
        if (icon != null) {
            ImageView iv = iconView(icon, onSurfaceVariant);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(22), px(22));
            lp.setMarginEnd(px(10));
            row.addView(iv, lp);
        }
        row.addView(text(actionLabel(action, true), 16, 24, 400, 0.5f, onSurfaceVariant));
        row.setEnabled(action.isEnabled());
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            onClick.run();
        });
        if (onLongClick != null) {
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                onLongClick.run();
                return true;
            });
        }
        return row;
    }

    private View silentModeView(Action action, ViewGroup parent) {
        try {
            return action.create(ctx, null, parent, LayoutInflater.from(ctx));
        } catch (RuntimeException e) {
            Log.w(TAG, "silent mode view", e);
            return null;
        }
    }

    /** RestartChoiceMenu. */
    private Screen restartScreen() {
        Screen s = new Screen(ctx, Math.round(dp(320)));
        LinearLayout card = card(blur ? withAlpha(primary, 0.37f) : withAlpha(onSurface, 0.08f),
                blur ? 0f : 8f);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(px(24), px(24), px(24), px(24));
        card.addView(text(ctx.getString(com.android.internal.R.string.global_action_restart),
                24, 32, 700, 0f, onSurface), new LinearLayout.LayoutParams(-2, -2));
        space(card, 24);

        List<Action> choices;
        List<Action> available = availableRestartActions();
        boolean hasSystem = false;
        for (Action a : available) if (GlobalActionsDialogLite.axIsRestartSystem(a)) hasSystem = true;
        if (hasSystem) {
            choices = available;
        } else {
            choices = new ArrayList<>();
            if (restart != null) choices.add(restart);
            choices.addAll(available);
        }
        for (int i = 0; i < choices.size(); i++) {
            final Action a = choices.get(i);
            if (i > 0) space(card, 12);
            card.addView(restartRow(a), new LinearLayout.LayoutParams(-1, px(72)));
        }
        space(card, 16);
        card.addView(textButton(ctx.getString(com.android.systemui.res.R.string.cancel), primary,
                menuRowColor(), this::dismissOrGoBack), new LinearLayout.LayoutParams(-2, px(44)));
        s.addCard(card, px(16));
        return s;
    }

    /** RestartChoiceRow. */
    private View restartRow(final Action action) {
        String key = entryName(action.getMessageResId());
        String path;
        String label;
        String desc;
        if ("global_action_restart_systemui".equals(key)) {
            path = ICON_REFRESH; label = "Restart SystemUI"; desc = "Quick \u2014 restarts the UI only";
        } else if ("global_action_restart_recovery".equals(key)) {
            path = ICON_MEDICAL; label = "Reboot to Recovery"; desc = "Boots straight into recovery mode";
        } else if ("global_action_restart_bootloader".equals(key)) {
            path = ICON_SETTINGS; label = "Reboot to Bootloader"; desc = "Boots into bootloader mode";
        } else if ("global_action_restart_fastboot".equals(key)) {
            path = ICON_ADB; label = "Reboot to Fastbootd"; desc = "Boots into fastbootd mode";
        } else if ("global_action_restart_download".equals(key)) {
            path = ICON_SETTINGS; label = "Reboot to Download"; desc = "Boots into download mode";
        } else {
            path = ICON_POWER; label = "Restart Device"; desc = "Full reboot";
        }
        int bg = menuRowColor();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(16), 0, px(16), 0);
        row.setBackground(ripple(blur ? 0xFF000000 : onSurfaceVariant, rounded(bg, dp(24), 0, 0),
                dp(24)));
        row.setClipToOutline(true);
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(new PathIcon(path, primary));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px(28), px(28));
        ilp.setMarginEnd(px(14));
        row.addView(iv, ilp);
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(label, 16, 24, 500, 0.15f, onSurfaceVariant));
        col.addView(text(desc, 12, 16, 400, 0.4f, withAlpha(onSurfaceVariant, 0.7f)));
        row.addView(col);
        row.setEnabled(action.isEnabled());
        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            if (isActive(RESTART_OPTIONS)) confirm(action);
        });
        return row;
    }

    /** ActionMenu (users). */
    private Screen usersScreen() {
        Screen s = new Screen(ctx, Math.round(dp(320)));
        LinearLayout card = card(blur ? withAlpha(primary, 0.37f) : withAlpha(onSurface, 0.08f),
                blur ? 0f : 8f);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(px(24), px(24), px(24), px(24));
        // Title has no colour: LocalContentColor inside a non-scheme Surface colour (black).
        card.addView(text(ctx.getString(com.android.systemui.res.R.string.global_action_users),
                24, 32, 700, 0f, 0xFF000000), new LinearLayout.LayoutParams(-2, -2));
        for (final Action a : userActions) {
            space(card, 12);
            card.addView(pillRow(a, () -> {
                if (isActive(USERS)) performAction(a);
            }, null), new LinearLayout.LayoutParams(-1, -2));
        }
        space(card, 12);
        card.addView(textButton(ctx.getString(com.android.systemui.res.R.string.cancel), primary, 0,
                this::dismissOrGoBack), new LinearLayout.LayoutParams(-2, -2));
        s.addCard(card, px(16));
        return s;
    }

    /** ConfirmationSliderView. */
    private Screen confirmationScreen(final Action action) {
        Screen s = new Screen(ctx, Math.round(dp(320)));
        String key = entryName(action.getMessageResId());
        String title;
        if ("global_action_restart_systemui".equals(key)) title = "Restart SystemUI";
        else title = actionLabel(action, true);
        String message;
        String path;
        if (action instanceof GlobalActionsDialogLite.ShutDownAction) {
            message = "Slide to power off"; path = ICON_POWER;
        } else if ("global_action_restart_recovery".equals(key)) {
            message = "Slide to recovery"; path = ICON_MEDICAL;
        } else if ("global_action_restart_bootloader".equals(key)) {
            message = "Slide to bootloader"; path = ICON_SETTINGS;
        } else {
            message = "Slide to restart"; path = ICON_REFRESH;
        }

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setClickable(true);   // pointerInput { detectTapGestures { } }
        space(col, 32);
        space(col, 24);
        TextView t = text(title, 28, 36, 700, 0f, dark ? 0xFFFFFFFF : 0xFF000000);
        t.setGravity(Gravity.CENTER);
        col.addView(t, new LinearLayout.LayoutParams(-2, -2));
        space(col, 24);
        col.addView(new SlideTrack(ctx, this, message, path, () -> {
            if (confirmation == action) performAction(action);
        }), new LinearLayout.LayoutParams(-1, px(72)));
        space(col, 24);
        View cancel = textButton(ctx.getString(com.android.systemui.res.R.string.cancel), primary, 0,
                this::dismissOrGoBack);
        ((TextView) ((ViewGroup) cancel).getChildAt(0)).setTextColor(onSurface);
        cancel.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            dismissOrGoBack();
        });
        col.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        s.addCard(col, px(16));
        return s;
    }

    // ---- iOS slide style -------------------------------------------------------------------

    /** iOS 26 "slide to power off" screen: big slider, restart options link, small sliders, Cancel. */
    void buildIos() {
        ViewGroup content = dialog.findViewById(android.R.id.content);
        if (content == null) throw new IllegalStateException("no content view");
        for (int i = 0; i < content.getChildCount(); i++) content.getChildAt(i).setVisibility(View.GONE);

        root = new Root(ctx, this);
        scrim = new View(ctx);
        scrim.setBackgroundColor(0x73000000);   // black 45% over Axion's blur + dim (iOS)
        scrim.setAlpha(0f);
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        ios = buildIosLayout(true);
        root.addView(ios, new FrameLayout.LayoutParams(-1, -1));
        // Overlay for the Lunaris screens (restart options -> confirmation, users).
        safe = new FrameLayout(ctx);
        root.addView(safe, new FrameLayout.LayoutParams(-1, -1));
        host = new Host(ctx);
        host.setVisibility(View.GONE);
        host.setAlpha(0f);
        safe.addView(host, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            lastInsets = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            safe.setPadding(lastInsets.left, lastInsets.top, lastInsets.right, lastInsets.bottom);
            if (ios != null) ios.setInsets(lastInsets);
            return insets;
        });
        content.addView(root, new FrameLayout.LayoutParams(-1, -1));

        applyWindow();
        root.post(() -> {
            if (visAnim == null && !exiting) animateEnter();
        });
        registerBack();
    }

    private IosLayout buildIosLayout(boolean hidden) {
        IosLayout l = new IosLayout(ctx, this);
        l.setInsets(lastInsets);

        // Top: the big "slide to power off" glass pill.
        if (shutdown != null) {
            final Action a = shutdown;
            ImageView g = new ImageView(ctx);
            g.setImageDrawable(new PathIcon(ICON_POWER, IOS_RED));
            IosSlider s = new IosSlider(ctx, this, "slide to power off", 68, 0xFFFFFFFF, g, 28,
                    19, 0x8CFFFFFF, true, () -> {
                        if (isActive(MAIN)) performAction(a);
                    });
            l.big = s;
            l.addView(s);
        }

        // Grey caption link under it: opens the Lunaris restart options card (overlay).
        if (hasRestartOptions) {
            TextView cap = text("Restart options \u203A", 12, 16, 400, 0f, 0x8CFFFFFF);
            cap.setGravity(Gravity.CENTER);
            cap.setMaxLines(1);
            cap.setPadding(px(12), px(6), px(12), px(6));
            cap.setContentDescription("Restart options");
            cap.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                if (isActive(MAIN) && restart != null) {
                    currentView = RESTART_OPTIONS;
                    show(RESTART_OPTIONS);
                }
            });
            l.caption = cap;
            l.addView(cap);
        }

        // Middle group: small sliders (Restart, Lockdown, Screenshot, SOS, then the rest).
        Action lockdown = null, screenshot = null, emergency = null;
        List<Action> rest = new ArrayList<>();
        for (Action a : actions) {
            if (a instanceof GlobalActionsDialogLite.ShutDownAction
                    || a instanceof GlobalActionsDialogLite.RestartAction
                    || GlobalActionsDialogLite.axIsSilentTri(a)) {
                continue;
            }
            if (lockdown == null && a instanceof GlobalActionsDialogLite.LockDownAction) {
                lockdown = a;
            } else if (screenshot == null && a instanceof GlobalActionsDialogLite.ScreenshotAction) {
                screenshot = a;
            } else if (emergency == null && a instanceof GlobalActionsDialogLite.EmergencyAction) {
                emergency = a;
            } else {
                rest.add(a);
            }
        }
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        if (restart != null) {
            final Action a = restart;
            ImageView g = new ImageView(ctx);
            g.setImageDrawable(new PathIcon(ICON_REFRESH, IOS_BLUE));
            addSmall(l, box, a, ctx.getString(com.android.internal.R.string.global_action_restart),
                    g, 24, 0xFFFFFFFF, () -> {
                        if (isActive(MAIN)) performAction(a);
                    });
        }
        if (lockdown != null) addSmallAction(l, box, lockdown, "Lockdown");
        if (screenshot != null) addSmallAction(l, box, screenshot, "Screenshot");
        if (emergency != null) {
            final Action a = emergency;
            TextView sos = text("SOS", 12, 16, 700, 0f, 0xFFFFFFFF);
            sos.setGravity(Gravity.CENTER);
            addSmall(l, box, a, labelOr(a, "Emergency"), sos, 0, IOS_RED,
                    () -> selectAction(a, MAIN));
        }
        for (Action a : rest) addSmallAction(l, box, a, "");
        if (emergency != null) {
            TextView hint = text("Slide to call emergency services", 12, 16, 400, 0f, 0x8CFFFFFF);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = px(10);
            box.addView(hint, lp);
            l.groupItems.add(hint);
        }
        if (box.getChildCount() > 0) {
            ScrollView sv = new ScrollView(ctx);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.setVerticalScrollBarEnabled(false);
            sv.setClipChildren(false);
            sv.addView(box, new FrameLayout.LayoutParams(-2, -2));
            l.group = sv;
            l.groupBox = box;
            l.addView(sv);
        }

        // Bottom: Cancel.
        ImageView x = new ImageView(ctx);
        x.setImageDrawable(new ThinX(0xFFFFFFFF));
        View cancel = iosRound(x, 26, 64, 0x38FFFFFF,
                ctx.getString(com.android.systemui.res.R.string.cancel), 14, 0xD9FFFFFF, 8,
                this::dismissOrGoBack, null);
        l.cancel = cancel;
        l.addView(cancel);

        if (hidden) {
            for (View v : l.animated()) {
                v.setAlpha(0f);
                v.setScaleX(1.06f);
                v.setScaleY(1.06f);
            }
        }
        return l;
    }

    private String labelOr(Action a, String fallback) {
        String s = actionLabel(a, false);
        return s == null || s.isEmpty() ? fallback : s;
    }

    /** Small slider for an action with its own icon (dark grey glyph on the white thumb). */
    private void addSmallAction(IosLayout l, LinearLayout box, final Action a, String fallback) {
        Drawable icon = icon(a);
        View g = icon != null ? iconView(icon, 0xFF3A3A3C) : null;
        addSmall(l, box, a, labelOr(a, fallback), g, 24, 0xFFFFFFFF, () -> selectAction(a, MAIN));
    }

    private void addSmall(IosLayout l, LinearLayout box, Action a, String label, View glyph,
            int glyphDp, int thumbColor, Runnable onConfirm) {
        IosSlider s = new IosSlider(ctx, this, label, 56, thumbColor, glyph, glyphDp, 17,
                0xD9FFFFFF, false, onConfirm);
        s.setEnabled(a.isEnabled());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(240), px(56));
        if (!l.groupItems.isEmpty()) lp.topMargin = px(14);
        box.addView(s, lp);
        l.groupItems.add(s);
    }

    /**
     * Round translucent button with a label below (Cancel). glyphDp 0 = glyph wraps its content.
     */
    private View iosRound(View icon, int glyphDp, int sizeDp, int circleColor, String label,
            float labelSp, int labelColor, int gapDp, final Runnable onClick,
            final Runnable onLongClick) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        final FrameLayout circle = new FrameLayout(ctx);
        circle.setBackground(ripple(0xFFFFFFFF, oval(circleColor), dp(sizeDp) / 2f));
        circle.setClipToOutline(true);
        if (icon != null) {
            int isz = glyphDp > 0 ? px(glyphDp) : -2;
            circle.addView(icon, new FrameLayout.LayoutParams(isz, isz, Gravity.CENTER));
        }
        col.addView(circle, new LinearLayout.LayoutParams(px(sizeDp), px(sizeDp)));
        TextView tv = text(label, labelSp, labelSp * 1.3f, 400, 0f, labelColor);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = px(gapDp);
        col.addView(tv, lp);
        circle.setContentDescription(label);
        circle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
            onClick.run();
        });
        if (onLongClick != null) {
            circle.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                onLongClick.run();
                return true;
            });
        }
        return col;
    }

    /**
     * iOS power-off screen. Open: scrim fades in 250 ms; all blocks fade in while scaling
     * 1.06 -> 1.0 (300 ms, FastOutSlowIn); the slider group and Cancel start 60 ms later than
     * the big slider + caption. Close: everything fades out in 200 ms while scaling to 1.04.
     */
    private void iosVisibility(final boolean enter, final Runnable then) {
        if (visAnim != null) visAnim.cancel();
        if (!enter && overlayAnim != null) overlayAnim.cancel();
        if (ios != null) ios.cancelDim();
        final List<View> els = ios != null ? ios.animated() : new ArrayList<View>();
        final int n = els.size();
        final float[] a0 = new float[n];
        final float[] sc0 = new float[n];
        final float[] scTo = new float[n];
        final double[] delay = new double[n];
        final double[] dur = new double[n];
        for (int i = 0; i < n; i++) {
            View v = els.get(i);
            boolean early = ios != null && ios.early(v);
            a0[i] = v.getAlpha();
            sc0[i] = v.getScaleX();
            v.setTranslationY(0f);
            if (enter) {
                delay[i] = early ? 0.0 : 0.06;
                dur[i] = 0.3;
                scTo[i] = 1f;
            } else {
                delay[i] = 0.0;
                dur[i] = 0.2;
                scTo[i] = 1.04f;
            }
            // Cached GPU layer per animated block while it moves.
            v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }
        final float s0 = scrim.getAlpha();
        final View ov = !enter && overlayShown ? host : null;
        final float o0 = ov != null ? ov.getAlpha() : 0f;
        if (ov != null) ov.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        final float to = enter ? 1f : 0f;
        final double scrimDur = enter ? 0.25 : 0.2;
        visAnim = drive(t -> {
            float fs = (float) Math.min(1.0, t / scrimDur);
            float es = FAST_OUT_SLOW_IN.getInterpolation(fs);
            scrim.setAlpha(s0 + (to - s0) * es);
            if (ov != null) ov.setAlpha(o0 * (1f - es));
            boolean done = fs >= 1f;
            for (int i = 0; i < n; i++) {
                View v = els.get(i);
                double lt = t - delay[i];
                if (lt < 0) {
                    done = false;
                    continue;
                }
                float f = (float) Math.min(1.0, lt / dur[i]);
                float e = FAST_OUT_SLOW_IN.getInterpolation(f);
                v.setAlpha(a0[i] + (to - a0[i]) * e);
                float s = sc0[i] + (scTo[i] - sc0[i]) * e;
                v.setScaleX(s);
                v.setScaleY(s);
                if (f < 1f) done = false;
            }
            return done;
        }, () -> {
            for (int i = 0; i < n; i++) {
                View v = els.get(i);
                v.setAlpha(to);
                v.setScaleX(scTo[i]);
                v.setScaleY(scTo[i]);
                v.setLayerType(View.LAYER_TYPE_NONE, null);
            }
            scrim.setAlpha(to);
            if (ov != null) {
                ov.setAlpha(0f);
                ov.setLayerType(View.LAYER_TYPE_NONE, null);
            }
            if (then != null) then.run();
        });
    }

    private void showOverlay(int view) {
        overlayShown = true;
        Screen next = buildScreen(view);
        next.active = true;
        Screen old = current;
        if (old != null) old.active = false;
        current = next;
        host.replaceNoAnim(old, next);
        host.setAlpha(0f);
        host.setScaleX(0.95f);
        host.setScaleY(0.95f);
        host.setVisibility(View.VISIBLE);
        animateOverlay(true);
    }

    private void hideOverlay() {
        if (!overlayShown) return;
        overlayShown = false;
        if (current != null) current.active = false;
        if (ios != null) ios.setVisibility(View.VISIBLE);
        animateOverlay(false);
    }

    /** Overlay card fadeIn 220 / fadeOut 200 + scale spring 0.95 <-> 1; iOS layout cross-fades. */
    private void animateOverlay(final boolean show) {
        if (overlayAnim != null) overlayAnim.cancel();
        final IosLayout l = ios;
        final float h0 = host.getAlpha();
        final float i0 = l != null ? l.getAlpha() : 0f;
        final float hTo = show ? 1f : 0f;
        final float iTo = show ? 0f : 1f;
        final Spring sc = new Spring(host.getScaleX(), show ? 1f : 0.95f, 0.01f);
        final double dur = show ? 0.22 : 0.2;
        host.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        if (l != null) l.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        overlayAnim = drive(t -> {
            float f = (float) Math.min(1.0, t / dur);
            float e = FAST_OUT_SLOW_IN.getInterpolation(f);
            host.setAlpha(h0 + (hTo - h0) * e);
            if (l != null) l.setAlpha(i0 + (iTo - i0) * e);
            boolean d = sc.at(t);
            host.setScaleX(sc.value);
            host.setScaleY(sc.value);
            return f >= 1f && d;
        }, () -> {
            host.setAlpha(hTo);
            host.setScaleX(sc.target);
            host.setScaleY(sc.target);
            host.setLayerType(View.LAYER_TYPE_NONE, null);
            if (l != null) {
                l.setAlpha(iTo);
                l.setLayerType(View.LAYER_TYPE_NONE, null);
                if (show) l.setVisibility(View.INVISIBLE);
            }
            if (!show) host.setVisibility(View.GONE);
        });
    }

    private void rebuildIos() {
        if (root == null || ios == null) return;
        int idx = root.indexOfChild(ios);
        ios.cancelAll();
        IosLayout next = buildIosLayout(false);
        if (overlayShown) {
            next.setAlpha(0f);
            next.setVisibility(View.INVISIBLE);
        }
        root.removeView(ios);
        root.addView(next, idx, new FrameLayout.LayoutParams(-1, -1));
        ios = next;
        if (overlayShown && current != null) {
            int view = confirmation != null ? CONFIRMATION : currentView;
            Screen s = buildScreen(view);
            s.active = true;
            Screen old = current;
            current = s;
            host.replaceNoAnim(old, s);
        }
        root.requestApplyInsets();
    }

    // ---- view helpers ----------------------------------------------------------------------

    private LinearLayout card(int border, float shadowDp) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int color = withAlpha(surfaceDim, blur ? 0.58f : 0.92f);
        card.setBackground(rounded(color, dp(32), px(1), border));
        card.setClipToOutline(true);
        card.setClickable(true);   // pointerInput { detectTapGestures { } }
        if (shadowDp > 0f) card.setElevation(dp(shadowDp));
        return card;
    }

    private View textButton(String label, int contentColor, int container, final Runnable onClick) {
        FrameLayout b = new FrameLayout(ctx);
        b.setMinimumWidth(px(58));
        b.setMinimumHeight(px(40));
        b.setPadding(px(12), px(8), px(12), px(8));
        b.setBackground(ripple(contentColor, rounded(container, dp(1000), 0, 0), dp(1000)));
        b.setClipToOutline(true);
        TextView tv = text(label, 14, 20, 500, 0.1f, contentColor);
        b.addView(tv, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    TextView text(String s, float sp, float lineSp, int weight, float trackingSp, int color) {
        return text(new TextView(ctx), s, sp, lineSp, weight, trackingSp, color);
    }

    TextView text(TextView tv, String s, float sp, float lineSp, int weight,
            float trackingSp, int color) {
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * sizeScale);
        tv.setTypeface(Typeface.create(Typeface.DEFAULT, weight, false));
        tv.setLetterSpacing(trackingSp / sp);
        tv.setIncludeFontPadding(false);
        int lh = Math.round(lineSp * fontScale * density);
        tv.setLineHeight(lh);
        tv.setMinHeight(lh);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setTextColor(color);
        return tv;
    }

    private ImageView iconView(Drawable d, int tint) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setImageDrawable(d.mutate());
        iv.setImageTintList(ColorStateList.valueOf(tint));
        iv.setImageTintMode(PorterDuff.Mode.SRC_IN);
        return iv;
    }

    private void space(LinearLayout l, int dp) {
        l.addView(new View(ctx), new LinearLayout.LayoutParams(1, px(dp)));
    }

    private int menuRowColor() {
        return blur ? withAlpha(surfaceVariant, 0.78f) : surfaceVariant;
    }

    private Drawable icon(Action action) {
        try {
            Drawable d = action.getIcon(ctx);
            if (d == null) return null;
            Drawable.ConstantState cs = d.getConstantState();
            return cs != null ? cs.newDrawable(ctx.getResources()).mutate() : d;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String actionLabel(Action action, boolean forConfirmation) {
        if (forConfirmation && (action instanceof GlobalActionsDialogLite.RestartAction
                || GlobalActionsDialogLite.axIsRestartSystem(action))) {
            return ctx.getString(com.android.internal.R.string.global_action_restart);
        }
        try {
            CharSequence m = action.getMessage();
            if (m != null) return m.toString();
            int id = action.getMessageResId();
            return id != 0 ? ctx.getString(id) : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    private String entryName(int id) {
        if (id == 0) return "";
        try {
            return ctx.getResources().getResourceEntryName(id);
        } catch (Resources.NotFoundException e) {
            return "";
        }
    }

    float dp(float v) {
        return v * density;
    }

    int px(float v) {
        return Math.round(v * density);
    }

    // ---------------------------------------------------------------------------------------------

    private static boolean isGridAction(Action a) {
        return a instanceof GlobalActionsDialogLite.EmergencyAction
                || a instanceof GlobalActionsDialogLite.LockDownAction
                || a instanceof GlobalActionsDialogLite.LockAction
                || a instanceof GlobalActionsDialogLite.ShutDownAction
                || a instanceof GlobalActionsDialogLite.RestartAction;
    }

    private static boolean isPowerMenuBlurEnabled(Context c) {
        boolean prop = SystemProperties.getBoolean("ro.custom.blur.enable", true);
        int defaultDisabled = prop ? 0 : 1;
        boolean global = Settings.Global.getInt(c.getContentResolver(), "disable_window_blurs",
                defaultDisabled) == 0;
        boolean pm = Settings.System.getInt(c.getContentResolver(), "power_menu_blur_enabled", 1) != 0;
        return global && pm;
    }

    private static boolean supportsBlursOnWindows(Context c) {
        if (!AxWindowBlurController.supportsBlur()) return false;
        WindowManager wm = c.getSystemService(WindowManager.class);
        return wm == null || wm.isCrossWindowBlurEnabled();
    }

    private static int withAlpha(int color, float alpha) {
        int a = Math.round(((color >>> 24) & 0xFF) * alpha);
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static GradientDrawable rounded(int color, float radius, int stroke, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radius);
        g.setColor(color);
        if (stroke > 0) g.setStroke(stroke, strokeColor);
        return g;
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /**
     * M3 ripple: content colour at the pressed state-layer opacity (0.1), bounded to the shape
     * (radius < 0: plain rectangle, the unclipped combinedClickable of a tile Column).
     */
    private static Drawable ripple(int contentColor, Drawable content, float radius) {
        int c = withAlpha(contentColor | 0xFF000000, 0.1f);
        Drawable mask = radius < 0f ? new ColorDrawable(0xFFFFFFFF) : rounded(0xFFFFFFFF, radius, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(c), content, mask);
    }

    // ---------------------------------------------------------------------------------------------

    interface Frame {
        boolean step(double tSec);
    }

    /** Frame-driven animator; finish runs on end (also when animations are off), not on cancel. */
    static ValueAnimator drive(final Frame f, final Runnable finish) {
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(5000L);
        a.setInterpolator(new LinearInterpolator());
        final boolean[] ending = {false};
        a.addUpdateListener(anim -> {
            if (ending[0]) return;
            if (f.step(anim.getCurrentPlayTime() / 1000.0)) {
                ending[0] = true;
                anim.end();
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean mCanceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                mCanceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!mCanceled && finish != null) finish.run();
            }
        });
        a.start();
        return a;
    }

    /** Critically damped spring (Spring.StiffnessMediumLow, DampingRatioNoBouncy). */
    static final class Spring {
        final float target;
        final double a;
        final double b;
        final float threshold;
        float value;

        Spring(float from, float to, float threshold) {
            target = to;
            a = from - to;
            b = SPRING_OMEGA * a;   // initial velocity 0
            this.threshold = threshold;
            value = from;
        }

        boolean at(double t) {
            double x = (a + b * t) * Math.exp(-SPRING_OMEGA * t);
            value = (float) (target + x);
            boolean done = Math.abs(x) < threshold;
            if (done) value = target;
            return done;
        }
    }

    // ---------------------------------------------------------------------------------------------

    /** Full screen root: backdrop tap = dismissOrGoBack (grid); swallows touches while exiting. */
    private static final class Root extends FrameLayout {
        private final AxIosPowerMenu mUi;

        Root(Context c, AxIosPowerMenu ui) {
            super(c);
            mUi = ui;
            setClickable(true);
            // iOS style: a tap on empty space does nothing, only Cancel / back close.
            setOnClickListener(v -> {
                if (mUi.style != STYLE_IOS) mUi.dismissOrGoBack();
            });
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return mUi.exiting;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (mUi.exiting) return true;
            return super.onTouchEvent(ev);
        }

        @Override
        protected void onConfigurationChanged(Configuration c) {
            super.onConfigurationChanged(c);
            try {
                mUi.rebuildForConfig();
            } catch (RuntimeException e) {
                Log.w(TAG, "config", e);
            }
        }
    }

    /** One AnimatedContent child: fixed width (the Compose width modifier) + 16 dp padding. */
    private static final class Screen extends FrameLayout {
        final int wantWidth;
        boolean active;
        ValueAnimator anim;

        Screen(Context c, int wantWidth) {
            super(c);
            this.wantWidth = wantWidth;
        }

        void addCard(View card, int padding) {
            setPadding(padding, padding, padding, padding);
            setClipToPadding(false);
            addView(card, new FrameLayout.LayoutParams(-1, -2));
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            return active && super.dispatchTouchEvent(ev);
        }
    }

    /** Tile surface: fillMaxWidth().aspectRatio(1f). */
    private static final class SquareFrame extends FrameLayout {
        SquareFrame(Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int size = MeasureSpec.getSize(w);
            int sq = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            super.onMeasure(sq, sq);
        }
    }

    /** AnimatedContent: TopStart children, clipped, size animated by SizeTransform's spring. */
    private static final class Host extends ViewGroup {
        Screen target;
        boolean sizing;
        int toW = -1, toH = -1;
        Spring sw, sh;
        float animW, animH;
        ValueAnimator sizeAnim;

        Host(Context c) {
            super(c);
            setClipChildren(true);
        }

        void setTarget(Screen s) {
            target = s;
            addView(s);
        }

        void transition(final Screen old, final Screen next) {
            sizing = getWidth() > 0 && getHeight() > 0;
            if (sizing) {
                animW = getWidth();
                animH = getHeight();
                toW = -1;
                toH = -1;
            }
            target = next;
            addView(next);
            // Incoming: fadeIn(tween 220) + scaleIn(0.9, spring).
            next.setAlpha(0f);
            next.setScaleX(0.9f);
            next.setScaleY(0.9f);
            final Spring sc = new Spring(0.9f, 1f, 0.01f);
            next.anim = drive(t -> {
                float f = Math.min(1f, (float) (t * 1000.0 / 220.0));
                next.setAlpha(FAST_OUT_SLOW_IN.getInterpolation(f));
                boolean d = sc.at(t);
                next.setScaleX(sc.value);
                next.setScaleY(sc.value);
                return f >= 1f && d;
            }, () -> {
                next.setAlpha(1f);
                next.setScaleX(1f);
                next.setScaleY(1f);
            });
            // Outgoing: fadeOut(tween 200), removed afterwards.
            if (old != null) {
                if (old.anim != null) old.anim.cancel();
                final float a0 = old.getAlpha();
                old.anim = drive(t -> {
                    float f = Math.min(1f, (float) (t * 1000.0 / 200.0));
                    old.setAlpha(a0 * (1f - FAST_OUT_SLOW_IN.getInterpolation(f)));
                    return f >= 1f;
                }, () -> removeView(old));
            }
            requestLayout();
        }

        void replaceNoAnim(Screen old, Screen next) {
            if (old != null) {
                if (old.anim != null) old.anim.cancel();
                removeView(old);
            }
            target = next;
            sizing = false;
            addView(next);
        }

        void cancelAll() {
            if (sizeAnim != null) sizeAnim.cancel();
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                if (c instanceof Screen && ((Screen) c).anim != null) ((Screen) c).anim.cancel();
            }
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int availW = MeasureSpec.getSize(wSpec);
            int availH = MeasureSpec.getSize(hSpec);
            boolean boundedW = MeasureSpec.getMode(wSpec) != MeasureSpec.UNSPECIFIED;
            boolean boundedH = MeasureSpec.getMode(hSpec) != MeasureSpec.UNSPECIFIED;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                int want = c instanceof Screen ? ((Screen) c).wantWidth : availW;
                int w = boundedW ? Math.min(want, availW) : want;
                c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        boundedH ? MeasureSpec.makeMeasureSpec(availH, MeasureSpec.AT_MOST)
                                : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            }
            int tw = target != null ? target.getMeasuredWidth() : 0;
            int th = target != null ? target.getMeasuredHeight() : 0;
            if (sizing) {
                if (tw != toW || th != toH) startSizeSpring(tw, th);
                setMeasuredDimension(Math.round(animW), Math.round(animH));
            } else {
                setMeasuredDimension(tw, th);
            }
        }

        private void startSizeSpring(int tw, int th) {
            toW = tw;
            toH = th;
            sw = new Spring(animW, tw, 1f);
            sh = new Spring(animH, th, 1f);
            if (sizeAnim != null) sizeAnim.cancel();
            sizeAnim = drive(t -> {
                boolean dw = sw.at(t);
                boolean dh = sh.at(t);
                animW = sw.value;
                animH = sh.value;
                requestLayout();
                return dw && dh;
            }, () -> {
                sizing = false;
                requestLayout();
            });
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                c.layout(0, 0, c.getMeasuredWidth(), c.getMeasuredHeight());
            }
        }
    }

    /** ConfirmationSliderView track + thumb (threshold 0.75, snaps back on release). */
    private static final class SlideTrack extends FrameLayout {
        private final Runnable mOnConfirm;
        private final TextView mMessage;
        private final FrameLayout mThumb;
        private final int mThumbSize;
        private final int mSlop;
        private float mOffset;
        private float mDownX;
        private boolean mDragging;
        private boolean mFiredThreshold;

        SlideTrack(Context c, AxIosPowerMenu ui, String msg, String iconPath, Runnable onConfirm) {
            super(c);
            mOnConfirm = onConfirm;
            int inset = ui.px(10);
            mThumbSize = ui.px(56);
            mSlop = ViewConfiguration.get(c).getScaledTouchSlop();
            int trackColor = ui.blur ? withAlpha(ui.surfaceVariant, 0.78f)
                    : withAlpha(ui.surfaceVariant, 0.85f);
            int border = ui.blur ? withAlpha(ui.primary, 0.42f) : withAlpha(ui.onSurface, 0.14f);
            setBackground(rounded(trackColor, ui.dp(36), ui.px(1), border));
            setClipToOutline(true);
            setPadding(inset, inset, inset, inset);

            mMessage = ui.text(msg, 16, 24, 500, 0.5f, withAlpha(ui.onSurfaceVariant, 0.5f));
            mMessage.setGravity(Gravity.CENTER);
            addView(mMessage, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));

            mThumb = new FrameLayout(c);
            mThumb.setBackground(oval(VIVID_RED));
            ImageView iv = new ImageView(c);
            iv.setImageDrawable(new PathIcon(iconPath, ui.onError));
            mThumb.addView(iv, new FrameLayout.LayoutParams(ui.px(32), ui.px(32), Gravity.CENTER));
            addView(mThumb, new FrameLayout.LayoutParams(mThumbSize, mThumbSize,
                    Gravity.CENTER_VERTICAL | Gravity.START));
            mThumb.setOnTouchListener((v, e) -> onThumbTouch(e));
            setContentDescription(msg);
        }

        private float maxOffset() {
            return Math.max(0f, getWidth() - getPaddingLeft() - getPaddingRight() - mThumbSize);
        }

        private boolean rtl() {
            return getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        }

        private void setOffset(float o) {
            mOffset = o;
            mThumb.setTranslationX(rtl() ? -o : o);
            float max = maxOffset();
            mMessage.setAlpha(max > 0f ? Math.max(0f, Math.min(1f, 1f - o / max)) : 1f);
        }

        private boolean onThumbTouch(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = e.getRawX();
                    mDragging = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - mDownX;
                    if (!mDragging) {
                        if (Math.abs(dx) < mSlop) return true;
                        mDragging = true;
                        dx = 0f;
                    }
                    mDownX = e.getRawX();
                    float delta = rtl() ? -dx : dx;
                    float max = maxOffset();
                    setOffset(Math.max(0f, Math.min(max, mOffset + delta)));
                    boolean past = max > 0f && mOffset / max > 0.75f;
                    if (past && !mFiredThreshold) {
                        mFiredThreshold = true;
                        performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE);
                    } else if (!past && mFiredThreshold) {
                        mFiredThreshold = false;
                        performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    float max = maxOffset();
                    boolean confirmed = mDragging && max > 0f && mOffset / max > 0.75f;
                    setOffset(0f);
                    mFiredThreshold = false;
                    mDragging = false;
                    if (confirmed) {
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        mOnConfirm.run();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    setOffset(0f);
                    mFiredThreshold = false;
                    mDragging = false;
                    return true;
                default:
                    return true;
            }
        }
    }

    // ---------------------------------------------------------------------------------------------

    /**
     * iOS 26 "slide to power off" screen: big glass pill slider at status inset + 28 dp (86% of
     * the width, max 360 dp), "Restart options" caption 10 dp under it, a group of small sliders
     * (62%, max 270 dp) whose top sits at 52% of the height (or 32 dp under the caption on short
     * screens, scrolling if it still does not fit), Cancel's label ending 40 dp above the bottom
     * inset. Everything centred horizontally.
     */
    private static final class IosLayout extends ViewGroup {
        final AxIosPowerMenu ui;
        IosSlider big;
        View caption;
        ScrollView group;
        LinearLayout groupBox;
        final List<View> groupItems = new ArrayList<>();
        View cancel;
        Insets in = Insets.NONE;
        private ValueAnimator mDimAnim;
        private List<View> mDimTargets;
        private int mBigTop, mCapTop, mGroupTop, mCancelTop;

        IosLayout(Context c, AxIosPowerMenu ui) {
            super(c);
            this.ui = ui;
            setClipChildren(false);
        }

        void setInsets(Insets i) {
            in = i != null ? i : Insets.NONE;
            requestLayout();
        }

        /** Blocks that animate in/out (top blocks first). */
        List<View> animated() {
            List<View> l = new ArrayList<>();
            if (big != null) l.add(big);
            if (caption != null) l.add(caption);
            if (group != null) l.add(group);
            if (cancel != null) l.add(cancel);
            return l;
        }

        /** Top blocks open without the 60 ms delay. */
        boolean early(View v) {
            return v == big || v == caption;
        }

        private List<View> dimmables() {
            List<View> l = new ArrayList<>();
            if (big != null) l.add(big);
            if (caption != null) l.add(caption);
            l.addAll(groupItems);
            if (cancel != null) l.add(cancel);
            return l;
        }

        /** iOS: while a slider is dragged everything else fades to 0.3. */
        void focus(View active, boolean on) {
            if (ui.exiting) return;
            if (ui.visAnim != null && ui.visAnim.isRunning()) ui.visAnim.end();
            cancelDim();
            final List<View> others = dimmables();
            others.remove(active);
            mDimTargets = others;
            final int n = others.size();
            final float[] a0 = new float[n];
            for (int i = 0; i < n; i++) {
                a0[i] = others.get(i).getAlpha();
                others.get(i).setLayerType(View.LAYER_TYPE_HARDWARE, null);
            }
            final float to = on ? 0.3f : 1f;
            mDimAnim = drive(t -> {
                float f = (float) Math.min(1.0, t / 0.18);
                float e = FAST_OUT_SLOW_IN.getInterpolation(f);
                for (int i = 0; i < n; i++) others.get(i).setAlpha(a0[i] + (to - a0[i]) * e);
                return f >= 1f;
            }, () -> {
                for (View v : others) {
                    v.setAlpha(to);
                    v.setLayerType(View.LAYER_TYPE_NONE, null);
                }
                mDimTargets = null;
            });
        }

        void cancelDim() {
            if (mDimAnim != null) mDimAnim.cancel();
            mDimAnim = null;
            if (mDimTargets != null) {
                for (View v : mDimTargets) v.setLayerType(View.LAYER_TYPE_NONE, null);
                mDimTargets = null;
            }
        }

        void cancelAll() {
            cancelDim();
            if (big != null) big.cancelAnims();
            for (View v : groupItems) if (v instanceof IosSlider) ((IosSlider) v).cancelAnims();
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = MeasureSpec.getSize(hSpec);
            int availW = Math.max(0, w - in.left - in.right);
            float s = ui.sizeScale;
            int unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int atMostW = MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST);

            int y = in.top + ui.px(28);
            mBigTop = y;
            if (big != null) {
                int bw = Math.max(0, Math.min(Math.round(availW * 0.86f * s), ui.px(360)));
                big.measure(MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(ui.px(68), MeasureSpec.EXACTLY));
                y += big.getMeasuredHeight();
            }
            if (caption != null) {
                caption.measure(atMostW, unspec);
                mCapTop = (big != null ? y + ui.px(10) : y) - caption.getPaddingTop();
                y = mCapTop + caption.getMeasuredHeight() - caption.getPaddingBottom();
            }
            int topBottom = y;

            int cancelH = 0;
            if (cancel != null) {
                cancel.measure(atMostW, unspec);
                cancelH = cancel.getMeasuredHeight();
            }
            mCancelTop = h - in.bottom - ui.px(40) - cancelH;

            if (group != null) {
                int sw = Math.max(0, Math.min(Math.round(availW * 0.62f * s), ui.px(270)));
                for (View v : groupItems) {
                    if (v instanceof IosSlider) v.getLayoutParams().width = sw;
                }
                groupBox.measure(atMostW, unspec);
                int contentH = groupBox.getMeasuredHeight();
                int limit = mCancelTop - ui.px(24);
                int top = Math.round(h * 0.52f);
                // Short screen (landscape / many actions): start right under the caption.
                if (top < topBottom + ui.px(32) || top + contentH > limit) top = topBottom + ui.px(32);
                mGroupTop = top;
                int gh = Math.max(0, Math.min(contentH, limit - top));
                group.measure(MeasureSpec.makeMeasureSpec(groupBox.getMeasuredWidth(),
                        MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(gh, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            int cx = in.left + (w - in.left - in.right) / 2;
            if (big != null) place(big, cx, mBigTop);
            if (caption != null) place(caption, cx, mCapTop);
            if (group != null) place(group, cx, mGroupTop);
            if (cancel != null) place(cancel, cx, mCancelTop);
        }

        private static void place(View v, int cx, int top) {
            int vw = v.getMeasuredWidth();
            v.layout(cx - vw / 2, top, cx - vw / 2 + vw, top + v.getMeasuredHeight());
        }
    }

    /**
     * iOS glass pill slider: horizontal white 34% -> 16% gradient track (brighter at the thumb
     * side, no border), white (or red SOS) thumb = track height - 8 dp inset 4 dp, label centred
     * right of the thumb (optional shimmer) that fades as the thumb moves. Reaching 95% of the
     * travel confirms (CONFIRM haptic); releasing earlier springs the thumb back. While it is
     * dragged the rest of the screen fades to 0.3 (IosLayout.focus).
     */
    private static final class IosSlider extends FrameLayout {
        private final AxIosPowerMenu mUi;
        private final Runnable mOnConfirm;
        private final TextView mLabel;
        private final FrameLayout mThumb;
        private final int mThumbSize;
        private final int mInset;
        private final int mSlop;
        private float mOffset;
        private float mDownX;
        private boolean mDragging;
        private boolean mFired;
        private ValueAnimator mBack;

        IosSlider(Context c, AxIosPowerMenu ui, String msg, int trackDp, int thumbColor, View glyph,
                int glyphDp, float labelSp, int labelColor, boolean shimmer, Runnable onConfirm) {
            super(c);
            mUi = ui;
            mOnConfirm = onConfirm;
            mInset = ui.px(4);
            mThumbSize = ui.px(trackDp - 8);
            mSlop = ViewConfiguration.get(c).getScaledTouchSlop();
            boolean rtlCfg = c.getResources().getConfiguration().getLayoutDirection()
                    == View.LAYOUT_DIRECTION_RTL;
            GradientDrawable track = new GradientDrawable(rtlCfg
                    ? GradientDrawable.Orientation.RIGHT_LEFT : GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[] {0x57FFFFFF, 0x29FFFFFF});
            track.setShape(GradientDrawable.RECTANGLE);
            track.setCornerRadius(ui.dp(trackDp) / 2f);
            setBackground(track);
            setClipToOutline(true);

            if (shimmer) {
                mLabel = new ShimmerText(c, labelColor);
                ui.text(mLabel, msg, labelSp, labelSp * 1.3f, 400, 0f, 0xFFFFFFFF);
            } else {
                mLabel = ui.text(msg, labelSp, labelSp * 1.3f, 400, 0f, labelColor);
            }
            mLabel.setGravity(Gravity.CENTER);
            mLabel.setMaxLines(1);
            mLabel.setEllipsize(TextUtils.TruncateAt.END);
            FrameLayout.LayoutParams ll = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL);
            ll.setMarginStart(mInset + mThumbSize + ui.px(6));
            ll.setMarginEnd(ui.px(14));
            addView(mLabel, ll);

            mThumb = new FrameLayout(c);
            mThumb.setBackground(oval(thumbColor));
            if (glyph != null) {
                int g = glyphDp > 0 ? ui.px(glyphDp) : -2;
                mThumb.addView(glyph, new FrameLayout.LayoutParams(g, g, Gravity.CENTER));
            }
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(mThumbSize, mThumbSize,
                    Gravity.CENTER_VERTICAL | Gravity.START);
            tl.setMarginStart(mInset);
            addView(mThumb, tl);
            mThumb.setOnTouchListener((v, e) -> onThumbTouch(e));
            setContentDescription(msg);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            if (mThumb != null) mThumb.setAlpha(enabled ? 1f : 0.5f);
        }

        void cancelAnims() {
            if (mBack != null) mBack.cancel();
        }

        private float maxOffset() {
            return Math.max(0f, getWidth() - 2 * mInset - mThumbSize);
        }

        private boolean rtl() {
            return getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        }

        private void setOffset(float o) {
            mOffset = o;
            mThumb.setTranslationX(rtl() ? -o : o);
            float max = maxOffset();
            float p = max > 0f ? o / max : 0f;
            mLabel.setAlpha(Math.max(0f, Math.min(1f, 1f - p * 1.5f)));
        }

        private void focus(boolean on) {
            ViewParent p = getParent();
            while (p != null && !(p instanceof IosLayout)) p = p.getParent();
            if (p != null) ((IosLayout) p).focus(this, on);
        }

        private void springBack() {
            if (mBack != null) mBack.cancel();
            if (mOffset == 0f) {
                setOffset(0f);
                return;
            }
            // Critically damped spring, omega 20 (~300 ms to settle, no bounce).
            final Spring s = new Spring(mOffset, 0f, 0.5f);
            mBack = drive(t -> {
                boolean d = s.at(t);
                setOffset(s.value);
                return d;
            }, () -> setOffset(0f));
        }

        private boolean onThumbTouch(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!isEnabled()) return false;
                    if (mFired) return true;
                    if (mBack != null) mBack.cancel();
                    mDownX = e.getRawX();
                    mDragging = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (mFired) return true;
                    float dx = e.getRawX() - mDownX;
                    if (!mDragging) {
                        if (Math.abs(dx) < mSlop) return true;
                        mDragging = true;
                        dx = 0f;
                        focus(true);
                    }
                    mDownX = e.getRawX();
                    float max = maxOffset();
                    setOffset(Math.max(0f, Math.min(max, mOffset + (rtl() ? -dx : dx))));
                    if (max > 0f && mOffset >= 0.95f * max) {
                        mFired = true;
                        setOffset(max);
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        mOnConfirm.run();
                        if (!mUi.exiting) {
                            // No exit (opened an overlay, or not allowed now): give the thumb back.
                            mFired = false;
                            mDragging = false;
                            springBack();
                            focus(false);
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean was = mDragging;
                    mDragging = false;
                    if (!mFired) {
                        springBack();
                        if (was) focus(false);
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    /**
     * iOS shimmer: over a dim base colour a bright white band (~30% of the text width) sweeps
     * left to right across the text every 2.4 s (only while visible).
     */
    private static final class ShimmerText extends TextView {
        private final int mBase;
        private final Matrix mMatrix = new Matrix();
        private LinearGradient mShader;
        private ValueAnimator mAnim;
        private float mBand;
        private float mPhase;
        private float mTextStart;
        private float mTextW;

        ShimmerText(Context c, int base) {
            super(c);
            mBase = base;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            float avail = Math.max(1, w - getPaddingLeft() - getPaddingRight());
            CharSequence t = getText();
            mTextW = Math.min(avail, getPaint().measureText(t != null ? t.toString() : ""));
            mTextW = Math.max(1f, mTextW);
            mTextStart = getPaddingLeft() + (avail - mTextW) / 2f;
            mBand = Math.max(1f, mTextW * 0.3f);
            mShader = new LinearGradient(0f, 0f, mBand, 0f,
                    new int[] {mBase, 0xFFFFFFFF, mBase}, new float[] {0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP);
            getPaint().setShader(mShader);
            apply();
        }

        @Override
        public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            if (isVisible) start();
            else stop();
        }

        @Override
        protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        private void start() {
            if (mAnim != null) return;
            mAnim = ValueAnimator.ofFloat(0f, 1f);
            mAnim.setDuration(2400L);
            mAnim.setRepeatCount(ValueAnimator.INFINITE);
            mAnim.setInterpolator(new LinearInterpolator());
            mAnim.addUpdateListener(a -> {
                mPhase = (Float) a.getAnimatedValue();
                apply();
            });
            mAnim.start();
        }

        private void stop() {
            if (mAnim != null) {
                mAnim.cancel();
                mAnim = null;
            }
        }

        private void apply() {
            if (mShader == null) return;
            // The band crosses the text in the first 85% of the loop, then a short rest.
            float sweep = Math.min(1f, mPhase / 0.85f);
            float x = mTextStart - mBand + sweep * (mTextW + mBand);
            mMatrix.setTranslate(x, 0f);
            mShader.setLocalMatrix(mMatrix);
            invalidate();
        }
    }

    /** Thin iOS-style X: two round-capped strokes in a 24x24 viewport scaled to the bounds. */
    private static final class ThinX extends Drawable {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ThinX(int color) {
            mPaint.setColor(color);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float s = b.width() / 24f;
            mPaint.setStrokeWidth(1.8f * s);
            float lo = 5.5f * s;
            float hi = 18.5f * s;
            canvas.drawLine(b.left + lo, b.top + lo, b.left + hi, b.top + hi, mPaint);
            canvas.drawLine(b.left + hi, b.top + lo, b.left + lo, b.top + hi, mPaint);
        }

        @Override
        public void setAlpha(int alpha) {
            mPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            mPaint.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Material icon from path data, drawn in a 24x24 viewport scaled to the bounds. */
    private static final class PathIcon extends Drawable {
        private final Path mPath;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mScaled = new Path();
        private final Matrix mMatrix = new Matrix();

        PathIcon(String data, int color) {
            mPath = PathData.parse(data);
            mPaint.setColor(color);
            mPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            mMatrix.setScale(b.width() / 24f, b.height() / 24f);
            mMatrix.postTranslate(b.left, b.top);
            mPath.transform(mMatrix, mScaled);
            canvas.drawPath(mScaled, mPaint);
        }

        @Override
        public void setAlpha(int alpha) {
            mPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            mPaint.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Minimal SVG path parser for the commands Material icons use (M L H V C S Z, abs + rel). */
    static final class PathData {
        private final String mS;
        private int mI;

        private PathData(String s) {
            mS = s;
        }

        static Path parse(String d) {
            return new PathData(d).run();
        }

        private Path run() {
            Path p = new Path();
            float x = 0, y = 0, sx = 0, sy = 0, cx2 = 0, cy2 = 0;
            char cmd = 0;
            char prev = 0;
            while (true) {
                skipSep();
                if (mI >= mS.length()) break;
                char c = mS.charAt(mI);
                if (Character.isLetter(c)) {
                    cmd = c;
                    mI++;
                } else if (cmd == 'M') {
                    cmd = 'L';
                } else if (cmd == 'm') {
                    cmd = 'l';
                }
                boolean rel = Character.isLowerCase(cmd);
                switch (Character.toUpperCase(cmd)) {
                    case 'M': {
                        float nx = num(), ny = num();
                        x = rel ? x + nx : nx;
                        y = rel ? y + ny : ny;
                        sx = x;
                        sy = y;
                        p.moveTo(x, y);
                        break;
                    }
                    case 'L': {
                        float nx = num(), ny = num();
                        x = rel ? x + nx : nx;
                        y = rel ? y + ny : ny;
                        p.lineTo(x, y);
                        break;
                    }
                    case 'H': {
                        float nx = num();
                        x = rel ? x + nx : nx;
                        p.lineTo(x, y);
                        break;
                    }
                    case 'V': {
                        float ny = num();
                        y = rel ? y + ny : ny;
                        p.lineTo(x, y);
                        break;
                    }
                    case 'C': {
                        float x1 = num(), y1 = num(), x2 = num(), y2 = num(), ex = num(), ey = num();
                        if (rel) {
                            x1 += x; y1 += y; x2 += x; y2 += y; ex += x; ey += y;
                        }
                        p.cubicTo(x1, y1, x2, y2, ex, ey);
                        cx2 = x2;
                        cy2 = y2;
                        x = ex;
                        y = ey;
                        break;
                    }
                    case 'S': {
                        float x2 = num(), y2 = num(), ex = num(), ey = num();
                        if (rel) {
                            x2 += x; y2 += y; ex += x; ey += y;
                        }
                        char pu = Character.toUpperCase(prev);
                        float x1 = pu == 'C' || pu == 'S' ? 2 * x - cx2 : x;
                        float y1 = pu == 'C' || pu == 'S' ? 2 * y - cy2 : y;
                        p.cubicTo(x1, y1, x2, y2, ex, ey);
                        cx2 = x2;
                        cy2 = y2;
                        x = ex;
                        y = ey;
                        break;
                    }
                    case 'Z':
                        p.close();
                        x = sx;
                        y = sy;
                        break;
                    default:
                        return p;   // unsupported command: stop
                }
                prev = cmd;
            }
            return p;
        }

        private void skipSep() {
            while (mI < mS.length() && (mS.charAt(mI) == ' ' || mS.charAt(mI) == ',')) mI++;
        }

        private float num() {
            skipSep();
            int start = mI;
            if (mI < mS.length() && (mS.charAt(mI) == '-' || mS.charAt(mI) == '+')) mI++;
            boolean dot = false;
            while (mI < mS.length()) {
                char c = mS.charAt(mI);
                if (c >= '0' && c <= '9') {
                    mI++;
                } else if (c == '.' && !dot) {
                    dot = true;
                    mI++;
                } else {
                    break;
                }
            }
            return Float.parseFloat(mS.substring(start, mI));
        }
    }
}
