/*
 * Copyright (C) 2025 AxionOS Project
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

package com.android.systemui.keyguard.ui.view.layout.sections

import android.content.Context
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.constraintlayout.widget.Barrier
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import com.android.systemui.keyguard.shared.model.KeyguardSection
import com.android.systemui.keyguard.ui.viewmodel.KeyguardClockViewModel
import com.android.systemui.broadcast.BroadcastDispatcher
import com.android.systemui.communal.domain.interactor.WidgetTrampolineInteractor
import com.android.systemui.lockscreen.KeyguardWidgetHostController
import com.android.systemui.lockscreen.LunarisWidgetController
import com.android.systemui.lockscreen.WidgetViewport
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.plugins.FalsingManager
import com.android.systemui.plugins.keyguard.ui.clocks.ClockViewIds
import com.android.systemui.res.R
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.phone.SystemUIDialogFactory
import com.android.systemui.statusbar.policy.ConfigurationController
import com.android.systemui.statusbar.policy.KeyguardStateController
import com.android.systemui.util.WallpaperDepthUtils
import javax.inject.Inject
import com.android.systemui.shared.R as SharedR

class KeyguardWidgetViewSection
@Inject
constructor(
    private val context: Context,
    private val layoutInflater: LayoutInflater,
    private val activityStarter: ActivityStarter,
    private val configurationController: ConfigurationController,
    private val broadcastDispatcher: BroadcastDispatcher,
    private val keyguardClockViewModel: KeyguardClockViewModel,
    private val falsingManager: FalsingManager,
    private val userTracker: UserTracker,
    private val keyguardStateController: KeyguardStateController,
    private val trampolineInteractor: WidgetTrampolineInteractor,
    private val dialogFactory: SystemUIDialogFactory,
) : KeyguardSection() {
    private lateinit var widgetsView: ViewGroup
    private lateinit var controller: KeyguardWidgetHostController
    private var appWidgets: WidgetViewport? = null
    private var appWidgetController: LunarisWidgetController? = null
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null

    private val isSplitShade: Boolean
        get() = context.resources.getBoolean(R.bool.config_use_split_notification_shade)

    override fun addViews(constraintLayout: ConstraintLayout) {
        widgetsView =
            layoutInflater.inflate(R.layout.keyguard_widgets_area, null, false) as ViewGroup
        constraintLayout.addView(widgetsView)
        appWidgets =
            WidgetViewport(context).apply {
                id = R.id.keyguard_app_widgets
                visibility = View.GONE
                val padding = (16 * resources.displayMetrics.density).toInt()
                setPadding(padding, 0, padding, 0)
                clipToPadding = true
            }
        constraintLayout.addView(appWidgets)
    }

    override fun bindData(constraintLayout: ConstraintLayout) {
        controller = KeyguardWidgetHostController(context, widgetsView, activityStarter, configurationController, broadcastDispatcher)
        controller.init()
        bindAppWidgets(constraintLayout)
    }

    /** App widgets picked in Void Lab. They take the room left between the clock and the lock icon. */
    private fun bindAppWidgets(constraintLayout: ConstraintLayout) {
        val viewport = appWidgets ?: return
        appWidgetController =
            LunarisWidgetController(
                    context,
                    viewport,
                    activityStarter,
                    falsingManager,
                    userTracker,
                    keyguardStateController,
                    trampolineInteractor,
                    dialogFactory,
                )
                .also { it.attach() }
        val listener =
            ViewTreeObserver.OnGlobalLayoutListener {
                val visible = viewport.visibility == View.VISIBLE
                syncNotificationBarrier(constraintLayout, visible)
                if (!visible) return@OnGlobalLayoutListener
                val density = context.resources.displayMetrics.density
                val reserved = (96 * density).toInt()
                val rootBounds = Rect()
                constraintLayout.getBoundsOnScreen(rootBounds, false)
                fun visualBottom(view: View): Int {
                    if (view.visibility != View.VISIBLE || view.alpha == 0f) return 0
                    val bounds = Rect()
                    view.getBoundsOnScreen(bounds, false)
                    var bottom = bounds.bottom - rootBounds.top
                    if (view is ViewGroup) {
                        for (i in 0 until view.childCount) {
                            bottom = maxOf(bottom, visualBottom(view.getChildAt(i)))
                        }
                    }
                    return bottom
                }
                val clockBottom =
                    CLOCK_IDS.mapNotNull { constraintLayout.findViewById<View>(it) }
                        .maxOfOrNull(::visualBottom) ?: 0
                val anchor = constraintLayout.findViewById<View>(R.id.keyguard_app_widget_anchor)
                val params = viewport.layoutParams as? ConstraintLayout.LayoutParams
                if (anchor != null && params != null) {
                    val margin =
                        (8 * density).toInt() + (clockBottom - anchor.bottom).coerceAtLeast(0)
                    if (params.topMargin != margin) {
                        params.topMargin = margin
                        viewport.layoutParams = params
                    }
                }
                val limit =
                    LIMIT_IDS.mapNotNull { constraintLayout.findViewById<View>(it) }
                        .filter { it.visibility != View.GONE && it.top > 0 }
                        .minOfOrNull { it.top } ?: (constraintLayout.height - reserved)
                viewport.maximumHeight =
                    minOf(
                            (constraintLayout.height * 0.45f).toInt(),
                            limit - viewport.top - reserved,
                        )
                        .coerceAtLeast(0)
            }
        layoutListener = listener
        constraintLayout.viewTreeObserver.addOnGlobalLayoutListener(listener)
    }

    /** Notifications start below the app widgets only while those are on screen. */
    private fun syncNotificationBarrier(constraintLayout: ConstraintLayout, visible: Boolean) {
        val barrier =
            constraintLayout.findViewById<View>(R.id.smart_space_barrier_bottom) as? Barrier
                ?: return
        val ids = barrier.referencedIds
        val present = R.id.keyguard_app_widgets in ids
        if (visible == present) return
        barrier.referencedIds =
            if (visible) ids + R.id.keyguard_app_widgets
            else ids.filter { it != R.id.keyguard_app_widgets }.toIntArray()
        barrier.requestLayout()
    }

    override fun applyConstraints(constraintSet: ConstraintSet) {
        constraintSet.apply {
            connect(
                R.id.keyguard_widgets_area,
                ConstraintSet.TOP,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL,
                ConstraintSet.BOTTOM,
            )
            connect(
                R.id.keyguard_widgets_area,
                ConstraintSet.START,
                ConstraintSet.PARENT_ID,
                ConstraintSet.START,
            )
            connect(
                R.id.keyguard_widgets_area,
                ConstraintSet.END,
                ConstraintSet.PARENT_ID,
                ConstraintSet.END,
            )
            constrainWidth(R.id.keyguard_widgets_area, ConstraintSet.MATCH_CONSTRAINT)
            constrainMaxWidth(
                R.id.keyguard_widgets_area,
                context.resources.getDimensionPixelSize(R.dimen.shade_panel_width),
            )
            val centered = !isSplitShade || keyguardClockViewModel.clockShouldBeCentered.value
            setHorizontalBias(R.id.keyguard_widgets_area, if (centered) 0.5f else 0f)
            if (::controller.isInitialized) {
                controller.clockCentered = centered
            }
            constrainHeight(R.id.keyguard_widgets_area, ConstraintSet.WRAP_CONTENT)
            val density = context.resources.displayMetrics.density
            constrainMaxHeight(
                R.id.keyguard_widgets_area,
                (KeyguardWidgetHostController.MAX_CONTAINER_HEIGHT_DP * density).toInt(),
            )

            createBarrier(
                R.id.smart_space_barrier_bottom,
                Barrier.BOTTOM,
                0,
                *if (appWidgets?.visibility == View.VISIBLE) {
                    intArrayOf(R.id.keyguard_widgets_area, R.id.keyguard_app_widgets)
                } else {
                    intArrayOf(R.id.keyguard_widgets_area)
                }
            )

            val gap = (8 * density).toInt()
            createBarrier(
                R.id.keyguard_app_widget_anchor,
                Barrier.BOTTOM,
                0,
                *(CONTENT_IDS +
                    if (isSplitShade) intArrayOf(R.id.status_view_media_container)
                    else intArrayOf()),
            )
            getConstraint(R.id.keyguard_app_widget_anchor).layout.mBarrierAllowsGoneWidgets = false
            val id = R.id.keyguard_app_widgets
            connect(id, ConstraintSet.TOP, R.id.keyguard_app_widget_anchor, ConstraintSet.BOTTOM, gap)
            connect(id, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            connect(
                id,
                ConstraintSet.END,
                if (isSplitShade) R.id.split_shade_guideline else ConstraintSet.PARENT_ID,
                ConstraintSet.END,
            )
            constrainWidth(id, ConstraintSet.MATCH_CONSTRAINT)
            constrainMaxWidth(
                id,
                context.resources.getDimensionPixelSize(R.dimen.shade_panel_width),
            )
            constrainHeight(id, ConstraintSet.WRAP_CONTENT)
            setVisibilityMode(id, ConstraintSet.VISIBILITY_MODE_IGNORE)
            setElevation(id, WallpaperDepthUtils.ABOVE_DEPTH_SUBJECT_Z)
        }
    }

    override fun removeViews(constraintLayout: ConstraintLayout) {
        layoutListener?.let {
            constraintLayout.viewTreeObserver.removeOnGlobalLayoutListener(it)
        }
        layoutListener = null
        appWidgetController?.detach()
        appWidgetController = null
        appWidgets?.let(constraintLayout::removeView)
        appWidgets = null
        constraintLayout.findViewById<View>(R.id.keyguard_app_widget_anchor)
            ?.let(constraintLayout::removeView)
        controller.dispose()
    }

    private companion object {
        val CLOCK_IDS =
            listOf(
                R.id.clock_ls,
                R.id.dynamic_clock_ls,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE,
            )
        val LIMIT_IDS =
            listOf(
                R.id.device_entry_icon_view,
                R.id.keyguard_indication_area,
                R.id.start_button,
                R.id.end_button,
                R.id.ambient_indication_container,
            )
        val CONTENT_IDS =
            intArrayOf(
                R.id.clock_ls,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL,
                ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE,
                R.id.keyguard_slice_view,
                R.id.keyguard_weather,
                R.id.default_weather_image,
                R.id.default_weather_text,
                R.id.keyguard_info_widgets,
                SharedR.id.bc_smartspace_view,
                SharedR.id.date_smartspace_view,
                SharedR.id.date_smartspace_view_large,
            )
    }
}

