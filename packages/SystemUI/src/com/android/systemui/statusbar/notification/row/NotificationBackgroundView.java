/*
 * Copyright (C) 2014 The Android Open Source Project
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
 * limitations under the License
 */

package com.android.systemui.statusbar.notification.row;

import static com.android.systemui.Flags.notificationRowTransparency;
import static com.android.systemui.util.ColorUtilKt.hexColorString;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.axion.blur.BlurEngine;
import com.android.internal.graphics.drawable.AxBlurRimPainter;
import com.android.internal.util.ContrastColorUtil;
import com.android.systemui.Dumpable;
import com.android.systemui.axion.blurrim.GlassStyle;
import com.android.systemui.common.shared.colors.SurfaceEffectColors;
import com.android.systemui.qs.panels.shared.model.LunarisQsRimSettings;
import com.android.systemui.qs.panels.ui.compose.LunarisQsRimPainter;
import com.android.systemui.qs.panels.ui.compose.LunarisQsTileBackgroundGradient;
import com.android.systemui.res.R;
import com.android.systemui.statusbar.notification.shared.NotificationAddXOnHoverToDismiss;
import com.android.systemui.util.DrawableDumpKt;

import java.io.PrintWriter;
import java.util.Arrays;

/**
 * A view that can be used for both the dimmed and normal background of an notification.
 */
