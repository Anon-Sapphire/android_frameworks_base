/*
 * Copyright (C) 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.flags

import android.content.Context
import android.os.UserHandle
import android.provider.Settings

/** Process configuration. Changing the design requires recreating SystemUI's dependency graph. */
object MistQsMode {
    const val SETTING = "qs_mist_enabled"
    private const val QS_HEADER_CLOCK_STYLE = "qs_header_clock_style"
    private const val STOCK_CLOCK_STYLE = 0
    private const val OOS_CLOCK_STYLE = 2

    /** Values of [SETTING]. Every other value is the stock design. */
    const val STYLE_STOCK = 0
    const val STYLE_MODULAR = 1
    const val STYLE_GLASS = 2

    private var style = STYLE_STOCK

    /** Whether the alternate QS fragment is in use, in either of its two styles. */
    @get:JvmStatic
    val isEnabled: Boolean
        get() = style != STYLE_STOCK

    /** The dark glass control panel, drawn by the same fragment as the modular style. */
    @get:JvmStatic
    val isGlass: Boolean
        get() = style == STYLE_GLASS

    @JvmStatic
    fun initialize(context: Context) {
        val userId = UserHandle.USER_CURRENT
        style = readStyle(context, userId)
        initializeClockStyle(context, userId)
    }

    /** Whether [userId] has chosen another style than the one this process was started with. */
    fun isOutdated(context: Context, userId: Int): Boolean = readStyle(context, userId) != style

    private fun readStyle(context: Context, userId: Int): Int =
        when (
            Settings.System.getIntForUser(context.contentResolver, SETTING, STYLE_STOCK, userId)
        ) {
            STYLE_MODULAR -> STYLE_MODULAR
            STYLE_GLASS -> STYLE_GLASS
            else -> STYLE_STOCK
        }

    private fun initializeClockStyle(context: Context, userId: Int) {
        val savedStyle =
            Settings.System.getStringForUser(context.contentResolver, QS_HEADER_CLOCK_STYLE, userId)
        if (savedStyle == null) {
            val defaultStyle = if (isEnabled) OOS_CLOCK_STYLE else STOCK_CLOCK_STYLE
            Settings.System.putIntForUser(
                context.contentResolver,
                QS_HEADER_CLOCK_STYLE,
                defaultStyle,
                userId,
            )
        }
    }
}
