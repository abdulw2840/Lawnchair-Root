package app.lawnchair.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.BuildConfig
import com.android.launcher3.R

/**
 * Base AppWidgetProvider for Nothing OS-style Dynamic Weather widgets
 * (Colored and Monochrome variants).
 */
abstract class BaseWeatherAppWidgetProvider(
    private val monochrome: Boolean,
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildPreviewRemoteViews(context, id))
        }
    }

    private fun buildPreviewRemoteViews(context: Context, widgetId: Int): RemoteViews {
        val layoutRes = if (monochrome) {
            R.layout.weather_monochrome_widget_preview
        } else {
            R.layout.weather_widget_preview
        }
        val views = RemoteViews(context.packageName, layoutRes)
        val prefs2 = PreferenceManager2.getInstance(context)
        val temp = prefs2.smartspaceWeatherTemp.firstCached().ifEmpty { "--°" }
        views.setTextViewText(R.id.weather_widget_temp, temp)

        val settingsIntent = PreferenceActivity.createIntent(context, Smartspace)
        val pending = PendingIntent.getActivity(
            context,
            widgetId + 700,
            settingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.weather_widget_root, pending)
        return views
    }
}

class WeatherAppWidgetProvider : BaseWeatherAppWidgetProvider(monochrome = false) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherMonochromeAppWidgetProvider : BaseWeatherAppWidgetProvider(monochrome = true) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherMonochromeAppWidgetProvider::class.java.name,
        )
    }
}
