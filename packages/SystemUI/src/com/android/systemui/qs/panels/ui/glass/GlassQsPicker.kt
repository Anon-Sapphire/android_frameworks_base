/*
 * Copyright (C) 2026 The Axion Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.qs.panels.ui.glass

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.res.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The list of tiles to add. It comes up from the bottom, so that the panel stays in view. */
@Stable
internal class GlassQsPickerState(private val scope: CoroutineScope) {
    /** It is on screen, or still on its way out. */
    var visible by mutableStateOf(false)
        private set

    var isOpen by mutableStateOf(false)
        private set

    /** The place in the first card that gets the tile, or null for the tiles below. */
    var slot by mutableStateOf<Int?>(null)
        private set

    private val position = Animatable(0f)
    private var job: Job? = null

    /** 0 is below the screen, 1 is in place. */
    val progress: Float
        get() = position.value

    fun open(place: Int?) {
        slot = place
        visible = true
        isOpen = true
        job?.cancel()
        job = scope.launch { position.animateTo(1f, spring(OPEN_DAMPING, OPEN_STIFFNESS)) }
    }

    /** @param velocity in heights per second, less than 0 on the way down */
    fun close(velocity: Float = 0f) {
        if (!isOpen) return
        isOpen = false
        job?.cancel()
        job =
            scope.launch {
                position.animateTo(0f, spring(1f, CLOSE_STIFFNESS, CLOSE_REST), velocity)
                visible = false
            }
    }

    fun drag(heights: Float) {
        if (!isOpen) return
        job?.cancel()
        job =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                position.snapTo((position.value + heights).coerceIn(0f, 1f))
            }
    }

    fun release(velocity: Float) {
        if (!isOpen) return
        if (velocity < -CLOSE_VELOCITY || position.value < CLOSE_BELOW) close(velocity)
        else open(slot)
    }

    private companion object {
        const val OPEN_DAMPING = 0.86f
        const val OPEN_STIFFNESS = 320f
        const val CLOSE_STIFFNESS = 320f
        const val CLOSE_REST = 0.004f
        const val CLOSE_VELOCITY = 1.4f
        const val CLOSE_BELOW = 0.7f
    }
}

/**
 * @param hidden the tiles that are already in their place
 * @param onAdd gets the tile and the place in the first card, or null for the tiles below
 */
@Composable
internal fun GlassQsPicker(
    state: GlassQsPickerState,
    lists: GlassQsLists,
    hidden: Set<String>,
    height: Dp,
    onAdd: (TileSpec, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.visible) return
    val view = LocalView.current
    var choices by remember { mutableStateOf<List<GlassQsTileChoice>?>(null) }
    var loadedWithout by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(lists, hidden) {
        // A tile that was taken out of the panel is not in the list yet.
        if (choices == null || !hidden.containsAll(loadedWithout)) {
            choices = lists.tileChoices(hidden)
            loadedWithout = hidden
        }
    }
    val groups =
        remember(choices, hidden) {
            choices?.filter { it.spec.spec !in hidden }?.groupBy { it.group }
        }
    val sheetHeight = remember { intArrayOf(1) }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        if (state.slot != null && state.isOpen) {
            // Only one tile fits there: the panel behind has nothing to do meanwhile.
            Spacer(
                Modifier.fillMaxSize()
                    .drawBehind {
                        drawRect(Color.Black, alpha = 0.3f * state.progress.coerceIn(0f, 1f))
                    }
                    .pointerInput(state) { detectTapGestures { state.close() } }
            )
        }
        Column(
            Modifier.widthIn(max = 560.dp)
                .fillMaxWidth()
                .height(height)
                .onSizeChanged { sheetHeight[0] = it.height.coerceAtLeast(1) }
                .graphicsLayer { translationY = size.height * (1f - state.progress) }
                .drawBehind {
                    // The spring swings a little above its place.
                    drawRect(
                        PickerColor,
                        topLeft = Offset(0f, size.height),
                        size = Size(size.width, 40.dp.toPx()),
                    )
                }
                .background(PickerColor, PickerShape)
                .clip(PickerShape)
                // Scrolling the list must not close the shade.
                .pointerInput(view) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                .pointerInput(Unit) { detectTapGestures {} }
        ) {
            PickerHeader(state, sheetHeight)
            if (groups != null) {
                if (groups.isEmpty()) {
                    GlassText(
                        stringResource(R.string.glass_qs_add_tile_empty),
                        15f,
                        FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                        alpha = 0.75f,
                    )
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(CHOICES_PER_ROW),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    groups.forEach { (group, tiles) ->
                        item(
                            key = "group:$group",
                            span = { GridItemSpan(maxLineSpan) },
                            contentType = "group",
                        ) {
                            GlassText(
                                group,
                                13.5f,
                                FontWeight.Medium,
                                modifier =
                                    Modifier.animateItem()
                                        .padding(start = 10.dp, top = 10.dp)
                                        .semantics { heading() },
                                alpha = 0.6f,
                            )
                        }
                        items(tiles, key = { it.spec.spec }, contentType = { "tile" }) { choice ->
                            TileChoice(
                                choice = choice,
                                onChoose = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onAdd(choice.spec, state.slot)
                                },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Can be dragged down to close the list. */
@Composable
private fun PickerHeader(state: GlassQsPickerState, sheetHeight: IntArray) {
    Column(
        Modifier.fillMaxWidth()
            .draggable(
                state = rememberDraggableState { delta -> state.drag(-delta / sheetHeight[0]) },
                orientation = Orientation.Vertical,
                onDragStopped = { velocity -> state.release(-velocity / sheetHeight[0]) },
            )
            .padding(horizontal = 22.dp)
    ) {
        Spacer(
            Modifier.align(Alignment.CenterHorizontally)
                .padding(top = 9.dp)
                .size(width = 36.dp, height = 4.dp)
                .background(Color.White.copy(alpha = 0.35f), CircleShape)
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassText(
                stringResource(R.string.glass_qs_add_tile),
                19f,
                FontWeight.SemiBold,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Box(
                Modifier.height(34.dp)
                    .background(Color.White.copy(alpha = 0.14f), CircleShape)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { state.close() }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassText(stringResource(R.string.glass_qs_edit_done), 14f, FontWeight.SemiBold)
            }
        }
    }
}

/** Every name gets two lines, so that the rows stay in line. */
@Composable
private fun TileChoice(choice: GlassQsTileChoice, onChoose: () -> Unit, modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(ChoiceShape)
            .clickable(onClick = onChoose)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = choice.label
                onClick {
                    onChoose()
                    true
                }
            }
            .padding(horizontal = 3.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp)) {
            Box(
                Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.13f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                SystemUiIcon(
                    icon = choice.icon,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
            Box(
                Modifier.align(Alignment.TopEnd).size(19.dp).background(glassAccent(), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Text(
            text = choice.label,
            color = Color.White,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

private const val CHOICES_PER_ROW = 4
private val PickerShape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)
private val ChoiceShape = RoundedCornerShape(20.dp)
/** The panel stays sharp behind it, so this one is not see-through. */
private val PickerColor = Color(0xF71C1F26)
