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

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.qs.panels.ui.compose.AxTileListeningEffects
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toUiState
import com.android.systemui.res.R
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

internal enum class GlassQsSheet {
    CONNECTIONS,
    WIFI,
    BLUETOOTH,
    OUTPUT,
    FOCUS,
    BRIGHTNESS,
    VOLUME,
    FLASHLIGHT,
    BATTERY,
}

/** Grows a sheet out of what was held, and shrinks it back into it. */
@Stable
internal class GlassQsSheetState(private val scope: CoroutineScope) {
    var sheet by mutableStateOf<GlassQsSheet?>(null)
        private set

    /** Where the sheet comes from, in the coordinates of the panel. */
    var source by mutableStateOf(Rect.Zero)
        private set

    private var closing by mutableStateOf(false)
    private val animation = Animatable(0f)
    private var job: Job? = null

    /** 0 is closed, 1 is open. Slightly more while the spring swings. */
    val progress: Float
        get() = animation.value

    val isOpen: Boolean
        get() = sheet != null && !closing

    fun open(target: GlassQsSheet, from: Rect) {
        val elsewhere = closing && from != source
        source = from
        sheet = target
        closing = false
        job?.cancel()
        job =
            scope.launch {
                if (elsewhere) animation.snapTo(0f)
                animation.animateTo(1f, spring(OPEN_DAMPING, OPEN_STIFFNESS))
            }
    }

    /** Shows another list in the sheet that is already open. */
    fun replace(target: GlassQsSheet) {
        if (isOpen) sheet = target
    }

    fun close() {
        if (!isOpen) return
        closing = true
        job?.cancel()
        job =
            scope.launch {
                animation.animateTo(0f, spring(CLOSE_DAMPING, CLOSE_STIFFNESS, CLOSE_REST))
                sheet = null
                closing = false
            }
    }

    private companion object {
        const val OPEN_DAMPING = 0.7f
        const val OPEN_STIFFNESS = 290f
        const val CLOSE_DAMPING = 1f
        const val CLOSE_STIFFNESS = 190f
        const val CLOSE_REST = 0.004f
    }
}

/** Shows the open sheet over the panel. A tap next to it closes it. */
@Composable
internal fun ContentScope.GlassQsSheetHost(
    state: GlassQsSheetState,
    data: GlassQsData,
    brightnessSliderViewModel: BrightnessSliderViewModel,
    volumeSliders: () -> List<Pair<Int, AudioStreamSliderViewModel>>,
    connections: List<TileViewModel>,
    listening: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val sheet = state.sheet ?: return
    val scope = this
    val lists = data.lists
    val view = LocalView.current
    BoxWithConstraints(
        modifier.fillMaxSize().pointerInput(state) { detectTapGestures { state.close() } },
        contentAlignment = Alignment.Center,
    ) {
        val panelWidth = constraints.maxWidth
        val panelHeight = constraints.maxHeight
        val sheetMaxHeight = maxHeight - 24.dp
        val sliderHeight = if (maxHeight < LowPanelHeight) 150.dp else 270.dp
        var sheetSize by remember { mutableStateOf(IntSize.Zero) }
        // Where the open sheet lies in the panel, and where its edge is now.
        val place = {
            Offset((panelWidth - sheetSize.width) / 2f, (panelHeight - sheetSize.height) / 2f)
        }
        val edge = {
            if (sheetSize == IntSize.Zero) state.source
            else lerp(state.source, Rect(place(), sheetSize.toSize()), state.progress)
        }
        // The glass changes its size instead of being scaled, so that its corners stay round.
        Spacer(
            Modifier.layout { measurable, constraints ->
                    val rect = edge()
                    val placeable =
                        measurable.measure(
                            Constraints.fixed(
                                rect.width.roundToInt().coerceAtLeast(0),
                                rect.height.roundToInt().coerceAtLeast(0),
                            )
                        )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
                    }
                }
                .graphicsLayer { alpha = (state.progress * 4f).coerceIn(0f, 1f) }
                .background(SheetColor, SheetShape)
                .glassSurface(SheetShape, LocalGlassQsLook.current.sheetRim)
        )
        Column(
            Modifier.width(SheetWidth)
                .heightIn(max = sheetMaxHeight)
                .onSizeChanged { sheetSize = it }
                .drawWithContent {
                    if (state.progress >= 1f) {
                        drawContent()
                    } else {
                        val rect = edge().translate(-place())
                        clipRect(rect.left, rect.top, rect.right, rect.bottom) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
                .graphicsLayer {
                    val rect = edge().translate(-place())
                    val scale = if (size.width > 0f) rect.width / size.width else 1f
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale.coerceAtLeast(0f)
                    scaleY = scaleX
                    translationX = rect.left
                    translationY = rect.top
                    alpha = ((state.progress - 0.3f) / 0.5f).coerceIn(0f, 1f)
                }
                .clip(SheetShape)
                // Scrolling a list must not close the shade.
                .pointerInput(view) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                // Taps between the buttons stay here.
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 26.dp)
        ) {
            when (sheet) {
                GlassQsSheet.CONNECTIONS -> scope.ConnectionsSheet(connections, state, listening)
                GlassQsSheet.WIFI ->
                    ListSheet(
                        icon = systemIcon(com.android.internal.R.drawable.ic_wifi_signal_4),
                        title = stringResource(R.string.glass_qs_wifi),
                        empty = stringResource(R.string.glass_qs_wifi_empty),
                        rows = lists.wifi,
                        onSettings = { lists.openSettings(Settings.ACTION_WIFI_SETTINGS) },
                    )
                GlassQsSheet.BLUETOOTH ->
                    ListSheet(
                        icon = systemIcon(com.android.internal.R.drawable.ic_settings_bluetooth),
                        title = stringResource(R.string.glass_qs_bluetooth),
                        empty = stringResource(R.string.glass_qs_bluetooth_empty),
                        rows = lists.bluetooth,
                        onSettings = { lists.openSettings(Settings.ACTION_BLUETOOTH_SETTINGS) },
                    )
                GlassQsSheet.OUTPUT ->
                    ListSheet(
                        icon = systemIcon(R.drawable.ic_music_note),
                        title = stringResource(R.string.glass_qs_output),
                        empty = stringResource(R.string.glass_qs_output_empty),
                        rows = lists.outputs,
                    )
                GlassQsSheet.FOCUS ->
                    ListSheet(
                        icon = systemIcon(com.android.internal.R.drawable.ic_qs_dnd),
                        title = stringResource(R.string.glass_qs_focus),
                        empty = "",
                        rows = lists.modes,
                        onSettings = { lists.openSettings(Settings.ACTION_ZEN_MODE_SETTINGS) },
                    )
                GlassQsSheet.BRIGHTNESS ->
                    scope.BrightnessSheet(
                        brightnessSliderViewModel,
                        data.tiles,
                        sliderHeight,
                        listening,
                    )
                GlassQsSheet.VOLUME ->
                    VolumeSheet(
                        remember { volumeSliders() },
                        sliderHeight,
                        onSettings = { lists.openSettings(Settings.ACTION_SOUND_SETTINGS) },
                    )
                GlassQsSheet.FLASHLIGHT -> FlashlightSheet(sliderHeight)
                GlassQsSheet.BATTERY -> BatterySheet(lists)
            }
        }
    }
}

