package app.lawnchair.widgets

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT

/**
 * Mounts the live interactive [RingerModePillView] directly inside Launcher's
 * [com.android.launcher3.widget.ListenableHostView] so touches and horizontal slides
 * execute in-process with zero RemoteViews restriction.
 */
object RingerModeWidgetHostHelper {

    @JvmStatic
    fun isRingerWidget(context: Context, info: AppWidgetProviderInfo?): Boolean {
        val provider = info?.provider ?: return false
        return provider.className == RingerModeAppWidgetProvider::class.java.name &&
            provider.packageName == context.packageName
    }

    @JvmStatic
    fun attachToHostView(hostView: ViewGroup) {
        if (hostView.childCount == 1 && hostView.getChildAt(0) is RingerModePillView) {
            return
        }
        hostView.removeAllViews()
        hostView.addView(
            RingerModePillView(hostView.context),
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
    fun createFallbackView(context: Context): View = RingerModePillView(context)
}
