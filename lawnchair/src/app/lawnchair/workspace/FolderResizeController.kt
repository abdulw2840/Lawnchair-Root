package app.lawnchair.workspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import app.lawnchair.LawnchairLauncher
import com.android.launcher3.CellLayout
import com.android.launcher3.R
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import java.util.WeakHashMap

/**
 * Executes folder resize transitions (1x1 <-> 2x2) as validated transactions:
 * snapshot -> plan -> persist model -> rebind layout -> interruptible transition.
 */
object FolderResizeController {

    private val activeFolderIds = HashSet<Int>()
    private val activeAnimators = WeakHashMap<FolderIcon, ValueAnimator>()

    @JvmStatic
    fun resizeFolder(
        launcher: LawnchairLauncher,
        folderIcon: FolderIcon,
        targetMode: FolderSizeMode,
    ): Boolean {
        val info = folderIcon.mInfo ?: return false
        val container = folderIcon.parent ?: return false
        val cellLayout = container.parent as? CellLayout ?: return false
        val lp = folderIcon.layoutParams as? CellLayoutLayoutParams ?: return false

        val request = FolderResizePlanner.PlacementRequest(
            folderId = info.id,
            container = info.container,
            screenId = info.screenId,
            origCellX = info.cellX,
            origCellY = info.cellY,
            origSpanX = info.spanX.coerceAtLeast(1),
            origSpanY = info.spanY.coerceAtLeast(1),
            targetMode = targetMode,
            gridCountX = cellLayout.countX,
            gridCountY = cellLayout.countY,
            occupiedCells = cellLayout.occupied.cells,
        )

        val result = FolderResizePlanner.plan(request, activeFolderIds)
        when (result) {
            is FolderResizePlanner.PlanResult.NoChange -> return true

            is FolderResizePlanner.PlanResult.Failure -> {
                if (result.reason == FolderResizePlanner.FailureReason.INSUFFICIENT_SPACE) {
                    Toast.makeText(launcher, R.string.workspace_resize_no_space, Toast.LENGTH_SHORT).show()
                }
                return false
            }

            is FolderResizePlanner.PlanResult.Success -> {
                activeFolderIds.add(info.id)
                try {
                    // Cancel any in-flight resize transition before modifying geometry.
                    activeAnimators.remove(folderIcon)?.cancel()

                    // Step 6: Persist model state cleanly.
                    launcher.modelWriter.modifyItemInDatabase(
                        info,
                        info.container,
                        info.screenId,
                        result.cellX,
                        result.cellY,
                        result.spanX,
                        result.spanY,
                    )

                    // Step 7: Update workspace cell occupancy and layout params.
                    cellLayout.markCellsAsUnoccupiedForView(folderIcon)
                    lp.cellX = result.cellX
                    lp.cellY = result.cellY
                    lp.cellHSpan = result.spanX
                    lp.cellVSpan = result.spanY
                    cellLayout.markCellsAsOccupiedForView(folderIcon)

                    cellLayout.shortcutsAndWidgets.setupLp(folderIcon)
                    cellLayout.shortcutsAndWidgets.measureChild(folderIcon)
                    cellLayout.shortcutsAndWidgets.layoutChild(folderIcon)
                    folderIcon.onFolderSizeModeChanged()
                    cellLayout.shortcutsAndWidgets.requestLayout()
                    cellLayout.requestLayout()
                    folderIcon.invalidate()

                    // Step 8: Smooth interruptible transition (no DB calls in callbacks).
                    animateResizeTransition(folderIcon)
                    return true
                } finally {
                    activeFolderIds.remove(info.id)
                }
            }
        }
    }

    private fun animateResizeTransition(folderIcon: FolderIcon) {
        activeAnimators.remove(folderIcon)?.cancel()
        folderIcon.pivotX = folderIcon.width / 2f
        folderIcon.pivotY = folderIcon.height / 2f
        val animator = ValueAnimator.ofFloat(0.92f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { anim ->
                val s = anim.animatedValue as Float
                folderIcon.scaleX = s
                folderIcon.scaleY = s
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        folderIcon.scaleX = 1f
                        folderIcon.scaleY = 1f
                        activeAnimators.remove(folderIcon)
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        folderIcon.scaleX = 1f
                        folderIcon.scaleY = 1f
                        activeAnimators.remove(folderIcon)
                    }
                },
            )
            start()
        }
        activeAnimators[folderIcon] = animator
    }
}
