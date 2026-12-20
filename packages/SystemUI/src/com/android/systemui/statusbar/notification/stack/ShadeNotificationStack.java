/*
 * Copyright (C) 2026 AxionOS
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

package com.android.systemui.statusbar.notification.stack;

import android.content.Context;
import android.util.MathUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;

import com.android.systemui.scene.shared.flag.SceneContainerFlag;
import com.android.systemui.statusbar.notification.SourceType;
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow;
import com.android.systemui.statusbar.notification.row.ExpandableView;

import java.util.List;

/**
 * Tucks the notifications that do not fit in the open shade behind the last one that does, so the
 * bottom of the list looks like a deck of cards instead of being cut off by the shelf.
 *
 * <p>Every value is a continuous function of the scroll position: a card that reaches the bottom
 * stops there while the card before it slides over it, and the cards after it move one step
 * deeper. No animator is involved, the deck simply follows the finger.
 */
class ShadeNotificationStack {

    private static final SourceType SHADE_STACK = SourceType.from("ShadeNotificationStack");

    /** Number of card edges that stay fully visible below the front card. */
    private static final int VISIBLE_EDGES = 2;
    /** How far each edge sticks out below the card in front of it. */
    private static final float PEEK_DP = 13f;
    private static final float SCALE_STEP = 0.05f;
    private static final float ALPHA_STEP = 0.1f;
    /** Only used for the drawing order, too small to cast a visible shadow. */
    private static final float Z_STEP = 0.1f;

    private final ViewGroup mHostView;
    private float mPeek;
    private float mBottomInset;
    private boolean mEnabled;
    private boolean mActive;
    private boolean mRoundnessApplied;

    ShadeNotificationStack(ViewGroup hostView) {
        mHostView = hostView;
    }

