package app.lawnchair.workspace

import com.android.launcher3.LauncherSettings.Favorites

/**
 * Pure transactional placement planner for resizing workspace folders.
 * Operates exclusively on immutable grid snapshots so failed resizes never
 * leave partial mutations.
 */
object FolderResizePlanner {

    data class PlacementRequest(
        val folderId: Int,
        val container: Int,
        val screenId: Int,
        val origCellX: Int,
        val origCellY: Int,
        val origSpanX: Int,
        val origSpanY: Int,
        val targetMode: FolderSizeMode,
        val gridCountX: Int,
        val gridCountY: Int,
        val occupiedCells: Array<BooleanArray>,
    )

    enum class FailureReason {
        INVALID_CONTAINER,
        ALREADY_IN_PROGRESS,
        INSUFFICIENT_SPACE,
    }

    sealed class PlanResult {
        data object NoChange : PlanResult()
        data class Success(
            val cellX: Int,
            val cellY: Int,
            val spanX: Int,
            val spanY: Int,
        ) : PlanResult()

        data class Failure(
            val reason: FailureReason,
        ) : PlanResult()
    }

    fun plan(
        request: PlacementRequest,
        activeFolderIds: Set<Int> = emptySet(),
    ): PlanResult {
        if (request.folderId in activeFolderIds) {
            return PlanResult.Failure(FailureReason.ALREADY_IN_PROGRESS)
        }
        if (request.container != Favorites.CONTAINER_DESKTOP) {
            return PlanResult.Failure(FailureReason.INVALID_CONTAINER)
        }
        val targetSpanX = request.targetMode.spanX
        val targetSpanY = request.targetMode.spanY
        if (request.origSpanX == targetSpanX && request.origSpanY == targetSpanY) {
            return PlanResult.NoChange
        }
        if (targetSpanX > request.gridCountX || targetSpanY > request.gridCountY) {
            return PlanResult.Failure(FailureReason.INSUFFICIENT_SPACE)
        }

        // Build an isolated copy of occupied cells with the folder's current footprint vacated.
        val workingGrid = Array(request.gridCountX) { x ->
            BooleanArray(request.gridCountY) { y ->
                val occupied = request.occupiedCells.getOrNull(x)?.getOrNull(y) ?: true
                val belongsToFolder = x in request.origCellX until (request.origCellX + request.origSpanX) &&
                    y in request.origCellY until (request.origCellY + request.origSpanY)
                occupied && !belongsToFolder
            }
        }

        val maxX = request.gridCountX - targetSpanX
        val maxY = request.gridCountY - targetSpanY
        var bestX = -1
        var bestY = -1
        var bestDistSq = Int.MAX_VALUE

        for (y in 0..maxY) {
            for (x in 0..maxX) {
                if (!isRegionVacant(workingGrid, x, y, targetSpanX, targetSpanY)) continue
                val dx = x - request.origCellX
                val dy = y - request.origCellY
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestX = x
                    bestY = y
                }
            }
        }

        if (bestX < 0 || bestY < 0) {
            return PlanResult.Failure(FailureReason.INSUFFICIENT_SPACE)
        }

        // Final boundary & non-overlap validation before committing.
        val valid = bestX + targetSpanX <= request.gridCountX &&
            bestY + targetSpanY <= request.gridCountY &&
            isRegionVacant(workingGrid, bestX, bestY, targetSpanX, targetSpanY)

        return if (valid) {
            PlanResult.Success(bestX, bestY, targetSpanX, targetSpanY)
        } else {
            PlanResult.Failure(FailureReason.INSUFFICIENT_SPACE)
        }
    }

    private fun isRegionVacant(
        grid: Array<BooleanArray>,
        startX: Int,
        startY: Int,
        spanX: Int,
        spanY: Int,
    ): Boolean {
        if (startX < 0 || startY < 0) return false
        for (x in startX until (startX + spanX)) {
            for (y in startY until (startY + spanY)) {
                if (x >= grid.size || y >= grid[x].size || grid[x][y]) {
                    return false
                }
            }
        }
        return true
    }
}
