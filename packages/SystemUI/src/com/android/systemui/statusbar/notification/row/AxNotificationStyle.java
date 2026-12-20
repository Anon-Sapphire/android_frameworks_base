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
 * Main thread only.
 */
public final class AxNotificationStyle {
    private static final String KEY = "ax_notification_style";
    private static final int CARD_NIGHT = 0x9423242B;
    private static final int CARD_DAY = 0xC7F7F5F8;

    /** Told on the main thread when the style changes. */
    public interface Listener {
        void onNotificationStyleChanged();
    }

    private static AxNotificationStyle sInstance;

    private final ContentResolver mResolver;
    private final ArraySet<Listener> mListeners = new ArraySet<>();
    private boolean mOneUiStyle;

    private AxNotificationStyle(Context context) {
        mResolver = context.getContentResolver();
        mOneUiStyle = read();
        mResolver.registerContentObserver(Settings.Secure.getUriFor(KEY), false,
                new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        update();
                    }
                }, UserHandle.USER_ALL);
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

    private boolean read() {
        return Settings.Secure.getIntForUser(mResolver, KEY, 0, UserHandle.USER_CURRENT) == 1;
    }

    private void update() {
        final boolean oneUiStyle = read();
        if (mOneUiStyle == oneUiStyle) return;
        mOneUiStyle = oneUiStyle;
        // A listener may remove itself.
        for (Listener listener : mListeners.toArray(new Listener[0])) {
            listener.onNotificationStyleChanged();
        }
    }
}
