package app.lawnchair.workspace

import android.graphics.Rect
import android.graphics.RectF
import android.os.UserHandle
import android.text.TextUtils
import android.view.View
import android.view.ViewParent
import com.android.launcher3.BubbleTextView
import com.android.launcher3.Launcher
import com.android.launcher3.Utilities
import com.android.launcher3.folder.Folder
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.StableViewInfo

/**
 * Resolves exact launch/close source geometry across Workspace icons, open Folder children,
 * and 2x2 Large Folder direct-launch slots (plus overflow mini-slots).
 */
object LaunchSourceResolver {

    sealed class LaunchSource {
        data class WorkspaceIcon(
            val view: View,
            val item: ItemInfo?,
        ) : LaunchSource()

        data class FolderChild(
            val view: View,
            val folder: Folder,
            val item: ItemInfo?,
        ) : LaunchSource()

        data class LargeFolderSlot(
            val folderIcon: FolderIcon,
            val slotIndex: Int,
            val isDirectSlot: Boolean,
            val slotBoundsInView: Rect,
            val item: ItemInfo,
        ) : LaunchSource()
    }

    /**
     * Pure JVM-safe geometry resolver returning raw [LargeFolderPreviewLayout.Bounds] for any
     * direct-launch slot or overflow cluster/mini-slot index.
     */
    @JvmStatic
    @JvmOverloads
    fun resolveSlotBoundsRaw(
        layout: LargeFolderPreviewLayout.LayoutResult,
        itemIndex: Int,
        allowOverflowCluster: Boolean = true,
    ): LargeFolderPreviewLayout.Bounds? {
        if (itemIndex < 0) return null
        if (itemIndex < layout.directLaunchCount) {
            return layout.slots.getOrNull(itemIndex)?.bounds
        }
        if (!allowOverflowCluster || !layout.hasOverflow) return null
        val clusterSlot = layout.slots.getOrNull(layout.directLaunchCount) ?: return null
        val overflowOffset = itemIndex - layout.directLaunchCount
        return if (overflowOffset in 0 until clusterSlot.miniSlots.size) {
            clusterSlot.miniSlots[overflowOffset]
        } else {
            clusterSlot.bounds
        }
    }

    /**
     * Android [Rect] wrapper over [resolveSlotBoundsRaw].
     */
    @JvmStatic
    @JvmOverloads
    fun resolveSlotBounds(
        layout: LargeFolderPreviewLayout.LayoutResult,
        itemIndex: Int,
        allowOverflowCluster: Boolean = true,
        outBounds: Rect = Rect(),
    ): Boolean {
        val raw = resolveSlotBoundsRaw(layout, itemIndex, allowOverflowCluster) ?: return false
        raw.toRect(outBounds)
        return !outBounds.isEmpty
    }

    @JvmStatic
    fun resolveForLaunch(v: View?, item: ItemInfo?): LaunchSource? {
        if (v == null) return null
        if (v is FolderIcon && item != null && LargeFolderRenderer.isLargeFolder(v)) {
            val layout = LargeFolderRenderer.computeLayout(v)
            val index = findItemIndexInFolder(v, item)
            if (layout != null && index >= 0) {
                val bounds = Rect()
                if (resolveSlotBounds(layout, index, allowOverflowCluster = true, outBounds = bounds)) {
                    return LaunchSource.LargeFolderSlot(
                        folderIcon = v,
                        slotIndex = index.coerceAtMost(layout.directLaunchCount),
                        isDirectSlot = index < layout.directLaunchCount,
                        slotBoundsInView = bounds,
                        item = item,
                    )
                }
            }
        }
        val parentFolder = findParentFolder(v)
        if (parentFolder != null) {
            return LaunchSource.FolderChild(v, parentFolder, item ?: (v.tag as? ItemInfo))
        }
        return LaunchSource.WorkspaceIcon(v, item ?: (v.tag as? ItemInfo))
    }

