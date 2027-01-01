/*
 * Copyright (C) 2021 The Android Open Source Project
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
package com.android.keyguard;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.VectorDrawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.android.systemui.Flags;
import com.android.systemui.bouncer.shared.constants.PinBouncerConstants.Color;
import com.android.systemui.bouncer.ui.BouncerColors;
import com.android.systemui.res.R;

/**
 * Similar to the {@link NumPadKey}, but displays an image.
 */
public class NumPadButton extends AlphaOptimizedImageButton implements NumPadAnimationListener {

    @Nullable
    private NumPadAnimator mAnimator;
    private final NumPadJellyController mJellyController;
    private int mOrientation;
    private int mStyleAttr;
    private boolean mIsTransparentMode;

    @DrawableRes
    private int mDrawableForTransparentMode = 0;

    @DrawableRes
    private int mDefaultDrawable = 0;

    // Axion iOS 26 glass bouncer: no circle behind delete/enter, white icon, glass press.
    private boolean mAxGlass;
    private int mStockBackgroundAlpha = 255;
    // Axion: words instead of the icon ("Delete" / "Cancel" under the glass keys).
    @Nullable
    private CharSequence mAxLabel;
    @Nullable
    private CharSequence mStockDescription;
    private final Paint mAxLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mAxLabelPx;

    public NumPadButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        mStyleAttr = attrs.getStyleAttribute();
        mJellyController = new NumPadJellyController(this, pressed -> {
            if (mAnimator == null || mAxGlass) {
                return;
            }
            if (pressed) {
                mAnimator.expand();
            } else {
                mAnimator.contract();
            }
        });
        setupAnimator();
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        mOrientation = newConfig.orientation;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        // Set width/height to the same value to ensure a smooth circle for the bg, but shrink
        // the height to match the old pin bouncer.
        // This is only used for PIN/PUK; the main PIN pad now uses ConstraintLayout, which will
        // force our width/height to conform to the ratio in the layout.
        int width = getMeasuredWidth();

        boolean shortenHeight = mAnimator == null
                || mOrientation == Configuration.ORIENTATION_LANDSCAPE;
        int height = shortenHeight ? (int) (width * .66f) : width;

        setMeasuredDimension(getMeasuredWidth(), height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int width = r - l;
        int height = b - t;
        if (mAnimator != null) mAnimator.onLayout(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mAxGlass && mAxLabel != null) {
            drawAxLabel(canvas);
            return;
        }
        mJellyController.drawOverlay(canvas);
        super.onDraw(canvas);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (isEnabled() || action != MotionEvent.ACTION_DOWN) {
            final boolean stockAnim = mAnimator != null && !mAxGlass;
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    if (mAxGlass) AxIosBouncerStyle.settleIfMoving(this);
                    if (stockAnim) mAnimator.expand();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (stockAnim) mAnimator.contract();
                    break;
            }
            mJellyController.onTouchEvent(event);
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        if (isEnabled()) {
            mJellyController.onHoverEvent(event);
        }
        return super.onHoverEvent(event);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) {
            mJellyController.reset();
            resetAnimator();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        mJellyController.reset();
        resetAnimator();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (!isVisible) {
            mJellyController.reset();
            resetAnimator();
        }
    }

    private void resetAnimator() {
        if (mAnimator != null) {
            mAnimator.reset();
        }
        if (mAxGlass) {
            applyAxGlass();
        }
    }

    /**
     * Axion: iOS 26 glass bouncer look for delete / enter (no circle, white icon, the press
     * glow and swell of the glass keys). Disabled style gives back the stock button.
     */
    void setAxStyle(AxIosBouncerStyle style) {
        final boolean on = style != null && style.enabled;
        if (on) {
            if (!mAxGlass) {
                Drawable bg = getBackground();
                mStockBackgroundAlpha = bg != null ? bg.getAlpha() : 255;
                mAxGlass = true;
                if (mAnimator != null) mAnimator.reset();
            }
            mJellyController.setGlassMode(true, style.keySizePx(getContext()));
            applyAxGlass();
        } else {
            if (!mAxGlass) return;
            mAxGlass = false;
            Drawable bg = getBackground();
            if (bg != null) bg.setAlpha(mStockBackgroundAlpha);
            mJellyController.setGlassMode(false, 0f);
            reloadColors();
        }
        invalidate();
    }

    /** Axion: shows {@code label} instead of the icon; null gives the icon back. */
    void setAxLabel(@Nullable CharSequence label, float textPx) {
        if (android.text.TextUtils.equals(mAxLabel, label) && mAxLabelPx == textPx) return;
        if (mAxLabel == null) mStockDescription = getContentDescription();
        mAxLabel = label;
        mAxLabelPx = textPx;
        setContentDescription(label != null ? label : mStockDescription);
        invalidate();
    }

