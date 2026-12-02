package app.lawnchair.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchSourceResolverTest {

    @Test
    fun resolveSlotBoundsReturnsExactDirectSlotsForFourItems() {
        val layout = LargeFolderPreviewLayout.computeLayout(
            containerWidthPx = 420f,
            containerHeightPx = 460f,
            density = 3f,
            isRtl = false,
            itemCount = 4,
        )!!

        for (i in 0..3) {
            val resolved = LaunchSourceResolver.resolveSlotBoundsRaw(layout, i)
            assertEquals(layout.slots[i].bounds, resolved)
        }
        assertNull(LaunchSourceResolver.resolveSlotBoundsRaw(layout, -1))
        assertNull(LaunchSourceResolver.resolveSlotBoundsRaw(layout, 4))
    }

    @Test
    fun resolveSlotBoundsMapsOverflowMiniSlotsAndRespectsRtl() {
        val ltr = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = false, itemCount = 8)!!
        val rtl = LargeFolderPreviewLayout.computeLayout(400f, 400f, 2f, isRtl = true, itemCount = 8)!!

        val clusterLtr = ltr.slots[3]
        assertEquals(clusterLtr.miniSlots[0], LaunchSourceResolver.resolveSlotBoundsRaw(ltr, 3))
        assertEquals(clusterLtr.miniSlots[1], LaunchSourceResolver.resolveSlotBoundsRaw(ltr, 4))
        assertEquals(clusterLtr.miniSlots[3], LaunchSourceResolver.resolveSlotBoundsRaw(ltr, 6))
        assertEquals(clusterLtr.bounds, LaunchSourceResolver.resolveSlotBoundsRaw(ltr, 7))
        assertNull(
            LaunchSourceResolver.resolveSlotBoundsRaw(
                ltr,
                3,
                allowOverflowCluster = false,
            ),
        )

        val ltrMini0 = LaunchSourceResolver.resolveSlotBoundsRaw(ltr, 3)!!
        val rtlMini0 = LaunchSourceResolver.resolveSlotBoundsRaw(rtl, 3)!!
        // In RTL the first mini-slot sits on the left side of the RTL-placed top/bottom-right cluster.
        assertTrue(rtlMini0.left < ltrMini0.left)
    }

    @Test
    fun resolveForLaunchAndSourceRectHandleNullViewSafely() {
        assertNull(LaunchSourceResolver.resolveForLaunch(null, null))
        assertNull(
            LaunchSourceResolver.findClosingItemInFolder(
                folderIcon = null,
                svi = null,
                packageName = "com.example.app",
                user = null,
            ),
        )
    }

    @Test
    fun launchAnimationModeParsesKnownAndUnknownPrefValues() {
        assertEquals(
            LaunchAnimationMode.SYSTEM_DEFAULT,
            LaunchAnimationMode.fromPrefValue(null),
        )
        assertEquals(
            LaunchAnimationMode.SYSTEM_DEFAULT,
            LaunchAnimationMode.fromPrefValue("UNKNOWN_MODE"),
        )
        assertEquals(
            LaunchAnimationMode.SYSTEM_DEFAULT,
            LaunchAnimationMode.fromPrefValue("SYSTEM_DEFAULT"),
        )
        assertEquals(
            LaunchAnimationMode.ICON_CLIP_REVEAL,
            LaunchAnimationMode.fromPrefValue("ICON_CLIP_REVEAL"),
        )
    }
}
