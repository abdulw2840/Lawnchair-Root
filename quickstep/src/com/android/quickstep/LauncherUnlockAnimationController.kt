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
package com.android.quickstep

import android.graphics.Rect
import android.os.Trace
import android.util.Log
import android.view.View
import app.lawnchair.smartspace.BcSmartspaceView
import app.lawnchair.smartspace.SmartspaceViewContainer
import com.android.app.animation.Interpolators.EMPHASIZED
import com.android.internal.jank.Cuj
import com.android.launcher3.CellLayout
import com.android.launcher3.LauncherAnimUtils.VIEW_TRANSLATE_X
import com.android.launcher3.LauncherAnimUtils.VIEW_TRANSLATE_Y
import com.android.launcher3.LauncherState.NORMAL
import com.android.launcher3.R
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.anim.PendingAnimation
import com.android.launcher3.uioverrides.QuickstepLauncher
import com.android.launcher3.util.EventLogArray
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.quickstep.util.RingAppearAnimation
import com.android.systemui.shared.system.InteractionJankMonitorWrapper
import com.android.systemui.shared.system.smartspace.ILauncherUnlockAnimationController
import com.android.systemui.shared.system.smartspace.SmartspaceState
import java.io.PrintWriter
import java.lang.ref.WeakReference
import kotlin.math.min

/**
 * Coordinates the Launcher unlock entrance animation and smartspace state synchronization
 * with SystemUI via [ILauncherUnlockAnimationController].
 */