    private void drawAxLabel(Canvas canvas) {
        final String text = mAxLabel.toString();
        mAxLabelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, 600, false));
        mAxLabelPaint.setTextAlign(Paint.Align.CENTER);
        mAxLabelPaint.setColor(android.graphics.Color.WHITE);
        mAxLabelPaint.setTextSize(mAxLabelPx);
        // Long translations shrink instead of leaving the button.
        final float wide = mAxLabelPaint.measureText(text);
        if (wide > getWidth() && wide > 0f) {
            mAxLabelPaint.setTextSize(mAxLabelPx * getWidth() / wide);
        }
        mAxLabelPaint.setAlpha(isPressed() ? 128 : 255);
        final float y = getHeight() / 2f
                - (mAxLabelPaint.ascent() + mAxLabelPaint.descent()) / 2f;
        canvas.drawText(text, getWidth() / 2f, y, mAxLabelPaint);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (mAxLabel != null) invalidate();
    }

    private void applyAxGlass() {
        Drawable bg = getBackground();
        if (bg != null) bg.setAlpha(0);
        Drawable icon = getDrawable();
        if (icon != null) icon.setTintList(ColorStateList.valueOf(android.graphics.Color.WHITE));
        mJellyController.updateColors(0, android.graphics.Color.WHITE,
                android.graphics.Color.WHITE);
    }

    void resetJelly() {
        mJellyController.reset();
    }

    /**
     * Reload colors from resources.
     **/
    public void reloadColors() {
        if (mAnimator != null) mAnimator.reloadColors(getContext());

        int textColorResId = mIsTransparentMode ? Color.actionWithAutoConfirm : Color.action;
        int imageColor = getContext().getColor(textColorResId);
        ((VectorDrawable) getDrawable()).setTintList(ColorStateList.valueOf(imageColor));
        syncJellyColors();
        if (mAxGlass) {
            applyAxGlass();
        }
    }

    private void syncJellyColors() {
        if (mAxGlass) {
            mJellyController.updateColors(0, android.graphics.Color.WHITE,
                    android.graphics.Color.WHITE);
        } else if (mAnimator != null) {
            mJellyController.updateColors(
                    mAnimator.getNormalBackgroundColor(),
                    mAnimator.getPressedBackgroundColor(),
                    mAnimator.getTextColorPrimary());
        } else {
            int textColorResId = mIsTransparentMode ? Color.actionWithAutoConfirm : Color.action;
            int imageColor = getContext().getColor(textColorResId);
            int pressedBgColor = getContext().getColor(Color.bgPressed);
            mJellyController.updateColors(0, pressedBgColor, imageColor);
        }
    }

    @Override
    public void setProgress(float progress) {
        if (mAnimator != null) {
            mAnimator.setProgress(progress);
        }
    }

    /**
     * Set whether button is transparent mode.
     *
     * @param isTransparentMode
     */
    public void setTransparentMode(boolean isTransparentMode) {
        if (mIsTransparentMode == isTransparentMode) {
            return;
        }

        mIsTransparentMode = isTransparentMode;

        if (isTransparentMode) {
            if (mDrawableForTransparentMode != 0) {
                setImageResource(mDrawableForTransparentMode);
            }
            setBackgroundColor(getResources().getColor(android.R.color.transparent));
        } else {
            if (mDefaultDrawable != 0) {
                setImageResource(mDefaultDrawable);
            }
            Drawable bgDrawable = getContext().getDrawable(R.drawable.num_pad_key_background);
            if (Flags.bouncerUiRevamp2() && bgDrawable != null) {
                int bgColor = BouncerColors.pinActionBg(getContext());
                bgDrawable.setTint(bgColor);
            }
            setBackground(bgDrawable);
        }
        setupAnimator();
        reloadColors();
        requestLayout();
    }

    /**
     * Set up the animator for the NumPadButton.
     */
    private void setupAnimator() {
        if (mAnimator != null) {
            mAnimator.reset();
        }
        Drawable background = getBackground();
        if (background instanceof GradientDrawable) {
            mAnimator = new NumPadAnimator(getContext(), background.mutate(),
                    mStyleAttr, getDrawable());
            if (getWidth() > 0 && getHeight() > 0) {
                mAnimator.onLayout(getWidth(), getHeight());
            }
        } else {
            mAnimator = null;
        }
        syncJellyColors();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setTextEntryKey(true);
    }

    /**
     * Drawable to use when transparent mode is enabled
     */
    public void setDrawableForTransparentMode(@DrawableRes int drawableResId) {
        mDrawableForTransparentMode = drawableResId;
    }

    /**
     * Drawable to use when transparent mode is not enabled.
     */
    public void setDefaultDrawable(@DrawableRes int drawableResId) {
        mDefaultDrawable = drawableResId;
        setImageResource(mDefaultDrawable);
    }
}
