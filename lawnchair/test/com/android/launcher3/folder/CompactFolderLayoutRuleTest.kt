package com.android.launcher3.folder

import org.junit.Assert.assertTrue
import org.junit.Test

class CompactFolderLayoutRuleTest {

    @Test
    fun compactFolderComputesValidLtrAndRtlPreviewPositions() {
        val ltrRule = ClippedFolderIconLayoutRule()
        ltrRule.init(180, 120f, false, 4)

        val rtlRule = ClippedFolderIconLayoutRule()
        rtlRule.init(180, 120f, true, 4)

        val ltr0 = ltrRule.computePreviewItemDrawingParams(0, 4, null)
        val ltr1 = ltrRule.computePreviewItemDrawingParams(1, 4, PreviewItemDrawingParams(0f, 0f, 1f))
        val rtl0 = rtlRule.computePreviewItemDrawingParams(0, 4, null)
        val rtl1 = rtlRule.computePreviewItemDrawingParams(1, 4, null)

        // Slot 0 is left of slot 1 in LTR, mirrored in RTL
        assertTrue(ltr0.transX < ltr1.transX)
        assertTrue(rtl0.transX > rtl1.transX)
        assertTrue(ltr0.scale > 0f && rtl0.scale > 0f)
        assertTrue(ltr0.transX >= 0f && ltr0.transY >= 0f)
    }

    @Test
    fun springAnimationParamsGuardsZeroColumnsAndLargeItemCounts() {
        val uninitializedRule = ClippedFolderIconLayoutRule()
        // Should not throw ArithmeticException even before init() or with zero columns
        val uninitParams = uninitializedRule.computeSpringAnimationItemParams(5, 8, 0, null)
        assertTrue(uninitParams.transX.isFinite() && uninitParams.transY.isFinite())

        val zeroColRule = ClippedFolderIconLayoutRule()
        zeroColRule.init(180, 120f, false, 0)
        val zeroColParams = zeroColRule.computeSpringAnimationItemParams(6, 9, 0, null)
        assertTrue(zeroColParams.scale > 0f)
        assertTrue(zeroColParams.transX.isFinite() && zeroColParams.transY.isFinite())
    }
}
