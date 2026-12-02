package app.lawnchair.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceIconSizePresetTest {

    @Test
    fun presetFactorsMatchSpecification() {
        assertEquals(0.85f, WorkspaceIconSizePreset.SMALL.scaleFactor, 0.0001f)
        assertEquals(1.00f, WorkspaceIconSizePreset.DEFAULT.scaleFactor, 0.0001f)
        assertEquals(1.15f, WorkspaceIconSizePreset.LARGE.scaleFactor, 0.0001f)
        assertEquals(1.25f, WorkspaceIconSizePreset.EXTRA_LARGE.scaleFactor, 0.0001f)
    }

    @Test
    fun snapsArbitraryAndLegacyFactorsToNearestPreset() {
        assertEquals(WorkspaceIconSizePreset.SMALL, WorkspaceIconSizePreset.fromFactor(0.70f))
        assertEquals(WorkspaceIconSizePreset.SMALL, WorkspaceIconSizePreset.fromFactor(0.90f))
        assertEquals(WorkspaceIconSizePreset.DEFAULT, WorkspaceIconSizePreset.fromFactor(1.00f))
        assertEquals(WorkspaceIconSizePreset.LARGE, WorkspaceIconSizePreset.fromFactor(1.12f))
        assertEquals(WorkspaceIconSizePreset.EXTRA_LARGE, WorkspaceIconSizePreset.fromFactor(1.40f))
        assertEquals(WorkspaceIconSizePreset.DEFAULT, WorkspaceIconSizePreset.fromFactor(-1f))
        assertEquals(WorkspaceIconSizePreset.DEFAULT, WorkspaceIconSizePreset.fromFactor(Float.NaN))
    }

    @Test
    fun scalesAndUnscalesWithoutAffectingDrawerBaseline() {
        val baseWorkspacePx = 120
        val drawerBaselinePx = 120

        val smallPx = WorkspaceIconSizePreset.scaleIconSizePx(baseWorkspacePx, 0.85f)
        val defaultPx = WorkspaceIconSizePreset.scaleIconSizePx(baseWorkspacePx, 1.00f)
        val largePx = WorkspaceIconSizePreset.scaleIconSizePx(baseWorkspacePx, 1.15f)
        val extraLargePx = WorkspaceIconSizePreset.scaleIconSizePx(baseWorkspacePx, 1.25f)

        assertEquals(102, smallPx)
        assertEquals(120, defaultPx)
        assertEquals(138, largePx)
        assertEquals(150, extraLargePx)
        assertTrue(smallPx < defaultPx && defaultPx < largePx && largePx < extraLargePx)

        // Drawer unscale helper recovers original baseline cleanly
        assertEquals(drawerBaselinePx, WorkspaceIconSizePreset.unscaleIconSizePx(smallPx, 0.85f))
        assertEquals(drawerBaselinePx, WorkspaceIconSizePreset.unscaleIconSizePx(extraLargePx, 1.25f))
    }

    @Test
    fun boundedWorkspaceSizingRespectsCellDimensions() {
        val bounded = WorkspaceIconSizePreset.computeBoundedWorkspaceIconSizePx(
            baseIconSizePx = 160,
            preset = WorkspaceIconSizePreset.EXTRA_LARGE,
            cellWidthPx = 180,
            cellHeightPx = 220,
            reservedLabelAndPaddingPx = 50,
        )
        assertEquals(170, bounded)
    }
}
