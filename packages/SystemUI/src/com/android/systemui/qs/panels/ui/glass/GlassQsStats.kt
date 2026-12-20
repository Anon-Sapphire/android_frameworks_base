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

package com.android.systemui.qs.panels.ui.glass

import android.app.ActivityManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.IThermalService
import android.os.PowerManager
import android.os.RemoteException
import android.os.ServiceManager
import android.os.SystemClock
import android.os.Temperature
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.text.format.Formatter
import android.util.Log
import android.view.Display
import androidx.compose.runtime.Immutable
import com.android.settingslib.fuelgauge.BatteryStatus
import com.android.settingslib.net.DataUsageController
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.res.R
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** An app that plays sound right now. [volume] goes from 0 to 1. */
@Immutable
data class GlassQsAppVolume(val packageName: String, val label: String, val volume: Float)

/** Everything on the second page, ready to be shown. */
@Immutable
data class GlassQsInfo(
    val batteryLevel: Int = 0,
    val charging: String = NO_VALUE,
    val batteryTemperature: String = NO_VALUE,
    val screenOn: String = NO_VALUE,
    val timeLeft: String = NO_VALUE,
    val memory: String = NO_VALUE,
    val memoryFraction: Float = 0f,
    val speed: String = NO_VALUE,
    val dataToday: String = "",
    val refreshRate: String = NO_VALUE,
    val refreshMode: String = "",
    val processor: String = NO_VALUE,
    val processorState: String = "",
    val apps: List<GlassQsAppVolume> = emptyList(),
) {
    companion object {
        const val NO_VALUE = "–"
    }
}

