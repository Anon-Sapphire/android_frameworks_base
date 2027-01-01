/*
 * Copyright (C) 2012 The Android Open Source Project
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

import static com.android.systemui.Flags.bouncerUiRevamp2;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.android.settingslib.Utils;
import com.android.systemui.FontStyles;
import com.android.systemui.bouncer.shared.constants.PinBouncerConstants.Color;
import com.android.systemui.bouncer.ui.helper.BouncerHapticPlayer;
import com.android.systemui.res.R;

/**
 * Viewgroup for the bouncer numpad button, specifically for digits.
 */
public class NumPadKey extends ViewGroup implements NumPadAnimationListener {
    // list of "ABC", etc per digit, starting with '0'
    static String sKlondike[];

    private final TextView mDigitText;
    private final TextView mKlondikeText;
    private final PowerManager mPM;

    private int mDigit = -1;
    private int mTextViewResId;
    private PasswordTextView mTextView;
    private boolean mAnimationsEnabled = true;

    @Nullable
    private NumPadAnimator mAnimator;
    private final NumPadJellyController mJellyController;
    private int mOrientation;
    @Nullable
    private BouncerHapticPlayer mBouncerHapticPlayer;

    // Axion iOS 26 glass key; null = stock look.
    @Nullable
    private AxGlassKeyPainter mAxGlass;
    private float mAxKeySizePx;
    private float mAxTextForPx = -1f;
    private boolean mAxPlaced;
    private boolean mAxStockSaved;
    private float mStockDigitSizePx;
    private float mStockKlondikeSizePx;
    private float mStockKlondikeSpacing;
    private Typeface mStockDigitTypeface;
    private Typeface mStockKlondikeTypeface;
    private int mStockBackgroundAlpha = 255;

    private View.OnClickListener mListener = new View.OnClickListener() {
        @Override
        public void onClick(View thisView) {
            if (mTextView == null && mTextViewResId > 0) {
                final View v = NumPadKey.this.getRootView().findViewById(mTextViewResId);
                if (v != null && v instanceof PasswordTextView) {
                    mTextView = (PasswordTextView) v;
                }
            }
            if (mTextView != null && mTextView.isEnabled()) {
                mTextView.append(Character.forDigit(mDigit, 10));
            }
            userActivity();
        }
    };

    public void userActivity() {
        mPM.userActivity(SystemClock.uptimeMillis(), false);
    }

    public NumPadKey(Context context) {
        this(context, null);
    }

    public NumPadKey(Context context, AttributeSet attrs) {
        this(context, attrs, R.attr.numPadKeyStyle);
    }

    public NumPadKey(Context context, AttributeSet attrs, int defStyle) {
        this(context, attrs, defStyle, R.layout.keyguard_num_pad_key);
    }

    protected NumPadKey(Context context, AttributeSet attrs, int defStyle, int contentResource) {
        super(context, attrs, defStyle);
        setFocusable(true);
        setWillNotDraw(false);
        mJellyController = new NumPadJellyController(this, pressed -> {
            if (mAnimator == null || !mAnimationsEnabled || mAxGlass != null) {
                return;
            }
            if (pressed) {
                mAnimator.expand();
            } else {
                mAnimator.contract();
            }
        });

        TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.NumPadKey, defStyle,
                contentResource);

        try {
            mDigit = a.getInt(R.styleable.NumPadKey_digit, mDigit);
            mTextViewResId = a.getResourceId(R.styleable.NumPadKey_textView, 0);
        } finally {
            a.recycle();
        }

        setOnClickListener(mListener);

        mPM = (PowerManager) mContext.getSystemService(Context.POWER_SERVICE);
        LayoutInflater inflater = (LayoutInflater) getContext().getSystemService(
                Context.LAYOUT_INFLATER_SERVICE);
        inflater.inflate(contentResource, this, true);

        mDigitText = (TextView) findViewById(R.id.digit_text);
        mDigitText.setText(Integer.toString(mDigit));
        mKlondikeText = (TextView) findViewById(R.id.klondike_text);

        updateText();

        Drawable background = getBackground();
        if (background instanceof GradientDrawable) {
            mAnimator = new NumPadAnimator(context, background.mutate(),
                    R.style.NumPadKey, mDigitText, null);
        } else {
            mAnimator = null;
        }
        syncJellyColors();

