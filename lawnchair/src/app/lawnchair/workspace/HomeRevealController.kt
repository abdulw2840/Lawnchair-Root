package app.lawnchair.workspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BaseActivity.INVISIBLE_ALL
import com.android.launcher3.CellLayout
import com.android.launcher3.LauncherState
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.ScreenOnTracker
import com.android.launcher3.views.FloatingIconViewCompanion
import com.android.quickstep.util.ScalingWorkspaceRevealAnim

/**
 * Coordinates genuine phone-unlock workspace reveal animations and conditional,
 * lifecycle-safe visibility recovery without interfering with native ROM/Android
 * app-to-home closing transitions.
 */
class HomeRevealController(
    private val launcher: LawnchairLauncher,
) : ScreenOnTracker.ScreenOnListener {

    private var screenOnTracker: ScreenOnTracker? = null
    private var activeRevealAnimator: AnimatorSet? = null
    private val animatedViews = ArrayList<View>()

    private var pendingUnlockRevealAtMs = 0L
    private var lastUnlockRevealPlayedAtMs = 0L

    fun register() {
        val tracker = ScreenOnTracker.INSTANCE.get(launcher)
        screenOnTracker = tracker
        tracker.addListener(this)
    }

    fun unregister() {
        screenOnTracker?.removeListener(this)
        screenOnTracker = null
        cancelActiveReveal(restoreImmediately = true)
    }

    fun onActivityPaused() {
        val km = launcher.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val pm = launcher.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (km?.isKeyguardLocked == true || pm?.isInteractive == false) {
            pendingUnlockRevealAtMs = SystemClock.uptimeMillis()
        }
        cancelActiveReveal(restoreImmediately = true)
        TransitionDiagnostics.logLifecycle(launcher, "onPause", "unlockPending=${pendingUnlockRevealAtMs > 0L}")
    }

    override fun onScreenOnChanged(isScreenOn: Boolean) {
        if (!isScreenOn) {
            pendingUnlockRevealAtMs = SystemClock.uptimeMillis()
            cancelActiveReveal(restoreImmediately = true)
        }
    }

    override fun onUserPresent() {
        launcher.mainExecutor.execute {
            if (launcher.isDestroyed) return@execute
            pendingUnlockRevealAtMs = SystemClock.uptimeMillis()
            TransitionDiagnostics.logLifecycle(launcher, "onUserPresent")
            maybePlayUnlockRevealIfResumed(isFromUserPresent = true)
        }
    }

    fun onHomeNewIntent(hasGestureContract: Boolean) {
        TransitionDiagnostics.logLifecycle(launcher, "onNewIntent", "hasGnc=$hasGestureContract")
        if (!hasGestureContract) {
            recoverStuckHomeVisibilityIfNeeded("onNewIntent")
            maybePlayUnlockRevealIfResumed(isFromUserPresent = false)
        }
    }

    fun onActivityResumed() {
        TransitionDiagnostics.logLifecycle(launcher, "onResume")
        recoverStuckHomeVisibilityIfNeeded("onResume")
        maybePlayUnlockRevealIfResumed(isFromUserPresent = false)
    }

    fun onStateChanged(state: LauncherState, isEnd: Boolean) {
        if (state != LauncherState.NORMAL) {
            cancelActiveReveal(restoreImmediately = true)
        } else if (isEnd) {
            recoverStuckHomeVisibilityIfNeeded("onStateSetEnd")
        }
    }

    private fun maybePlayUnlockRevealIfResumed(isFromUserPresent: Boolean) {
        if (!launcher.hasBeenResumed() || !launcher.isStarted) return
        if (!launcher.isInState(LauncherState.NORMAL)) return
        if (!ValueAnimator.areAnimatorsEnabled()) return

        val km = launcher.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isKeyguardLocked == true) return
        if (launcher.workspace?.isOverlayShown == true) return
        if (launcher.stateManager.isInTransition) return

        val now = SystemClock.uptimeMillis()
        val hasRecentUnlock = pendingUnlockRevealAtMs > 0L &&
            (now - pendingUnlockRevealAtMs) <= UNLOCK_PENDING_WINDOW_MS
        if (!hasRecentUnlock && !isFromUserPresent) {
            return
        }

        pendingUnlockRevealAtMs = 0L
        if (now - lastUnlockRevealPlayedAtMs >= REVEAL_COOLDOWN_MS) {
            lastUnlockRevealPlayedAtMs = now
            playUnlockReveal()
        }
    }

    private fun playUnlockReveal() {
        val workspace = launcher.workspace ?: return
        val hotseat = launcher.hotseat ?: return
        val currentPage = workspace.getChildAt(workspace.currentPage) as? CellLayout

        cancelActiveReveal(restoreImmediately = true)
        recoverStuckHomeVisibilityIfNeeded("unlockReveal")

        val set = AnimatorSet()
        val tracked = ArrayList<View>()
        val items = collectRevealTargets(currentPage, hotseat)
        if (items.isEmpty()) return

        items.forEach { target ->
            val v = target.view
            tracked.add(v)
            v.pivotX = v.width * 0.5f
            v.pivotY = v.height * 0.5f
            v.scaleX = target.startScale
            v.scaleY = target.startScale
            v.translationY = target.startTranslationY
            v.alpha = target.startAlpha

            val anim = AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(v, View.SCALE_X, target.startScale, 1f),
                    ObjectAnimator.ofFloat(v, View.SCALE_Y, target.startScale, 1f),
                    ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, target.startTranslationY, 0f),
                    ObjectAnimator.ofFloat(v, View.ALPHA, target.startAlpha, 1f),
                )
                duration = UNLOCK_REVEAL_DURATION_MS
                startDelay = target.delayMs
                interpolator = UNLOCK_INTERPOLATOR
            }
            set.play(anim)
        }

        TransitionDiagnostics.logRecovery(launcher, "playUnlockReveal", "targets=${items.size}")
        launchTrackedReveal(set, tracked)
    }

    private fun launchTrackedReveal(set: AnimatorSet, views: List<View>) {
        animatedViews.clear()
        animatedViews.addAll(views)
        set.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    restoreOwnedRevealViews(views)
                    if (activeRevealAnimator === set) {
                        activeRevealAnimator = null
                    }
                }

                override fun onAnimationEnd(animation: Animator) {
                    restoreOwnedRevealViews(views)
                    if (activeRevealAnimator === set) {
                        activeRevealAnimator = null
                    }
                }
            },
        )
        activeRevealAnimator = set
        set.start()
    }

    fun cancelActiveReveal(restoreImmediately: Boolean) {
        val current = activeRevealAnimator ?: return
        activeRevealAnimator = null
        current.cancel()
        if (restoreImmediately && animatedViews.isNotEmpty()) {
            restoreOwnedRevealViews(animatedViews.toList())
        }
    }

    private fun restoreOwnedRevealViews(views: List<View>) {
        views.forEach { v ->
            v.scaleX = 1f
            v.scaleY = 1f
            v.translationY = 0f
            v.alpha = 1f
        }
        animatedViews.removeAll(views.toSet())
    }

    private fun recoverStuckHomeVisibilityIfNeeded(trigger: String) {
        if (!launcher.isInState(LauncherState.NORMAL)) return
        if (activeRevealAnimator != null) return
        if (launcher.stateManager.isInTransition) return
        val activeIconSurface = AbstractFloatingView.getTopOpenViewWithType(
            launcher,
            AbstractFloatingView.TYPE_ICON_SURFACE,
        )
        if (activeIconSurface != null) return

        var recoveredFlags = false
        if (!LawnchairApp.isRecentsEnabled && launcher.isForceInvisible) {
            launcher.clearForceInvisibleFlag(INVISIBLE_ALL)
            launcher.resumeExpensiveViewUpdates()
            recoveredFlags = true
        }

        val workspace = launcher.workspace
        val hotseat = launcher.hotseat
        var recoveredContainers = false
        var needsStateReapply = false

        if (workspace != null && (workspace.visibility != View.VISIBLE || workspace.alpha <= 0f)) {
            workspace.visibility = View.VISIBLE
            workspace.alpha = 1f
            recoveredContainers = true
            needsStateReapply = true
        }

        val currentPage = workspace?.getChildAt(workspace.currentPage) as? CellLayout
        val pageContainer = currentPage?.shortcutsAndWidgets
        if (pageContainer != null && (pageContainer.visibility != View.VISIBLE || pageContainer.alpha <= 0f)) {
            pageContainer.visibility = View.VISIBLE
            pageContainer.alpha = 1f
            recoveredContainers = true
            needsStateReapply = true
        }

        if (hotseat != null && (hotseat.visibility != View.VISIBLE || hotseat.alpha <= 0f)) {
            hotseat.visibility = View.VISIBLE
            hotseat.alpha = 1f
            recoveredContainers = true
            needsStateReapply = true
        }

        var restoredSlots = 0
        if (pageContainer != null) {
            restoredSlots += restoreStuckFolderSlotsAndHiddenIcons(pageContainer)
        }
        hotseat?.shortcutsAndWidgets?.let {
            restoredSlots += restoreStuckFolderSlotsAndHiddenIcons(it)
        }

        if (needsStateReapply) {
            launcher.stateManager.reapplyState()
        }

        if (recoveredFlags || recoveredContainers || restoredSlots > 0) {
            TransitionDiagnostics.logRecovery(
                launcher,
                action = "recoverStuckHome",
                detail = "trigger=$trigger flags=$recoveredFlags containers=$recoveredContainers slotsOrHidden=$restoredSlots",
            )
        }
    }

    private fun restoreStuckFolderSlotsAndHiddenIcons(
        container: com.android.launcher3.ShortcutAndWidgetContainer,
    ): Int {
        var restored = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            if (child is FolderIcon && child.hiddenDirectSlotIndex != -1) {
                child.clearHiddenDirectSlotItem()
                restored++
            }
            if (child.visibility == View.INVISIBLE && child.alpha > 0f) {
                FloatingIconViewCompanion.setPropertiesVisible(child, true)
                restored++
            }
        }
        return restored
    }

    private data class RevealTarget(
        val view: View,
        val startScale: Float,
        val startTranslationY: Float,
        val startAlpha: Float,
        val delayMs: Long,
    )

    private fun collectRevealTargets(page: CellLayout?, hotseat: View): List<RevealTarget> {
        val targets = ArrayList<RevealTarget>()
        val density = launcher.resources.displayMetrics.density
        val baseTranslationY = 10f * density
        val maxRow = (page?.countY ?: 5).coerceAtLeast(1)

        val container = page?.shortcutsAndWidgets
        if (container != null) {
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i) ?: continue
                if (child.visibility != View.VISIBLE || child.width <= 0 || child.height <= 0) continue
                val lp = child.layoutParams as? CellLayoutLayoutParams
                val row = lp?.cellY ?: 0
                val normalizedRow = (row.toFloat() / maxRow).coerceIn(0f, 1f)
                val startScale = 0.87f + 0.05f * normalizedRow
                val delayMs = (row * 18L).coerceAtMost(90L)
                targets.add(
                    RevealTarget(
                        view = child,
                        startScale = startScale,
                        startTranslationY = baseTranslationY * (0.70f + 0.30f * normalizedRow),
                        startAlpha = 0.25f,
                        delayMs = delayMs,
                    ),
                )
            }
        }

        if (hotseat.visibility == View.VISIBLE && hotseat.width > 0 && hotseat.height > 0) {
            targets.add(
                RevealTarget(
                    view = hotseat,
                    startScale = 0.92f,
                    startTranslationY = baseTranslationY * 0.75f,
                    startAlpha = 0.35f,
                    delayMs = 45L,
                ),
            )
        }
        return targets
    }

    companion object {
        private const val UNLOCK_PENDING_WINDOW_MS = 3000L
        private const val REVEAL_COOLDOWN_MS = 550L
        private const val UNLOCK_REVEAL_DURATION_MS = 520L

        private val UNLOCK_INTERPOLATOR = ScalingWorkspaceRevealAnim.SCALE_INTERPOLATOR
    }
}
