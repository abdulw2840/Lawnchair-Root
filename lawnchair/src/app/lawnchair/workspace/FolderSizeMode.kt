package app.lawnchair.workspace

import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.FolderInfo

/**
 * Supported desktop folder sizes on the workspace grid.
 */
enum class FolderSizeMode(
    val spanX: Int,
    val spanY: Int,
) {
    COMPACT(1, 1),
    LARGE(2, 2),
    ;

    companion object {
        @JvmStatic
        fun fromSpans(spanX: Int, spanY: Int): FolderSizeMode {
            return if (spanX >= 2 && spanY >= 2) LARGE else COMPACT
        }

        @JvmStatic
        fun fromFolderInfo(info: FolderInfo?): FolderSizeMode {
            if (info == null || info.container != Favorites.CONTAINER_DESKTOP) {
                return COMPACT
            }
            return fromSpans(info.spanX, info.spanY)
        }

        @JvmStatic
        fun isLargeDesktopFolder(info: FolderInfo?): Boolean {
            return fromFolderInfo(info) == LARGE
        }
    }
}
