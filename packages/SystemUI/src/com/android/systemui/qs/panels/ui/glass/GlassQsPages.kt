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

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.android.systemui.res.R
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The pages of the panel lie below each other, like in the Control Center of iOS: Favorites with
 * all the tiles, then Music and Connectivity. Moving the finger up past the end of a page shows the
 * next one; on the last page the same movement closes the panel.
 */
internal object GlassQsPages {
    const val FAVORITES = 0
    const val MUSIC = 1
    const val CONNECTIVITY = 2
    const val COUNT = 3

    /** Whether the shown panel has pages. Read by the shade, which must not take their swipes. */
    var active by mutableStateOf(false)
        internal set

    /** The page the panel is on or is going to. */
    var page by mutableIntStateOf(FAVORITES)
        internal set

    /** Whether a swipe up shows another page instead of closing the panel. */
    fun forward(): Boolean = page < COUNT - 1

    /** Whether a swipe down shows the page before instead of pulling the shade. */
    fun backward(): Boolean = page > FAVORITES
}

/** Moves between the pages. [position] goes from 0 to the last page. */
@Stable
internal class GlassQsPager(private val scope: CoroutineScope) {
    var position by mutableFloatStateOf(0f)
        private set

    var page by mutableIntStateOf(0)
        private set

    /** Whether two pages are seen, on the way from one to the other. */
    val isBetweenPages: Boolean
        get() = position != Math.round(position).toFloat()

    private var job: Job? = null

    /** [pages] is how far the finger moved, in pages. Up is positive. */
    fun drag(pages: Float) {
        job?.cancel()
        position =
            (position + pages).coerceIn(-RUBBER_BAND, GlassQsPages.COUNT - 1 + RUBBER_BAND)
    }

    /** [velocity] is in pages per second. */
    fun settle(target: Int, velocity: Float = 0f) {
        val page = target.coerceIn(0, GlassQsPages.COUNT - 1)
        this.page = page
        GlassQsPages.page = page
        job?.cancel()
        if (position == page.toFloat()) return
        job =
            scope.launch {
                animate(
                    initialValue = position,
                    targetValue = page.toFloat(),
                    initialVelocity = velocity,
                    animationSpec = spring(PAGE_DAMPING, PAGE_STIFFNESS),
                ) { value, _ ->
                    position = value
                }
            }
    }

    /** Where a swipe that let go at [velocity], in pixels per second, ends. */
    fun target(velocity: Float, fling: Float): Int {
        val moved = position - page
        return when {
            velocity < -fling -> page + 1
            velocity > fling -> page - 1
            moved > SWIPE_PART -> page + 1
            moved < -SWIPE_PART -> page - 1
            else -> page
        }.coerceIn(0, GlassQsPages.COUNT - 1)
    }

    fun reset() {
        job?.cancel()
        page = 0
        position = 0f
        GlassQsPages.page = 0
    }

    private companion object {
        const val RUBBER_BAND = 0.12f
        const val PAGE_DAMPING = 0.84f
        const val PAGE_STIFFNESS = 260f
        /** A slow swipe moves on once it went this part of a page. */
        const val SWIPE_PART = 0.1f
    }
}

/**
 * Takes the swipes that move between the pages. Favorites scrolls first: only what is left over at
 * its end moves the pages. Once the pages move, they take the whole swipe. A swipe down at the top
 * of Favorites is left to the panel, which pulls on it.
 *
 * Must be placed between the panel's own nested scroll and the scrolling of Favorites.
 */
