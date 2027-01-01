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

import static android.content.res.Configuration.ORIENTATION_LANDSCAPE;
import static android.content.res.Configuration.ORIENTATION_PORTRAIT;

import static com.android.internal.jank.InteractionJankMonitor.CUJ_LOCKSCREEN_PIN_APPEAR;
import static com.android.internal.jank.InteractionJankMonitor.CUJ_LOCKSCREEN_PIN_DISAPPEAR;
import static com.android.systemui.statusbar.policy.DevicePostureController.DEVICE_POSTURE_CLOSED;
import static com.android.systemui.statusbar.policy.DevicePostureController.DEVICE_POSTURE_HALF_OPENED;
import static com.android.systemui.statusbar.policy.DevicePostureController.DEVICE_POSTURE_UNKNOWN;

import android.animation.ValueAnimator;
import android.annotation.Nullable;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.MathUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.Button;

import androidx.constraintlayout.motion.widget.MotionLayout;
import androidx.constraintlayout.motion.widget.TransitionAdapter;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;

import com.android.app.animation.Interpolators;
import com.android.settingslib.animation.DisappearAnimationUtils;
import com.android.systemui.bouncer.ui.BouncerMessageView;
import com.android.systemui.res.R;
import com.android.systemui.statusbar.policy.DevicePostureController.DevicePostureInt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Displays a PIN pad for unlocking.
 */
public class KeyguardPINView extends KeyguardPinBasedInputView {

    ValueAnimator mAppearAnimator = ValueAnimator.ofFloat(0f, 1f);
    private final DisappearAnimationUtils mDisappearAnimationUtils;
    private final DisappearAnimationUtils mDisappearAnimationUtilsLocked;
    @Nullable private MotionLayout mContainerMotionLayout;
    // TODO (b/293252410) - usage of mContainerConstraintLayout should be removed
    //  when the flag is enabled/removed
    @Nullable private ConstraintLayout mContainerConstraintLayout;
    private int mDisappearYTranslation;
    private View[][] mViews;
    private int mYTrans;
    private int mYTransOffset;
    private View mBouncerMessageArea;
    private boolean mAlreadyUsingSplitBouncer = false;
    private boolean mIsSmallLockScreenLandscapeEnabled = false;
    @DevicePostureInt private int mLastDevicePosture = DEVICE_POSTURE_UNKNOWN;
    public static final long ANIMATION_DURATION = 650;
    private boolean mScramblePin;

    // Axion glass PIN page: everything is placed around the under-display sensor. The numbers
    // are the design in pixels of a 1080 wide screen.
    private static final float AX_DESIGN_WIDTH = 1080f;
    private static final float AX_COLUMN = 286f;
    private static final float AX_ROW = 268f;
    private static final float AX_LAST_ROW_ABOVE_SENSOR = 320f;
    private static final float AX_DOTS_ABOVE_KEYS = 295f;
    private static final float AX_TITLE_BOTTOM_ABOVE_DOTS = 88f;
    private static final float AX_SIDE_BUTTON = 325f;
    private static final float AX_TITLE_PX = 58f;
    private static final float AX_SUBTITLE_PX = 38f;
    private static final float AX_LABEL_PX = 42f;
    private boolean mAxPlaced;
    private boolean mAxPlacing;
    @Nullable private Point mAxSensor;
    private float mAxSensorRadius;
    private float mAxScale = 1f;
    private int mAxCenterX;
    private int mAxCenterY;
    @Nullable private Drawable mAxFingerprint;
    private boolean mAxFingerprintShown;
    private float mAxFingerprintAlpha;
    @Nullable private ValueAnimator mAxFingerprintFade;
    private boolean mAxEmergencySaved;
    @Nullable private Drawable mStockEmergencyBackground;
    private final Rect mStockEmergencyPadding = new Rect();
    private float mStockEmergencyTextPx;
    private int mStockEmergencyMaxWidth;
    @Nullable private android.content.res.ColorStateList mStockEmergencyColor;