class LauncherUnlockAnimationController(
    private val launcher: QuickstepLauncher,
) {
    private val stub = UnlockAnimationStub(this)
    private val unlockAnimLogs = EventLogArray(TAG, 20)
    private val smartspaceState = SmartspaceState()
    private val lockscreenSmartspaceBounds = Rect()

    private var animateSmartspace = false
    private var unlockAnimationStartDelay = 0L
    private var unlockAnimationDuration = DEFAULT_UNLOCK_DURATION_MS

    fun getStub(): ILauncherUnlockAnimationController = stub

    fun onDestroy() {
        launcher.animationCoordinator.getPlaybackController(this)?.dispatchOnCancel()
        SystemUiProxy.INSTANCE.get(launcher).setLauncherUnlockAnimationController(null, null)
    }

    fun dump(prefix: String, writer: PrintWriter) {
        unlockAnimLogs.dump(prefix + "\t" + RING_APPEAR_LOG_PREFIX, writer)
    }

    fun updateSmartspaceState() {
        val smartspaceView = findSmartspaceView()
        smartspaceState.boundsOnScreen.setEmpty()
        if (smartspaceView != null) {
            smartspaceView.getBoundsOnScreen(smartspaceState.boundsOnScreen)
        }
        smartspaceState.selectedPage = (smartspaceView as? BcSmartspaceView)?.getSelectedPage() ?: 0
        val workspace = launcher.workspace
        smartspaceState.visibleOnScreen =
            smartspaceView != null &&
                smartspaceView.isShown &&
                !workspace.isOverlayShown &&
                workspace.destinationPage == 0 &&
                !smartspaceState.boundsOnScreen.isEmpty

        SystemUiProxy.INSTANCE.get(launcher).notifySysuiSmartspaceStateUpdated(smartspaceState)
    }

    private fun handlePrepareForUnlock(
        animateSmartspace: Boolean,
        lockscreenSmartspaceBounds: Rect,
        selectedPage: Int,
    ) {
        this.animateSmartspace = animateSmartspace
        this.lockscreenSmartspaceBounds.set(lockscreenSmartspaceBounds)
        if (selectedPage >= 0) {
            handleSetSmartspaceSelectedPage(selectedPage)
        }
        unlockAnimLogs.addLog("prepareForUnlock", if (animateSmartspace) 1 else 0)
        prepareUnlockAnimation(resetOnly = false)
    }

    private fun handleSetUnlockAmount(amount: Float, forceIfAnimating: Boolean) {
        val coordinator = launcher.animationCoordinator
        val controller = coordinator.getPlaybackController(this) ?: return
        val isRunning = controller.animationPlayer?.isRunning == true
        if (isRunning && !forceIfAnimating) return

        if (amount == 1f) {
            unlockAnimLogs.addLog("setUnlockAmount to 1f, forceIfAnimating", forceIfAnimating)
            controller.pause()
            controller.setPlayFraction(1f)
            controller.dispatchOnEnd()
        } else if (amount in 0f..1f) {
            controller.pause()
            controller.setPlayFraction(amount)
        } else {
            Log.e(TAG, "setUnlockAmount called with unsupported value $amount")
        }
    }

    private fun handlePlayUnlockAnimation(unlocked: Boolean, duration: Long, startDelay: Long) {
        unlockAnimLogs.addLog("playUnlockAnimation", unlocked)
        if (!unlocked) return

        val coordinator = launcher.animationCoordinator
        val safeDuration = duration.coerceAtLeast(1L)
        val safeStartDelay = startDelay.coerceAtLeast(0L)
        if (safeDuration != unlockAnimationDuration || safeStartDelay != unlockAnimationStartDelay) {
            unlockAnimationDuration = safeDuration
            unlockAnimationStartDelay = safeStartDelay
            if (coordinator.getPlaybackController(this) != null) {
                prepareUnlockAnimation(resetOnly = false)
            }
        }

        val controller = coordinator.getPlaybackController(this) ?: return
        if (animateSmartspace) {
            InteractionJankMonitorWrapper.begin(
                launcher.rootView,
                Cuj.CUJ_LAUNCHER_UNLOCK_ENTRANCE_ANIMATION,
            )
        }

        val player = controller.animationPlayer
        val currentFraction = controller.progressFraction
        val remaining = ((1f - currentFraction) * controller.duration).toLong()
        player.setFloatValues(currentFraction, 1f)
        player.duration = if (remaining <= 0L) 0L else min(remaining, controller.duration)
        player.start()
    }

    private fun handleSetSmartspaceSelectedPage(selectedPage: Int) {
        (findSmartspaceView() as? BcSmartspaceView)?.setSelectedPage(selectedPage)
    }

    private fun handleSetSmartspaceVisibility(visibility: Int) {
        findSmartspaceView()?.visibility = visibility
        launcher.onUiChangedWhileSleeping()
    }

    private fun handleDispatchSmartspaceState() {
        updateSmartspaceState()
    }

    private fun prepareUnlockAnimation(resetOnly: Boolean) {
        if (!launcher.isInState(NORMAL) || !launcher.isStarted || resetOnly) {
            return
        }
        val totalDuration = (unlockAnimationDuration + unlockAnimationStartDelay).coerceAtLeast(1L)
        launcher.animationCoordinator.setAnimation(
            this,
            ::buildUnlockAnimation,
            totalDuration,
        )
    }

    private fun buildUnlockAnimation(anim: PendingAnimation) {
        val visiblePages = RingAppearAnimation.getVisiblePages(launcher.workspace)
        val totalDuration = (unlockAnimationDuration + unlockAnimationStartDelay).coerceAtLeast(1L)
        val startFraction = (unlockAnimationStartDelay.toFloat() / totalDuration.toFloat())
            .coerceIn(0f, 0.99f)

        RingAppearAnimation.buildRingAnimation(
            anim = anim,
            pages = visiblePages,
            hotseat = launcher.hotseat,
            rootView = launcher.rootView,
            animateSmartspace = animateSmartspace,
            startFraction = startFraction,
        )

        val smartspaceView = findSmartspaceView()
        if (smartspaceView != null && animateSmartspace && !lockscreenSmartspaceBounds.isEmpty) {
            val homeBounds = Rect()
            smartspaceView.getBoundsOnScreen(homeBounds)
            if (!homeBounds.isEmpty) {
                val clippedContainers = ArrayList<ShortcutAndWidgetContainer>(visiblePages.size)
                for (page in visiblePages) {
                    val container = page.shortcutsAndWidgets
                    if (container.clipChildren) {
                        clippedContainers.add(container)
                        container.clipChildren = false
                    }
                }
                anim.addEndListener {
                    for (container in clippedContainers) {
                        container.clipChildren = true
                    }
                }

                anim.addFloat(
                    smartspaceView,
                    VIEW_TRANSLATE_X,
                    (lockscreenSmartspaceBounds.left - homeBounds.left).toFloat(),
                    0f,
                    EMPHASIZED,
                )
                anim.addFloat(
                    smartspaceView,
                    VIEW_TRANSLATE_Y,
                    (lockscreenSmartspaceBounds.top - homeBounds.top).toFloat(),
                    0f,
                    EMPHASIZED,
                )
            }
        }

        anim.addEndListener { success ->
            if (success && InteractionJankMonitorWrapper.isInstrumenting(
                    Cuj.CUJ_LAUNCHER_UNLOCK_ENTRANCE_ANIMATION,
                )
            ) {
                InteractionJankMonitorWrapper.end(Cuj.CUJ_LAUNCHER_UNLOCK_ENTRANCE_ANIMATION)
            } else if (!success && InteractionJankMonitorWrapper.isInstrumenting(
                    Cuj.CUJ_LAUNCHER_UNLOCK_ENTRANCE_ANIMATION,
                )
            ) {
                InteractionJankMonitorWrapper.cancel(Cuj.CUJ_LAUNCHER_UNLOCK_ENTRANCE_ANIMATION)
            }
            unlockAnimLogs.addLog("Unlock animation ended, success", success)
        }

        if (Trace.isEnabled()) {
            anim.addOnFrameListener { animator ->
                Trace.setCounter("unlock_anim_progress", (animator.animatedFraction * 100).toLong())
            }
        }
    }

    private fun findSmartspaceView(): View? {
        val workspace = launcher.workspace ?: return null
        val firstPage = workspace.getPageAt(0) as? CellLayout
        val topLeft = firstPage?.shortcutsAndWidgets?.getChildAt(0, 0)
        val candidate =
            if (RingAppearAnimation.isSmartspaceView(topLeft)) {
                topLeft
            } else {
                launcher.findViewById(R.id.search_container_workspace)
            }
        return when (candidate) {
            is SmartspaceViewContainer -> candidate.smartspaceView
            else -> candidate?.takeIf { RingAppearAnimation.isSmartspaceView(it) }
        }
    }

    private class UnlockAnimationStub(
        controller: LauncherUnlockAnimationController,
    ) : ILauncherUnlockAnimationController.Stub() {
        private val controllerRef = WeakReference(controller)

        override fun prepareForUnlock(
            animateSmartspace: Boolean,
            lockscreenSmartspaceBounds: Rect,
            selectedPage: Int,
        ) {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handlePrepareForUnlock(
                    animateSmartspace,
                    Rect(lockscreenSmartspaceBounds),
                    selectedPage,
                )
            }
        }

        override fun setUnlockAmount(amount: Float, forceIfAnimating: Boolean) {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handleSetUnlockAmount(amount, forceIfAnimating)
            }
        }

        override fun playUnlockAnimation(unlocked: Boolean, duration: Long, startDelay: Long) {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handlePlayUnlockAnimation(unlocked, duration, startDelay)
            }
        }

        override fun setSmartspaceSelectedPage(selectedPage: Int) {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handleSetSmartspaceSelectedPage(selectedPage)
            }
        }

        override fun setSmartspaceVisibility(visibility: Int) {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handleSetSmartspaceVisibility(visibility)
            }
        }

        override fun dispatchSmartspaceStateToSysui() {
            MAIN_EXECUTOR.execute {
                controllerRef.get()?.handleDispatchSmartspaceState()
            }
        }
    }

    companion object {
        private const val TAG = "LauncherUnlock"
        private const val RING_APPEAR_LOG_PREFIX = "RingAppearAnimation\t"
        private const val DEFAULT_UNLOCK_DURATION_MS = 200L
    }
}