        if (bouncerUiRevamp2()) {
            mDigitText.setTypeface(
                    Typeface.create(FontStyles.GSF_LABEL_SMALL_EMPHASIZED, Typeface.NORMAL));
        }
    }

    public void setDigit(int digit) {
        mDigit = digit;
        updateText();
    }

    private void updateText() {
        if (mDigit >= 0) {
            mDigitText.setText(Integer.toString(mDigit));
            setContentDescription(mDigitText.getText().toString());
            if (sKlondike == null) {
                sKlondike = getResources().getStringArray(R.array.lockscreen_num_pad_klondike);
            }
            if (sKlondike != null && sKlondike.length > mDigit) {
                String klondike = sKlondike[mDigit];
                final int len = klondike.length();
                if (len > 0) {
                    mKlondikeText.setText(klondike);
                } else if (mKlondikeText.getVisibility() != View.GONE) {
                    mKlondikeText.setVisibility(View.INVISIBLE);
                }
            }
            if (mAxGlass != null) {
                updateAxKlondikeVisibility();
            }
        }
    }

    /**
     * Axion: iOS 26 liquid glass key (clear circle, bright rim, regular digit with small
     * letters, swells on press). {@code style.enabled == false} gives back the stock key.
     */
    void setAxStyle(AxIosBouncerStyle style) {
        final boolean on = style != null && style.enabled;
        final Drawable bg = getBackground();
        if (on) {
            if (!mAxStockSaved) {
                mStockDigitSizePx = mDigitText.getTextSize();
                mStockDigitTypeface = mDigitText.getTypeface();
                mStockKlondikeSizePx = mKlondikeText.getTextSize();
                mStockKlondikeTypeface = mKlondikeText.getTypeface();
                mStockKlondikeSpacing = mKlondikeText.getLetterSpacing();
                mStockBackgroundAlpha = bg != null ? bg.getAlpha() : 255;
                mAxStockSaved = true;
            }
            if (mAxGlass == null) {
                mAxGlass = new AxGlassKeyPainter(getContext());
                if (mAnimator != null) mAnimator.reset();
            }
            mAxGlass.setTint(style.keyTint());
            mAxKeySizePx = style.keySizePx(getContext());
            mAxTextForPx = -1f;
            if (bg != null) bg.setAlpha(0);
            mJellyController.setGlassMode(true, mAxKeySizePx);
            mJellyController.updateColors(0, android.graphics.Color.WHITE, android.graphics.Color.WHITE);
            mDigitText.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
            mKlondikeText.setTypeface(Typeface.create(Typeface.DEFAULT, 700, false));
            mKlondikeText.setLetterSpacing(0.21f);
            applyAxTextColors();
            updateAxKlondikeVisibility();
        } else {
            if (mAxGlass == null) return;
            mAxGlass = null;
            if (bg != null) bg.setAlpha(mStockBackgroundAlpha);
            mJellyController.setGlassMode(false, 0f);
            mDigitText.setTextSize(TypedValue.COMPLEX_UNIT_PX, mStockDigitSizePx);
            mDigitText.setTypeface(mStockDigitTypeface);
            mKlondikeText.setTextSize(TypedValue.COMPLEX_UNIT_PX, mStockKlondikeSizePx);
            mKlondikeText.setTypeface(mStockKlondikeTypeface);
            mKlondikeText.setLetterSpacing(mStockKlondikeSpacing);
            mKlondikeText.setVisibility(View.GONE);
            reloadColors();
        }
        requestLayout();
        invalidate();
    }

    /** The PIN page gives the key its exact glass size; the text follows that, not the cell. */
    void setAxPlaced(boolean placed) {
        if (mAxPlaced == placed) return;
        mAxPlaced = placed;
        mAxTextForPx = -1f;
        requestLayout();
    }

    private void applyAxTextColors() {
        mDigitText.setTextColor(android.graphics.Color.WHITE);
        mKlondikeText.setTextColor(android.graphics.Color.WHITE);
    }

    /** iOS: letters under 2-9, an empty line under 1 (keeps 1 aligned), nothing under 0. */
    private void updateAxKlondikeVisibility() {
        if (mDigit == 0) {
            mKlondikeText.setVisibility(View.GONE);
        } else if (mKlondikeText.getText().length() > 0 && mDigit > 1) {
            mKlondikeText.setVisibility(View.VISIBLE);
        } else {
            mKlondikeText.setVisibility(View.INVISIBLE);
        }
    }

    /** Text follows the glass key size: digit 41% of it, letters ~11%. */
    private void updateAxTextSize(float diameterPx) {
        if (diameterPx <= 0f || diameterPx == mAxTextForPx) return;
        mAxTextForPx = diameterPx;
        mDigitText.setTextSize(TypedValue.COMPLEX_UNIT_PX, diameterPx * 0.407f);
        mKlondikeText.setTextSize(TypedValue.COMPLEX_UNIT_PX, diameterPx * 0.106f);
    }

    private void resetAnimator() {
        if (mAnimator != null) {
            mAnimator.reset();
        }
        if (mAxGlass != null) {
            applyAxTextColors();
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        mOrientation = newConfig.orientation;
    }

    /**
     * Reload colors from resources.
     **/
    public void reloadColors() {
        int textColor = getContext().getColor(Color.digit);
        int klondikeColor = Utils.getColorAttr(getContext(), android.R.attr.textColorSecondary)
                .getDefaultColor();
        mDigitText.setTextColor(textColor);
        mKlondikeText.setTextColor(klondikeColor);

        if (mAnimator != null) mAnimator.reloadColors(getContext());
        syncJellyColors();
        if (mAxGlass != null) {
            applyAxTextColors();
        }
    }

    private void syncJellyColors() {
        if (mAxGlass != null) {
            mJellyController.updateColors(0, android.graphics.Color.WHITE, android.graphics.Color.WHITE);
        } else if (mAnimator != null) {
            mJellyController.updateColors(
                    mAnimator.getNormalBackgroundColor(),
                    mAnimator.getPressedBackgroundColor(),
                    mAnimator.getTextColorPrimary());
        } else {
            int textColor = getContext().getColor(Color.digit);
            int pressedBgColor = getContext().getColor(Color.bgPressed);
            mJellyController.updateColors(0, pressedBgColor, textColor);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mAxGlass != null) {
            final int w = getWidth();
            final int h = getHeight();
            final float d = Math.min(mAxKeySizePx, Math.min(w, h));
            mAxGlass.setCircle(w / 2f, h / 2f, d / 2f);
            mAxGlass.draw(canvas);
        }
        mJellyController.drawOverlay(canvas);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (isEnabled() || action != MotionEvent.ACTION_DOWN) {
            final boolean stockAnim = mAnimator != null && mAnimationsEnabled && mAxGlass == null;
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    doHapticKeyClick();
                    if (mAxGlass != null) {
                        // Stop a running bounce-in so it does not fight the press spring.
                        AxIosBouncerStyle.settleIfMoving(this);
                    }
                    if (stockAnim) mAnimator.expand();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (stockAnim) mAnimator.contract();
                    break;
            }
            if (mAnimationsEnabled) {
                mJellyController.onTouchEvent(event);
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        if (mAnimationsEnabled && isEnabled()) {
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

    void resetJelly() {
        mJellyController.reset();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (mAxGlass != null) {
            updateAxTextSize(mAxPlaced
                    ? mAxKeySizePx : Math.min(mAxKeySizePx, getMeasuredWidth()));
        }
        measureChildren(widthMeasureSpec, heightMeasureSpec);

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
        int digitHeight = mDigitText.getMeasuredHeight();
        int klondikeHeight = mKlondikeText.getMeasuredHeight();
        if (mAxGlass != null && mKlondikeText.getVisibility() == View.GONE) {
            // Axion: "0" has no letters, keep its digit centered (GONE keeps a stale size).
            klondikeHeight = 0;
        }
        int totalHeight = digitHeight + klondikeHeight;
        int top = getHeight() / 2 - totalHeight / 2;
        int centerX = getWidth() / 2;
        int left = centerX - mDigitText.getMeasuredWidth() / 2;
        int bottom = top + digitHeight;
        mDigitText.layout(left, top, left + mDigitText.getMeasuredWidth(), bottom);
        top = (int) (bottom - klondikeHeight * 0.35f);
        bottom = top + klondikeHeight;

        left = centerX - mKlondikeText.getMeasuredWidth() / 2;
        mKlondikeText.layout(left, top, left + mKlondikeText.getMeasuredWidth(), bottom);

        int width = r - l;
        int height = b - t;
        if (mAnimator != null) mAnimator.onLayout(width, height);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    // Cause a VIRTUAL_KEY vibration
    public void doHapticKeyClick() {
        if (mBouncerHapticPlayer != null && mBouncerHapticPlayer.isEnabled()) {
            mBouncerHapticPlayer.playNumpadKeyFeedback();
        } else {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
        }
    }

    @Override
    public void setProgress(float progress) {
        if (mAnimator != null) {
            mAnimator.setProgress(progress);
        }
    }

    /**
     * Controls the animation when a key is pressed
     */
    public void setAnimationEnabled(boolean enabled) {
        mAnimationsEnabled = enabled;
        mJellyController.setEnabled(enabled);
        if (!enabled && mAnimator != null) {
            resetAnimator();
        }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setTextEntryKey(true);
    }

    public void setBouncerHapticHelper(@Nullable BouncerHapticPlayer bouncerHapticPlayer) {
        mBouncerHapticPlayer = bouncerHapticPlayer;
    }
}