public class NotificationBackgroundView extends View implements Dumpable,
        ExpandableNotificationRow.DismissButtonTargetVisibilityListener {

    /** How much narrower each card of a collapsed group is than the one in front of it. */
    private static final float GROUP_EDGE_INSET_DP = 13f;
    private static final int GROUP_EDGE_ALPHA = 0x38;

    private final BlurEngine mAxBlur;
    private final NotificationRim mRim;
    private final NotificationCard mCard;
    private final NotificationLens mLens;
    private final Paint mGroupEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mGroupEdgeCount;
    private int mGroupEdgeHeight;
    private boolean mCardReplacedBlur;
    private float mTransientBlurFraction = 1f;
    private final Rect mBackgroundBounds = new Rect();
    private final boolean mDontModifyCorners;
    private Drawable mBackground;
    /** Layer 0 of {@link #mBackground}, the plain fill the tile gradient can stand in for. */
    @Nullable private GradientDrawable mSolidFill;
    /** Lunaris Modular QS tile background gradient of this row, or null. Never carries a rim. */
    @Nullable private LunarisQsTileBackgroundGradient mTileGradient;
    @Nullable private NotificationTileGradientDrawable mGradientFill;
    private int mClipTopAmount;
    private int mTopOverlap;
    private int mBottomOverlap;
    private int mClipBottomAmount;
    private int mTintColor;
    @Nullable private Integer mRippleColor;
    private final float[] mCornerRadii = new float[8];
    private final float[] mFocusOverlayCornerRadii = new float[8];
    private float mFocusOverlayStroke = 0;
    private boolean mBottomIsRounded;
    private boolean mBottomAmountClips = true;
    private int mActualHeight = -1;
    private int mActualWidth = -1;
    private boolean mExpandAnimationRunning;
    private int mExpandAnimationWidth = -1;
    private int mExpandAnimationHeight = -1;
    private int mDrawableAlpha = 255;
    private final ColorStateList mLightColoredStatefulColors;
    private final ColorStateList mDarkColoredStatefulColors;
    private int mNormalColor;
    private final int convexR = 9;
    private final int concaveR = 22;
    private boolean mAxBlurEnabled;
    /** Lunaris per-row blur, non-null while this row is drawn by {@link #drawLunaris}. */
    @Nullable private LunarisNotifEffects.RowBlur mLunarisBlur;
    /** Rim of the System blur page, drawn instead of the other rims while it is on. */
    @Nullable private AxBlurRimPainter mGlassRim;
    @Nullable private Paint mGlassFillPaint;
    @Nullable private Path mGlassFillPath;
    @Nullable private LunarisQsRimPainter mLunarisRim;
    private int mLunarisRimGeneration = -1;
    private final float[] mLunarisRimRadii = new float[8];
    /** Base fill colour before a translucent Lunaris row colour replaced it. */
    @Nullable private ColorStateList mLunarisOriginalFill;
    private boolean mLunarisFillReplaced;
    private float mBlurFadeTop = 0f;
    private float mBlurFadeBottom = 1f;

    // True only if the dismiss button is visible.
    private boolean mDrawDismissButtonCutout = false;

    public NotificationBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mAxBlur = new BlurEngine(this);
        mRim = NotificationRim.getInstance(context);
        mCard = new NotificationCard(this);
        mLens = new NotificationLens(this);
        mAxBlur.setOverlayColor(SurfaceEffectColors.surfaceEffect1(getContext()));
        mDontModifyCorners = getResources().getBoolean(R.bool.config_clipNotificationsToOutline);
        mLightColoredStatefulColors = getResources().getColorStateList(
                R.color.notification_state_color_light);
        mDarkColoredStatefulColors = getResources().getColorStateList(
                R.color.notification_state_color_dark);
        if (notificationRowTransparency()) {
            mNormalColor = SurfaceEffectColors.surfaceEffect1(getContext());
        } else  {
            mNormalColor = mContext.getColor(
                    com.android.internal.R.color.materialColorSurfaceBright);
        }
        mFocusOverlayStroke = getResources().getDimension(R.dimen.notification_focus_stroke_width);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mRim.addView(this);
        mCard.onAttached();
        mLens.onAttached();
        updateAxBlurOverlayColor();
        LunarisNotifEffects.onAttached(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mRim.removeView(this);
        mCard.onDetached();
        mLens.onDetached();
        LunarisNotifEffects.onDetached(this);
        releaseLunarisBlur();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        mAxBlur.onVisibilityAggregated(isVisible);
        mLens.onVisibilityAggregated(isVisible);
        if (!isVisible) {
            releaseLunarisBlur();
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateAxBlurOverlayColor();
        LunarisNotifEffects.updateTint(getContext());
    }

    @Override
    public void onTargetVisibilityChanged(boolean targetVisible) {
        if (NotificationAddXOnHoverToDismiss.isUnexpectedlyInLegacyMode()) {
            return;
        }

        if (mDrawDismissButtonCutout != targetVisible) {
            mDrawDismissButtonCutout = targetVisible;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (drawLunaris(canvas)) {
            return;
        }
        float clipTop = Math.max(mClipTopAmount, mTopOverlap);
        int clipBottomAmount = Math.max(mClipBottomAmount, mBottomOverlap);
        if (clipTop + clipBottomAmount < getActualHeight() || mExpandAnimationRunning) {
            canvas.save();
            if (!mExpandAnimationRunning) {
                canvas.clipRect(0, clipTop, getWidth(),
                        getActualHeight() - clipBottomAmount);
            }

            if (!NotificationAddXOnHoverToDismiss.isEnabled()) {
                draw(canvas, mBackground);
                canvas.restore();
                return;
            }

            Rect backgroundBounds = null;
            if (mBackground != null || mDrawDismissButtonCutout) {
                backgroundBounds = calculateBackgroundBounds();
            }

            if (mDrawDismissButtonCutout) {
                canvas.clipPath(calculateDismissButtonCutoutPath(backgroundBounds));
            }

            if (mBackground != null) {
                drawGroupEdges(canvas, backgroundBounds);
                if (!drawCard(canvas, backgroundBounds)) {
                    boolean drewAxBlur = drawAxBlurBackground(canvas, backgroundBounds);
                    if (shouldDrawFallbackBackground(drewAxBlur)) {
                        mBackground.setBounds(backgroundBounds);
                        mBackground.draw(canvas);
                    }
                    drawRim(canvas, backgroundBounds);
                }
            }

            canvas.restore();
        }
    }

    /**
     * Lunaris NotificationBackgroundView.onDraw (legacy path) + draw(canvas, drawable) for the
     * rows that use the Lunaris blur. Returns true when this row was drawn here.
     */
    private boolean drawLunaris(Canvas canvas) {
        final ExpandableNotificationRow row = getParent() instanceof ExpandableNotificationRow r
                ? r : null;
        if (row == null || !LunarisNotifEffects.shouldUseBlur(row, this)) {
            releaseLunarisBlur();
            return false;
        }
        LunarisNotifEffects.RowBlur blur = mLunarisBlur;
        if (blur == null) {
            blur = new LunarisNotifEffects.RowBlur(this);
            mLunarisBlur = blur;
            LunarisNotifEffects.onBlurStarted(this);
        }
        blur.observe(this);
        if (!blur.takenOver) {
            // Axion's own blur for this row is not drawn any more.
            blur.takenOver = true;
            mAxBlur.clear();
        }

        final int clipTop = Math.max(mClipTopAmount, mTopOverlap);
        final int clipBottomAmount = Math.max(mClipBottomAmount, mBottomOverlap);
        final int actualHeight = getActualHeight();
        final boolean expand = mExpandAnimationRunning;
        if (!(clipTop + clipBottomAmount < actualHeight || expand)) {
            return true;
        }
        final int save = canvas.save();
        try {
            if (!expand) {
                canvas.clipRect(0, clipTop, getWidth(), actualHeight - clipBottomAmount);
            }
            final Drawable drawable = mBackground;
            if (drawable != null) {
                int bottom = actualHeight;
                if (mBottomIsRounded && mBottomAmountClips && !expand) {
                    bottom -= clipBottomAmount;
                }
                final boolean alignedToRight = getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                final int width = getWidth();
                final int actualWidth = getActualWidth();
                int left = alignedToRight ? width - actualWidth : 0;
                int right = alignedToRight ? width : actualWidth;
                if (expand) {
                    left = (int) ((width - actualWidth) / 2.0f);
                    right = left + actualWidth;
                }
                mBackgroundBounds.set(left, 0, right, bottom);
                // Lunaris transient blur fraction, times the swipe fraction: the blur cross-fades
                // into the 0.72x fallback fill while the row is swiped, and at 0 the blur drawable
                // is not drawn at all (no blur region follows the moving row).
                final float swipe = LunarisNotifEffects.swipeFraction(row, this);
                blur.drawnSwipe = swipe;
                final float global = row.isOnKeyguard()
                        ? LunarisNotifEffects.globalFraction() : 1f;
                final float transientFraction = mTransientBlurFraction * swipe * global;
                final boolean drewBlur = drawLunarisBlurBackground(blur, canvas, drawable,
                        mBackgroundBounds, transientFraction);
                if (!drewBlur && !LunarisNotifEffects.isCrossWindowBlurActive()) {
                    drawable.setBounds(left, 0, right, bottom);
                    drawable.draw(canvas);
                } else if (transientFraction < 1f) {
                    final int savedAlpha = drawable.getAlpha();
                    final int fallbackAlpha =
                            Math.round(savedAlpha * (1f - transientFraction) * 0.72f);
                    if (fallbackAlpha > 0) {
                        final int fill = LunarisNotifEffects.glassFill(this);
                        if (fill != 0) {
                            drawGlassFill(canvas, mBackgroundBounds, fill, fallbackAlpha);
                        } else {
                            drawable.setBounds(left, 0, right, bottom);
                            drawable.setAlpha(fallbackAlpha);
                            drawable.draw(canvas);
                            drawable.setAlpha(savedAlpha);
                        }
                    }
                }
                final float density = getResources().getDisplayMetrics().density;
                if (GlassStyle.hasRim(getContext())) {
                    if (mGlassRim == null) mGlassRim = new AxBlurRimPainter();
                    GlassStyle.drawRim(getContext(), mGlassRim, canvas, density,
                            mBackgroundBounds.left, mBackgroundBounds.top,
                            mBackgroundBounds.right, mBackgroundBounds.bottom, mCornerRadii,
                            drawable.getAlpha());
                } else {
                    drawLunarisRim(canvas, mBackgroundBounds);
                    mRim.drawOutline(canvas, mBackgroundBounds, mCornerRadii, density);
                }
            }
        } finally {
            canvas.restoreToCount(save);
        }
        return true;
    }

    /** The colour of the glass while the blur is faded out. */
    private void drawGlassFill(Canvas canvas, Rect bounds, int color, int alpha) {
        if (mGlassFillPaint == null) {
            mGlassFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mGlassFillPath = new Path();
        }
        mGlassFillPath.rewind();
        mGlassFillPath.addRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom,
                mCornerRadii, Path.Direction.CW);
        mGlassFillPaint.setColor(color);
        mGlassFillPaint.setAlpha(alpha);
        canvas.drawPath(mGlassFillPath, mGlassFillPaint);
    }

    /** Lunaris NotificationBackgroundView.drawAxBlurBackground. */
    private boolean drawLunarisBlurBackground(LunarisNotifEffects.RowBlur blur, Canvas canvas,
            Drawable background, Rect bounds, float transientFraction) {
        if (!(background instanceof LayerDrawable) || bounds.isEmpty()) {
            return false;
        }
        final int baseAlpha = background.getAlpha();
        final int effectiveAlpha = transientFraction < 1f
                ? Math.round(baseAlpha * transientFraction) : baseAlpha;
        if (transientFraction < 1f && effectiveAlpha <= 1) {
            blur.clear();
            return false;
        }
        background.setBounds(bounds);
        if (!LunarisNotifEffects.isCrossWindowBlurActive()) {
            return false;
        }
        return blur.draw(canvas, bounds.left, bounds.top, bounds.right, bounds.bottom,
                mCornerRadii, LunarisNotifEffects.overlayColor(this), effectiveAlpha,
                getParent() instanceof ExpandableNotificationRow row && row.isOnKeyguard());
    }

    /** Gives the row back to the Axion blur. */
    private void releaseLunarisBlur() {
        final LunarisNotifEffects.RowBlur blur = mLunarisBlur;
        if (blur == null) {
            return;
        }
        mLunarisBlur = null;
        LunarisNotifEffects.onBlurReleased(this);
        blur.release();
        if (blur.takenOver) {
            invalidate();
        }
    }

    private Path calculateDismissButtonCutoutPath(Rect backgroundBounds) {
        // TODO(b/365585705): Adapt to RTL after the UX design is finalized.

        NotificationAddXOnHoverToDismiss.isUnexpectedlyInLegacyMode();

        Path path = new Path();

        final int left = backgroundBounds.left;
        final int right = backgroundBounds.right;
        final int top = backgroundBounds.top;
        final int bottom = backgroundBounds.bottom;

        // Generate the path clockwise from the left-top corner.
        path.moveTo(left, top);
        path.lineTo(right - 2 * convexR - concaveR, top);
        path.quadTo(right - convexR - concaveR, top, right - convexR - concaveR,
                top + convexR);
        path.quadTo(right - convexR - concaveR, top + convexR + concaveR, right - convexR,
                top + convexR + concaveR);
        path.quadTo(right, top + convexR + concaveR, right, top + 2 * convexR + concaveR);
        path.lineTo(right, bottom);
        path.lineTo(left, bottom);
        path.lineTo(left, top);

        return path;
    }

    private Rect calculateBackgroundBounds() {
        NotificationAddXOnHoverToDismiss.isUnexpectedlyInLegacyMode();

        int top = 0;
        int bottom = getActualHeight();
        final int edges = getGroupEdgesHeight();
        if (mBottomIsRounded
                && mBottomAmountClips
                && !mExpandAnimationRunning) {
            bottom -= Math.max(edges, Math.max(mClipBottomAmount, mBottomOverlap));
        } else {
            bottom -= edges;
        }
        final boolean alignedToRight = isAlignedToRight();
        final int width = getWidth();
        final int actualWidth = getActualWidth();

        int left = alignedToRight ? width - actualWidth : 0;
        int right = alignedToRight ? width : actualWidth;

        if (mExpandAnimationRunning) {
            // Horizontally center this background view inside of the container
            left = (int) ((width - actualWidth) / 2.0f);
            right = (int) (left + actualWidth);
        }

        return new Rect(left, top, right, bottom);
    }

    /**
     * @return Whether the background view should be right-aligned. This only matters if the
     * actualWidth is different than the full (measured) width. In other words, this is used to
     * define the short-shelf alignment.
     */
    protected boolean isAlignedToRight() {
        return isLayoutRtl();
    }

    private void draw(Canvas canvas, Drawable drawable) {
        NotificationAddXOnHoverToDismiss.assertInLegacyMode();

        if (drawable != null) {
            int top = 0;
            int bottom = getActualHeight();
            final int edges = getGroupEdgesHeight();
            if (mBottomIsRounded
                    && mBottomAmountClips
                    && !mExpandAnimationRunning) {
                bottom -= Math.max(edges, Math.max(mClipBottomAmount, mBottomOverlap));
            } else {
                bottom -= edges;
            }

            final boolean alignedToRight = isAlignedToRight();
            final int width = getWidth();
            final int actualWidth = getActualWidth();

            int left = alignedToRight ? width - actualWidth : 0;
            int right = alignedToRight ? width : actualWidth;

            if (mExpandAnimationRunning) {
                // Horizontally center this background view inside of the container
                left = (int) ((width - actualWidth) / 2.0f);
                right = (int) (left + actualWidth);
            }
            mBackgroundBounds.set(left, top, right, bottom);
            drawGroupEdges(canvas, mBackgroundBounds);
            if (drawCard(canvas, mBackgroundBounds)) {
                return;
            }
            boolean drewAxBlur = drawAxBlurBackground(canvas, mBackgroundBounds);
            if (shouldDrawFallbackBackground(drewAxBlur)) {
                drawable.setBounds(left, top, right, bottom);
                drawable.draw(canvas);
            } else if (mTransientBlurFraction < 1f && mAxBlurEnabled) {
                int savedAlpha = drawable.getAlpha();
                int fallbackAlpha = Math.round(savedAlpha * (1f - mTransientBlurFraction) * 0.72f);
                if (fallbackAlpha > 0) {
                    drawable.setBounds(left, top, right, bottom);
                    drawable.setAlpha(fallbackAlpha);
                    drawable.draw(canvas);
                    drawable.setAlpha(savedAlpha);
                }
            }
            drawRim(canvas, mBackgroundBounds);
        }
    }

    private boolean drawCard(Canvas canvas, Rect bounds) {
        final int alpha = Math.round(mBackground.getAlpha() * mTransientBlurFraction);
        if (!mCard.draw(canvas, bounds, mCornerRadii[0], mCornerRadii[4], alpha)
                && !mLens.draw(canvas, bounds, mCornerRadii[0], mCornerRadii[4], alpha)) {
            mCardReplacedBlur = false;
            return false;
        }
        if (mAxBlurEnabled && !mCardReplacedBlur) {
            // The live blur would go on behind the card.
            mCardReplacedBlur = true;
            mAxBlur.clear();
        }
        return true;
    }

    boolean isCardShown() {
        return mCard.isShown();
    }

    /** See {@link NotificationCard#setState}. */
    void setCardState(boolean allowed, boolean onKeyguard) {
        mCard.setState(allowed, onKeyguard);
        mLens.setState(allowed, onKeyguard);
    }

    /**
     * Shows the edges of more cards below this one, within the height of this view.
     *
     * @param count how many, 0 for none
     * @param height how far each of them sticks out, in pixels
     */
    void setGroupEdges(int count, int height) {
        if (mGroupEdgeCount == count && mGroupEdgeHeight == height) {
            return;
        }
        mGroupEdgeCount = count;
        mGroupEdgeHeight = height;
        invalidate();
    }

    private int getGroupEdgesHeight() {
        return mExpandAnimationRunning || !mCard.isActive()
                ? 0 : mGroupEdgeCount * mGroupEdgeHeight;
    }

    private void drawGroupEdges(Canvas canvas, Rect card) {
        if (getGroupEdgesHeight() <= 0 || card.isEmpty()) {
            return;
        }
        final float inset = GROUP_EDGE_INSET_DP * getResources().getDisplayMetrics().density;
        final float radius = Math.min(mCornerRadii[4], card.height() / 2f);
        for (int i = 1; i <= mGroupEdgeCount; i++) {
            final int top = card.bottom + (i - 1) * mGroupEdgeHeight;
            final int bottom = top + mGroupEdgeHeight;
            mGroupEdgePaint.setColor(Color.WHITE);
            mGroupEdgePaint.setAlpha(mBackground.getAlpha() * GROUP_EDGE_ALPHA / 255 / i);
            canvas.save();
            canvas.clipRect(card.left, top, card.right, bottom);
            canvas.drawRoundRect(card.left + inset * i, bottom - radius * 2f,
                    card.right - inset * i, bottom, radius, radius, mGroupEdgePaint);
            canvas.restore();
        }
    }

    protected boolean drawAxBlurBackground(Canvas canvas, Rect bounds) {
        return drawAxBlurBackground(canvas, bounds, null, mCornerRadii);
    }

    /** Draw a separately bounded blur surface, such as an individual compact shelf icon. */
    protected boolean drawAxBlurBackground(Canvas canvas, Rect bounds, Object key,
            float[] cornerRadii) {
        if (!mAxBlurEnabled
                || !(mBackground instanceof LayerDrawable)
                || bounds == null
                || bounds.isEmpty()) {
            return false;
        }

        final int baseAlpha = mBackground.getAlpha();
        final int effectiveAlpha = mTransientBlurFraction < 1f
                ? Math.round(baseAlpha * mTransientBlurFraction)
                : baseAlpha;
        if (mTransientBlurFraction < 1f && effectiveAlpha <= 1) {
            mAxBlur.clear();
            return false;
        }
        mBackground.setBounds(bounds);
        mAxBlur.setOverlayColor(overlayColorForCurrentState());
        if (key != null) {
            return mAxBlur.draw(
                    canvas,
                    key,
                    bounds.left,
                    bounds.top,
                    bounds.right,
                    bounds.bottom,
                    cornerRadii,
                    effectiveAlpha);
        }
        return mAxBlur.draw(
                canvas,
                bounds.left,
                bounds.top,
                bounds.right,
                bounds.bottom,
                cornerRadii,
                effectiveAlpha);
    }

    private void drawRim(Canvas canvas, Rect bounds) {
        mRim.draw(canvas, bounds, mCornerRadii[0], mCornerRadii[4],
                getResources().getDisplayMetrics().density, mBackground.getAlpha());
        drawLunarisRim(canvas, bounds);
    }

    /**
     * Lunaris drawTileRim: the Modular QS tile rim (Secure ax_qs_tile_rim_*) on shade rows when
     * "Notifications" is on in the rim settings. Not on the lockscreen, dozing, tinted or
     * colorized rows.
     */
    private void drawLunarisRim(Canvas canvas, Rect bounds) {
        final LunarisQsRimSettings settings = LunarisNotifEffects.rimSettings();
        if (settings == null || bounds == null || bounds.isEmpty()
                || !(getParent() instanceof ExpandableNotificationRow row)
                || !LunarisNotifEffects.rowShowsRim(row)) {
            return;
        }
        final int generation = LunarisNotifEffects.rimGeneration();
        if (mLunarisRim == null || mLunarisRimGeneration != generation) {
            mLunarisRim = new LunarisQsRimPainter(settings, 0);
            mLunarisRimGeneration = generation;
        }
        final float[] radii;
        if (mDontModifyCorners && !mExpandAnimationRunning) {
            // The row is clipped to its outline: the rim follows the outline radius.
            Arrays.fill(mLunarisRimRadii, row.calculateMaxRadius());
            radii = mLunarisRimRadii;
        } else {
            radii = mCornerRadii;
        }
        mLunarisRim.draw(canvas, bounds.left, bounds.top, bounds.width(), bounds.height(),
                radii, getResources().getDisplayMetrics().density,
                mBackground.getAlpha() / 255f);
    }

    private boolean shouldDrawFallbackBackground(boolean drewAxBlur) {
        return !drewAxBlur;
    }

    private int overlayColorForCurrentState() {
        return SurfaceEffectColors.surfaceEffect1(getContext());
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        return super.verifyDrawable(who)
                || who == mBackground
                || mAxBlur.verifyDrawable(who);
    }

    @Override
    protected void drawableStateChanged() {
        setState(getDrawableState());
    }

    @Override
    public void drawableHotspotChanged(float x, float y) {
        if (mBackground != null) {
            mBackground.setHotspot(x, y);
        }
    }

    /**
     * Stateful colors are colors that will overlay on the notification original color when one of
     * hover states, pressed states or other similar states is activated.
     */
    private void setStatefulColors() {
        if (mTintColor != mNormalColor) {
            ColorStateList newColor = ContrastColorUtil.isColorDark(mTintColor)
                    ? mDarkColoredStatefulColors : mLightColoredStatefulColors;
            ((GradientDrawable) getStatefulBackgroundLayer().mutate()).setColor(newColor);
        }
    }

    /**
     * Sets a background drawable. As we need to change our bounds independently of layout, we need
     * the notion of a background independently of the regular View background..
     */
    public void setCustomBackground(Drawable background) {
        int alpha = mTileGradient != null && mTileGradient.getEnabled() && mBackground != null
                ? mBackground.getAlpha() : 255;
        if (mBackground != null) {
            mBackground.setCallback(null);
            unscheduleDrawable(mBackground);
        }
        mBackground = background;
        mRippleColor = null;
        mBackground.mutate();
        if (mBackground != null) {
            mBackground.setCallback(this);
            mSolidFill = mBackground instanceof LayerDrawable layers
                    && layers.getDrawable(0) instanceof GradientDrawable fill ? fill : null;
            mGradientFill = null;
            if (mTileGradient != null) updateBaseFill();
            if (alpha != 255) mBackground.setAlpha(alpha);
            setTint(mTintColor);
        }
        if (mBackground instanceof RippleDrawable) {
            ((RippleDrawable) mBackground).setForceSoftware(true);
        }
        updateBackgroundRadii();
        invalidate();
    }

    public void setCustomBackground(int drawableResId) {
        final Drawable d = mContext.getDrawable(drawableResId);
        setCustomBackground(d);
    }

    /**
     * Lunaris df5d34b7 / 0dd509b8: fills this row with the Modular QS tile background gradient
     * while the row uses the tile appearance. The rim of the appearance is not drawn here: the
     * Lunaris rim of shade rows comes from {@link #drawLunarisRim} only.
     */
    void setTileBackgroundGradient(@Nullable LunarisQsTileBackgroundGradient gradient,
            boolean useTileAppearance) {
        LunarisQsTileBackgroundGradient applied = useTileAppearance ? gradient : null;
        if (mTileGradient == applied) return;
        if (mGradientFill != null && applied != null && applied.getEnabled()
                && !mGradientFill.getGradient().getBrush().equals(applied.getBrush())) {
            mGradientFill = null;
        }
        mTileGradient = applied;
        updateBaseFill();
        invalidate();
    }

    private void updateBaseFill() {
        if (!(mBackground instanceof LayerDrawable layers) || mSolidFill == null) return;
        Drawable next = mSolidFill;
        if (mTileGradient != null && mTileGradient.getEnabled()) {
            if (mGradientFill == null) {
                mGradientFill = new NotificationTileGradientDrawable(mTileGradient, mSolidFill);
                mGradientFill.getPaint().setAntiAlias(!mExpandAnimationRunning);
            }
            next = mGradientFill;
        }
        Drawable previous = layers.getDrawable(0);
        if (previous != next) {
            next.setAlpha(previous.getAlpha());
            layers.setDrawable(0, next);
            invalidate();
        }
    }

    public void setAxBlurEnabled(boolean enabled) {
        if (mAxBlurEnabled == enabled) {
            return;
        }
        mAxBlurEnabled = enabled;
        mAxBlur.setEnabled(enabled);
        mCardReplacedBlur = false;
        if (enabled) {
            final int baseAlpha = mBackground != null ? mBackground.getAlpha() : 255;
            final int effectiveAlpha = mTransientBlurFraction < 1f
                    ? Math.round(baseAlpha * mTransientBlurFraction)
                    : 255;
            if (mTransientBlurFraction < 1f && effectiveAlpha <= 1) {
                mAxBlur.clear();
            }
        }
        invalidate();
    }

    public void setTransientBlurFraction(float fraction) {
        final float clamped = Math.max(0f, Math.min(1f, fraction));
        if (Math.abs(mTransientBlurFraction - clamped) < 0.005f
                && !((clamped == 0f || clamped == 1f) && mTransientBlurFraction != clamped)) {
            return;
        }
        mTransientBlurFraction = clamped;
        final int baseAlpha = mBackground != null ? mBackground.getAlpha() : 255;
        final int effectiveAlpha = clamped < 1f ? Math.round(baseAlpha * clamped) : 255;
        if (clamped < 1f && effectiveAlpha <= 1) {
            mAxBlur.clear();
        }
        if (mAxBlurEnabled) {
            invalidate();
        }
    }

    public void setAxBlurAlphaSource(@Nullable View source) {
        mAxBlur.setCrossWindowAlphaSource(source);
        invalidate();
    }

    public void setBlurFadeRange(float fadeTop, float fadeBottom) {
        if (mBlurFadeTop != fadeTop || mBlurFadeBottom != fadeBottom) {
            mBlurFadeTop = fadeTop;
            mBlurFadeBottom = fadeBottom;
            mAxBlur.setFadeRange(fadeTop, fadeBottom);
            invalidate();
        }
    }

    private void updateAxBlurOverlayColor() {
        int color = SurfaceEffectColors.surfaceEffect1(getContext());
        mAxBlur.setOverlayColor(color);
        invalidate();
    }

    public Drawable getBaseBackgroundLayer() {
        return ((LayerDrawable) mBackground).getDrawable(0);
    }

    private Drawable getStatefulBackgroundLayer() {
        return ((LayerDrawable) mBackground).getDrawable(1);
    }

    public void setTint(int tintColor) {
        // The plain fill, also while the tile gradient stands in for it as layer 0.
        Drawable baseLayer = mSolidFill != null ? mSolidFill : getBaseBackgroundLayer();
        if (notificationRowTransparency()) {
            ((GradientDrawable) baseLayer.mutate()).setColor(tintColor);

        } else {
            baseLayer.mutate().setTintMode(PorterDuff.Mode.SRC_ATOP);
            baseLayer.setTint(tintColor);
            applyLunarisFill(baseLayer, tintColor);
        }
        mTintColor = tintColor;
        setStatefulColors();
        invalidate();
    }

    /**
     * Lunaris setTint with blur supported: a translucent row colour is the fill itself
     * (mSolidFill.setColor). A SRC_ATOP tint over the opaque fill would stay opaque, so the
     * fill colour is replaced, and given back when an opaque tint (colorized / tinted row) comes.
     */
    private void applyLunarisFill(Drawable baseLayer, int tintColor) {
        if (!(getParent() instanceof ExpandableNotificationRow)
                || !(baseLayer instanceof GradientDrawable fill)) {
            return;
        }
        final int alpha = Color.alpha(tintColor);
        if (LunarisNotifEffects.isShadeRowColorOn() && alpha > 0 && alpha < 255) {
            if (!mLunarisFillReplaced) {
                mLunarisOriginalFill = fill.getColor();
                mLunarisFillReplaced = true;
            }
            fill.setTintList(null);
            fill.setColor(tintColor);
        } else if (mLunarisFillReplaced) {
            mLunarisFillReplaced = false;
            if (mLunarisOriginalFill != null) {
                fill.setColor(mLunarisOriginalFill);
            }
            mLunarisOriginalFill = null;
            fill.setTintMode(PorterDuff.Mode.SRC_ATOP);
            fill.setTint(tintColor);
        }
    }

    public void setActualHeight(int actualHeight) {
        if (mExpandAnimationRunning) {
            return;
        }
        mActualHeight = actualHeight;
        invalidate();
    }

    private int getActualHeight() {
        if (mExpandAnimationRunning && mExpandAnimationHeight > -1) {
            return mExpandAnimationHeight;
        } else if (mActualHeight > -1) {
            return mActualHeight;
        }
        return getHeight();
    }

    public void setActualWidth(int actualWidth) {
        mActualWidth = actualWidth;
    }

    private int getActualWidth() {
        if (mExpandAnimationRunning && mExpandAnimationWidth > -1) {
            return mExpandAnimationWidth;
        } else if (mActualWidth > -1) {
            return mActualWidth;
        }
        return getWidth();
    }

    public void setClipTopAmount(int clipTopAmount) {
        mClipTopAmount = clipTopAmount;
        invalidate();
    }

    /**
     * Sets the overlap on the top of the view with other views. As a result we should clip the
     * background and content such that no overlap is visible anymore.
     * This is related to setClipTopAmount, however it is a separate way to clip which is usually
     * then combined with the clipTopAmount to take the maximum.
     */
    public void setTopOverlap(int topOverlap) {
        mTopOverlap = topOverlap;
        invalidate();
    }

    /**
     * Sets the overlap on the bottom of the view with other views. As a result we should clip the
     * background and content such that no overlap is visible anymore.
     * This is related to setClipBottomAmount, however it is a separate way to clip which is usually
     * then combined with the clipBottomAmount to take the maximum.
     */
    public void setBottomOverlap(int bottomOverlap) {
        mBottomOverlap = bottomOverlap;
        invalidate();
    }

    public void setClipBottomAmount(int clipBottomAmount) {
        mClipBottomAmount = clipBottomAmount;
        invalidate();
    }

    @Override
    public boolean hasOverlappingRendering() {

        // Prevents this view from creating a layer when alpha is animating.
        return false;
    }

    public void setState(int[] drawableState) {
        if (mBackground != null && mBackground.isStateful()) {
            mBackground.setState(drawableState);
        }
    }

    public void setRippleColor(int color) {
        if (mBackground instanceof RippleDrawable) {
            RippleDrawable ripple = (RippleDrawable) mBackground;
            ripple.setColor(ColorStateList.valueOf(color));
            mRippleColor = color;
        } else {
            mRippleColor = null;
        }
    }

    public void setDrawableAlpha(int drawableAlpha) {
        mDrawableAlpha = drawableAlpha;
        if (mExpandAnimationRunning) {
            return;
        }
        mBackground.setAlpha(drawableAlpha);
    }

    /**
     * Sets the current top and bottom radius for this background.
     */
    public void setRadius(float topRoundness, float bottomRoundness) {
        if (topRoundness == mCornerRadii[0] && bottomRoundness == mCornerRadii[4]) {
            return;
        }
        mBottomIsRounded = bottomRoundness != 0.0f;
        mCornerRadii[0] = topRoundness;
        mCornerRadii[1] = topRoundness;
        mCornerRadii[2] = topRoundness;
        mCornerRadii[3] = topRoundness;
        mCornerRadii[4] = bottomRoundness;
        mCornerRadii[5] = bottomRoundness;
        mCornerRadii[6] = bottomRoundness;
        mCornerRadii[7] = bottomRoundness;
        updateBackgroundRadii();
    }

    public void setBottomAmountClips(boolean clips) {
        if (clips != mBottomAmountClips) {
            mBottomAmountClips = clips;
            invalidate();
        }
    }

    private void updateBackgroundRadii() {
        if (mDontModifyCorners) {
            return;
        }
        if (mBackground instanceof LayerDrawable layerDrawable) {
            if (mSolidFill != null) mSolidFill.setCornerRadii(mCornerRadii);
            if (mGradientFill != null) mGradientFill.setCornerRadii(mCornerRadii);
            int numberOfLayers = layerDrawable.getNumberOfLayers();
            for (int i = 0; i < numberOfLayers; i++) {
                // Layer 0 may be the tile gradient (a ShapeDrawable), handled above.
                if (layerDrawable.getDrawable(i) instanceof GradientDrawable gradientDrawable) {
                    gradientDrawable.setCornerRadii(mCornerRadii);
                }
            }
            updateFocusOverlayRadii(layerDrawable);
        }
    }

    private void updateFocusOverlayRadii(LayerDrawable background) {
        GradientDrawable overlay =
                (GradientDrawable) background.findDrawableByLayerId(
                        R.id.notification_focus_overlay);
        for (int i = 0; i < mCornerRadii.length; i++) {
            // in theory subtracting mFocusOverlayStroke/2 should be enough but notification
            // background is still peeking a bit from below - probably due to antialiasing or
            // overlay uneven scaling. So let's subtract full mFocusOverlayStroke to make sure the
            // radius is a bit smaller and covers background corners fully
            mFocusOverlayCornerRadii[i] = Math.max(0, mCornerRadii[i] - mFocusOverlayStroke);
        }
        overlay.setCornerRadii(mFocusOverlayCornerRadii);
    }

    /** Set the current expand animation size. */
    public void setExpandAnimationSize(int width, int height) {
        mExpandAnimationHeight = height;
        mExpandAnimationWidth = width;
        invalidate();
    }

    public void setExpandAnimationRunning(boolean running) {
        mExpandAnimationRunning = running;
        if (mSolidFill != null) {
            // Speed optimization: disable AA if transfer mode is not SRC_OVER. AA is not easy to
            // spot during animation anyways.
            mSolidFill.setAntiAlias(!running);
            if (mGradientFill != null) mGradientFill.getPaint().setAntiAlias(!running);
        }
        if (!mExpandAnimationRunning) {
            setDrawableAlpha(mDrawableAlpha);
        }
        invalidate();
    }

    @Override
    public void dump(PrintWriter pw, @NonNull String[] args) {
        pw.println("mDontModifyCorners: " + mDontModifyCorners);
        pw.println("mClipTopAmount: " + mClipTopAmount);
        pw.println("mClipBottomAmount: " + mClipBottomAmount);
        pw.println("mTopOverlap: " + mTopOverlap);
        pw.println("mBottomOverlap: " + mBottomOverlap);
        pw.println("mCornerRadii: " + Arrays.toString(mCornerRadii));
        pw.println("mBottomIsRounded: " + mBottomIsRounded);
        pw.println("mBottomAmountClips: " + mBottomAmountClips);
        pw.println("mActualWidth: " + mActualWidth);
        pw.println("mActualHeight: " + mActualHeight);
        pw.println("mTintColor: " + hexColorString(mTintColor));
        pw.println("mRippleColor: " + hexColorString(mRippleColor));
        pw.println("mBackground: " + DrawableDumpKt.dumpToString(mBackground));
        dumpBlur(pw);
    }

    public void dumpBlur(PrintWriter pw) {
        mAxBlur.dump(pw);
    }

    /** create a concise dump of this view's colors */
    public String toDumpString() {
        return "<NotificationBackgroundView"
                + " tintColor=" + hexColorString(mTintColor)
                + " rippleColor=" + hexColorString(mRippleColor)
                + " bgColor=" + DrawableDumpKt.getSolidColor(mBackground)
                + ">";

    }
}
