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

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.systemui.camera.CameraGestureHelper
import com.android.systemui.common.shared.model.Icon as IconModel
import com.android.systemui.common.ui.compose.Icon as SystemUiIcon
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.qs.panels.ui.viewmodel.LunarisFlashlightSliderViewModel
import com.android.systemui.res.R
import com.android.systemui.shade.axion.AxShadeBackdrop
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayoutController
import dagger.Lazy
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

/** What surrounds the notifications when the shade opens on its own. */
@SysUISingleton
class GlassNotificationCenter
@Inject
constructor(
    private val stackController: Lazy<NotificationStackScrollLayoutController>,
    private val cameraGestureHelper: Lazy<CameraGestureHelper>,
    private val activityStarter: ActivityStarter,
    private val flashlight: LunarisFlashlightSliderViewModel,
    private val notifications: ActiveNotificationsInteractor,
) {
    val count: Flow<Int> = notifications.allNotificationsCount
    val clearable: Flow<Boolean> = notifications.hasClearableNotifications
    val keepsSilentSection: Flow<Boolean> = notifications.hasNonClearableSilentNotifications

    fun clearAll(hideSilentSection: Boolean) {
        stackController.get().view.clearAllNotifications(hideSilentSection)
    }

    private fun openCamera() {
        activityStarter.postStartActivityDismissingKeyguard(
            cameraGestureHelper.get().getStartCameraIntent(),
            0,
        )
    }

    /**
     * Adds the flashlight and the camera below the notifications for as long as [owner] is in the
     * window. They need a view of their own: that of Quick Settings ends where the list begins.
     *
     * @param visible whether the notifications are open now. Asked before every frame.
     * @param notificationsSide whether the shade is on the notifications, however far it is open.
     */
    fun addButtons(
        owner: View,
        dark: () -> Boolean,
        blueAccent: () -> Boolean,
        visible: () -> Boolean,
        notificationsSide: () -> Boolean,
    ) {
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
                    val newButtons =
                        createButtons(panel, dark, blueAccent, visible, notificationsSide)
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
        dark: () -> Boolean,
        blueAccent: () -> Boolean,
        visible: () -> Boolean,
        notificationsSide: () -> Boolean,
    ): ComposeView {
        var shown by mutableStateOf(false)
        val density = panel.resources.displayMetrics.density
        val listener =
            ViewTreeObserver.OnPreDrawListener {
                shown = visible() && hasRoom(panel.height, density)
                AxShadeBackdrop.setNotificationsSide(notificationsSide())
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
                        AxShadeBackdrop.setNotificationsSide(false)
                    }
                }
            )
            setContent { GlassQsTheme(dark(), blueAccent()) { Buttons(shown) } }
        }
    }

    /** A long list takes the place of the buttons. */
    private fun hasRoom(panelHeight: Int, density: Float): Boolean {
        val list = stackController.get().view
        return list.topPadding + list.intrinsicContentHeight + FOOTER_HEIGHT_DP * density <
            panelHeight - BUTTONS_TOP_DP * density
    }

    @Composable
    private fun Buttons(shown: Boolean) {
        // The height stays the same, so that showing the buttons does not lay the shade out again.
        Box(Modifier.fillMaxWidth().height(BUTTONS_TOP_DP.dp)) {
            AnimatedVisibility(
                visible = shown,
                enter = fadeIn() + scaleIn(initialScale = 0.6f),
                exit = fadeOut() + scaleOut(targetScale = 0.6f),
            ) {
                val state by flashlight.state.collectAsStateWithLifecycle()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 44.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (flashlight.hasFlashlight) {
                        RoundButton(
                            icon =
                                if (state.enabled) R.drawable.vd_flashlight_on
                                else R.drawable.vd_flashlight_off,
                            label = stringResource(R.string.quick_settings_flashlight_label),
                            lit = state.enabled,
                            onClick = { flashlight.toggle() },
                        )
                    } else {
                        Spacer(Modifier.size(ButtonSize))
                    }
                    RoundButton(
                        icon = R.drawable.ic_camera,
                        label = stringResource(R.string.glass_qs_camera),
                        lit = false,
                        onClick = { openCamera() },
                    )
                }
            }
        }
    }

    @Composable
    private fun RoundButton(icon: Int, label: String, lit: Boolean, onClick: () -> Unit) {
        val fill = if (lit) glassAccent() else LocalGlassQsLook.current.glass.brush
        Box(
            Modifier.size(ButtonSize)
                .glassSurface(CircleShape)
                .background(fill, CircleShape)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            SystemUiIcon(
                icon = IconModel.Resource(icon, null),
                tint = if (lit) MaterialTheme.colorScheme.onPrimary else Color.White,
                modifier = Modifier.size(27.dp).clearAndSetSemantics {},
            )
        }
    }

    private companion object {
        /** The buttons are 56 high and end 40 above the bottom of the screen. */
        const val BUTTONS_TOP_DP = 96
        const val FOOTER_HEIGHT_DP = 72
        val ButtonSize = 56.dp
    }
}