@Composable
internal fun Modifier.glassPageScroll(pager: GlassQsPager, pageHeight: Int, enabled: Boolean): Modifier {
    val density = LocalDensity.current
    // A swipe moves the pages exactly as far as the finger: a page only travels PAGE_TRAVEL of its
    // height on screen (at most PageTravelMax), so the finger is measured against that, not against
    // the whole page. A short swipe is then enough, as on the iPhone.
    val travel =
        minOf(pageHeight.coerceAtLeast(1).toFloat(), with(density) { PageTravelMax.toPx() }) *
            PAGE_TRAVEL
    val fling = with(density) { PageFlingVelocity.toPx() }
    val connection =
        remember(pager, travel, fling, enabled) {
            object : NestedScrollConnection {
                private val moving: Boolean
                    get() = pager.position != 0f || pager.page != 0

                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (!enabled || source != NestedScrollSource.UserInput || !moving) {
                        return Offset.Zero
                    }
                    pager.drag(-available.y / travel)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // The finger moves up and Favorites is at its end.
                    if (!enabled || source != NestedScrollSource.UserInput || available.y >= 0f) {
                        return Offset.Zero
                    }
                    pager.drag(-available.y / travel)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (!enabled || !moving || pager.position == pager.page.toFloat()) {
                        return Velocity.Zero
                    }
                    pager.settle(pager.target(available.y, fling), -available.y / travel)
                    return available
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    // A quick flick up at the end of Favorites: what Favorites could not scroll
                    // moves on to the next page, so a light swipe is enough.
                    if (enabled && pager.page == 0 && pager.position == 0f && available.y < -fling) {
                        pager.settle(1, -available.y / travel)
                        return available
                    }
                    // A swipe that ended without a fling still has to come to rest on a page.
                    if (enabled && pager.position != pager.page.toFloat()) {
                        pager.settle(pager.target(available.y, fling), -available.y / travel)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }
    return nestedScroll(connection)
}

/**
 * One page. Pages leave upwards and come in from below, a little slower than the finger, and fade
 * on the way. The pages after the first stay at the top of the screen however far Favorites is
 * scrolled, by [scroll].
 *
 * A page that is not seen is moved far to the side, so that it takes no touches, and is hidden from
 * TalkBack. Pages after the first are only composed once [ready] or while seen.
 */
@Composable
internal fun GlassQsPageLayer(
    index: Int,
    pager: GlassQsPager,
    pageHeight: Dp,
    scroll: () -> Int,
    ready: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val shown by remember(pager, index) { derivedStateOf { abs(index - pager.position) < 1f } }
    Box(
        Modifier.fillMaxWidth()
            .height(pageHeight)
            .then(if (index == 0) Modifier else Modifier.offset { IntOffset(0, scroll()) })
            .graphicsLayer {
                val offset = index - pager.position
                if (abs(offset) >= 1f) {
                    alpha = 0f
                    translationX = size.width * AWAY
                } else {
                    val travel = size.height.coerceAtMost(PageTravelMax.toPx()) * PAGE_TRAVEL
                    translationY = offset * travel
                    alpha = 1f - abs(offset)
                    // Fading through a buffer as large as the screen costs a GPU pass per frame.
                    if (offset != 0f) compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            }
            .then(if (shown) Modifier else Modifier.clearAndSetSemantics {})
    ) {
        if (index == 0 || shown || ready) content()
    }
}

/**
 * The icons of the pages on the right edge. The open one is white and larger, the light follows
 * the finger from one to the next. A tap goes straight to that page.
 */
@Composable
internal fun GlassQsPageRail(pager: GlassQsPager, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(RailGap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RailIcons.forEachIndexed { index, (icon, name) ->
            val label = stringResource(name)
            Box(
                Modifier.size(RailTouch)
                    .clip(CircleShape)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .semantics { selected = pager.page == index },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = label,
                    tint = Color.White,
                    modifier =
                        Modifier.size(RailIcon).graphicsLayer {
                            val open = (1f - abs(index - pager.position)).coerceIn(0f, 1f)
                            val scale = 1f + RAIL_GROWTH * open
                            scaleX = scale
                            scaleY = scale
                            alpha = RAIL_DIM + (1f - RAIL_DIM) * open
                        },
                )
            }
        }
    }
}

/** How far a page moves while the next one takes its place, as a part of its height. */
private const val PAGE_TRAVEL = 0.55f
/** The first page can be much longer than the screen; it travels as far as one screen. */
private val PageTravelMax = 900.dp
/** How far a page that is not seen is moved to the side, in page widths. */
private const val AWAY = 4f
private const val RAIL_GROWTH = 0.3f
private const val RAIL_DIM = 0.45f
private val RailIcon = 17.dp
private val RailTouch = 30.dp
private val RailGap = 6.dp

/** Also used for the width of the rail. */
internal val GlassQsRailWidth = RailTouch

private val PageFlingVelocity = 250.dp

private val RailIcons: List<Pair<Int, Int>> =
    listOf(
        R.drawable.glass_qs_page_favorites to R.string.glass_qs_page_favorites,
        R.drawable.glass_qs_page_music to R.string.glass_qs_page_music,
        R.drawable.glass_qs_page_connectivity to R.string.glass_qs_page_connectivity,
    )
