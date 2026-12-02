package app.lawnchair.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeFolderPreviewLayoutTest {

    @Test
    fun largePreviewUsesSymmetricalTwoByTwoGridWithIdenticalSizesAndGaps() {
        val layout = LargeFolderPreviewLayout.computeLayout(
            containerWidthPx = 420f,
            containerHeightPx = 460f,
            density = 3f,
            isRtl = false,
            itemCount = 4,
        )
        assertNotNull(layout)
        layout!!

        assertEquals(4, layout.slots.size)
        assertEquals(4, layout.directLaunchCount)
        assertFalse(layout.hasOverflow)
        assertEquals(layout.horizontalGap, layout.verticalGap, 0.001f)

        // All 4 slots share identical square dimensions
        for (slot in layout.slots) {
            assertEquals(layout.slotSize, slot.bounds.width, 0.001f)
            assertEquals(layout.slotSize, slot.bounds.height, 0.001f)
        }

        // Row 0 horizontal gap equals Col 0 vertical gap
        val s0 = layout.slots[0].bounds
        val s1 = layout.slots[1].bounds
        val s2 = layout.slots[2].bounds
        val s3 = layout.slots[3].bounds
        assertEquals(layout.horizontalGap, s1.left - s0.right, 0.001f)
        assertEquals(layout.verticalGap, s2.top - s0.bottom, 0.001f)

        // Exact mathematical centering inside cardBounds
        val gridCenterX = (s0.left + s3.right) / 2f
        val gridCenterY = (s0.top + s3.bottom) / 2f
        assertEquals(layout.cardBounds.centerX, gridCenterX, 0.01f)
        assertEquals(layout.cardBounds.centerY, gridCenterY, 0.01f)
    }

    @Test
    fun respectsRtlColumnOrderingAndOverflowPlacement() {
        val ltr = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = false, itemCount = 7)!!
        val rtl = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = true, itemCount = 7)!!

        assertTrue(ltr.hasOverflow)
        assertEquals(3, ltr.directLaunchCount)
        assertTrue(ltr.slots[3].isOverflowCluster)
        assertEquals(4, ltr.slots[3].miniSlots.size)

        // Slot 0 is top-left in LTR, top-right in RTL
        assertTrue(ltr.slots[0].bounds.left < ltr.slots[1].bounds.left)
        assertTrue(rtl.slots[0].bounds.left > rtl.slots[1].bounds.left)

        // Overflow slot 3 moves from bottom-right (LTR) to bottom-left (RTL)
        assertTrue(ltr.slots[3].bounds.left > ltr.slots[2].bounds.left)
        assertTrue(rtl.slots[3].bounds.left < rtl.slots[2].bounds.left)
    }

    @Test
    fun fewerThanFourAppsAndHitTestingWorkCorrectly() {
        val twoItems = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = false, itemCount = 2)!!
        assertEquals(2, twoItems.directLaunchCount)
        assertFalse(twoItems.hasOverflow)

        val slot0Center = twoItems.slots[0].bounds
        val slot2Center = twoItems.slots[2].bounds
        assertEquals(0, LargeFolderPreviewLayout.hitTestDirectSlotIndex(twoItems, slot0Center.centerX, slot0Center.centerY, 4f))
        // Slot 2 has no item when count == 2 -> tapping opens folder (-1)
        assertEquals(-1, LargeFolderPreviewLayout.hitTestDirectSlotIndex(twoItems, slot2Center.centerX, slot2Center.centerY, 4f))

        // With 6 items, tapping overflow slot 3 returns -1 (opens folder), slots 0..2 direct-launch
        val sixItems = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = false, itemCount = 6)!!
        val overflowSlot = sixItems.slots[3].bounds
        assertEquals(1, LargeFolderPreviewLayout.hitTestDirectSlotIndex(sixItems, sixItems.slots[1].bounds.centerX, sixItems.slots[1].bounds.centerY, 4f))
        assertEquals(-1, LargeFolderPreviewLayout.hitTestDirectSlotIndex(sixItems, overflowSlot.centerX, overflowSlot.centerY, 4f))
    }

    @Test
    fun respectsCustomInsetsForGridAndLabelAlignment() {
        val layout = LargeFolderPreviewLayout.computeLayout(
            containerWidthPx = 440f,
            containerHeightPx = 500f,
            density = 3f,
            isRtl = false,
            itemCount = 4,
            cardLeftInsetPx = 28f,
            cardTopInsetPx = 24f,
            cardRightInsetPx = 28f,
            cardBottomInsetPx = 68f,
        )!!
        assertEquals(28f, layout.cardBounds.left, 0.001f)
        assertEquals(24f, layout.cardBounds.top, 0.001f)
        assertEquals(412f, layout.cardBounds.right, 0.001f)
        assertEquals(432f, layout.cardBounds.bottom, 0.001f)
        val gridCenterX = (layout.slots[0].bounds.left + layout.slots[3].bounds.right) / 2f
        val gridCenterY = (layout.slots[0].bounds.top + layout.slots[3].bounds.bottom) / 2f
        assertEquals(layout.cardBounds.centerX, gridCenterX, 0.01f)
        assertEquals(layout.cardBounds.centerY, gridCenterY, 0.01f)
    }
}
