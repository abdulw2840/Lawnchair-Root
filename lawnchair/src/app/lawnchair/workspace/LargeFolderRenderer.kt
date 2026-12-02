package app.lawnchair.workspace

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.util.resolveFolderPreviewColor
import com.android.launcher3.BaseActivity
import com.android.launcher3.BubbleTextView
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites.DESKTOP_ICON_FLAG
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.icons.FastBitmapDrawable
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.views.ActivityContext
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.max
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
    private val highResPending: MutableSet<ItemInfoWithIcon> =
        Collections.newSetFromMap(WeakHashMap())
    private val acceptingFolders = WeakHashMap<FolderIcon, Boolean>()
    private val cardRectF = RectF()
    private val itemRect = Rect()

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pressOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(26, 255, 255, 255)
    }
    private val acceptOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 255, 255, 255)
    }

    @JvmStatic
    fun isLargeFolder(folderIcon: FolderIcon): Boolean {
        return FolderSizeMode.isLargeDesktopFolder(folderIcon.mInfo)
    }

    @JvmStatic
    fun setDragAccepting(folderIcon: FolderIcon, accepting: Boolean) {
        if (accepting) {
            acceptingFolders[folderIcon] = true
        } else {
            acceptingFolders.remove(folderIcon)
        }
        folderIcon.invalidate()
    }

    @JvmStatic
    fun getBottomLabelPaddingPx(folderIcon: FolderIcon): Int {
        val w = folderIcon.measuredWidth.takeIf { it > 0 } ?: folderIcon.width
        val h = folderIcon.measuredHeight.takeIf { it > 0 } ?: folderIcon.height
        if (w <= 0 || h <= 0) return 0
        val dp = ActivityContext.lookupContext<BaseActivity>(folderIcon.context).deviceProfile
        val density = folderIcon.resources.displayMetrics.density
        val cellH = max(1f, (h - dp.cellLayoutBorderSpacePx.y) / 2f)
        val labelView = folderIcon.findViewById<BubbleTextView>(R.id.folder_icon_name)
        val labelH = if (labelView != null) {
            val fm = labelView.paint.fontMetrics
            ceil((fm.bottom - fm.top).toDouble()).toFloat()
        } else {
            0f
        }
        val drawablePad = labelView?.compoundDrawablePadding?.toFloat() ?: 0f
        val contentH = dp.iconSizePx + drawablePad + labelH
        val vertPad = max(2f * density, (cellH - contentH) / 2f)
        return vertPad.toInt()
    }

    @JvmStatic
    fun computeLayout(folderIcon: FolderIcon): LargeFolderPreviewLayout.LayoutResult? {
        val info = folderIcon.mInfo ?: return null
        val w = folderIcon.width.takeIf { it > 0 } ?: folderIcon.measuredWidth
        val h = folderIcon.height.takeIf { it > 0 } ?: folderIcon.measuredHeight
        if (w <= 0 || h <= 0) return null

        val dp = ActivityContext.lookupContext<BaseActivity>(folderIcon.context).deviceProfile
        val density = folderIcon.resources.displayMetrics.density
        val isRtl = Utilities.isRtl(folderIcon.resources)
        val cellW = max(1f, (w - dp.cellLayoutBorderSpacePx.x) / 2f)
        val cellH = max(1f, (h - dp.cellLayoutBorderSpacePx.y) / 2f)
        val iconSize = dp.iconSizePx.toFloat()
        val horizInset = max(2f * density, (cellW - iconSize) / 2f)

        val labelView = folderIcon.findViewById<BubbleTextView>(R.id.folder_icon_name)
        val hasVisibleLabel = labelView != null && !info.title.isNullOrEmpty()
        val labelH = if (labelView != null) {
            val fm = labelView.paint.fontMetrics
            ceil((fm.bottom - fm.top).toDouble()).toFloat()
        } else {
            0f
        }
        val drawablePad = labelView?.compoundDrawablePadding?.toFloat() ?: 0f
        val cellContentH = iconSize + drawablePad + labelH
        val vertPad = max(2f * density, (cellH - cellContentH) / 2f)
        val bottomInset = if (hasVisibleLabel) {
            max(2f * density, vertPad + labelH + drawablePad)
        } else {
            max(2f * density, (cellH - iconSize) / 2f)
        }

        val scaleFactor = PreferenceManager2.getInstance(folderIcon.context)
            .largeFolderScaleFactor
            .firstCached()
            .coerceIn(0.80f, 1.20f)
        val baseCardW = (w - horizInset * 2f).coerceAtLeast(4f)
        val baseCardH = (h - vertPad - bottomInset).coerceAtLeast(4f)
        val maxCardH = (h - (if (hasVisibleLabel) labelH + drawablePad else 0f) - 4f * density)
            .coerceAtLeast(4f)
        val scaledCardW = (baseCardW * scaleFactor).coerceAtMost((w - 4f * density).coerceAtLeast(4f))
        val scaledCardH = (baseCardH * scaleFactor).coerceAtMost(maxCardH)
        val centerX = w / 2f
        val centerY = (vertPad + (h - bottomInset)) / 2f
        val finalLeft = (centerX - scaledCardW / 2f).coerceAtLeast(2f * density)
        val finalTop = (centerY - scaledCardH / 2f).coerceAtLeast(2f * density)
        val finalRightInset = (w - (finalLeft + scaledCardW)).coerceAtLeast(2f * density)
        val finalBottomInset = (h - (finalTop + scaledCardH)).coerceAtLeast(2f * density)

        return LargeFolderPreviewLayout.computeLayout(
            containerWidthPx = w.toFloat(),
            containerHeightPx = h.toFloat(),
            density = density,
            isRtl = isRtl,
            itemCount = info.getContents().size,
            cardLeftInsetPx = finalLeft,
            cardTopInsetPx = finalTop,
            cardRightInsetPx = finalRightInset,
            cardBottomInsetPx = finalBottomInset,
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

        if (acceptingFolders[folderIcon] == true) {
            canvas.drawRoundRect(cardRectF, layout.cornerRadius, layout.cornerRadius, acceptOverlayPaint)
        } else if (folderIcon.isPressed) {
            canvas.drawRoundRect(cardRectF, layout.cornerRadius, layout.cornerRadius, pressOverlayPaint)
        }

        val contents = folderInfo.getContents()
        if (contents.isEmpty()) return

        val hiddenSlotIndex = folderIcon.hiddenDirectSlotIndex
        for (i in 0 until layout.directLaunchCount) {
            if (i == hiddenSlotIndex) continue
            layout.slots[i].bounds.toRect(itemRect)
            drawItemIcon(folderIcon, contents[i], itemRect, canvas)
        }

        if (layout.hasOverflow) {
            val clusterSlot = layout.slots[LargeFolderPreviewLayout.MAX_PREVIEW_SLOTS - 1]
            drawOverflowCluster(
                folderIcon = folderIcon,
                contents = contents,
                startIndex = layout.directLaunchCount,
                slot = clusterSlot,
                canvas = canvas,
            )
        }
    }

    private fun drawOverflowCluster(
        folderIcon: FolderIcon,
        contents: List<ItemInfo>,
        startIndex: Int,
        slot: LargeFolderPreviewLayout.SlotGeometry,
        canvas: Canvas,
    ) {
        val maxMini = min(slot.miniSlots.size, contents.size - startIndex)
        for (offset in 0 until maxMini) {
            slot.miniSlots[offset].toRect(itemRect)
            drawItemIcon(folderIcon, contents[startIndex + offset], itemRect, canvas)
        }
    }

    private fun drawItemIcon(
        folderIcon: FolderIcon,
        item: ItemInfo,
        bounds: Rect,
        canvas: Canvas,
    ) {
        val context = folderIcon.context
        val iconItem = item as? ItemInfoWithIcon ?: return
        if (iconItem.matchingLookupFlag.isVisuallyLessThan(DESKTOP_ICON_FLAG) ||
            iconItem.bitmap.isLowRes
        ) {
            if (highResPending.add(iconItem)) {
                LauncherAppState.getInstance(context).iconCache.updateIconInBackground(
                    { updated ->
                        highResPending.remove(iconItem)
                        drawableCache.remove(iconItem)
                        if (updated !== iconItem) {
                            drawableCache.remove(updated)
                        }
                        folderIcon.invalidate()
                    },
                    iconItem,
                    DESKTOP_ICON_FLAG,
                )
            }
        }
        val identity = iconItem.bitmap.hashCode() * 31 + System.identityHashCode(iconItem.bitmap.icon)
        val cached = drawableCache[item]
        val drawable = if (!iconItem.bitmap.isLowRes && cached != null && cached.bitmapIdentity == identity) {
            cached.drawable
        } else {
            iconItem.newIcon(context).also {
                if (!iconItem.bitmap.isLowRes) {
                    drawableCache[item] = CachedIconDrawable(identity, it)
                }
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
