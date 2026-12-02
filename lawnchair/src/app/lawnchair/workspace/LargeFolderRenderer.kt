package app.lawnchair.workspace

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import app.lawnchair.util.resolveFolderPreviewColor
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.icons.FastBitmapDrawable
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import java.util.WeakHashMap
import kotlin.math.min

/**
 * Renders Large (2x2) HyperOS-style folders using [LargeFolderPreviewLayout] geometry
 * and caches per-item [FastBitmapDrawable] instances to avoid per-frame allocations.
 */
object LargeFolderRenderer {

    private data class CachedIconDrawable(
        val bitmapIdentity: Int,
        val drawable: FastBitmapDrawable,
    )

    private val drawableCache = WeakHashMap<ItemInfo, CachedIconDrawable>()
    private val cardRectF = RectF()
    private val clusterRectF = RectF()
    private val itemRect = Rect()

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clusterBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pressOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(26, 255, 255, 255)
    }

    @JvmStatic
    fun isLargeFolder(folderIcon: FolderIcon): Boolean {
        return FolderSizeMode.isLargeDesktopFolder(folderIcon.mInfo)
    }

    @JvmStatic
    fun computeLayout(folderIcon: FolderIcon): LargeFolderPreviewLayout.LayoutResult? {
        val info = folderIcon.mInfo ?: return null
        val density = folderIcon.resources.displayMetrics.density
        val isRtl = Utilities.isRtl(folderIcon.resources)
        return LargeFolderPreviewLayout.computeLayout(
            containerWidthPx = folderIcon.width.toFloat(),
            containerHeightPx = folderIcon.height.toFloat(),
            density = density,
            isRtl = isRtl,
            itemCount = info.getContents().size,
        )
    }

    @JvmStatic
    fun getCardBounds(folderIcon: FolderIcon, outBounds: Rect): Boolean {
        val layout = computeLayout(folderIcon) ?: return false
        layout.cardBounds.toRect(outBounds)
        return true
    }

    @JvmStatic
    fun getSlotIconSize(folderIcon: FolderIcon): Float {
        val layout = computeLayout(folderIcon)
        return layout?.slotSize ?: (folderIcon.folderBackground.radius * 2f)
    }

    @JvmStatic
    fun hitTestDirectItem(folderIcon: FolderIcon, touchX: Float, touchY: Float): ItemInfo? {
        if (!isLargeFolder(folderIcon)) return null
        val info = folderIcon.mInfo ?: return null
        val contents = info.getContents()
        if (contents.isEmpty()) return null

        val layout = computeLayout(folderIcon) ?: return null
        val hitSlop = 3f * folderIcon.resources.displayMetrics.density
        val hitIndex = LargeFolderPreviewLayout.hitTestDirectSlotIndex(layout, touchX, touchY, hitSlop)
        return if (hitIndex in 0 until contents.size) contents[hitIndex] else null
    }

    @JvmStatic
    fun draw(folderIcon: FolderIcon, canvas: Canvas) {
        val folderInfo = folderIcon.mInfo ?: return
        val layout = computeLayout(folderIcon) ?: return

        val density = folderIcon.resources.displayMetrics.density
        layout.cardBounds.toRectF(cardRectF)

        val basePreviewColor = resolveFolderPreviewColor(folderIcon.context)
        val fillAlpha = Color.alpha(basePreviewColor).coerceIn(145, 232)
        cardPaint.color = ColorUtils.setAlphaComponent(basePreviewColor, fillAlpha)
        canvas.drawRoundRect(cardRectF, layout.cornerRadius, layout.cornerRadius, cardPaint)

        val lum = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(basePreviewColor, 255))
        val isLight = lum > 0.5
        borderPaint.strokeWidth = 1f * density
        borderPaint.color = if (isLight) Color.argb(42, 0, 0, 0) else Color.argb(56, 255, 255, 255)
        canvas.drawRoundRect(cardRectF, layout.cornerRadius, layout.cornerRadius, borderPaint)

        if (folderIcon.isPressed) {
            canvas.drawRoundRect(cardRectF, layout.cornerRadius, layout.cornerRadius, pressOverlayPaint)
        }

        val contents = folderInfo.getContents()
        if (contents.isEmpty()) return

        val context = folderIcon.context
        for (i in 0 until layout.directLaunchCount) {
            layout.slots[i].bounds.toRect(itemRect)
            drawItemIcon(context, contents[i], itemRect, canvas)
        }

        if (layout.hasOverflow) {
            val clusterSlot = layout.slots[LargeFolderPreviewLayout.MAX_PREVIEW_SLOTS - 1]
            drawOverflowCluster(
                context = context,
                contents = contents,
                startIndex = layout.directLaunchCount,
                slot = clusterSlot,
                isLight = isLight,
                canvas = canvas,
            )
        }
    }

    private fun drawOverflowCluster(
        context: Context,
        contents: List<ItemInfo>,
        startIndex: Int,
        slot: LargeFolderPreviewLayout.SlotGeometry,
        isLight: Boolean,
        canvas: Canvas,
    ) {
        slot.bounds.toRectF(clusterRectF)
        clusterBgPaint.color = if (isLight) Color.argb(28, 0, 0, 0) else Color.argb(36, 255, 255, 255)
        val radius = slot.bounds.width * 0.24f
        canvas.drawRoundRect(clusterRectF, radius, radius, clusterBgPaint)

        val maxMini = min(slot.miniSlots.size, contents.size - startIndex)
        for (offset in 0 until maxMini) {
            slot.miniSlots[offset].toRect(itemRect)
            drawItemIcon(context, contents[startIndex + offset], itemRect, canvas)
        }
    }

    private fun drawItemIcon(
        context: Context,
        item: ItemInfo,
        bounds: Rect,
        canvas: Canvas,
    ) {
        val iconItem = item as? ItemInfoWithIcon ?: return
        val identity = System.identityHashCode(iconItem.bitmap.icon)
        val cached = drawableCache[item]
        val drawable = if (cached != null && cached.bitmapIdentity == identity) {
            cached.drawable
        } else {
            iconItem.newIcon(context).also {
                drawableCache[item] = CachedIconDrawable(identity, it)
            }
        }
        drawable.setBounds(
            bounds.left,
            bounds.top,
            bounds.right.coerceAtLeast(bounds.left + 1),
            bounds.bottom.coerceAtLeast(bounds.top + 1),
        )
        drawable.draw(canvas)
    }
}
