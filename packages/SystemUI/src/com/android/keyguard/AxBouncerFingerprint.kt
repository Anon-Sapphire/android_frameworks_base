/*
 * SPDX-FileCopyrightText: 2027 Axion
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.keyguard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Tells the under-display fingerprint touch overlay that the glass PIN page shows a fingerprint
 * icon on the sensor, so a press there may unlock although the lock screen icon is hidden.
 */
object AxBouncerFingerprint {
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady

    @JvmStatic
    fun setReady(ready: Boolean) {
        _isReady.value = ready
    }
}