/** Reads the numbers of the second page, only for as long as [info] is collected. */
@SysUISingleton
class GlassQsStats
@Inject
constructor(
    @Application private val context: Context,
    private val activityManager: ActivityManager,
    private val audioManager: AudioManager,
    private val displayManager: DisplayManager,
    private val packageManager: PackageManager,
    private val powerManager: PowerManager,
    private val usageStatsManager: UsageStatsManager,
    @Background backgroundDispatcher: CoroutineDispatcher,
) {
    private val labels = HashMap<String, String>()
    private val thermalService: IThermalService? by lazy {
        IThermalService.Stub.asInterface(ServiceManager.getService(Context.THERMAL_SERVICE))
    }

    val info: Flow<GlassQsInfo> =
        flow {
                var round = 0
                var bytes = totalBytes()
                var bytesTime = SystemClock.elapsedRealtime()
                var slow = GlassQsInfo()
                while (true) {
                    if (round % SLOW_ROUNDS == 0) slow = readSlowValues()
                    val fast = readFastValues(slow)
                    val newBytes = totalBytes()
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - bytesTime
                    val speed =
                        if (round == 0 || elapsed <= 0) GlassQsInfo.NO_VALUE
                        else formatSpeed((newBytes - bytes).coerceAtLeast(0) * 1000 / elapsed)
                    bytes = newBytes
                    bytesTime = now
                    emit(fast.copy(speed = speed))
                    // The speed needs two readings, so the second one comes soon.
                    delay(if (round == 0) FIRST_INTERVAL_MS else INTERVAL_MS)
                    round++
                }
            }
            .flowOn(backgroundDispatcher)

    /** [volume] goes from 0 to 1. */
    fun setAppVolume(packageName: String, volume: Float) {
        audioManager.setAppVolume(packageName, volume.coerceIn(0f, 1f))
    }

    private fun readFastValues(base: GlassQsInfo): GlassQsInfo {
        val memory = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }
        val total = ceil(memory.totalMem / GIB).toInt()
        val used = (memory.totalMem - memory.availMem) / GIB
        val celsius = processorTemperature()
        return base.copy(
            memory =
                context.getString(
                    R.string.glass_qs_memory_value,
                    String.format(Locale.getDefault(), "%.1f", used),
                    total,
                ),
            memoryFraction =
                if (memory.totalMem > 0) {
                    (1f - memory.availMem.toFloat() / memory.totalMem).coerceIn(0f, 1f)
                } else 0f,
            refreshRate = refreshRate(),
            refreshMode = refreshMode(),
            processor = celsius?.let(::formatTemperature) ?: GlassQsInfo.NO_VALUE,
            processorState = processorState(),
            apps = readApps(),
        )
    }

    /** Values that hardly change, or that cost a call to another process. */
    private fun readSlowValues(): GlassQsInfo {
        val intent =
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return GlassQsInfo(dataToday = dataToday())
        val status = BatteryStatus(intent)
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        return GlassQsInfo(
            batteryLevel = status.level.coerceIn(0, 100),
            charging = charging(status),
            batteryTemperature = formatTemperature(tenths / 10f),
            screenOn = screenOn(),
            timeLeft = timeLeft(status),
            dataToday = dataToday(),
        )
    }

    private fun charging(status: BatteryStatus): String =
        context.getString(
            when {
                status.isCharged -> R.string.glass_qs_charging_full
                !status.isPluggedIn -> R.string.glass_qs_charging_off
                status.getChargingSpeed(context) == BatteryStatus.CHARGING_SLOWLY ->
                    R.string.glass_qs_charging_slow
                status.getChargingSpeed(context) == BatteryStatus.CHARGING_FAST ||
                    status.getChargingSpeed(context) == BatteryStatus.CHARGING_OEM ->
                    R.string.glass_qs_charging_fast
                else -> R.string.glass_qs_charging_on
            }
        )

    /** Until it is empty, or until it is full while it charges. */
    private fun timeLeft(status: BatteryStatus): String {
        val millis =
            guarded {
                if (status.isPluggedIn) {
                    context.getSystemService(BatteryManager::class.java)
                        ?.computeChargeTimeRemaining()
                } else {
                    powerManager.batteryDischargePrediction?.toMillis()
                }
            }
        return if (millis != null && millis > 0) formatDuration(millis) else GlassQsInfo.NO_VALUE
    }

    /** Time that the screen was on since midnight. */
    private fun screenOn(): String {
        val now = System.currentTimeMillis()
        val midnight =
            LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val millis =
            guarded {
                val stats =
                    usageStatsManager
                        .queryEventStats(UsageStatsManager.INTERVAL_DAILY, midnight, now)
                        ?.filter { it.eventType == UsageEvents.Event.SCREEN_INTERACTIVE }
                        .orEmpty()
                // The total leaves out the time since the screen was last turned on.
                val running =
                    stats.maxOfOrNull { it.lastEventTime }?.let { now - maxOf(it, midnight) } ?: 0L
                stats.sumOf { it.totalTime } + running.coerceAtLeast(0L)
            }
        return if (millis != null && millis > 0) {
            formatDuration(millis.coerceAtMost(now - midnight))
        } else {
            GlassQsInfo.NO_VALUE
        }
    }

    private fun dataToday(): String {
        val bytes =
            guarded {
                val controller = DataUsageController(context)
                val wifi = controller.getWifiDailyDataUsageInfo(false)?.usageLevel ?: 0L
                val subscription = SubscriptionManager.getDefaultDataSubscriptionId()
                val mobile =
                    if (SubscriptionManager.isValidSubscriptionId(subscription)) {
                        controller.setSubscriptionId(subscription)
                        controller.dailyDataUsageInfo?.usageLevel ?: 0L
                    } else 0L
                wifi.coerceAtLeast(0L) + mobile.coerceAtLeast(0L)
            } ?: return ""
        return context.getString(R.string.glass_qs_data_today, formatBytes(bytes))
    }

    private fun refreshRate(): String {
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val rate = display?.refreshRate ?: return GlassQsInfo.NO_VALUE
        return context.getString(R.string.glass_qs_refresh_rate_value, rate.roundToInt())
    }

    private fun refreshMode(): String {
        val resolver = context.contentResolver
        val min = Settings.System.getFloat(resolver, Settings.System.MIN_REFRESH_RATE, 0f)
        val peak = Settings.System.getFloat(resolver, Settings.System.PEAK_REFRESH_RATE, 0f)
        val fixed = min > 0f && peak > 0f && abs(min - peak) < 1f
        return context.getString(
            if (fixed) R.string.glass_qs_refresh_rate_fixed else R.string.glass_qs_refresh_rate_auto
        )
    }

    private fun processorTemperature(): Float? =
        guarded {
            thermalService
                ?.getCurrentTemperaturesWithType(Temperature.TYPE_CPU)
                ?.map { it.value }
                ?.filter { it.isFinite() && it > 0f }
                ?.maxOrNull()
        }

    private fun processorState(): String =
        context.getString(
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> R.string.glass_qs_processor_normal
                PowerManager.THERMAL_STATUS_LIGHT,
                PowerManager.THERMAL_STATUS_MODERATE -> R.string.glass_qs_processor_warm
                else -> R.string.glass_qs_processor_hot
            }
        )

    private fun readApps(): List<GlassQsAppVolume> =
        audioManager
            .listAppVolumes()
            .filter { it.isActive }
            .distinctBy { it.packageName }
            .take(MAX_APPS)
            .map {
                GlassQsAppVolume(
                    packageName = it.packageName,
                    label = label(it.packageName),
                    volume = if (it.isMuted) 0f else it.volume.coerceIn(0f, 1f),
                )
            }

    private fun label(packageName: String): String =
        labels.getOrPut(packageName) {
            try {
                packageManager
                    .getApplicationLabel(packageManager.getApplicationInfo(packageName, 0))
                    .toString()
            } catch (e: PackageManager.NameNotFoundException) {
                packageName
            }
        }

    private fun totalBytes(): Long =
        TrafficStats.getTotalRxBytes().coerceAtLeast(0L) +
            TrafficStats.getTotalTxBytes().coerceAtLeast(0L)

    private fun formatBytes(bytes: Long): String =
        Formatter.formatFileSize(context, bytes, Formatter.FLAG_SI_UNITS)

    private fun formatSpeed(bytesPerSecond: Long): String =
        context.getString(R.string.glass_qs_speed_value, formatBytes(bytesPerSecond))

    private fun formatTemperature(celsius: Float): String =
        context.getString(R.string.glass_qs_temperature_value, celsius.roundToInt())

    private fun formatDuration(millis: Long): String {
        val minutes = (millis / 60_000L).toInt()
        return if (minutes >= 60) {
            context.getString(R.string.glass_qs_hours_minutes, minutes / 60, minutes % 60)
        } else {
            context.getString(R.string.glass_qs_minutes, minutes)
        }
    }

    /** One missing service must not take the rest of the page with it. */
    private inline fun <T> guarded(read: () -> T?): T? =
        try {
            read()
        } catch (e: RemoteException) {
            Log.w(TAG, "Unable to read a value", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to read a value", e)
            null
        }

    private companion object {
        const val TAG = "GlassQsStats"
        const val FIRST_INTERVAL_MS = 500L
        const val INTERVAL_MS = 1500L
        const val SLOW_ROUNDS = 10
        const val MAX_APPS = 3
        const val GIB = 1024.0 * 1024.0 * 1024.0
    }
}
