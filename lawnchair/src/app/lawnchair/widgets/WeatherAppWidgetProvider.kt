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
import app.lawnchair.smartspace.provider.WeatherProvider
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.BuildConfig
import com.android.launcher3.R

/**
 * Base AppWidgetProvider for Dynamic Weather Pill and Square Weather Card widgets
 * across Color, Monochrome, and Material You variants.
 */
abstract class BaseWeatherAppWidgetProvider(
    private val isSquare: Boolean,
    private val themeStyle: WidgetThemeStyle,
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

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_WEATHER) {
            WeatherProvider.triggerImmediateRefresh(context, showToastFeedback = true) {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, javaClass))
                ids.forEach { id -> manager.updateAppWidget(id, buildPreviewRemoteViews(context, id)) }
            }
        }
    }

    private fun buildPreviewRemoteViews(context: Context, widgetId: Int): RemoteViews {
        val layoutRes = when {
            isSquare && themeStyle == WidgetThemeStyle.MATERIAL_YOU ->
                R.layout.weather_square_material_you_widget_preview

            isSquare && themeStyle == WidgetThemeStyle.MONOCHROME ->
                R.layout.weather_square_monochrome_widget_preview

            isSquare ->
                R.layout.weather_square_widget_preview

            themeStyle == WidgetThemeStyle.MATERIAL_YOU ->
                R.layout.weather_material_you_widget_preview

            themeStyle == WidgetThemeStyle.MONOCHROME ->
                R.layout.weather_monochrome_widget_preview

            else ->
                R.layout.weather_widget_preview
        }

        val views = RemoteViews(context.packageName, layoutRes)
        val prefs2 = PreferenceManager2.getInstance(context)
        val city = prefs2.smartspaceWeatherCity.firstCached().trim()
        val resolvedCity = prefs2.smartspaceWeatherResolvedCity.firstCached().ifBlank { city }
        val temp = prefs2.smartspaceWeatherTemp.firstCached().ifEmpty { "--°" }
        val code = prefs2.smartspaceWeatherCode.firstCached()
        val isDay = prefs2.smartspaceWeatherIsDay.firstCached()
        val condition = prefs2.smartspaceWeatherCondition.firstCached()
            .ifBlank { WeatherFormatter.wmoToConditionLabel(code, isDay) }

        views.setTextViewText(R.id.weather_widget_temp, temp)
        views.setTextViewText(
            R.id.weather_widget_condition,
            if (city.isEmpty()) context.getString(R.string.weather_widget_tap_to_set) else condition,
        )
        if (isSquare) {
            views.setTextViewText(
                R.id.weather_widget_city,
                resolvedCity.ifBlank { context.getString(R.string.weather_widget_tap_to_set_city) },
            )
            val high = prefs2.smartspaceWeatherHighTemp.firstCached().ifEmpty { "--°" }
            val low = prefs2.smartspaceWeatherLowTemp.firstCached().ifEmpty { "--°" }
            views.setTextViewText(R.id.weather_widget_meta, "H:$high  L:$low")
        }

        val pending = if (city.isEmpty()) {
            PendingIntent.getActivity(
                context,
                widgetId + 700,
                PreferenceActivity.createIntent(context, Smartspace),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getBroadcast(
                context,
                widgetId + 800,
                Intent(context, javaClass).apply { action = ACTION_REFRESH_WEATHER },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        views.setOnClickPendingIntent(R.id.weather_widget_root, pending)
        return views
    }

    companion object {
        private const val ACTION_REFRESH_WEATHER = "app.lawnchair.action.REFRESH_WEATHER_WIDGET"
    }
}

class WeatherAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = false, themeStyle = WidgetThemeStyle.COLOR) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherMonochromeAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = false, themeStyle = WidgetThemeStyle.MONOCHROME) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherMonochromeAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherMaterialYouAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = false, themeStyle = WidgetThemeStyle.MATERIAL_YOU) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherMaterialYouAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherSquareAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = true, themeStyle = WidgetThemeStyle.COLOR) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherSquareAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherSquareMonochromeAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = true, themeStyle = WidgetThemeStyle.MONOCHROME) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherSquareMonochromeAppWidgetProvider::class.java.name,
        )
    }
}

class WeatherSquareMaterialYouAppWidgetProvider : BaseWeatherAppWidgetProvider(isSquare = true, themeStyle = WidgetThemeStyle.MATERIAL_YOU) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            WeatherSquareMaterialYouAppWidgetProvider::class.java.name,
        )
    }
}
