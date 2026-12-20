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

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.compose.runtime.Immutable
import com.android.settingslib.bluetooth.CachedBluetoothDevice
import com.android.settingslib.bluetooth.LocalBluetoothManager
import com.android.settingslib.media.LocalMediaManager
import com.android.settingslib.media.MediaDevice
import com.android.systemui.common.shared.model.Icon
import com.android.systemui.common.shared.model.Text.Companion.loadText
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.media.controls.util.LocalMediaManagerFactory
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.qs.panels.domain.interactor.EditTilesListInteractor
import com.android.systemui.qs.panels.domain.interactor.TilesAvailabilityInteractor
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.res.R
import com.android.systemui.statusbar.connectivity.AccessPointController
import com.android.systemui.statusbar.policy.BatteryController
import com.android.systemui.statusbar.policy.BluetoothController
import com.android.systemui.statusbar.policy.ui.dialog.viewmodel.ModesDialogViewModel
import com.android.systemui.utils.coroutines.flow.conflatedCallbackFlow
import com.android.wifitrackerlib.WifiEntry
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One line of a list that opens when something in the panel is held. */
@Immutable
data class GlassQsRow(
    val key: String,
    val icon: Icon,
    val title: String,
    val subtitle: String = "",
    val selected: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

/** A tile that the user can still add. */
@Immutable
data class GlassQsTileChoice(
    val spec: TileSpec,
    val icon: Icon,
    val label: String,
    /** The name of its category. */
    val group: String,
)

@Immutable
data class GlassQsPower(val saverOn: Boolean, val pluggedIn: Boolean)

/** The lists of the panel. Each one is only read while it is open. */
@SysUISingleton
class GlassQsLists
@Inject
constructor(
    @Application private val context: Context,
    @Application private val applicationScope: CoroutineScope,
    @Background private val backgroundDispatcher: CoroutineDispatcher,
    private val accessPointController: AccessPointController,
    private val activityStarter: ActivityStarter,
    private val batteryController: BatteryController,
    private val bluetoothController: BluetoothController,
    private val localBluetoothManager: LocalBluetoothManager?,
    private val localMediaManagerFactory: LocalMediaManagerFactory,
    private val mediaSessionManager: MediaSessionManager,
    private val editTilesListInteractor: EditTilesListInteractor,
    private val tilesAvailabilityInteractor: TilesAvailabilityInteractor,
    modesViewModel: ModesDialogViewModel,
) {
    val wifi: Flow<List<GlassQsRow>> = conflatedCallbackFlow<List<GlassQsRow>> {
        val callback =
            object : AccessPointController.AccessPointCallback {
                override fun onAccessPointsChanged(accessPoints: List<WifiEntry>) {
                    trySend(accessPoints.take(MAX_NETWORKS).map(::wifiRow))
                }

                override fun onSettingsActivityTriggered(settingsIntent: Intent?) {
                    settingsIntent?.let {
                        activityStarter.postStartActivityDismissingKeyguard(it, 0)
                    }
                }

                override fun onWifiScan(isScan: Boolean) {}
            }
        accessPointController.addAccessPointCallback(callback)
        accessPointController.scanForAccessPoints()
        awaitClose { accessPointController.removeAccessPointCallback(callback) }
    }

    val bluetooth: Flow<List<GlassQsRow>> =
        conflatedCallbackFlow<Unit> {
                val callback =
                    object : BluetoothController.Callback {
                        override fun onBluetoothStateChange(enabled: Boolean) {
                            trySend(Unit)
                        }

                        override fun onBluetoothDevicesChanged() {
                            trySend(Unit)
                        }
                    }
                bluetoothController.addCallback(callback)
                trySend(Unit)
                awaitClose { bluetoothController.removeCallback(callback) }
            }
            .map { bluetoothRows() }
            .flowOn(backgroundDispatcher)

    /** Where the music can play. */
    val outputs: Flow<List<GlassQsRow>> =
        conflatedCallbackFlow<List<GlassQsRow>> {
                val session = playingSession()
                val manager =
                    localMediaManagerFactory.create(session?.packageName, session?.sessionToken)
                val callback =
                    object : LocalMediaManager.DeviceCallback {
                        private var devices = emptyList<MediaDevice>()

                        override fun onDeviceListUpdate(newDevices: List<MediaDevice>?) {
                            devices = newDevices.orEmpty().toList()
                            send()
                        }

                        override fun onSelectedDeviceStateChanged(device: MediaDevice?, state: Int) {
                            send()
                        }

                        override fun onDeviceAttributesChanged() {
                            send()
                        }

                        private fun send() {
                            val current = manager.currentConnectedDevice?.id
                            trySend(devices.map { outputRow(manager, it, it.id == current) })
                        }
                    }
                manager.registerCallback(callback)
                manager.startScan()
                awaitClose {
                    manager.unregisterCallback(callback)
                    manager.stopScan()
                }
            }
            .flowOn(backgroundDispatcher)

    /** "Off" and the modes of the user. */
    val modes: Flow<List<GlassQsRow>> =
        modesViewModel.tiles.map { modes ->
            val active = modes.filter { it.enabled }
            listOf(
                GlassQsRow(
                    key = "off",
                    icon = Icon.Resource(com.android.internal.R.drawable.ic_zen_24dp, null),
                    title = context.getString(R.string.glass_qs_focus_off),
                    subtitle = context.getString(R.string.glass_qs_focus_off_summary),
                    selected = active.isEmpty(),
                    onClick = { active.forEach { it.onClick() } },
                )
            ) +
                modes.map {
                    GlassQsRow(
                        key = it.id,
                        icon = it.icon,
                        title = it.text,
                        subtitle = it.subtext,
                        selected = it.enabled,
                        onClick = it.onClick,
                    )
                }
        }

    val power: Flow<GlassQsPower> =
        conflatedCallbackFlow<GlassQsPower> {
                fun send() {
                    trySend(
                        GlassQsPower(batteryController.isPowerSave, batteryController.isPluggedIn)
                    )
                }
                val callback =
                    object : BatteryController.BatteryStateChangeCallback {
                        override fun onBatteryLevelChanged(
                            level: Int,
                            pluggedIn: Boolean,
                            charging: Boolean,
                        ) {
                            send()
                        }

                        override fun onPowerSaveChanged(isPowerSave: Boolean) {
                            send()
                        }
                    }
                batteryController.addCallback(callback)
                send()
                awaitClose { batteryController.removeCallback(callback) }
            }
            .distinctUntilChanged()

    fun setBatterySaver(on: Boolean) {
        batteryController.setPowerSaveMode(on, null)
    }

    fun openSettings(action: String) {
        activityStarter.postStartActivityDismissingKeyguard(Intent(action), 0)
    }

    /** Runs [action] at once, or after the phone is unlocked. */
    fun runUnlocked(locked: Boolean, action: () -> Unit) {
        if (locked) activityStarter.postQSRunnableDismissingKeyguard { action() } else action()
    }

    /** All tiles but [without], by category. */
    suspend fun tileChoices(without: Set<String>): List<GlassQsTileChoice> {
        val model = editTilesListInteractor.getTilesToEdit()
        val missing =
            (model.stockTiles + model.customTiles).filter { it.tileSpec.spec !in without }
        val unavailable =
            tilesAvailabilityInteractor.getUnavailableTiles(
                missing.map { it.tileSpec }.filterIsInstance<TileSpec.PlatformTileSpec>()
            )
        return missing
            .filter { it.tileSpec !in unavailable }
            .distinctBy { it.tileSpec.spec }
            .sortedBy { it.category }
            .map {
                GlassQsTileChoice(
                    it.tileSpec,
                    it.icon,
                    it.label.loadText(context) ?: it.tileSpec.spec,
                    it.category.label.loadText(context).orEmpty(),
                )
            }
    }

    private fun wifiRow(entry: WifiEntry): GlassQsRow {
        val connected = entry.connectedState == WifiEntry.CONNECTED_STATE_CONNECTED
        return GlassQsRow(
            key = entry.key,
            icon = Icon.Resource(accessPointController.getIcon(entry), null),
            title = entry.title,
            subtitle =
                context.getString(
                    when {
                        connected -> R.string.glass_qs_connected
                        entry.connectedState == WifiEntry.CONNECTED_STATE_CONNECTING ->
                            R.string.glass_qs_connecting
                        entry.isSaved -> R.string.glass_qs_saved
                        entry.security == WifiEntry.SECURITY_NONE -> R.string.glass_qs_wifi_open
                        else -> R.string.glass_qs_wifi_password
                    }
                ),
            selected = connected,
            onClick =
                if (connected || !accessPointController.canConfigWifi()) null
                else ({ accessPointController.connect(entry) }),
        )
    }

    private fun bluetoothRows(): List<GlassQsRow> {
        val manager = localBluetoothManager ?: return emptyList()
        if (!bluetoothController.isBluetoothEnabled) return emptyList()
        return manager.cachedDeviceManager.cachedDevicesCopy
            .filter { it.bondState == BluetoothDevice.BOND_BONDED }
            .sortedByDescending { it.isConnected }
            .map(::bluetoothRow)
    }

    private fun bluetoothRow(device: CachedBluetoothDevice): GlassQsRow {
        val connected = device.isConnected
        val battery = device.batteryLevel
        return GlassQsRow(
            key = device.address,
            icon = Icon.Resource(R.drawable.ic_bluetooth_connected, null),
            title = device.name ?: device.address,
            subtitle =
                when {
                    !connected -> context.getString(R.string.glass_qs_saved)
                    battery in 0..100 ->
                        context.getString(R.string.glass_qs_connected_battery, battery)
                    else -> context.getString(R.string.glass_qs_connected)
                },
            selected = connected,
            onClick = {
                applicationScope.launch(backgroundDispatcher) {
                    if (connected) device.disconnect() else device.connect()
                }
            },
        )
    }

    private fun outputRow(
        manager: LocalMediaManager,
        device: MediaDevice,
        selected: Boolean,
    ): GlassQsRow =
        GlassQsRow(
            key = device.id,
            icon =
                device.icon?.let { Icon.Loaded(it, null) }
                    ?: Icon.Resource(R.drawable.ic_music_note, null),
            title = device.name.orEmpty(),
            subtitle = if (selected) context.getString(R.string.glass_qs_output_playing) else "",
            selected = selected,
            onClick =
                if (selected) null
                else ({
                    applicationScope.launch(backgroundDispatcher) { manager.connectDevice(device) }
                    Unit
                }),
        )

    private fun playingSession() =
        mediaSessionManager.getActiveSessions(null).let { sessions ->
            sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: sessions.firstOrNull()
        }

    private companion object {
        const val MAX_NETWORKS = 8
    }
}

/** What the panel needs besides the view models of Quick Settings. */
@SysUISingleton
class GlassQsData
@Inject
constructor(val tiles: GlassQsTiles, val stats: GlassQsStats, val lists: GlassQsLists)
