package app.lawnchair.workspace

import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure, canonical geometry calculator for Large (2x2) folder previews.
 * Used identically for static drawing, dot placement, touch hit-testing,
 * drag bounds, and folder open/close animations.
 */
object LargeFolderPreviewLayout {

    const val GRID_COLUMNS = 2
    const val GRID_ROWS = 2
    const val MAX_PREVIEW_SLOTS = GRID_COLUMNS * GRID_ROWS
    const val CORNER_RATIO = 0.21f
    private const val OUTER_MARGIN_RATIO = 0.028f
    private const val INNER_PADDING_RATIO = 0.11f
    private const val SLOT_GAP_RATIO = 0.08f
    private const val OVERFLOW_MINI_PAD_RATIO = 0.14f
    private const val OVERFLOW_MINI_GAP_RATIO = 0.08f

    data class Bounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f

        fun contains(x: Float, y: Float, hitSlop: Float = 0f): Boolean {
            return x >= left - hitSlop &&
                x <= right + hitSlop &&
                y >= top - hitSlop &&
                y <= bottom + hitSlop
        }

        fun toRect(outRect: Rect) {
            outRect.set(
                left.roundToInt(),
                top.roundToInt(),
                right.roundToInt(),
                bottom.roundToInt(),
            )
        }

        fun toRectF(outRect: RectF) {
            outRect.set(left, top, right, bottom)
        }
    }

    data class SlotGeometry(
        val slotIndex: Int,
        val row: Int,
        val col: Int,
        val bounds: Bounds,
        val isOverflowCluster: Boolean,
        val miniSlots: List<Bounds>,
    )

    data class LayoutResult(
        val cardBounds: Bounds,
        val cornerRadius: Float,
        val slotSize: Float,
        val horizontalGap: Float,
        val verticalGap: Float,
        val directLaunchCount: Int,
        val hasOverflow: Boolean,
        val slots: List<SlotGeometry>,
    )

    @JvmStatic
    @JvmOverloads
    fun computeLayout(
        containerWidthPx: Float,
        containerHeightPx: Float,
        density: Float,
        isRtl: Boolean,
        itemCount: Int,
        cardLeftInsetPx: Float = -1f,
        cardTopInsetPx: Float = -1f,
        cardRightInsetPx: Float = -1f,
        cardBottomInsetPx: Float = -1f,
    ): LayoutResult? {
        if (containerWidthPx <= 0f || containerHeightPx <= 0f) return null

        val minSide = min(containerWidthPx, containerHeightPx)
        val outerMargin = max(2f * density, minSide * OUTER_MARGIN_RATIO)
        val cardLeft = if (cardLeftInsetPx >= 0f) cardLeftInsetPx else outerMargin
        val cardTop = if (cardTopInsetPx >= 0f) cardTopInsetPx else outerMargin
        val rightInset = if (cardRightInsetPx >= 0f) cardRightInsetPx else outerMargin
        val bottomInset = if (cardBottomInsetPx >= 0f) cardBottomInsetPx else outerMargin
        val cardRight = (containerWidthPx - rightInset).coerceAtLeast(cardLeft)
        val cardBottom = (containerHeightPx - bottomInset).coerceAtLeast(cardTop)
        val cardBounds = Bounds(cardLeft, cardTop, cardRight, cardBottom)

        val cardMinSide = min(cardBounds.width, cardBounds.height)
        if (cardMinSide <= 4f) return null

        val cornerRadius = cardMinSide * CORNER_RATIO
        val pad = cardMinSide * INNER_PADDING_RATIO
        val gap = cardMinSide * SLOT_GAP_RATIO

        val availableW = ((cardBounds.width - pad * 2f - gap) / GRID_COLUMNS).coerceAtLeast(1f)
        val availableH = ((cardBounds.height - pad * 2f - gap) / GRID_ROWS).coerceAtLeast(1f)
        val slotSize = min(availableW, availableH)

        // Exact mathematical centering of the 2x2 grid inside cardBounds.
        val totalGridW = slotSize * GRID_COLUMNS + gap
        val totalGridH = slotSize * GRID_ROWS + gap
        val gridLeft = cardBounds.left + (cardBounds.width - totalGridW) / 2f
        val gridTop = cardBounds.top + (cardBounds.height - totalGridH) / 2f

        val clampedCount = itemCount.coerceAtLeast(0)
        val hasOverflow = clampedCount > MAX_PREVIEW_SLOTS
        val directLaunchCount = if (hasOverflow) {
            MAX_PREVIEW_SLOTS - 1
        } else {
            min(clampedCount, MAX_PREVIEW_SLOTS)
        }

        val slots = ArrayList<SlotGeometry>(MAX_PREVIEW_SLOTS)
        for (i in 0 until MAX_PREVIEW_SLOTS) {
            val row = i / GRID_COLUMNS
            val logicalCol = i % GRID_COLUMNS
            val visualCol = if (isRtl) (GRID_COLUMNS - 1) - logicalCol else logicalCol
            val left = gridLeft + visualCol * (slotSize + gap)
            val top = gridTop + row * (slotSize + gap)
            val slotBounds = Bounds(left, top, left + slotSize, top + slotSize)
            val isOverflowSlot = hasOverflow && i == MAX_PREVIEW_SLOTS - 1
            val miniSlots = if (isOverflowSlot) {
                computeOverflowMiniSlots(slotBounds, isRtl)
            } else {
                emptyList()
            }
            slots.add(
                SlotGeometry(
                    slotIndex = i,
                    row = row,
                    col = visualCol,
                    bounds = slotBounds,
                    isOverflowCluster = isOverflowSlot,
                    miniSlots = miniSlots,
                ),
            )
        }

        return LayoutResult(
            cardBounds = cardBounds,
            cornerRadius = cornerRadius,
            slotSize = slotSize,
            horizontalGap = gap,
            verticalGap = gap,
            directLaunchCount = directLaunchCount,
            hasOverflow = hasOverflow,
            slots = slots,
        )
    }

    private fun computeOverflowMiniSlots(slotBounds: Bounds, isRtl: Boolean): List<Bounds> {
        val size = slotBounds.width
        val pad = size * OVERFLOW_MINI_PAD_RATIO
        val gap = size * OVERFLOW_MINI_GAP_RATIO
        val miniSize = ((size - pad * 2f - gap) / 2f).coerceAtLeast(1f)
        val totalW = miniSize * 2f + gap
        val totalH = miniSize * 2f + gap
        val originX = slotBounds.left + (size - totalW) / 2f
        val originY = slotBounds.top + (size - totalH) / 2f

        val result = ArrayList<Bounds>(MAX_PREVIEW_SLOTS)
        for (i in 0 until MAX_PREVIEW_SLOTS) {
            val r = i / 2
            val c = if (isRtl) 1 - (i % 2) else (i % 2)
            val l = originX + c * (miniSize + gap)
            val t = originY + r * (miniSize + gap)
            result.add(Bounds(l, t, l + miniSize, t + miniSize))
        }
        return result
    }

    @JvmStatic
    fun hitTestDirectSlotIndex(
        layout: LayoutResult,
        touchX: Float,
        touchY: Float,
        hitSlopPx: Float,
    ): Int {
        if (!layout.cardBounds.contains(touchX, touchY)) return -1
        for (i in 0 until layout.directLaunchCount) {
            if (layout.slots[i].bounds.contains(touchX, touchY, hitSlopPx)) {
                return i
            }
        }
        return -1
    }
}
