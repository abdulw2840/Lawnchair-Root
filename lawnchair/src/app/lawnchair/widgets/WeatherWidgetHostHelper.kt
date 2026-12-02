package app.lawnchair.widgets

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT

/**
 * Mounts the live animated [WeatherPillView] or [WeatherSquareView] directly inside Launcher's
 * [com.android.launcher3.widget.ListenableHostView] across Color, Monochrome, and Material You variants.
 */
object WeatherWidgetHostHelper {

    data class WeatherWidgetSpec(
        val isSquare: Boolean,
        val themeStyle: WidgetThemeStyle,
    )

    @JvmStatic
    fun resolveSpec(context: Context, info: AppWidgetProviderInfo?): WeatherWidgetSpec? {
        val provider = info?.provider ?: return null
        if (provider.packageName != context.packageName) return null
        return when (provider.className) {
            WeatherAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = false, themeStyle = WidgetThemeStyle.COLOR)

            WeatherMonochromeAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = false, themeStyle = WidgetThemeStyle.MONOCHROME)

            WeatherMaterialYouAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = false, themeStyle = WidgetThemeStyle.MATERIAL_YOU)

            WeatherSquareAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = true, themeStyle = WidgetThemeStyle.COLOR)

            WeatherSquareMonochromeAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = true, themeStyle = WidgetThemeStyle.MONOCHROME)

            WeatherSquareMaterialYouAppWidgetProvider::class.java.name ->
                WeatherWidgetSpec(isSquare = true, themeStyle = WidgetThemeStyle.MATERIAL_YOU)

            else -> null
        }
    }

    @JvmStatic
    fun attachToHostView(hostView: ViewGroup, spec: WeatherWidgetSpec) {
        if (spec.isSquare) {
            var existing: WeatherSquareView? = null
            for (i in hostView.childCount - 1 downTo 0) {
                val child = hostView.getChildAt(i)
                if (existing == null && child is WeatherSquareView) {
                    existing = child
                } else {
                    hostView.removeViewAt(i)
                }
            }
            if (existing != null) {
                existing.setThemeStyle(spec.themeStyle)
                return
            }
            hostView.addView(
                WeatherSquareView(hostView.context).apply { setThemeStyle(spec.themeStyle) },
                ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT),
            )
        } else {
            var existing: WeatherPillView? = null
            for (i in hostView.childCount - 1 downTo 0) {
                val child = hostView.getChildAt(i)
                if (existing == null && child is WeatherPillView) {
                    existing = child
                } else {
                    hostView.removeViewAt(i)
                }
            }
            if (existing != null) {
                existing.setThemeStyle(spec.themeStyle)
                return
            }
            hostView.addView(
                WeatherPillView(hostView.context).apply { setThemeStyle(spec.themeStyle) },
                ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT),
            )
        }
    }

    @JvmStatic
    fun detachIfPresent(hostView: ViewGroup) {
        for (i in hostView.childCount - 1 downTo 0) {
            val child = hostView.getChildAt(i)
            if (child is WeatherPillView || child is WeatherSquareView) {
                hostView.removeViewAt(i)
            }
        }
    }

    @JvmStatic
    fun createFallbackView(context: Context, spec: WeatherWidgetSpec): View {
        return if (spec.isSquare) {
            WeatherSquareView(context).apply { setThemeStyle(spec.themeStyle) }
        } else {
            WeatherPillView(context).apply { setThemeStyle(spec.themeStyle) }
        }
    }
}
