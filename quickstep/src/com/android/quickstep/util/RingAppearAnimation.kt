/*
 * Copyright (C) 2025 The Android Open Source Project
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
package com.android.quickstep.util

import android.graphics.Point
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import app.lawnchair.nexuslauncher.SmartSpaceHostView
import app.lawnchair.smartspace.BcSmartspaceView
import app.lawnchair.smartspace.SmartspaceViewContainer
import com.android.app.animation.Interpolators
import com.android.launcher3.CellLayout
import com.android.launcher3.LauncherAnimUtils.SCALE_PROPERTY
import com.android.launcher3.LauncherAnimUtils.VIEW_ALPHA
import com.android.launcher3.LauncherAnimUtils.VIEW_TRANSLATE_X
import com.android.launcher3.LauncherAnimUtils.VIEW_TRANSLATE_Y
import com.android.launcher3.LauncherRootView
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.Workspace
import com.android.launcher3.anim.PendingAnimation
import kotlin.math.min

/**
 * Animates visible Workspace items and Hotseat (including the bottom search bar) in radial
 * concentric rings during screen unlock, matching Pixel Launcher's unlock entrance curve.
 */
object RingAppearAnimation {

    private const val RING_STAGGER_STEP = 0.08f
    private const val ALPHA_FADE_PORTION = 0.25f
    private const val INITIAL_ICON_SCALE = 0.65f
    private const val INITIAL_TRANSLATE_FACTOR = 0.35f

    data class ViewWithPivot(
        val view: View,
        val pivotX: Float,
        val pivotY: Float,
    )

    private data class VirtualPage(
        val actualPages: List<CellLayout>,
        val width: Int,
        val height: Int,
        val firstPageWidth: Int,
    )

    fun getVisiblePages(workspace: Workspace<*>): List<CellLayout> {
        val indices = workspace.visiblePageIndices
        val pages = ArrayList<CellLayout>(indices.size())
        for (pageIndex in indices) {
            (workspace.getPageAt(pageIndex) as? CellLayout)?.let { pages.add(it) }
        }
        return pages
    }

    fun buildRingAnimation(
        anim: PendingAnimation,
        pages: List<CellLayout>,
        hotseat: View?,
        rootView: LauncherRootView,
        animateSmartspace: Boolean,
        startFraction: Float,
    ) {
        if (pages.isEmpty()) return

        var centerSumX = 0f
        var centerSumY = 0f
        var countedPages = 0
        for (page in pages) {
            val container = page.shortcutsAndWidgets
            val localCenter = floatArrayOf(container.width / 2f, container.height / 2f)
            if (page.isAttachedToWindow && rootView.isAttachedToWindow) {
                Utilities.getDescendantCoordRelativeToAncestor(
                    page,
                    rootView,
                    localCenter,
                    true,
                    false,
                )
            }
            centerSumX += localCenter[0]
            centerSumY += localCenter[1]
            countedPages++
        }
        if (countedPages == 0) return

        val ringPivot = floatArrayOf(centerSumX / countedPages, centerSumY / countedPages)
        val rings = buildViewRingsWithPivots(pages, hotseat, rootView, animateSmartspace, ringPivot)

        val safeStart = startFraction.coerceIn(0f, 0.99f)
        for ((index, ring) in rings.withIndex()) {
            val startProgress = lerp(safeStart, 1f, min(1f, index * RING_STAGGER_STEP))
            val alphaEnd = lerp(startProgress, 1f, ALPHA_FADE_PORTION)
            val alphaInterpolator =
                Interpolators.clampToProgress(Interpolators.LINEAR, startProgress, alphaEnd)
            val motionInterpolator =
                Interpolators.clampToProgress(Interpolators.EMPHASIZED_DECELERATE, startProgress, 1f)

            for (item in ring) {
                val view = item.view
                anim.addFloat(view, VIEW_ALPHA, 0f, 1f, alphaInterpolator)
                anim.addFloat(view, SCALE_PROPERTY, INITIAL_ICON_SCALE, 1f, motionInterpolator)
                anim.addFloat(
                    view,
                    VIEW_TRANSLATE_X,
                    (item.pivotX - view.pivotX) * INITIAL_TRANSLATE_FACTOR,
                    0f,
                    motionInterpolator,
                )
                anim.addFloat(
                    view,
                    VIEW_TRANSLATE_Y,
                    (item.pivotY - view.pivotY) * INITIAL_TRANSLATE_FACTOR,
                    0f,
                    motionInterpolator,
                )
            }
        }
    }

