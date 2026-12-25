/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package android.view;

import android.app.ActivityThread;
import android.app.Application;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * No blur behind the shade, launcher side (from the Axion Shade Lite module).
 *
 * While SystemUI says the notification shade is open (Settings.Global ax_shade_lite_open = 1), the launcher
 * process sends SurfaceFlinger no blur regions and no background blur radius, so the hotseat / search bar /
 * folder / depth blur is not rendered behind the shade. The last values the launcher asked for are kept per
 * SurfaceControl and sent again when the shade closes, once more 120 ms later (a frame already on its way may
 * still carry the old state), and every view root that sent blur regions is asked to send them again.
 *
 * Only the launcher process does anything here. Every other process sees {@link #sOff} = true after its first
 * blur call and takes that single static check from then on.
 *
 * @hide
 */
public final class AxShadeBlurGate {
    private static final String TAG = "AxShadeBlurGate";

    /** Settings.Global key written by SystemUI: 1 while the shade is open. */
    public static final String OPEN_KEY = "ax_shade_lite_open";
    /** Settings.Secure switch read by SystemUI (default 1). */
    public static final String SWITCH_KEY = "no_blur_behind_shade";

    private static final String LAUNCHER_PACKAGE = "com.android.launcher3";
    private static final long RESEND_DELAY_MS = 120L;
    private static final float[][] NONE = new float[0][];

    /** True once this process is known not to be the launcher: the only check on the hot path. */
    public static volatile boolean sOff;
    private static volatile boolean sActive;

    private static final Object LOCK = new Object();
    /** Last regions / radius the launcher asked for, per surface. */
    private static final Map<SurfaceControl, float[][]> REGIONS = new WeakHashMap<>();
    private static final Map<SurfaceControl, Integer> RADII = new WeakHashMap<>();
    private static final Set<ViewRootImpl> ROOTS =
            Collections.newSetFromMap(new WeakHashMap<ViewRootImpl, Boolean>());
    /** Our own calls are not recorded as the launcher's wish. */
    private static final ThreadLocal<Boolean> SELF = new ThreadLocal<>();

    private static volatile boolean sOpen;
    private static boolean sObserving;
    private static boolean sObservePosted;
    private static int sGeneration;
    private static Handler sMain;

    private AxShadeBlurGate() {}

    /** Decides once per process whether this is the launcher. */
    private static boolean active() {
        if (sActive) return true;
        if (sOff) return false;
        synchronized (LOCK) {
            if (sActive) return true;
            if (sOff) return false;
            boolean launcher = false;
            try {
                if (ActivityThread.currentActivityThread() != null && !ActivityThread.isSystem()) {
                    final String pkg = ActivityThread.currentPackageName();
                    launcher = pkg != null && (LAUNCHER_PACKAGE.equals(pkg) || pkg.equals(recentsPackage()));
                }
            } catch (Throwable t) {
                launcher = false;
            }
            if (launcher) {
                sActive = true;
            } else {
                sOff = true;
            }
            return launcher;
        }
    }

    private static String recentsPackage() {
        try {
            final ComponentName cn = ComponentName.unflattenFromString(Resources.getSystem().getString(
                    com.android.internal.R.string.config_recentsComponentName));
            return cn == null ? null : cn.getPackageName();
        } catch (Throwable t) {
            return null;
        }
    }

    /** From {@link SurfaceControl.Transaction#setBlurRegions}: returns the regions to really send. */
    static float[][] blurRegions(SurfaceControl sc, float[][] regions) {
        if (SELF.get() != null || sc == null || !active()) return regions;
        synchronized (LOCK) {
            REGIONS.put(sc, regions);
        }
        startObservingIfNeeded();
        return sOpen && regions != null && regions.length > 0 ? NONE : regions;
    }

    /** From {@link SurfaceControl.Transaction#setBackgroundBlurRadius}: returns the radius to really send. */
    static int backgroundBlurRadius(SurfaceControl sc, int radius) {
        if (SELF.get() != null || sc == null || !active()) return radius;
        synchronized (LOCK) {
            RADII.put(sc, radius);
        }
        startObservingIfNeeded();
        return sOpen && radius > 0 ? 0 : radius;
    }

    /** From {@link ViewRootImpl#dispatchBlurRegions}: this root is asked to send its regions again later. */
    static void noteBlurRoot(ViewRootImpl root) {
        if (root == null || !active()) return;
        synchronized (LOCK) {
            ROOTS.add(root);
        }
    }

    /** The observer needs the application context: registered on the main looper once it exists. */
    private static void startObservingIfNeeded() {
        synchronized (LOCK) {
            if (sObserving || sObservePosted) return;
            final Application app = ActivityThread.currentApplication();
            if (app == null) return;
            sObservePosted = true;
            if (sMain == null) sMain = new Handler(Looper.getMainLooper());
            sMain.post(() -> startObserving(app));
        }
    }

    private static void startObserving(Application app) {
        if (sObserving) return;
        sObserving = true;
        final ContentResolver cr = app.getContentResolver();
        final ContentObserver observer = new ContentObserver(sMain) {
            @Override
            public void onChange(boolean selfChange) {
                update(cr);
            }
        };
        try {
            cr.registerContentObserver(Settings.Global.getUriFor(OPEN_KEY), false, observer);
        } catch (Throwable t) {
            Log.w(TAG, "could not observe " + OPEN_KEY, t);
            return;
        }
        update(cr);
    }

    /** Main thread. */
    private static void update(ContentResolver cr) {
        boolean open;
        try {
            open = Settings.Global.getInt(cr, OPEN_KEY, 0) == 1;
        } catch (Throwable t) {
            open = false;
        }
        if (open == sOpen) return;
        sOpen = open;
        final int gen = ++sGeneration;
        apply(open);
        // A frame that was already on its way may still carry the old state: send once more.
        sMain.postDelayed(() -> {
            if (gen == sGeneration) apply(sOpen);
        }, RESEND_DELAY_MS);
    }

    /** Main thread. open: no blur for any surface of this process; closed: the launcher's last values. */
    private static void apply(boolean open) {
        final ArrayList<SurfaceControl> regionSurfaces = new ArrayList<>();
        final ArrayList<float[][]> regionValues = new ArrayList<>();
        final ArrayList<SurfaceControl> radiusSurfaces = new ArrayList<>();
        final ArrayList<Integer> radiusValues = new ArrayList<>();
        final ArrayList<ViewRootImpl> roots;
        synchronized (LOCK) {
            for (Map.Entry<SurfaceControl, float[][]> e : REGIONS.entrySet()) {
                if (e.getValue() == null || e.getValue().length == 0) continue;
                regionSurfaces.add(e.getKey());
                regionValues.add(e.getValue());
            }
            for (Map.Entry<SurfaceControl, Integer> e : RADII.entrySet()) {
                if (e.getValue() == null || e.getValue() <= 0) continue;
                radiusSurfaces.add(e.getKey());
                radiusValues.add(e.getValue());
            }
            roots = new ArrayList<>(ROOTS);
        }
        int count = 0;
        final SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        SELF.set(Boolean.TRUE);
        try {
            for (int i = 0; i < regionSurfaces.size(); i++) {
                final SurfaceControl sc = regionSurfaces.get(i);
                if (!sc.isValid()) continue;
                t.setBlurRegions(sc, open ? NONE : regionValues.get(i));
                count++;
            }
            for (int i = 0; i < radiusSurfaces.size(); i++) {
                final SurfaceControl sc = radiusSurfaces.get(i);
                if (!sc.isValid()) continue;
                t.setBackgroundBlurRadius(sc, open ? 0 : radiusValues.get(i));
                count++;
            }
            if (count > 0) t.apply();
        } catch (Throwable e) {
            Log.w(TAG, "apply failed", e);
        } finally {
            SELF.remove();
            t.close();
        }
        if (!open) {
            // Let the launcher send its own regions again with its next frame (BLAST-synced).
            for (ViewRootImpl root : roots) {
                try {
                    root.axResendBlurRegions();
                } catch (Throwable e) {
                    // Only a faster refresh; the values above are already back.
                }
            }
        }
    }
}