    void updateResources(Context context) {
        mPeek = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, PEEK_DP,
                context.getResources().getDisplayMetrics());
    }

    void setEnabled(boolean enabled) {
        mEnabled = enabled;
    }

    /** Room at the bottom of the shade that the deck leaves free, in pixels. */
    void setBottomInset(float inset) {
        mBottomInset = inset;
    }

    boolean isEnabled() {
        return mEnabled;
    }

    /** Whether the deck replaces the shelf in the current layout pass. */
    boolean isActive() {
        return mActive;
    }

    /** Must be called at the start of every layout pass. */
    void updateActive(AmbientState ambientState) {
        mActive = mEnabled
                && ambientState.isShadeExpanded()
                && !ambientState.isOnKeyguard()
                && !ambientState.isPulsing()
                && ambientState.getDozeAmount() == 0f;
        if (!mActive && mRoundnessApplied) {
            resetRoundness();
        }
    }

    /**
     * Moves the overflowing rows into the deck. Expects the view states to hold the natural,
     * unclamped positions.
     */
    void apply(List<ExpandableView> children, AmbientState ambientState) {
        if (!mActive) {
            return;
        }
        final float stackTop = SceneContainerFlag.isEnabled()
                ? ambientState.getStackTop() : ambientState.getStackY();
        final float stackBottom = stackTop
                + Math.max(0f, ambientState.getInterpolatedStackHeight() - mBottomInset);
        // While the shade is opening everything is squished, so is the deck.
        final float peek = ambientState.isMiuiShadeAnimationEnabled() ? mPeek
                : mPeek * MathUtils.constrain(ambientState.getExpansionFraction(), 0f, 1f);

        float contentBottom = stackTop;
        for (int i = 0; i < children.size(); i++) {
            if (canStack(children.get(i), ambientState)) {
                ExpandableViewState state = children.get(i).getViewState();
                contentBottom = Math.max(contentBottom, state.getYTranslation() + state.height);
            }
        }
        // Room for the edges. It shrinks to nothing at the end of the list, where the last card
        // has to end up at its natural position.
        final float reserved =
                MathUtils.constrain(contentBottom - stackBottom, 0f, peek * VISIBLE_EDGES);
        final float frontBottom = stackBottom - reserved;

        float previousDepth = 0f;
        int stackedCount = 0;
        ExpandableNotificationRow previousRow = null;
        for (int i = 0; i < children.size(); i++) {
            ExpandableView child = children.get(i);
            ExpandableViewState state = child.getViewState();

            if (!canStack(child, ambientState)) {
                if (child instanceof SectionHeaderView) {
                    applyToHeader(child, state, children, i, ambientState, frontBottom,
                            previousDepth);
                }
                continue;
            }

            final ExpandableNotificationRow row = (ExpandableNotificationRow) child;
            // Tall cards keep their header on screen, the rest of them is clipped at the bottom.
            final float cardHeight = getCardHeight(row, state);
            final float pinnedTop = frontBottom - cardHeight;
            final float overflow = state.getYTranslation() - pinnedTop;

            float depth = 0f;
            if (reserved > 0f && cardHeight > 0f && overflow > 0f) {
                depth = previousDepth > 0f
                        ? previousDepth + 1f
                        : Math.min(1f, overflow / cardHeight);
                applyToCard(state, depth, pinnedTop, cardHeight, frontBottom, stackBottom, peek,
                        ++stackedCount);
            }

            // The card in front rounds its bottom corners together with the one behind it.
            if (previousRow != null) {
                requestBottomRoundness(previousRow, Math.max(previousDepth, depth));
            }
            previousRow = row;
            previousDepth = depth;
        }
        if (previousRow != null) {
            requestBottomRoundness(previousRow, previousDepth);
        }
        mRoundnessApplied = true;
    }

    private void applyToCard(ExpandableViewState state, float depth, float pinnedTop,
            float cardHeight, float frontBottom, float stackBottom, float peek, int order) {
        final float naturalBottom = state.getYTranslation() + state.height;
        final float edge = peek * Math.min(depth, VISIBLE_EDGES);

        state.setYTranslation(Math.min(state.getYTranslation(), pinnedTop + edge));
        state.setZTranslation(state.getZTranslation() - Z_STEP * order);
        state.setScaleX(1f - SCALE_STEP * Math.min(depth, VISIBLE_EDGES + 1));
        state.shadeStackScaleApplied = true;
        state.shadeStackDepth = depth;
        if (state.height > cardHeight) {
            state.shadeStackClipEnd = MathUtils.lerp(Math.min(naturalBottom, stackBottom),
                    frontBottom + edge, Math.min(depth, 1f));
        }

        final float fadeOut = 1f - MathUtils.constrain(depth - VISIBLE_EDGES, 0f, 1f);
        final float dim = 1f - ALPHA_STEP * Math.min(depth, VISIBLE_EDGES);
        state.setAlpha(state.getAlpha() * dim * fadeOut);

        // A tucked card has not been seen by the user.
        state.headsUpIsVisible = false;
        if (fadeOut == 0f) {
            state.hidden = true;
            state.location = ExpandableViewState.LOCATION_BOTTOM_STACK_HIDDEN;
        } else if (depth >= 1f) {
            state.location = ExpandableViewState.LOCATION_BOTTOM_STACK_PEEKING;
        }
    }

    /** Fades a section header out before the first card of its section slides over it. */
    private void applyToHeader(ExpandableView header, ExpandableViewState state,
            List<ExpandableView> children, int index, AmbientState ambientState,
            float frontBottom, float previousDepth) {
        if (previousDepth > 0f) {
            state.setAlpha(0f);
            state.hidden = true;
            return;
        }
        float limit = frontBottom;
        for (int i = index + 1; i < children.size(); i++) {
            ExpandableView next = children.get(i);
            if (canStack(next, ambientState)) {
                limit -= getCardHeight((ExpandableNotificationRow) next, next.getViewState());
                break;
            }
        }
        final float height = Math.max(1f, state.height);
        final float overlap = state.getYTranslation() + height - limit;
        final float alpha = 1f - MathUtils.constrain(overlap / height, 0f, 1f);
        state.setAlpha(state.getAlpha() * alpha);
        if (alpha == 0f) {
            state.hidden = true;
        }
    }

    private static float getCardHeight(ExpandableNotificationRow row, ExpandableViewState state) {
        return Math.min(state.height, row.getMinHeight());
    }

    private static boolean canStack(ExpandableView view, AmbientState ambientState) {
        return view instanceof ExpandableNotificationRow
                && !view.isPinned()
                && !view.isHeadsUpAnimatingAway()
                && !view.isExpandAnimationRunning()
                && !view.hasExpandingChild()
                && view != ambientState.getTrackedHeadsUpRow();
    }

    private static void requestBottomRoundness(ExpandableNotificationRow row, float value) {
        row.requestBottomRoundness(MathUtils.constrain(value, 0f, 1f), SHADE_STACK,
                /* animate = */ false);
        if (value > 0f) {
            row.addOnDetachResetRoundness(SHADE_STACK);
        }
    }

    private void resetRoundness() {
        mRoundnessApplied = false;
        for (int i = 0; i < mHostView.getChildCount(); i++) {
            View child = mHostView.getChildAt(i);
            if (child instanceof ExpandableNotificationRow row) {
                row.requestRoundnessReset(SHADE_STACK, /* animate = */ false);
            }
        }
    }
}
