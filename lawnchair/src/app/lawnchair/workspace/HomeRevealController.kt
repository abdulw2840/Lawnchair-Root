package app.lawnchair.workspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.views.FullScreenOverlayView
import com.android.launcher3.BaseActivity.INVISIBLE_ALL
import com.android.launcher3.CellLayout
import com.android.launcher3.LauncherState
import com.android.launcher3.Utilities
import com.android.launcher3.anim.Animations
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.util.ScreenOnTracker
import com.android.launcher3.views.FloatingIconViewCompanion

/**
 * Coordinates home content visibility recovery, phone unlock reveal animations, and
 * non-Quickstep Home return settle transitions so Home never flashes wallpaper-only blank frames
 * and feels responsive on both Quickstep and legacy/OEM recents modes.
 */
class HomeRevealController(
    private val launcher: LawnchairLauncher,
) : ScreenOnTracker.ScreenOnListener {

    private var screenOnTracker: ScreenOnTracker? = null
    private var activeRevealAnimator: AnimatorSet? = null
    private val animatedViews = ArrayList<View>()

    private var pendingUnlockRevealAtMs = 0L
    private var wasPausedInBackground = false
    private var lastUnlockRevealPlayedAtMs = 0L
    private var lastHomeSettlePlayedAtMs = 0L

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
        wasPausedInBackground = true
        val km = launcher.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val pm = launcher.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (km?.isKeyguardLocked == true || pm?.isInteractive == false) {
            pendingUnlockRevealAtMs = SystemClock.uptimeMillis()
        }
        cancelActiveReveal(restoreImmediately = true)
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
            maybePlayRevealIfResumed(isFromUserPresent = true)
        }
    }

    fun onHomeNewIntent(hasGestureContract: Boolean) {
        ensureHomeContentVisible(launcher, clearForceInvisible = true)
        if (hasGestureContract) {
            // System / GNC owns the closing morph; skip overlapping return settle.
            wasPausedInBackground = false
            return
        }
        maybePlayRevealIfResumed(isFromUserPresent = false)
    }

    fun onActivityResumed() {
        ensureHomeContentVisible(launcher, clearForceInvisible = true)
        maybePlayRevealIfResumed(isFromUserPresent = false)
    }

    fun onStateChanged(state: LauncherState) {
        if (state != LauncherState.NORMAL) {
            cancelActiveReveal(restoreImmediately = true)
        } else {
            ensureHomeContentVisible(launcher, clearForceInvisible = false)
        }
    }

    private fun maybePlayRevealIfResumed(isFromUserPresent: Boolean) {
        if (!launcher.hasBeenResumed() || !launcher.isStarted) return
        if (!launcher.isInState(LauncherState.NORMAL)) return
        if (Utilities.isPowerSaverPreventingAnimation(launcher)) return

        val km = launcher.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isKeyguardLocked == true) return
        if (launcher.workspace?.isOverlayShown == true) return

        val now = SystemClock.uptimeMillis()
        val hasRecentUnlock = pendingUnlockRevealAtMs > 0L &&
            (now - pendingUnlockRevealAtMs) <= UNLOCK_PENDING_WINDOW_MS
        if (hasRecentUnlock || isFromUserPresent) {
            pendingUnlockRevealAtMs = 0L
            wasPausedInBackground = false
            if (now - lastUnlockRevealPlayedAtMs >= REVEAL_COOLDOWN_MS) {
                lastUnlockRevealPlayedAtMs = now
                playUnlockReveal()
            }
            return
        }

        if (!LawnchairApp.isRecentsEnabled && wasPausedInBackground) {
            wasPausedInBackground = false
            if (now - lastHomeSettlePlayedAtMs >= REVEAL_COOLDOWN_MS &&
                now - lastUnlockRevealPlayedAtMs >= REVEAL_COOLDOWN_MS
            ) {
                lastHomeSettlePlayedAtMs = now
                playHomeReturnSettle()
            }
        }
    }

    private fun playUnlockReveal() {
        val workspace = launcher.workspace ?: return
        val hotseat = launcher.hotseat ?: return
        val currentPage = workspace.getChildAt(workspace.currentPage) as? CellLayout

        cancelActiveReveal(restoreImmediately = true)
        ensureHomeContentVisible(launcher, clearForceInvisible = false)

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

        launchTrackedReveal(set, tracked)
    }

    private fun playHomeReturnSettle() {
        val workspace = launcher.workspace ?: return
        val hotseat = launcher.hotseat ?: return
        val currentPage = workspace.getChildAt(workspace.currentPage) as? CellLayout

        cancelActiveReveal(restoreImmediately = true)
        ensureHomeContentVisible(launcher, clearForceInvisible = false)

        val containers = listOfNotNull(
            currentPage?.shortcutsAndWidgets,
            hotseat,
        )
        if (containers.isEmpty()) return

        workspace.setPivotToScaleWithSelf(hotseat)
        val set = AnimatorSet()
        containers.forEach { view ->
            Animations.cancelOngoingAnimation(view)
            view.scaleX = HOME_SETTLE_START_SCALE
            view.scaleY = HOME_SETTLE_START_SCALE
            view.alpha = HOME_SETTLE_START_ALPHA
            set.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, HOME_SETTLE_START_SCALE, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, HOME_SETTLE_START_SCALE, 1f),
                ObjectAnimator.ofFloat(view, View.ALPHA, HOME_SETTLE_START_ALPHA, 1f),
            )
        }
        set.duration = HOME_SETTLE_DURATION_MS
        set.interpolator = UNLOCK_INTERPOLATOR
        launchTrackedReveal(set, containers)
    }

    private fun launchTrackedReveal(set: AnimatorSet, views: List<View>) {
        animatedViews.clear()
        animatedViews.addAll(views)
        set.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    restoreAnimatedViews(views)
                    if (activeRevealAnimator === set) {
                        activeRevealAnimator = null
                    }
                }

                override fun onAnimationEnd(animation: Animator) {
                    restoreAnimatedViews(views)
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
            restoreAnimatedViews(animatedViews.toList())
        }
    }

    private fun restoreAnimatedViews(views: List<View>) {
        views.forEach { v ->
            v.scaleX = 1f
            v.scaleY = 1f
            v.translationY = 0f
            v.alpha = 1f
        }
        animatedViews.removeAll(views.toSet())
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
                // Edge/top rows gently lead inward toward center settle.
                val startScale = 0.90f + 0.04f * normalizedRow
                val delayMs = (row * 16L).coerceAtMost(84L)
                targets.add(
                    RevealTarget(
                        view = child,
                        startScale = startScale,
                        startTranslationY = baseTranslationY * (0.65f + 0.35f * normalizedRow),
                        startAlpha = 0.70f,
                        delayMs = delayMs,
                    ),
                )
            }
        }

        if (hotseat.visibility == View.VISIBLE && hotseat.width > 0 && hotseat.height > 0) {
            targets.add(
                RevealTarget(
                    view = hotseat,
                    startScale = 0.94f,
                    startTranslationY = baseTranslationY * 0.7f,
                    startAlpha = 0.75f,
                    delayMs = 40L,
                ),
            )
        }
        return targets
    }

    companion object {
        private const val UNLOCK_PENDING_WINDOW_MS = 3000L
        private const val REVEAL_COOLDOWN_MS = 550L
        private const val UNLOCK_REVEAL_DURATION_MS = 380L
        private const val HOME_SETTLE_DURATION_MS = 220L
        private const val HOME_SETTLE_START_SCALE = 0.96f
        private const val HOME_SETTLE_START_ALPHA = 0.88f

        private val UNLOCK_INTERPOLATOR = PathInterpolator(0.18f, 0.9f, 0.25f, 1f)

        /**
         * Unconditionally ensures workspace, hotseat, current page items, and folder slots are
         * visible at normal alpha so interrupted transitions or Home presses never show blank wallpaper.
         */
        @JvmStatic
        fun ensureHomeContentVisible(
            launcher: LawnchairLauncher,
            clearForceInvisible: Boolean,
        ) {
            if (clearForceInvisible) {
                launcher.clearForceInvisibleFlag(INVISIBLE_ALL)
                launcher.resumeExpensiveViewUpdates()
            }

            if (!launcher.isInState(LauncherState.NORMAL)) return

            val dragLayer = launcher.dragLayer
            for (i in dragLayer.childCount - 1 downTo 0) {
                if (dragLayer.getChildAt(i) is FullScreenOverlayView) {
                    dragLayer.removeViewAt(i)
                }
            }

            val workspace = launcher.workspace
            val hotseat = launcher.hotseat
            var needsStateReapply = false

            if (workspace != null) {
                if (workspace.visibility != View.VISIBLE) {
                    workspace.visibility = View.VISIBLE
                    needsStateReapply = true
                }
                if (workspace.alpha < 1f) {
                    workspace.alpha = 1f
                    needsStateReapply = true
                }
                if (workspace.scaleX == 0f || workspace.scaleY == 0f) {
                    workspace.scaleX = 1f
                    workspace.scaleY = 1f
                }

                val currentPage = workspace.getChildAt(workspace.currentPage) as? CellLayout
                val container = currentPage?.shortcutsAndWidgets
                if (container != null) {
                    if (container.visibility != View.VISIBLE) container.visibility = View.VISIBLE
                    if (container.alpha < 1f) {
                        container.alpha = 1f
                        needsStateReapply = true
                    }
                    restoreChildrenVisibility(container)
                }
            }

            if (hotseat != null) {
                if (hotseat.visibility != View.VISIBLE) {
                    hotseat.visibility = View.VISIBLE
                    needsStateReapply = true
                }
                if (hotseat.alpha < 1f) {
                    hotseat.alpha = 1f
                    needsStateReapply = true
                }
                hotseat.shortcutsAndWidgets?.let { restoreChildrenVisibility(it) }
            }

            if (needsStateReapply) {
                launcher.stateManager.reapplyState()
            }
        }

        private fun restoreChildrenVisibility(container: com.android.launcher3.ShortcutAndWidgetContainer) {
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i) ?: continue
                if (child is FolderIcon) {
                    child.clearHiddenDirectSlotItem()
                }
                FloatingIconViewCompanion.setPropertiesVisible(child, true)
                if (child.visibility != View.VISIBLE) {
                    child.visibility = View.VISIBLE
                }
                if (child.alpha < 1f) {
                    child.alpha = 1f
                }
            }
        }
    }
}