    private List<Integer> mNumbers = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 0);
    private final List<Integer> mDefaultNumbers = List.of(mNumbers.toArray(new Integer[0]));

    public KeyguardPINView(Context context) {
        this(context, null);
    }

    public KeyguardPINView(Context context, AttributeSet attrs) {
        super(context, attrs);
        mDisappearAnimationUtils = new DisappearAnimationUtils(context,
                125, 0.6f /* translationScale */,
                0.45f /* delayScale */, AnimationUtils.loadInterpolator(
                        mContext, android.R.interpolator.fast_out_linear_in));
        mDisappearAnimationUtilsLocked = new DisappearAnimationUtils(context,
                (long) (125 * KeyguardPatternView.DISAPPEAR_MULTIPLIER_LOCKED),
                0.6f /* translationScale */,
                0.45f /* delayScale */, AnimationUtils.loadInterpolator(
                       mContext, android.R.interpolator.fast_out_linear_in));
        mDisappearYTranslation = getResources().getDimensionPixelSize(
                R.dimen.disappear_y_translation);
        mYTrans = getResources().getDimensionPixelSize(R.dimen.pin_view_trans_y_entry);
        mYTransOffset = getResources().getDimensionPixelSize(R.dimen.pin_view_trans_y_entry_offset);
    }

    /** Use motion layout (new bouncer implementation) if LOCKSCREEN_ENABLE_LANDSCAPE flag is
     *  enabled, instead of constraint layout (old bouncer implementation) */
    public void setIsLockScreenLandscapeEnabled(boolean isLockScreenLandscapeEnabled) {
        mIsSmallLockScreenLandscapeEnabled = isLockScreenLandscapeEnabled;
        findContainerLayout();
    }

    private void findContainerLayout() {
        if (mIsSmallLockScreenLandscapeEnabled) {
            mContainerMotionLayout = findViewById(R.id.pin_container);
            if (mContainerMotionLayout != null) {
                // A state change lays the children out again on its own.
                mContainerMotionLayout.addTransitionListener(new TransitionAdapter() {
                    @Override
                    public void onTransitionChange(MotionLayout layout, int start, int end,
                            float progress) {
                        placeAxViews();
                    }

                    @Override
                    public void onTransitionCompleted(MotionLayout layout, int state) {
                        placeAxViews();
                    }
                });
            }
        } else {
            mContainerConstraintLayout = findViewById(R.id.pin_container);
        }
    }


    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        updateMargins();
        updateAxPlaced();
    }

    void onDevicePostureChanged(@DevicePostureInt int posture) {
        if (mLastDevicePosture == posture) return;
        mLastDevicePosture = posture;

        if (mIsSmallLockScreenLandscapeEnabled) {
            boolean useSplitBouncerAfterFold =
                    mLastDevicePosture == DEVICE_POSTURE_CLOSED
                    && getResources().getConfiguration().orientation == ORIENTATION_LANDSCAPE
                    && getResources().getBoolean(R.bool.update_bouncer_constraints);

            if (mAlreadyUsingSplitBouncer != useSplitBouncerAfterFold) {
                updateConstraints(useSplitBouncerAfterFold);
            }
        }

        updateMargins();
        updateAxPlaced();
    }

    @Override
    void applyAxStyle(AxIosBouncerStyle style) {
        super.applyAxStyle(style);
        updateAxPlaced();
    }

    @Override
    boolean isAxCancelShown() {
        return mAxPlaced && mPasswordEntry.getAxLength() == 0;
    }

    /** Whether the page is in the glass arrangement (glass style on, upright phone). */
    boolean isAxPlaced() {
        return mAxPlaced;
    }

    /** Where the under-display sensor is on the screen; null without one. */
    void setAxSensor(@Nullable Point center, float radius) {
        if (Objects.equals(mAxSensor, center) && mAxSensorRadius == radius) return;
        mAxSensor = center == null ? null : new Point(center);
        mAxSensorRadius = radius;
        updateAxPlaced();
        requestLayout();
        invalidate();
    }

    /** Shows the fingerprint icon on the sensor (a press there unlocks). */
    void setAxFingerprintShown(boolean shown) {
        if (mAxFingerprintShown == shown) return;
        mAxFingerprintShown = shown;
        if (mAxFingerprintFade != null) mAxFingerprintFade.cancel();
        if (shown && mAxFingerprint == null) {
            Drawable icon = getContext().getDrawable(R.drawable.ic_fingerprint);
            if (icon != null) {
                mAxFingerprint = icon.mutate();
                mAxFingerprint.setTint(Color.WHITE);
            }
        }
        mAxFingerprintFade = ValueAnimator.ofFloat(mAxFingerprintAlpha, shown ? 1f : 0f);
        mAxFingerprintFade.setDuration(shown ? 260L : 120L);
        mAxFingerprintFade.addUpdateListener(a -> {
            mAxFingerprintAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        mAxFingerprintFade.start();
    }

    private void updateAxPlaced() {
        if (mViews == null) return;
        final Rect screen =
                getResources().getConfiguration().windowConfiguration.getMaxBounds();
        final int w = screen.width();
        final int h = screen.height();
        final boolean sensorFits = mAxSensor == null || mAxSensor.y > h * 0.8f;
        // Tablets, landscape and half folded phones keep the stock arrangement.
        final boolean placed = isAxIosStyle() && w > 0 && h >= w * 1.9f && sensorFits
                && mLastDevicePosture != DEVICE_POSTURE_HALF_OPENED;
        mAxScale = w / AX_DESIGN_WIDTH;
        mAxCenterX = mAxSensor != null ? mAxSensor.x : w / 2;
        mAxCenterY = mAxSensor != null ? mAxSensor.y : Math.round(h * 0.88f);
        final boolean changed = placed != mAxPlaced;
        mAxPlaced = placed;
        for (NumPadKey key : getButtons()) {
            if (key != null) key.setAxPlaced(placed);
        }
        final BouncerMessageView message = findViewById(R.id.bouncer_message_view);
        if (message != null) {
            if (message.getPrimaryMessageView() != null) {
                message.getPrimaryMessageView().setAxGlass(placed, AX_TITLE_PX * mAxScale);
            }
            if (message.getSecondaryMessageView() != null) {
                message.getSecondaryMessageView().setAxGlass(placed, AX_SUBTITLE_PX * mAxScale);
            }
        }
        mPasswordEntry.setAxLengthListener(placed ? this::updateAxDeleteLabel : null);
        updateAxDeleteLabel();
        styleAxEmergency(placed);
        if (changed) {
            if (!placed && mContainerMotionLayout != null) {
                mContainerMotionLayout.jumpToState(mContainerMotionLayout.getCurrentState());
            }
            requestLayout();
            invalidate();
        }
    }

    private void updateAxDeleteLabel() {
        final NumPadButton delete = findViewById(R.id.delete_button);
        if (delete == null) return;
        if (!mAxPlaced) {
            delete.setAxLabel(null, 0f);
            return;
        }
        delete.setAxLabel(getContext().getString(isAxCancelShown()
                ? com.android.internal.R.string.cancel
                : R.string.keyboardview_keycode_delete), AX_LABEL_PX * mAxScale);
    }

    /** Emergency: plain white text at the left of the sensor, never on top of it. */
    private void styleAxEmergency(boolean placed) {
        final Button button = findViewById(R.id.emergency_call_button);
        if (button == null) return;
        if (placed) {
            if (!mAxEmergencySaved) {
                mAxEmergencySaved = true;
                mStockEmergencyBackground = button.getBackground();
                mStockEmergencyPadding.set(button.getPaddingLeft(), button.getPaddingTop(),
                        button.getPaddingRight(), button.getPaddingBottom());
                mStockEmergencyTextPx = button.getTextSize();
                mStockEmergencyMaxWidth = button.getMaxWidth();
                mStockEmergencyColor = button.getTextColors();
            }
            final int pad = Math.round(20f * mAxScale);
            button.setBackground(null);
            button.setPadding(pad, 0, pad, 0);
            button.setTextColor(Color.WHITE);
            button.setSingleLine(true);
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setTextSize(TypedValue.COMPLEX_UNIT_PX, AX_LABEL_PX * mAxScale);
            button.setMaxWidth(Math.round(axSensorLeft() - 32f * mAxScale));
        } else if (mAxEmergencySaved) {
            mAxEmergencySaved = false;
            button.setBackground(mStockEmergencyBackground);
            button.setPadding(mStockEmergencyPadding.left, mStockEmergencyPadding.top,
                    mStockEmergencyPadding.right, mStockEmergencyPadding.bottom);
            button.setTextColor(mStockEmergencyColor);
            button.setTextSize(TypedValue.COMPLEX_UNIT_PX, mStockEmergencyTextPx);
            button.setMaxWidth(mStockEmergencyMaxWidth);
        }
    }

    private float axSensorLeft() {
        final float radius = mAxSensor != null && mAxSensorRadius > 0f
                ? mAxSensorRadius : 105f * mAxScale;
        return mAxCenterX - radius;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        placeAxViews();
    }

    /** Puts every part at its place of the design. Does nothing when all is in place. */
    private void placeAxViews() {
        if (!mAxPlaced || mAxPlacing || mViews == null || getHeight() == 0) return;
        mAxPlacing = true;
        final float s = mAxScale;
        final int key = Math.round(getAxStyle().keySizePx(getContext()));
        final float column = Math.max(AX_COLUMN * s, key + 24f * s);
        final float row = Math.max(AX_ROW * s, key + 16f * s);
        final float lastRow = mAxCenterY - AX_LAST_ROW_ABOVE_SENSOR * s;
        for (int i = 1; i <= 4; i++) {
            for (int c = 0; c < 3; c++) {
                final View v = mViews[i][c];
                if (v == null || v.getId() == R.id.delete_button) continue;
                layoutAxCentered(v, mAxCenterX + (c - 1) * column, lastRow - (4 - i) * row,
                        key, key);
            }
        }
        layoutAxCentered(findViewById(R.id.delete_button), mAxCenterX + AX_SIDE_BUTTON * s,
                mAxCenterY, Math.round(300f * s), Math.round(130f * s));

        final float dots = lastRow - 3 * row - AX_DOTS_ABOVE_KEYS * s;
        final View dotsRow = mViews[0][0];
        offsetAx(dotsRow, 0, Math.round(dots - axTop(mPasswordEntry)
                - mPasswordEntry.getHeight() / 2f));
        offsetAx(mPasswordEntry, Math.round(mAxCenterX - axLeft(mPasswordEntry)
                - (mPasswordEntry.getPaddingLeft() + mPasswordEntry.getWidth()
                        - mPasswordEntry.getPaddingRight()) / 2f), 0);

        View message = findViewById(R.id.keyguard_bouncer_message_container);
        if (message == null) message = findViewById(R.id.bouncer_message_view);
        if (message != null) {
            offsetAx(message, 0, Math.round(dots - AX_TITLE_BOTTOM_ABOVE_DOTS * s
                    - axTop(message) - message.getHeight()));
        }

        final View emergency = findViewById(R.id.emergency_call_button);
        if (emergency != null && mEcaView != null) {
            offsetAx(mEcaView, 0, Math.round(mAxCenterY - axTop(emergency)
                    - emergency.getHeight() / 2f));
            final float half = emergency.getWidth() / 2f;
            final float edge = 16f * s;
            final float x = Math.max(edge + half, Math.min(axSensorLeft() - edge - half,
                    mAxCenterX - AX_SIDE_BUTTON * s));
            offsetAx(emergency, Math.round(x - axLeft(emergency) - half), 0);
        }
        mAxPlacing = false;
    }

    private void layoutAxCentered(@Nullable View v, float cx, float cy, int w, int h) {
        if (v == null || !(v.getParent() instanceof View)) return;
        final View parent = (View) v.getParent();
        final int left = Math.round(cx - w / 2f) - axLeft(parent);
        final int top = Math.round(cy - h / 2f) - axTop(parent);
        v.layout(left, top, left + w, top + h);
    }

    private static void offsetAx(View v, int dx, int dy) {
        if (dx != 0) v.offsetLeftAndRight(dx);
        if (dy != 0) v.offsetTopAndBottom(dy);
    }

    /** Left edge in the window at rest (running animations do not count). */
    private static int axLeft(View v) {
        int x = v.getLeft();
        ViewParent p = v.getParent();
        while (p instanceof View) {
            x += ((View) p).getLeft() - ((View) p).getScrollX();
            p = p.getParent();
        }
        return x;
    }

    private static int axTop(View v) {
        int y = v.getTop();
        ViewParent p = v.getParent();
        while (p instanceof View) {
            y += ((View) p).getTop() - ((View) p).getScrollY();
            p = p.getParent();
        }
        return y;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (!mAxPlaced || mAxFingerprint == null || mAxFingerprintAlpha <= 0f
                || mAxSensor == null) {
            return;
        }
        final int h = Math.round(1.5f * (mAxSensorRadius > 0f ? mAxSensorRadius : 105f * mAxScale));
        final int w = h * mAxFingerprint.getIntrinsicWidth()
                / Math.max(1, mAxFingerprint.getIntrinsicHeight());
        final int left = mAxSensor.x - axLeft(this) - w / 2;
        final int top = mAxSensor.y - axTop(this) - h / 2;
        mAxFingerprint.setBounds(left, top, left + w, top + h);
        mAxFingerprint.setAlpha(Math.round(235f * mAxFingerprintAlpha));
        mAxFingerprint.draw(canvas);
    }

    @Override
    protected void resetState() {
    }

    @Override
    protected int getPasswordTextViewId() {
        return R.id.pinEntry;
    }

    private void updateMargins() {
        // Re-apply everything to the keys...
        int bottomMargin = mContext.getResources().getDimensionPixelSize(
                R.dimen.num_pad_entry_row_margin_bottom);
        int rightMargin = mContext.getResources().getDimensionPixelSize(
                R.dimen.num_pad_key_margin_end);
        String ratio = mContext.getResources().getString(R.string.num_pad_key_ratio);

        // mView contains all Views that make up the PIN pad; row0 = the entry test field, then
        // rows 1-4 contain the buttons. Iterate over all views that make up the buttons in the pad,
        // and re-set all the margins.
        for (int row = 1; row < 5; row++) {
            for (int column = 0; column < 3; column++) {
                View key = mViews[row][column];

                ConstraintLayout.LayoutParams lp =
                        (ConstraintLayout.LayoutParams) key.getLayoutParams();

                lp.dimensionRatio = ratio;

                // Don't set any margins on the last row of buttons.
                if (row != 4) {
                    lp.bottomMargin = bottomMargin;
                }

                // Don't set margins on the rightmost buttons.
                if (column != 2) {
                    lp.rightMargin = rightMargin;
                }

                key.setLayoutParams(lp);
            }
        }

        if (mIsSmallLockScreenLandscapeEnabled) {
            updateHalfFoldedConstraints();
        } else {
            updateHalfFoldedGuideline();
        }
    }

    private void updateHalfFoldedConstraints() {
        // Update the constraints based on the device posture...
        if (mAlreadyUsingSplitBouncer) return;

        boolean shouldCollapsePin =
                mLastDevicePosture == DEVICE_POSTURE_HALF_OPENED
                        && mContext.getResources().getConfiguration().orientation
                        == ORIENTATION_PORTRAIT;

        int expectedMotionLayoutState = shouldCollapsePin
                ? R.id.half_folded_single_constraints
                : R.id.single_constraints;

        transitionToMotionLayoutState(expectedMotionLayoutState);
    }

    // TODO (b/293252410) - this method can be removed when the flag is enabled/removed
    private void updateHalfFoldedGuideline() {
        // Update the guideline based on the device posture...
        float halfOpenPercentage =
                mContext.getResources().getFloat(R.dimen.half_opened_bouncer_height_ratio);

        ConstraintSet cs = new ConstraintSet();
        cs.clone(mContainerConstraintLayout);
        cs.setGuidelinePercent(R.id.pin_pad_top_guideline,
                mLastDevicePosture == DEVICE_POSTURE_HALF_OPENED ? halfOpenPercentage : 0.0f);
        cs.applyTo(mContainerConstraintLayout);
    }

    private void transitionToMotionLayoutState(int state) {
        if (mContainerMotionLayout.getCurrentState() != state) {
            mContainerMotionLayout.transitionToState(state);
        }
    }

    /** Updates the keyguard view's constraints (single or split constraints).
     *  Split constraints are only used for small landscape screens.
     *  Only called when flag LANDSCAPE_ENABLE_LOCKSCREEN is enabled. */
    @Override
    protected void updateConstraints(boolean useSplitBouncer) {
        if (!mIsSmallLockScreenLandscapeEnabled) return;

        mAlreadyUsingSplitBouncer = useSplitBouncer;

        if (useSplitBouncer) {
            mContainerMotionLayout.jumpToState(R.id.split_constraints);
            mContainerMotionLayout.setMaxWidth(Integer.MAX_VALUE);
        } else {
            boolean useHalfFoldedConstraints =
                    mLastDevicePosture == DEVICE_POSTURE_HALF_OPENED
                            && mContext.getResources().getConfiguration().orientation
                            == ORIENTATION_PORTRAIT;

            if (useHalfFoldedConstraints) {
                mContainerMotionLayout.jumpToState(R.id.half_folded_single_constraints);
            } else {
                mContainerMotionLayout.jumpToState(R.id.single_constraints);
            }
            mContainerMotionLayout.setMaxWidth(getResources()
                    .getDimensionPixelSize(R.dimen.keyguard_security_width));
        }
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mBouncerMessageArea = findViewById(R.id.bouncer_message_area);
        mViews = new View[][]{
                new View[]{
                        findViewById(R.id.row0), null, null
                },
                new View[]{
                        findViewById(R.id.key1), findViewById(R.id.key2),
                        findViewById(R.id.key3)
                },
                new View[]{
                        findViewById(R.id.key4), findViewById(R.id.key5),
                        findViewById(R.id.key6)
                },
                new View[]{
                        findViewById(R.id.key7), findViewById(R.id.key8),
                        findViewById(R.id.key9)
                },
                new View[]{
                        findViewById(R.id.delete_button), findViewById(R.id.key0),
                        findViewById(R.id.key_enter)
                },
                new View[]{
                        null, mEcaView, null
                }};
    }

    protected void updatePinScrambling(boolean scramblePin) {
        if (scramblePin || scramblePin != mScramblePin) {
            mScramblePin = scramblePin;
            if (scramblePin) {
                Collections.shuffle(mNumbers);
            } else {
                mNumbers = new ArrayList<>(mDefaultNumbers);
            }
            // get all children who are NumPadKeys
            List<NumPadKey> views = new ArrayList<>();

            // mView contains all Views that make up the PIN pad; row0 = the entry test field, then
            // rows 1-4 contain the buttons. Iterate over all views that make up the buttons in the
            // pad
            for (int row = 1; row < 5; row++) {
                for (int column = 0; column < 3; column++) {
                    View key = mViews[row][column];
                    if (key instanceof NumPadKey) {
                        views.add((NumPadKey) key);
                    }
                }
            }
            // reset the digits in the views
            for (int i = 0; i < mNumbers.size(); i++) {
                NumPadKey view = views.get(i);
                view.setDigit(mNumbers.get(i));
            }
        }
    }

    @Override
    public int getWrongPasswordStringId() {
        return R.string.kg_wrong_pin;
    }

    @Override
    public void startAppearAnimation() {
        resetButtonJelly();
        AxIosBouncerStyle.cancel(this);
        setAlpha(1f);
        setTranslationY(0);
        setScaleX(1f);
        setScaleY(1f);
        if (isAxIosStyle()) {
            startAxAppearAnimation();
            return;
        }
        for (View[] row : mViews) {
            for (View view : row) {
                if (view != null) {
                    AxIosBouncerStyle.cancel(view);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                }
            }
        }
        if (mAppearAnimator.isRunning()) {
            mAppearAnimator.cancel();
        }
        mAppearAnimator.setDuration(ANIMATION_DURATION);
        mAppearAnimator.addUpdateListener(animation -> animate(animation.getAnimatedFraction()));
        mAppearAnimator.addListener(getAnimationListener(CUJ_LOCKSCREEN_PIN_APPEAR));
        mAppearAnimator.start();
    }

    public boolean startDisappearAnimation(boolean needsSlowUnlockTransition,
            final Runnable finishRunnable) {
        if (mAppearAnimator.isRunning()) {
            mAppearAnimator.cancel();
        }

        if (isAxIosStyle()) {
            // iOS: the whole passcode screen comes closer and fades.
            for (View[] row : mViews) {
                for (View view : row) {
                    AxIosBouncerStyle.settle(view);
                }
            }
            AxIosBouncerStyle.settle(mBouncerMessageArea);
            AxIosBouncerStyle.dissolve(this, needsSlowUnlockTransition ? 300L : 170L,
                    finishRunnable, getAnimationListener(CUJ_LOCKSCREEN_PIN_DISAPPEAR));
            return true;
        }

        setTranslationY(0);
        DisappearAnimationUtils disappearAnimationUtils = needsSlowUnlockTransition
                        ? mDisappearAnimationUtilsLocked
                        : mDisappearAnimationUtils;
        disappearAnimationUtils.createAnimation(
                this, 0, 200, mDisappearYTranslation, false,
                mDisappearAnimationUtils.getInterpolator(), () -> {
                    if (finishRunnable != null) {
                        finishRunnable.run();
                    }
                },
                getAnimationListener(CUJ_LOCKSCREEN_PIN_DISAPPEAR));
        return true;
    }

    @Override
    protected int getNumberIndex(int number) {
        if (mScramblePin) {
            return (mNumbers.indexOf(number) + 1) % mNumbers.size();
        }
        return super.getNumberIndex(number);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    /**
     * Axion iOS 26: the message fades in and the keys bounce in row by row (20ms apart) on
     * springs. One-shot; nothing keeps running afterwards.
     */
    private void startAxAppearAnimation() {
        if (mAppearAnimator.isRunning()) {
            mAppearAnimator.cancel();
        }
        placeAxViews();
        AxIosBouncerStyle.fadeIn(mBouncerMessageArea, 0L);
        for (int i = 0; i < mViews.length; i++) {
            for (View view : mViews[i]) {
                if (view == null) {
                    continue;
                }
                if (view instanceof NumPadAnimationListener) {
                    ((NumPadAnimationListener) view).setProgress(1f);
                }
                if (i >= 1 && i <= 4 && !(mAxPlaced && view.getId() == R.id.delete_button)) {
                    AxIosBouncerStyle.bounceIn(view, (i - 1) * 20L);
                } else {
                    AxIosBouncerStyle.fadeIn(view, i == 0 ? 0L : 180L);
                }
            }
        }
    }

    /** Animate subviews according to expansion or time. */
    private void animate(float progress) {
        Interpolator standardDecelerate = Interpolators.STANDARD_DECELERATE;
        Interpolator legacyDecelerate = Interpolators.LEGACY_DECELERATE;
        float standardProgress = standardDecelerate.getInterpolation(progress);

        mBouncerMessageArea.setTranslationY(
                mYTrans - mYTrans * standardProgress);
        mBouncerMessageArea.setAlpha(standardProgress);

        for (int i = 0; i < mViews.length; i++) {
            View[] row = mViews[i];
            for (View view : row) {
                if (view == null) {
                    continue;
                }

                float scaledProgress = legacyDecelerate.getInterpolation(MathUtils.constrain(
                        (progress - 0.075f * i) / (1f - 0.075f * mViews.length),
                        0f,
                        1f
                ));
                view.setAlpha(scaledProgress);
                int yDistance = mYTrans + mYTransOffset * i;
                view.setTranslationY(
                        yDistance - (yDistance * standardProgress));
                if (view instanceof NumPadAnimationListener) {
                    ((NumPadAnimationListener) view).setProgress(scaledProgress);
                }
            }
        }
    }
}
