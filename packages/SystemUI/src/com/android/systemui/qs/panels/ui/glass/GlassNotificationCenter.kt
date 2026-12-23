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

import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.theme.PlatformTheme
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.res.R
import com.android.systemui.shade.axion.AxGlassQsShowing
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayoutController
import dagger.Lazy
import javax.inject.Inject

/** The buttons at the bottom of the notifications when the shade opens on its own. */
@SysUISingleton
class GlassNotificationCenter
@Inject
constructor(
    private val stackController: Lazy<NotificationStackScrollLayoutController>,
    private val activityStarter: ActivityStarter,
    private val notifications: ActiveNotificationsInteractor,
) {
    private fun openSettings() {
        activityStarter.postStartActivityDismissingKeyguard(
            Intent(Settings.ACTION_NOTIFICATION_SETTINGS),
            0,
        )
    }

    /**
     * Adds the buttons for as long as [owner] is in the window. They need a view of their own: that
     * of Quick Settings ends where the list begins.
     *
     * @param separate whether the notifications have the shade for themselves. The buttons at the end
     *   of the list are not shown then. Asked before every frame.
     * @param visible whether the notifications are open now. Asked before every frame.
     */
    fun addButtons(owner: View, separate: () -> Boolean, visible: () -> Boolean) {
        owner.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                private var buttons: ComposeView? = null

                override fun onViewAttachedToWindow(view: View) {
                    // The parents are still being attached.
                    view.post { if (view.isAttachedToWindow && buttons == null) add(view) }
                }

                override fun onViewDetachedFromWindow(view: View) {
                    val old = buttons ?: return
                    buttons = null
                    view.context.mainExecutor.execute { (old.parent as? ViewGroup)?.removeView(old) }
                }

                private fun add(view: View) {
                    val panel =
                        view.rootView.findViewById<ViewGroup>(R.id.notification_panel) ?: return
                    val newButtons = createButtons(panel, separate, visible)
                    buttons = newButtons
                    panel.addView(
                        newButtons,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM,
                        ),
                    )
                }
            }
        )
    }

    private fun createButtons(
        panel: ViewGroup,
        separate: () -> Boolean,
        visible: () -> Boolean,
    ): ComposeView {
        var shown by mutableStateOf(false)
        val listener =
            ViewTreeObserver.OnPreDrawListener {
                // Nothing of the notifications shows while the iOS style Quick Settings do.
                shown = visible() && !AxGlassQsShowing.isShowing()
                stackController.get().view.setFooterReplaced(separate())
                true
            }
        return ComposeView(panel.context).apply {
            id = View.generateViewId()
            addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    private var observer: ViewTreeObserver? = null

                    override fun onViewAttachedToWindow(view: View) {
                        observer = view.viewTreeObserver.also { it.addOnPreDrawListener(listener) }
                    }

                    override fun onViewDetachedFromWindow(view: View) {
                        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
                        observer = null
                        stackController.get().view.setFooterReplaced(false)
                        stackController.get().view.setFixedButtonsBounds(0, 0, 0, 0)
                    }
                }
            )
            setContent { PlatformTheme { Buttons(shown) } }
        }
    }

    @Composable
    private fun Buttons(shown: Boolean) {
        // The height stays the same, so that showing the buttons does not lay the shade out again.
        Box(Modifier.fillMaxWidth().height(76.dp), contentAlignment = Alignment.TopCenter) {
            AnimatedVisibility(visible = shown, enter = fadeIn(), exit = fadeOut()) {
                val clearable by
                    notifications.hasClearableNotifications.collectAsStateWithLifecycle(
                        initialValue = false
                    )
                val keepsSilentSection by
                    notifications.hasNonClearableSilentNotifications.collectAsStateWithLifecycle(
                        initialValue = false
                    )
                DisposableEffect(Unit) {
                    onDispose { stackController.get().view.setFixedButtonsBounds(0, 0, 0, 0) }
                }
                if (clearable) {
                    // One clear glass button with an X, as in ColorOS. The settings stay in the
                    // gear of the shade header.
                    ClearButton(
                        Modifier.onGloballyPositioned {
                            val bounds = it.boundsInWindow()
                            stackController
                                .get()
                                .view
                                .setFixedButtonsBounds(
                                    bounds.left.toInt(),
                                    bounds.top.toInt(),
                                    bounds.right.toInt(),
                                    bounds.bottom.toInt(),
                                )
                        }
                    ) {
                        stackController.get().view.clearAllNotifications(!keepsSilentSection)
                    }
                } else {
                    DisposableEffect(Unit) {
                        stackController.get().view.setFixedButtonsBounds(0, 0, 0, 0)
                        onDispose {}
                    }
                }
            }
        }
    }

    @Composable
    private fun ClearButton(modifier: Modifier, onClick: () -> Unit) {
        val label = stringResource(R.string.glass_qs_clear_notifications)
        // Like ColorOS: the blurred shade shows through a faint veil with a soft rim, a bold X.
        Box(
            modifier
                .width(96.dp)
                .height(46.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(18.dp)) {
                val stroke = 2.2.dp.toPx()
                drawLine(Color.White, Offset.Zero, Offset(size.width, size.height), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), stroke, StrokeCap.Round)
            }
        }
    }
}
