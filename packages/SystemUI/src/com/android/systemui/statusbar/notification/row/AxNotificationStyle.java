/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.statusbar.notification.row;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.ArraySet;

/**
 * The look of the notification cards: One UI style if secure/ax_notification_style is 1.
 *
 * Its cards have a bright edge and its groups are stacks, also on the lock screen. Both go away when
 * the switch for the glass edge or for stacked notifications was turned off.
 *
 * On the lock screen the cards are clear panes unless secure/ax_lockscreen_clear_notifications is 0,
 * whatever the style is.
 *
 * Main thread only.
 */
public final class AxNotificationStyle {
    private static final String KEY = "ax_notification_style";
    private static final String KEY_EDGE = "ax_notification_rim";
    private static final String KEY_STACKS = "ax_shade_notification_stack";
    private static final String KEY_CLEAR_LOCKSCREEN = "ax_lockscreen_clear_notifications";
    private static final int CARD_NIGHT = 0x5A23242B;
    private static final int CARD_DAY = 0x99F7F5F8;

    /** Told on the main thread when the style changes. */
    public interface Listener {
        void onNotificationStyleChanged();
    }

    private static AxNotificationStyle sInstance;

    private final ContentResolver mResolver;
    private final ArraySet<Listener> mListeners = new ArraySet<>();
    private boolean mOneUiStyle;
    private boolean mEdge;
    private boolean mStacks;
    private boolean mClearLockscreen;

    private AxNotificationStyle(Context context) {
        mResolver = context.getContentResolver();
        read();
        final ContentObserver observer =
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        update();
                    }
                };
        for (String key : new String[] {KEY, KEY_EDGE, KEY_STACKS, KEY_CLEAR_LOCKSCREEN}) {
            mResolver.registerContentObserver(
                    Settings.Secure.getUriFor(key), false, observer, UserHandle.USER_ALL);
        }
    }

    public static AxNotificationStyle get(Context context) {
        if (sInstance == null) {
            sInstance = new AxNotificationStyle(context.getApplicationContext());
        }
        return sInstance;
    }

    public boolean isOneUiStyle() {
        return mOneUiStyle;
    }

    /** Whether the cards of this style have a bright edge. */
    boolean hasEdge() {
        return mEdge;
    }

    /** Whether a collapsed group looks like a stack of cards. */
    public boolean hasGroupStacks() {
        return mOneUiStyle && mStacks;
    }

    /** Whether the cards on the lock screen are clear panes. */
    boolean isClearOnLockscreen() {
        return mClearLockscreen;
    }

    /** The colour of the cards, which follows the dark theme. */
    public static int getCardColor(Configuration configuration) {
        return configuration.isNightModeActive() ? CARD_NIGHT : CARD_DAY;
    }

    public void addListener(Listener listener) {
        mListeners.add(listener);
    }

    public void removeListener(Listener listener) {
        mListeners.remove(listener);
    }

    private void read() {
        mOneUiStyle = isOn(KEY, 0);
        // Part of the style until they are turned off.
        mEdge = isOn(KEY_EDGE, 1);
        mStacks = isOn(KEY_STACKS, 1);
        mClearLockscreen = isOn(KEY_CLEAR_LOCKSCREEN, 1);
    }

    private boolean isOn(String key, int defaultValue) {
        return Settings.Secure.getIntForUser(
                mResolver, key, defaultValue, UserHandle.USER_CURRENT) == 1;
    }

    private void update() {
        final boolean oneUiStyle = mOneUiStyle;
        final boolean edge = mEdge;
        final boolean stacks = mStacks;
        final boolean clearLockscreen = mClearLockscreen;
        read();
        if (mOneUiStyle == oneUiStyle && mEdge == edge && mStacks == stacks
                && mClearLockscreen == clearLockscreen) {
            return;
        }
        // A listener may remove itself.
        for (Listener listener : mListeners.toArray(new Listener[0])) {
            listener.onNotificationStyleChanged();
        }
    }
}
