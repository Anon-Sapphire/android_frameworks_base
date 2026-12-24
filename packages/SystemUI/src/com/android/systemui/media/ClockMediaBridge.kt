/*
 * Copyright (C) 2026 AxionOS
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.media

import android.media.session.PlaybackState
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import javax.inject.Inject

/**
 * Feeds the playback state and the album colour of Axion's media session manager to the
 * clock media manager of the Lunaris clocks, which tint the clock with the album colour.
 */
@SysUISingleton
class ClockMediaBridge @Inject constructor(
    private val mediaSessionManager: MediaSessionManager,
) : CoreStartable {

    override fun start() {
        mediaSessionManager.addListener(object : MediaDataListener {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                ClockMediaSessionManager.get()
                    .onPlaybackStateChanged(state?.state ?: PlaybackState.STATE_NONE)
            }

            override fun onMediaColorsChanged(color: Int?) {
                if (color != null) ClockMediaSessionManager.get().onMediaColorsChanged(color)
            }

            override fun onMediaSessionLost() {
                ClockMediaSessionManager.get().onPlaybackStateChanged(PlaybackState.STATE_NONE)
            }
        })
    }
}
