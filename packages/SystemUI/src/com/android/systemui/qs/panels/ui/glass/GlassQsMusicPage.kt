/*
 * Copyright (C) 2026 The AxionOS Project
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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.compose.animation.Expandable
import com.android.compose.animation.rememberExpandableController
import com.android.systemui.media.remedia.shared.model.MediaSessionState
import com.android.systemui.qs.panels.shared.model.AxMediaSurface
import com.android.systemui.qs.panels.ui.media.playPauseDescription
import com.android.systemui.qs.panels.ui.viewmodel.AxMediaViewModel
import com.android.systemui.res.R

/**
 * The second page: the music that plays, large. Its cover, title and artist, where it plays, how far
 * the song is, and the three buttons. A tap on the card opens the app.
 *
 * @param visible whether the page is seen, so that the progress of the song is read
 */
@Composable
internal fun GlassQsMusicPage(
    viewModel: AxMediaViewModel,
    grid: GlassQsGrid,
    motion: GlassQsMotion,
    visible: () -> Boolean,
    onOpenOutputs: () -> Unit,
) {
    val session = viewModel.currentSession(AxMediaSurface.CONTROL)
    LaunchedEffect(viewModel, session?.key) { viewModel.synchronizeSession(session?.key) }
    val scale = grid.scale
    val place = grid.musicCard
    Expandable(
        controller = rememberExpandableController(color = { Color.Transparent }, shape = GlassShape),
        modifier = Modifier.glassCell(grid, motion, place, onScreen = visible),
        useModifierBasedImplementation = true,
        defaultMinSize = false,
    ) { expandable ->
        Column(
            Modifier.fillMaxSize()
                .glassSurface()
                .clip(GlassShape)
                .clickable {
                    if (session != null) viewModel.openSession(session, expandable)
                    else viewModel.openLastMediaApp(expandable)
                }
                .padding(22.dp * scale),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            MediaCover(session, grid.length(place.columns) * COVER_PART, CoverShape)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    GlassText(
                        session?.title ?: stringResource(R.string.glass_qs_not_playing),
                        21f * scale,
                        FontWeight.SemiBold,
                    )
                    val artist = session?.subtitle
                    if (!artist.isNullOrEmpty()) {
                        GlassText(artist, 16f * scale, FontWeight.Normal, alpha = 0.6f)
                    }
                }
                if (session != null) {
                    Spacer(Modifier.width(10.dp * scale))
                    MediaOutputButton(session, onOpenOutputs, size = 38.dp * scale)
                }
            }
            SongProgress(
                progress = {
                    if (session != null && visible()) viewModel.progress(session) else 0f
                },
                modifier = Modifier.fillMaxWidth().height(14.dp * scale),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp * scale),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MediaButton(
                    R.drawable.ax_qs_media_rewind,
                    Alignment.Center,
                    stringResource(R.string.controls_media_button_prev),
                    session?.leftAction,
                    viewModel,
                    scale * BUTTON_GROWTH,
                )
                MediaButton(
                    if (session?.state == MediaSessionState.Playing) R.drawable.ax_qs_media_pause
                    else R.drawable.ax_qs_media_play,
                    Alignment.Center,
                    stringResource(playPauseDescription(session)),
                    session?.playPauseAction,
                    viewModel,
                    scale * BUTTON_GROWTH,
                    iconScale = PLAY_GROWTH,
                )
                MediaButton(
                    R.drawable.ax_qs_media_forward,
                    Alignment.Center,
                    stringResource(R.string.controls_media_button_next),
                    session?.rightAction,
                    viewModel,
                    scale * BUTTON_GROWTH,
                )
            }
        }
    }
}

/** A thin line that fills with the song. Only this is redrawn as the song goes on. */
@Composable
private fun SongProgress(progress: () -> Float, modifier: Modifier) {
    Box(modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(5.dp)) {
            val radius = CornerRadius(size.height / 2f)
            drawRoundRect(Color.White, size = size, cornerRadius = radius, alpha = 0.3f)
            val played = progress().coerceIn(0f, 1f)
            if (played > 0f) {
                drawRoundRect(
                    Color.White,
                    topLeft = Offset.Zero,
                    size = Size(size.width * played, size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

/** The cover takes this part of the width of the card. */
private const val COVER_PART = 0.72f
private const val BUTTON_GROWTH = 1.5f
private const val PLAY_GROWTH = 1.3f
private val CoverShape = RoundedCornerShape(22.dp)
