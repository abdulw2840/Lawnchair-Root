package app.lawnchair.widgets

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT

/**
 * Mounts the live interactive [RingerModePillView] directly inside Launcher's
 * [com.android.launcher3.widget.ListenableHostView] for Color, Monochrome, and Material You variants.
 */
object RingerModeWidgetHostHelper {

    @JvmStatic
    fun isRingerWidget(context: Context, info: AppWidgetProviderInfo?): Boolean {
        return resolveThemeStyle(context, info) != null
    }

    @JvmStatic
    fun resolveThemeStyle(context: Context, info: AppWidgetProviderInfo?): WidgetThemeStyle? {
        val provider = info?.provider ?: return null
        if (provider.packageName != context.packageName) return null
        return when (provider.className) {
            RingerModeAppWidgetProvider::class.java.name -> WidgetThemeStyle.COLOR
            RingerModeMonochromeAppWidgetProvider::class.java.name -> WidgetThemeStyle.MONOCHROME
            RingerModeMaterialYouAppWidgetProvider::class.java.name -> WidgetThemeStyle.MATERIAL_YOU
            else -> null
        }
    }

    @JvmStatic
    fun attachToHostView(hostView: ViewGroup, style: WidgetThemeStyle) {
        var existing: RingerModePillView? = null
        for (i in hostView.childCount - 1 downTo 0) {
            val child = hostView.getChildAt(i)
            if (existing == null && child is RingerModePillView) {
                existing = child
            } else {
                hostView.removeViewAt(i)
            }
        }
        if (existing != null) {
            existing.setThemeStyle(style)
            return
        }
        hostView.addView(
            RingerModePillView(hostView.context).apply { setThemeStyle(style) },
            ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )
    }

    @JvmStatic
    fun detachIfPresent(hostView: ViewGroup) {
        for (i in hostView.childCount - 1 downTo 0) {
            if (hostView.getChildAt(i) is RingerModePillView) {
                hostView.removeViewAt(i)
            }
        }
    }

    @JvmStatic
    fun createFallbackView(context: Context, style: WidgetThemeStyle): View {
        return RingerModePillView(context).apply { setThemeStyle(style) }
    }
}
