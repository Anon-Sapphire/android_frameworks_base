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
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.qs.panels.shared.model.LunarisQsSliderStyle
import com.android.systemui.qs.panels.ui.compose.AxQsSliderDrag
import com.android.systemui.qs.panels.ui.compose.AxTileListeningEffects
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsRim
import com.android.systemui.qs.panels.ui.compose.LocalLunarisQsTileBackgroundGradient
import com.android.systemui.qs.panels.ui.compose.LocalVolumeDrag
import com.android.systemui.qs.panels.ui.compose.LunarisFlashlightSlider
import com.android.systemui.qs.panels.ui.viewmodel.LocalLunarisFlashlightSliderViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toUiState
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.res.R
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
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
    ADD_TILE,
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
        source = from
        sheet = target
        closing = false
        job?.cancel()
        job = scope.launch { animation.animateTo(1f, spring(OPEN_DAMPING, OPEN_STIFFNESS)) }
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
                animation.animateTo(0f, tween(CLOSE_MILLIS, easing = CloseEasing))
                sheet = null
                closing = false
            }
    }

    private companion object {
        const val OPEN_DAMPING = 0.7f
        const val OPEN_STIFFNESS = 290f
        const val CLOSE_MILLIS = 260
        val CloseEasing = CubicBezierEasing(0.4f, 0f, 0.5f, 1f)
    }
}

/** Shows the open sheet over the panel. A tap next to it closes it. */
@Composable
internal fun ContentScope.GlassQsSheetHost(
    state: GlassQsSheetState,
    data: GlassQsData,
    tiles: Map<String, TileViewModel>,
    brightnessSliderViewModel: BrightnessSliderViewModel,
    volumeSliders: () -> List<Pair<Int, AudioStreamSliderViewModel>>,
    currentTiles: Set<TileSpec>,
    onAddTile: (TileSpec) -> Unit,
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
        Column(
            Modifier.width(SheetWidth)
                .heightIn(max = sheetMaxHeight)
                .graphicsLayer {
                    val progress = state.progress
                    val source = state.source
                    val rest = 1f - progress
                    translationX = (source.center.x - panelWidth / 2f) * rest
                    translationY = (source.center.y - panelHeight / 2f) * rest
                    if (size.width > 0f && size.height > 0f) {
                        val startX = source.width / size.width
                        val startY = source.height / size.height
                        scaleX = (startX + (1f - startX) * progress).coerceAtLeast(0f)
                        scaleY = (startY + (1f - startY) * progress).coerceAtLeast(0f)
                    }
                    alpha = (progress * 3f).coerceIn(0f, 1f)
                }
                .background(SheetColor, SheetShape)
                .glassSurface(SheetShape, LocalGlassQsLook.current.sheetRim)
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
                .graphicsLayer { alpha = ((state.progress - 0.35f) / 0.4f).coerceIn(0f, 1f) }
        ) {
            when (sheet) {
                GlassQsSheet.CONNECTIONS -> scope.ConnectionsSheet(tiles, state, listening)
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
                GlassQsSheet.ADD_TILE -> AddTileSheet(lists, currentTiles, onAddTile)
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

/** The six switches of the connections card, larger and with names. */
@Composable
private fun ContentScope.ConnectionsSheet(
    tiles: Map<String, TileViewModel>,
    state: GlassQsSheetState,
    listening: () -> Boolean,
) {
    val scope = this
    val shown = GlassQsTiles.Connections.mapNotNull(tiles::get)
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
                // The streams must not follow each other's finger.
                CompositionLocalProvider(
                    LocalVolumeDrag provides remember { AxQsSliderDrag<Float>() }
                ) {
                    GlassQsVolumeSlider(slider, Modifier.fillMaxWidth().height(sliderHeight))
                }
                Spacer(Modifier.height(7.dp))
                GlassText(stringResource(name), 13.5f, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun FlashlightSheet(sliderHeight: Dp) {
    val viewModel = LocalLunarisFlashlightSliderViewModel.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    SheetTitle(
        systemIcon(R.drawable.vd_flashlight_on),
        stringResource(R.string.quick_settings_flashlight_label),
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassSliderFrame(
            percentage = {
                when {
                    !state.enabled -> 0f
                    state.supportsStrength -> state.level * 100f / state.maxLevel
                    else -> 100f
                }
            },
            modifier = Modifier.size(width = 96.dp, height = sliderHeight),
        ) {
            LunarisFlashlightSlider(
                vertical = true,
                sliderStyle = LunarisQsSliderStyle.PILL_FLAT,
                modifier = Modifier.fillMaxSize(),
            )
        }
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

@Composable
private fun AddTileSheet(
    lists: GlassQsLists,
    currentTiles: Set<TileSpec>,
    onAdd: (TileSpec) -> Unit,
) {
    var choices by remember { mutableStateOf<List<GlassQsTileChoice>?>(null) }
    LaunchedEffect(lists) { choices = lists.tileChoices(currentTiles) }
    SheetTitle(null, stringResource(R.string.glass_qs_add_tile))
    val shown = choices?.filter { it.spec !in currentTiles } ?: return
    if (shown.isEmpty()) {
        GlassText(stringResource(R.string.glass_qs_add_tile_empty), 15f, FontWeight.Normal)
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        shown.chunked(CHOICES_PER_ROW).forEach { line ->
            Row(Modifier.fillMaxWidth()) {
                line.forEach { choice -> TileChoice(choice, onAdd, Modifier.weight(1f)) }
                repeat(CHOICES_PER_ROW - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TileChoice(choice: GlassQsTileChoice, onAdd: (TileSpec) -> Unit, modifier: Modifier) {
    Column(
        modifier
            .clip(RowShape)
            .clickable { onAdd(choice.spec) }
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = choice.label
            }
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(70.dp).background(LocalGlassQsLook.current.inset.brush, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            SystemUiIcon(icon = choice.icon, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(7.dp))
        GlassText(choice.label, 12.5f, FontWeight.Medium)
    }
}

private fun systemIcon(res: Int): IconModel = IconModel.Resource(res, null)

private const val CHOICES_PER_ROW = 3
private val SheetWidth = 340.dp
private val LowPanelHeight = 560.dp
private val SheetShape = RoundedCornerShape(46.dp)
private val RowShape = RoundedCornerShape(24.dp)
/** The wallpaper shows through the panel; text in a sheet needs a calmer ground. */
private val SheetColor = Color(0x4D06080C)
