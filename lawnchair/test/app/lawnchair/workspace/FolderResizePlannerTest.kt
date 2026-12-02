package app.lawnchair.workspace

import com.android.launcher3.LauncherSettings.Favorites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderResizePlannerTest {

    private fun emptyGrid(cols: Int = 4, rows: Int = 5): Array<BooleanArray> {
        return Array(cols) { BooleanArray(rows) }
    }

    @Test
    fun compactToLargeInPlaceAndBackToCompact() {
        val grid = emptyGrid(4, 5)
        grid[1][1] = true

        val expandReq = FolderResizePlanner.PlacementRequest(
            folderId = 10,
            container = Favorites.CONTAINER_DESKTOP,
            screenId = 0,
            origCellX = 1,
            origCellY = 1,
            origSpanX = 1,
            origSpanY = 1,
            targetMode = FolderSizeMode.LARGE,
            gridCountX = 4,
            gridCountY = 5,
            occupiedCells = grid,
        )
        val expandResult = FolderResizePlanner.plan(expandReq)
        assertEquals(FolderResizePlanner.PlanResult.Success(1, 1, 2, 2), expandResult)

        // Shrink back cleanly to (1, 1) with 1x1
        val largeGrid = emptyGrid(4, 5)
        for (x in 1..2) for (y in 1..2) largeGrid[x][y] = true
        val shrinkReq = FolderResizePlanner.PlacementRequest(
            folderId = 10,
            container = Favorites.CONTAINER_DESKTOP,
            screenId = 0,
            origCellX = 1,
            origCellY = 1,
            origSpanX = 2,
            origSpanY = 2,
            targetMode = FolderSizeMode.COMPACT,
            gridCountX = 4,
            gridCountY = 5,
            occupiedCells = largeGrid,
        )
        val shrinkResult = FolderResizePlanner.plan(shrinkReq)
        assertEquals(FolderResizePlanner.PlanResult.Success(1, 1, 1, 1), shrinkResult)
    }

    @Test
    fun resizingNearWorkspaceEdgeShiftsCleanlyToFit() {
        val grid = emptyGrid(4, 4)
        grid[3][3] = true

        val req = FolderResizePlanner.PlacementRequest(
            folderId = 20,
            container = Favorites.CONTAINER_DESKTOP,
            screenId = 0,
            origCellX = 3,
            origCellY = 3,
            origSpanX = 1,
            origSpanY = 1,
            targetMode = FolderSizeMode.LARGE,
            gridCountX = 4,
            gridCountY = 4,
            occupiedCells = grid,
        )
        val res = FolderResizePlanner.plan(req)
        assertEquals(FolderResizePlanner.PlanResult.Success(2, 2, 2, 2), res)
    }

    @Test
    fun occupiedNeighborsCauseCleanFailureWithoutMutatingGrid() {
        val grid = Array(4) { x ->
            BooleanArray(4) { y ->
                // Occupy every alternate row/col so no 2x2 block exists anywhere
                (x % 2 == 1 && y % 2 == 1) || (x == 0 && y == 0)
            }
        }
        grid[0][1] = true
        grid[2][1] = true
        grid[1][2] = true
        grid[3][2] = true
        grid[0][3] = true
        val beforeSnapshot = grid.map { it.copyOf() }.toTypedArray()

        val req = FolderResizePlanner.PlacementRequest(
            folderId = 30,
            container = Favorites.CONTAINER_DESKTOP,
            screenId = 0,
            origCellX = 0,
            origCellY = 0,
            origSpanX = 1,
            origSpanY = 1,
            targetMode = FolderSizeMode.LARGE,
            gridCountX = 4,
            gridCountY = 4,
            occupiedCells = grid,
        )
        val result = FolderResizePlanner.plan(req)
        assertEquals(
            FolderResizePlanner.PlanResult.Failure(FolderResizePlanner.FailureReason.INSUFFICIENT_SPACE),
            result,
        )

        // Original occupancy array must remain completely unmodified on failure
        for (x in 0 until 4) {
            assertTrue(beforeSnapshot[x].contentEquals(grid[x]))
        }
        assertFalse(FolderSizeMode.fromSpans(req.origSpanX, req.origSpanY) == FolderSizeMode.LARGE)
    }

    @Test
    fun rejectsNonDesktopContainerAndConcurrentResize() {
        val grid = emptyGrid(4, 4)
        val hotseatReq = FolderResizePlanner.PlacementRequest(
            folderId = 40,
            container = Favorites.CONTAINER_HOTSEAT,
            screenId = 0,
            origCellX = 0,
            origCellY = 0,
            origSpanX = 1,
            origSpanY = 1,
            targetMode = FolderSizeMode.LARGE,
            gridCountX = 4,
            gridCountY = 4,
            occupiedCells = grid,
        )
        assertEquals(
            FolderResizePlanner.PlanResult.Failure(FolderResizePlanner.FailureReason.INVALID_CONTAINER),
            FolderResizePlanner.plan(hotseatReq),
        )

        val concurrentReq = hotseatReq.copy(container = Favorites.CONTAINER_DESKTOP)
        assertEquals(
            FolderResizePlanner.PlanResult.Failure(FolderResizePlanner.FailureReason.ALREADY_IN_PROGRESS),
            FolderResizePlanner.plan(concurrentReq, activeFolderIds = setOf(40)),
        )
    }
}
