package app.lawnchair.widgets

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT

/**
 * Mounts the live interactive [RingerModePillView] directly inside Launcher's
 * [com.android.launcher3.widget.ListenableHostView] for both Colored and Monochrome variants.
 */
object RingerModeWidgetHostHelper {

    @JvmStatic
    fun isRingerWidget(context: Context, info: AppWidgetProviderInfo?): Boolean {
        val provider = info?.provider ?: return false
        if (provider.packageName != context.packageName) return false
        return provider.className == RingerModeAppWidgetProvider::class.java.name ||
            provider.className == RingerModeMonochromeAppWidgetProvider::class.java.name
    }

    @JvmStatic
    fun isMonochromeRingerWidget(context: Context, info: AppWidgetProviderInfo?): Boolean {
        val provider = info?.provider ?: return false
        return provider.packageName == context.packageName &&
            provider.className == RingerModeMonochromeAppWidgetProvider::class.java.name
    }

    @JvmStatic
    fun attachToHostView(hostView: ViewGroup, monochrome: Boolean) {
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
            existing.setMonochrome(monochrome)
            return
        }
        hostView.addView(
            RingerModePillView(hostView.context).apply { setMonochrome(monochrome) },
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
    fun createFallbackView(context: Context, monochrome: Boolean): View {
        return RingerModePillView(context).apply { setMonochrome(monochrome) }
    }
}
