package app.lawnchair.workspace

import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.content.ContextCompat
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.DropTarget
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.dragndrop.DragOptions
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.logging.StatsLogManager
import com.android.launcher3.views.OptionsPopupView

/**
 * Long-press folder customization popup allowing toggling between
 * Compact (1x1) and Large (2x2) sizes while automatically dismissing
 * as soon as an active drag begins.
 */
object FolderPopupMenu {

    private data class SizeChoice(
        val mode: FolderSizeMode,
        val labelRes: Int,
        val iconRes: Int,
    )

    private val choices = listOf(
        SizeChoice(FolderSizeMode.COMPACT, R.string.folder_size_compact, R.drawable.ic_folder),
        SizeChoice(FolderSizeMode.LARGE, R.string.folder_size_large, R.drawable.ic_aspect_ratio),
    )

    @JvmStatic
    fun createPreDragCondition(
        launcher: LawnchairLauncher,
        folderIcon: FolderIcon,
    ): DragOptions.PreDragCondition? {
        val info = folderIcon.mInfo ?: return null
        if (info.container != Favorites.CONTAINER_DESKTOP) return null
        if (launcher.isWorkspaceLocked) return null
        if (PreferenceManager2.getInstance(launcher).lockHomeScreen.firstCached()) return null

        val dragThreshold = launcher.resources.getDimensionPixelSize(
            R.dimen.deep_shortcuts_start_drag_threshold,
        ).toDouble()

        return object : DragOptions.PreDragCondition {
            private val dragOffset = Point(0, 0)

            override fun shouldStartDrag(distanceDragged: Double): Boolean = distanceDragged > dragThreshold

            override fun onPreDragStart(dragObject: DropTarget.DragObject) {
                showSizePopup(launcher, folderIcon)
            }

            override fun onPreDragEnd(dragObject: DropTarget.DragObject, dragStarted: Boolean) {
                if (dragStarted) {
                    AbstractFloatingView.closeOpenContainer(
                        launcher,
                        AbstractFloatingView.TYPE_OPTIONS_POPUP,
                    )
                }
            }

            override fun getDragOffset(): Point = dragOffset
        }
    }

    private fun showSizePopup(launcher: LawnchairLauncher, folderIcon: FolderIcon) {
        val bounds = Rect()
        launcher.dragLayer.getDescendantRectRelativeToSelf(folderIcon, bounds)
        val currentMode = FolderSizeMode.fromFolderInfo(folderIcon.mInfo)

        val items = choices.map { choice ->
            val rawLabel = launcher.getString(choice.labelRes)
            val label = if (choice.mode == currentMode) "✓ $rawLabel" else rawLabel
            val iconDrawable = ContextCompat.getDrawable(launcher, choice.iconRes)
            OptionsPopupView.OptionItem(
                label,
                iconDrawable,
                StatsLogManager.LauncherEvent.IGNORE,
            ) {
                FolderResizeController.resizeFolder(launcher, folderIcon, choice.mode)
                true
            }
        }

        OptionsPopupView.show<LawnchairLauncher>(
            launcher,
            RectF(bounds),
            items,
            true,
        )
    }
}