    private fun buildViewRingsWithPivots(
        pages: List<CellLayout>,
        hotseat: View?,
        rootView: ViewGroup,
        animateSmartspace: Boolean,
        ringPivot: FloatArray,
    ): ArrayList<HashSet<ViewWithPivot>> {
        val firstPageWidth = pages.first().countX.coerceAtLeast(1)
        val totalWidth = pages.sumOf { it.countX }
        val maxHeight = pages.maxOf { it.countY }
        val virtualPage = VirtualPage(pages, totalWidth, maxHeight, firstPageWidth)

        val rings = ArrayList<HashSet<ViewWithPivot>>()
        val topLeftView = pages.first().shortcutsAndWidgets.getChildAt(0, 0)
        val startRow =
            if (pages.size == 1 && animateSmartspace && isSmartspaceView(topLeftView)) 1 else 0
        val ringRect = Rect(0, startRow, totalWidth - 1, maxHeight - 1)

        val cornerRing = HashSet<ViewWithPivot>()
        val corners = arrayOf(
            Point(ringRect.left, ringRect.top),
            Point(ringRect.right, ringRect.top),
            Point(ringRect.left, ringRect.bottom),
            Point(ringRect.right, ringRect.bottom),
        )
        for (corner in corners) {
            addCellIfPresent(
                rootView,
                virtualPage,
                ringPivot,
                rings,
                animateSmartspace,
                corner.x,
                corner.y,
                cornerRing,
            )
        }
        if (cornerRing.isNotEmpty()) {
            rings.add(cornerRing)
        }

        while (ringRect.top <= ringRect.bottom && ringRect.left <= ringRect.right) {
            val perimeterRing = HashSet<ViewWithPivot>()
            for (y in ringRect.top..ringRect.bottom) {
                val xIterable: Iterable<Int> =
                    if (y == ringRect.top || y == ringRect.bottom) {
                        ringRect.left..ringRect.right
                    } else {
                        listOf(ringRect.left, ringRect.right)
                    }
                for (x in xIterable) {
                    addCellIfPresent(
                        rootView,
                        virtualPage,
                        ringPivot,
                        rings,
                        animateSmartspace,
                        x,
                        y,
                        perimeterRing,
                    )
                }
            }
            if (perimeterRing.isNotEmpty()) {
                rings.add(perimeterRing)
            }
            ringRect.top += 1
            ringRect.bottom -= 1
            ringRect.left += 1
            ringRect.right -= 1
        }

        if (hotseat != null) {
            val hotseatItem = createViewWithPivot(hotseat, rootView, ringPivot)
            if (rings.isNotEmpty()) {
                rings[0].add(hotseatItem)
            } else {
                rings.add(hashSetOf(hotseatItem))
            }
        }

        return rings
    }

    private fun addCellIfPresent(
        rootView: ViewGroup,
        virtualPage: VirtualPage,
        ringPivot: FloatArray,
        rings: ArrayList<HashSet<ViewWithPivot>>,
        animateSmartspace: Boolean,
        cellX: Int,
        cellY: Int,
        targetRing: HashSet<ViewWithPivot>,
    ) {
        if (cellX < 0 || cellY < 0) return
        val pageIndex = cellX / virtualPage.firstPageWidth
        val localX = cellX % virtualPage.firstPageWidth
        val view = virtualPage.actualPages
            .getOrNull(pageIndex)
            ?.shortcutsAndWidgets
            ?.getChildAt(localX, cellY)
            ?: return

        if (targetRing.any { it.view == view }) return
        for (existingRing in rings) {
            if (existingRing.any { it.view == view }) return
        }
        if (animateSmartspace && isSmartspaceView(view)) return

        targetRing.add(createViewWithPivot(view, rootView, ringPivot))
    }

    private fun createViewWithPivot(
        view: View,
        rootView: ViewGroup,
        ringPivot: FloatArray,
    ): ViewWithPivot {
        val localPivot = ringPivot.clone()
        if (view.isAttachedToWindow && rootView.isAttachedToWindow &&
            view.windowId == rootView.windowId && isDescendantOf(view, rootView)
        ) {
            Utilities.mapCoordInSelfToDescendant(view, rootView, localPivot)
        } else {
            localPivot[0] = view.pivotX
            localPivot[1] = view.pivotY
        }
        return ViewWithPivot(view, localPivot[0], localPivot[1])
    }

    private fun isDescendantOf(view: View, ancestor: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current == ancestor) return true
            current = current.parent as? View
        }
        return false
    }

    fun isSmartspaceView(view: View?): Boolean {
        return view is SmartspaceViewContainer ||
            view is BcSmartspaceView ||
            view is SmartSpaceHostView ||
            view?.id == R.id.search_container_workspace
    }

    private fun lerp(start: Float, stop: Float, fraction: Float): Float {
        return start + (stop - start) * fraction
    }
}
