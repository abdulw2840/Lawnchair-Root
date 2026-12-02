package app.lawnchair.workspace

import com.android.launcher3.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Canonical workspace-only icon scaling presets.
 * Keeps app drawer sizing and workspace grid dimensions invariant.
 */
enum class WorkspaceIconSizePreset(
    val scaleFactor: Float,
    val labelRes: Int,
) {
    SMALL(0.85f, R.string.icon_size_preset_small),
    DEFAULT(1.00f, R.string.icon_size_preset_default),
    LARGE(1.15f, R.string.icon_size_preset_large),
    EXTRA_LARGE(1.25f, R.string.icon_size_preset_extra_large),
    ;

    companion object {
        @JvmStatic
        fun fromFactor(factor: Float): WorkspaceIconSizePreset {
            if (!factor.isFinite() || factor <= 0f) return DEFAULT
            return entries.minByOrNull { abs(it.scaleFactor - factor) } ?: DEFAULT
        }

        @JvmStatic
        fun clampFactor(factor: Float): Float = fromFactor(factor).scaleFactor

        @JvmStatic
        fun scaleIconSizePx(baseIconSizePx: Int, factor: Float): Int {
            return (baseIconSizePx.coerceAtLeast(1) * clampFactor(factor)).roundToInt().coerceAtLeast(1)
        }

        @JvmStatic
        fun unscaleIconSizePx(scaledIconSizePx: Int, factor: Float): Int {
            val safeFactor = clampFactor(factor)
            return (scaledIconSizePx.coerceAtLeast(1) / safeFactor).roundToInt().coerceAtLeast(1)
        }

        @JvmStatic
        fun computeBoundedWorkspaceIconSizePx(
            baseIconSizePx: Int,
            preset: WorkspaceIconSizePreset,
            cellWidthPx: Int,
            cellHeightPx: Int,
            reservedLabelAndPaddingPx: Int,
        ): Int {
            val scaled = scaleIconSizePx(baseIconSizePx, preset.scaleFactor)
            val maxForHeight = (cellHeightPx - reservedLabelAndPaddingPx).coerceAtLeast(1)
            val maxForCell = min(cellWidthPx.coerceAtLeast(1), maxForHeight)
            return min(scaled, maxForCell).coerceAtLeast(1)
        }
    }
}