@Composable
private fun SheetTitle(icon: IconModel?, title: String, onSettings: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SystemUiIcon(
                icon = icon,
                tint = Color.White,
                modifier = Modifier.size(28.dp).clearAndSetSemantics {},
            )
            Spacer(Modifier.width(12.dp))
        }
        GlassText(
            title,
            23f,
            FontWeight.SemiBold,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (onSettings != null) {
            Box(
                Modifier.size(36.dp)
                    .background(LocalGlassQsLook.current.inset.brush, CircleShape)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSettings),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.glass_qs_open_settings),
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun ListSheet(
    icon: IconModel,
    title: String,
    empty: String,
    rows: Flow<List<GlassQsRow>>,
    onSettings: (() -> Unit)? = null,
) {
    val current by
        rows.collectAsStateWithLifecycle<List<GlassQsRow>?>(initialValue = null)
    SheetTitle(icon, title, onSettings)
    val list = current ?: return
    if (list.isEmpty()) GlassText(empty, 15f, FontWeight.Normal, alpha = 0.75f)
    list.forEach { SheetRow(it) }
}

@Composable
private fun SheetRow(row: GlassQsRow) {
    val content = if (row.selected) MaterialTheme.colorScheme.onPrimary else Color.White
    val fill = if (row.selected) glassAccent() else LocalGlassQsLook.current.row.brush
    Row(
        Modifier.fillMaxWidth()
            .padding(top = 8.dp)
            .background(fill, RowShape)
            .clip(RowShape)
            .clickable(enabled = row.onClick != null, role = Role.Button) { row.onClick?.invoke() }
            .semantics { selected = row.selected }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SystemUiIcon(
            icon = row.icon,
            tint = content,
            modifier = Modifier.size(26.dp).clearAndSetSemantics {},
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            GlassText(row.title, 16f, FontWeight.Medium, color = content)
            if (row.subtitle.isNotEmpty()) {
                GlassText(row.subtitle, 12.5f, FontWeight.Normal, alpha = 0.75f, color = content)
            }
        }
    }
}

/** The switches of the first card, larger and with names. */
@Composable
private fun ContentScope.ConnectionsSheet(
    shown: List<TileViewModel>,
    state: GlassQsSheetState,
    listening: () -> Boolean,
) {
    val scope = this
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        shown.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth()) {
                pair.forEach { tile ->
                    val list =
                        when (tile.spec.spec) {
                            GlassQsTiles.WIFI -> GlassQsSheet.WIFI
                            GlassQsTiles.BLUETOOTH -> GlassQsSheet.BLUETOOTH
                            else -> null
                        }
                    scope.NamedTile(
                        tile = tile,
                        size = 74.dp,
                        iconSize = 34.dp,
                        listening = listening,
                        onLongClick = list?.let { { state.replace(it) } },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ContentScope.NamedTile(
    tile: TileViewModel,
    size: Dp,
    iconSize: Dp,
    listening: () -> Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val scope = this
    val state by tile.state.collectAsStateWithLifecycle(initialValue = tile.currentState)
    val resources = LocalResources.current
    val uiState = remember(state, resources) { state.toUiState(resources) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        CompositionLocalProvider(
            LocalLunarisQsTileBackgroundGradient provides LocalGlassQsLook.current.inset,
            LocalLunarisQsRim provides GlassQsColors.noRim,
        ) {
            scope.GlassQsSwitch(
                tile = tile,
                size = size,
                iconSize = iconSize,
                listening = listening,
                onLongClick = onLongClick,
            )
        }
        Spacer(Modifier.height(8.dp))
        // TalkBack already reads both from the switch.
        GlassText(
            uiState.label,
            14f,
            FontWeight.Medium,
            modifier = Modifier.clearAndSetSemantics {},
        )
        if (uiState.secondaryLabel.isNotEmpty()) {
            GlassText(
                uiState.secondaryLabel,
                12.5f,
                FontWeight.Normal,
                alpha = 0.75f,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

@Composable
private fun ContentScope.BrightnessSheet(
    viewModel: BrightnessSliderViewModel,
    glassTiles: GlassQsTiles,
    sliderHeight: Dp,
    listening: () -> Boolean,
) {
    val scope = this
    var tiles by remember { mutableStateOf(emptyList<TileViewModel>()) }
    LaunchedEffect(glassTiles) { tiles = glassTiles.loadDisplayTiles() }
    SheetTitle(
        systemIcon(R.drawable.ic_qs_brightness_auto_off),
        stringResource(R.string.glass_qs_brightness),
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassQsBrightnessSlider(viewModel, Modifier.size(width = 96.dp, height = sliderHeight))
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth()) {
            tiles.forEach {
                scope.NamedTile(
                    tile = it,
                    size = 62.dp,
                    iconSize = 29.dp,
                    listening = listening,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    AxTileListeningEffects(visibleTiles = tiles, enabled = true, listening = listening)
}

@Composable
private fun VolumeSheet(
    sliders: List<Pair<Int, AudioStreamSliderViewModel>>,
    sliderHeight: Dp,
    onSettings: () -> Unit,
) {
    SheetTitle(
        systemIcon(R.drawable.ic_music_note),
        stringResource(R.string.glass_qs_volume),
        onSettings,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        sliders.forEach { (name, slider) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                GlassQsVolumeSlider(slider, Modifier.fillMaxWidth().height(sliderHeight))
                Spacer(Modifier.height(7.dp))
                GlassText(stringResource(name), 13.5f, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun FlashlightSheet(sliderHeight: Dp) {
    SheetTitle(
        systemIcon(R.drawable.vd_flashlight_on),
        stringResource(R.string.quick_settings_flashlight_label),
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassQsFlashlightSlider(Modifier.size(width = 96.dp, height = sliderHeight))
    }
}

@Composable
private fun BatterySheet(lists: GlassQsLists) {
    val power by lists.power.collectAsStateWithLifecycle<GlassQsPower?>(initialValue = null)
    val icon = systemIcon(com.android.internal.R.drawable.ic_qs_battery_saver)
    SheetTitle(
        icon,
        stringResource(R.string.glass_qs_battery),
        onSettings = { lists.openSettings(Intent.ACTION_POWER_USAGE_SUMMARY) },
    )
    val current = power ?: return
    SheetRow(
        GlassQsRow(
            key = "normal",
            icon = icon,
            title = stringResource(R.string.glass_qs_battery_normal),
            selected = !current.saverOn,
            onClick = { lists.setBatterySaver(false) },
        )
    )
    SheetRow(
        GlassQsRow(
            key = "saver",
            icon = icon,
            title = stringResource(R.string.glass_qs_battery_saver),
            subtitle =
                stringResource(
                    if (current.pluggedIn) R.string.glass_qs_battery_saver_charging
                    else R.string.glass_qs_battery_saver_summary
                ),
            selected = current.saverOn,
            onClick = if (current.pluggedIn) null else ({ lists.setBatterySaver(true) }),
        )
    )
}

private fun systemIcon(res: Int): IconModel = IconModel.Resource(res, null)

private val SheetWidth = 340.dp
private val LowPanelHeight = 560.dp
private val SheetShape = RoundedCornerShape(46.dp)
private val RowShape = RoundedCornerShape(24.dp)
/** The wallpaper shows through the panel; text in a sheet needs a calmer ground. */
private val SheetColor = Color(0x4D06080C)
