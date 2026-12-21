/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.pm;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.util.Slog;

import com.android.internal.annotations.GuardedBy;
import com.android.internal.os.BackgroundThread;

import java.io.File;

/**
 * The ROM carries two launchers with the same package name. Only the chosen one is loaded at boot,
 * the other one is passed over as if it were not there.
 */
public final class LauncherChoice {
    private static final String TAG = "LauncherChoice";

    /** Set by AxionParts, read at the next boot. */
    private static final String PROPERTY = "persist.sys.ax_launcher";
    private static final String AXION = "axion";
    private static final String LUNARIS = "lunaris";

    private static final String PACKAGE = "com.android.launcher3";
    private static final String PARTITION_DIR = "priv-app";
    private static final String AXION_DIR = "Launcher3QuickStep";
    private static final String LUNARIS_DIR = "LauncherLunaris";

    private static final int MAX_CRASHES = 4;
    private static final long CRASH_WINDOW_MS = 3 * 60 * 1000L;

    private static final Object sLock = new Object();
    @GuardedBy("sLock")
    private static final long[] sCrashes = new long[MAX_CRASHES];
    @GuardedBy("sLock")
    private static int sCrashCount;
    @GuardedBy("sLock")
    private static boolean sGaveUp;

    private LauncherChoice() {}

    /** Whether this app directory holds the launcher that is not in use. */
    static boolean isUnused(@NonNull File dir) {
        final String name = dir.getName();
        final boolean lunaris = LUNARIS_DIR.equals(name);
        if (!lunaris && !AXION_DIR.equals(name)) return false;
        final File parent = dir.getParentFile();
        if (parent == null || !PARTITION_DIR.equals(parent.getName())) return false;
        final boolean useLunaris = LUNARIS.equals(SystemProperties.get(PROPERTY, AXION))
                && hasApk(parent, LUNARIS_DIR);
        // Without the Axion launcher there has to be some launcher.
        final boolean unused = lunaris
                ? !useLunaris && hasApk(parent, AXION_DIR)
                : useLunaris;
        if (unused) Slog.i(TAG, "Not loading " + dir);
        return unused;
    }

    private static boolean hasApk(File parent, String name) {
        return new File(new File(parent, name), name + ".apk").exists();
    }

    /**
     * A phone without a working home screen cannot be switched back by hand, so this goes back to
     * the Axion launcher by itself once the Lunaris launcher keeps crashing.
     */
    public static void onAppCrashed(@NonNull Context context, @Nullable ApplicationInfo info) {
        if (info == null || !PACKAGE.equals(info.packageName) || info.sourceDir == null
                || !info.sourceDir.contains("/" + LUNARIS_DIR + "/")) {
            return;
        }
        synchronized (sLock) {
            final long now = SystemClock.elapsedRealtime();
            sCrashes[sCrashCount % MAX_CRASHES] = now;
            sCrashCount++;
            // The slot that is written next holds the oldest of the last MAX_CRASHES crashes.
            final long oldest = sCrashes[sCrashCount % MAX_CRASHES];
            if (sGaveUp || sCrashCount < MAX_CRASHES || now - oldest > CRASH_WINDOW_MS) {
                return;
            }
            sGaveUp = true;
        }
        Slog.e(TAG, "The Lunaris launcher keeps crashing, going back to the Axion launcher");
        BackgroundThread.getHandler().post(() -> {
            SystemProperties.set(PROPERTY, AXION);
            context.getSystemService(PowerManager.class).reboot("launcher");
        });
    }
}