    /**
     * Resolves the visual icon bounds inside [v]'s local coordinate space, accounting for
     * 2x2 Large Folder direct-launch slots, BubbleTextView icons, and regular FolderIcons.
     */
    @JvmStatic
    @JvmOverloads
    fun resolveSourceRectInView(
        v: View?,
        item: ItemInfo?,
        outBounds: Rect,
        allowOverflowCluster: Boolean = true,
    ): Boolean {
        if (v == null || v.width <= 0 || v.height <= 0) {
            outBounds.setEmpty()
            return false
        }
        if (v is FolderIcon) {
            if (item != null && LargeFolderRenderer.isLargeFolder(v)) {
                val layout = LargeFolderRenderer.computeLayout(v)
                val index = findItemIndexInFolder(v, item)
                if (layout != null &&
                    resolveSlotBounds(layout, index, allowOverflowCluster, outBounds)
                ) {
                    return true
                }
            }
            v.getPreviewBounds(outBounds)
            if (!outBounds.isEmpty) {
                return true
            }
        }
        if (v is BubbleTextView) {
            v.getIconBounds(outBounds)
            if (!outBounds.isEmpty) {
                return true
            }
        }
        outBounds.set(0, 0, v.width, v.height)
        return true
    }

    /**
     * Computes DragLayer-relative bounds for [v] and optional [item] inside [launcher].
     */
    @JvmStatic
    @JvmOverloads
    fun resolveBoundsInDragLayer(
        launcher: Launcher,
        v: View?,
        item: ItemInfo?,
        isOpening: Boolean,
        outRect: RectF,
        outViewBounds: Rect = Rect(),
    ): Boolean {
        if (!resolveSourceRectInView(v, item, outViewBounds) || v == null || !v.isAttachedToWindow) {
            outRect.setEmpty()
            return false
        }
        var parent: ViewParent? = v.parent
        while (parent != null && parent !== launcher.dragLayer) {
            parent = parent.parent
        }
        if (parent !== launcher.dragLayer) {
            outRect.setEmpty()
            return false
        }
        val points = FloatArray(4)
        val ignoreTransform = !isOpening
        Utilities.getBoundsForViewInDragLayer(
            launcher.dragLayer,
            v,
            outViewBounds,
            ignoreTransform,
            points,
            outRect,
        )
        return !outRect.isEmpty
    }

    /**
     * Finds the matching [ItemInfo] inside a [FolderIcon] for closing animations back to
     * workspace folders (including 2x2 large-folder direct slots).
     */
    @JvmStatic
    fun findClosingItemInFolder(
        folderIcon: FolderIcon?,
        svi: StableViewInfo?,
        packageName: String?,
        user: UserHandle?,
    ): ItemInfo? {
        val contents = folderIcon?.mInfo?.getContents() ?: return null
        if (svi != null) {
            for (info in contents) {
                if (info != null && svi.matches(info)) {
                    return info
                }
            }
        }
        if (packageName.isNullOrEmpty() || user == null) return null
        for (info in contents) {
            if (info != null &&
                user == info.user &&
                TextUtils.equals(packageName, info.targetPackage)
            ) {
                return info
            }
        }
        return null
    }

    @JvmStatic
    fun findItemIndexInFolder(folderIcon: FolderIcon, target: ItemInfo?): Int {
        if (target == null) return -1
        val contents = folderIcon.mInfo?.getContents() ?: return -1
        if (target.id != ItemInfo.NO_ID) {
            for (i in contents.indices) {
                if (contents[i]?.id == target.id) {
                    return i
                }
            }
        }
        for (i in contents.indices) {
            val candidate = contents[i] ?: continue
            if (candidate === target) {
                return i
            }
            if (candidate.user == target.user &&
                TextUtils.equals(candidate.targetPackage, target.targetPackage) &&
                target.intent?.component != null &&
                target.intent?.component == candidate.intent?.component
            ) {
                return i
            }
        }
        for (i in contents.indices) {
            val candidate = contents[i] ?: continue
            if (candidate.user == target.user &&
                TextUtils.equals(candidate.targetPackage, target.targetPackage)
            ) {
                return i
            }
        }
        return -1
    }

    @JvmStatic
    fun findDirectSlotIndexForItem(folderIcon: FolderIcon, target: ItemInfo?): Int {
        if (target == null || !LargeFolderRenderer.isLargeFolder(folderIcon)) return -1
        val layout = LargeFolderRenderer.computeLayout(folderIcon) ?: return -1
        val index = findItemIndexInFolder(folderIcon, target)
        return if (index in 0 until layout.directLaunchCount) index else -1
    }

    private fun findParentFolder(view: View): Folder? {
        var current: ViewParent? = view.parent
        while (current != null) {
            if (current is Folder) return current
            current = current.parent
        }
        return null
    }
}
