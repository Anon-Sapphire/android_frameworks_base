/*
 * Copyright (C) 2025 AxionOS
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
package com.android.systemui.axion.volume

import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.os.PowerManager
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentDialog
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.android.axion.compose.lifecycle.repeatWhenAttached
import com.android.compose.theme.PlatformTheme
import com.android.systemui.axion.volume.ui.composable.CompactVolumePill
import com.android.systemui.axion.volume.ui.composable.VolumeStyle
import com.android.systemui.axion.volume.ui.composable.VolumeStyleDispatcher
import com.android.systemui.axion.volume.ui.composable.rememberVolumeStyle
import com.android.systemui.axion.volume.ui.viewmodel.AxionVolumeDialogViewModel
import com.android.systemui.axion.volume.ui.viewmodel.VisibilityState
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.res.R
import com.android.systemui.volume.readVolumePanelVerticalBias
import com.android.systemui.volume.volumePanelVerticalBias
import javax.inject.Inject

class AxionVolumeDialog @Inject constructor(
    @Application private val context: Context,
    private val viewModel: AxionVolumeDialogViewModel,
) : ComponentDialog(context, R.style.Theme_SystemUI_Dialog_Volume) {

    private var wakeLock: PowerManager.WakeLock? = null
    var isExpanded: Boolean = false
    var isLeftSide: Boolean by mutableStateOf(false)
    private var compactSession by mutableIntStateOf(0)

    fun startVolumeSession(compact: Boolean) {
        compactSession = if (compact) compactSession + 1 else 0
    }

    init {
        with(window!!) {
            clearFlags(
                WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
            )
            addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            )
            addPrivateFlags(WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY)
            setType(WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY)
            setWindowAnimations(-1)
            attributes = attributes.apply { title = "AxionVolumeDialog" }
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        setCancelable(false)
        setCanceledOnTouchOutside(true)

        setupContent()
        setupWakeLock()
    }

    fun updateWindowGravity(isLeftSide: Boolean) {
        this.isLeftSide = isLeftSide
    }

    private fun setupContent() {
        val root = FrameLayoutTouchPassthrough(context).apply {
            id = R.id.volume_dialog
            clipChildren = false
            clipToPadding = false
        }
        setContentView(root)
    }

    private fun setupWakeLock() {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "AxionVolumeDialog:WakeLock"
        ).apply { setReferenceCounted(false) }
    }

    var isWakeLockAcquired: Boolean
        get() = wakeLock?.isHeld == true
        set(v) {
            wakeLock?.let {
                if (v && !it.isHeld) it.acquire(10_000L)
                if (!v && it.isHeld) it.release()
            }
        }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (isShowing && e.action == MotionEvent.ACTION_OUTSIDE) {
            if (viewModel.visibilityState == VisibilityState.SHOWING) {
                viewModel.visibilityState = VisibilityState.DISMISSED
            }
            return true
        }
        return false
    }

    private inner class FrameLayoutTouchPassthrough(
        context: Context,
    ) : FrameLayout(context), DialogWindowProvider,
        ViewTreeObserver.OnComputeInternalInsetsListener {

        override val window: Window
            get() = this@AxionVolumeDialog.window!!

        private val contentBounds = Rect()

        private val compose = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)

            repeatWhenAttached {
                setContent {
                    PlatformTheme {
                        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                        val style by rememberVolumeStyle()
                        var motoExpanded by remember { mutableStateOf(false) }
                        val centered = style == VolumeStyle.MOTO && motoExpanded
                        // Axion: the window fills the screen, so the panel height setting moves the content.
                        val positionContext = LocalContext.current
                        val positionFlow = remember(positionContext) {
                            positionContext.volumePanelVerticalBias()
                        }
                        val targetBias by positionFlow.collectAsState(
                            initial = remember(positionContext) {
                                positionContext.readVolumePanelVerticalBias()
                            }
                        )
                        val verticalBias by animateFloatAsState(
                            targetValue = targetBias,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "volume_panel_position",
                        )
                        val vertical = verticalBias * 2f - 1f
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            contentAlignment = when {
                                // The opened Moto panel sits in the middle of the screen.
                                centered -> Alignment.Center
                                isLeftSide != isRtl -> BiasAlignment(-1f, vertical)
                                else -> BiasAlignment(1f, vertical)
                            }
                        ) {
                            Box(
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    val bounds = coords.boundsInWindow()
                                    contentBounds.set(
                                        bounds.left.toInt(),
                                        bounds.top.toInt(),
                                        bounds.right.toInt(),
                                        bounds.bottom.toInt()
                                    )
                                }
                            ) {
                                val panel = @Composable {
                                    VolumeStyleDispatcher(viewModel, style) { motoExpanded = it }
                                }
                                if (compactSession == 0) {
                                    panel()
                                } else {
                                    key(compactSession) {
                                        CompactVolumePill(viewModel, style, panel)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        init {
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsets(
                    WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.statusBars()
                )
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                WindowInsets.CONSUMED
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            viewTreeObserver.addOnComputeInternalInsetsListener(this)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            viewTreeObserver.removeOnComputeInternalInsetsListener(this)
        }

        override fun onComputeInternalInsets(info: ViewTreeObserver.InternalInsetsInfo) {
            info.setTouchableInsets(ViewTreeObserver.InternalInsetsInfo.TOUCHABLE_INSETS_REGION)
            if (!contentBounds.isEmpty) {
                info.touchableRegion.set(Region(contentBounds))
            }
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            return super.dispatchTouchEvent(ev)
        }
    }
}
