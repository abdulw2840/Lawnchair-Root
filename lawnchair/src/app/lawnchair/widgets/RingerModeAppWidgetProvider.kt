package app.lawnchair.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.widget.RemoteViews
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Base AppWidgetProvider for Nothing OS / Material You 3-segment Ringer Mode widgets.
 */
abstract class BaseRingerModeAppWidgetProvider(
    private val themeStyle: WidgetThemeStyle,
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            val views = buildPreviewRemoteViews(context, id)
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val index = when (intent.action) {
            ACTION_SET_SILENT -> RingerModeController.INDEX_SILENT
            ACTION_SET_VIBRATE -> RingerModeController.INDEX_VIBRATE
            ACTION_SET_SOUND -> RingerModeController.INDEX_SOUND
            else -> -1
        }
        if (index >= 0) {
            RingerModeController.setModeByIndex(context, index, providerScope) {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, javaClass))
                ids.forEach { id -> manager.updateAppWidget(id, buildPreviewRemoteViews(context, id)) }
            }
        }
    }

    private fun buildPreviewRemoteViews(context: Context, widgetId: Int): RemoteViews {
        val layoutRes = when (themeStyle) {
            WidgetThemeStyle.MONOCHROME -> R.layout.ringer_mode_monochrome_widget_preview
            WidgetThemeStyle.MATERIAL_YOU -> R.layout.ringer_mode_material_you_widget_preview
            WidgetThemeStyle.COLOR -> R.layout.ringer_mode_widget_preview
        }
        val views = RemoteViews(context.packageName, layoutRes)
        views.setOnClickPendingIntent(
            R.id.btn_ringer_silent,
            modePendingIntent(context, ACTION_SET_SILENT, widgetId * 10 + 1),
        )
        views.setOnClickPendingIntent(
            R.id.btn_ringer_vibrate,
            modePendingIntent(context, ACTION_SET_VIBRATE, widgetId * 10 + 2),
        )
        views.setOnClickPendingIntent(
            R.id.btn_ringer_sound,
            modePendingIntent(context, ACTION_SET_SOUND, widgetId * 10 + 3),
        )
        val am = context.getSystemService(AudioManager::class.java)
        val mode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        val silentActive = mode == AudioManager.RINGER_MODE_SILENT
        val vibrateActive = mode == AudioManager.RINGER_MODE_VIBRATE
        val soundActive = mode == AudioManager.RINGER_MODE_NORMAL

        when (themeStyle) {
            WidgetThemeStyle.MONOCHROME -> {
                val activeBg = R.drawable.ringer_slot_active_dark
                val inactiveBg = R.drawable.ringer_slot_inactive
                val activeTint = Color.WHITE
                val inactiveTint = Color.rgb(92, 96, 104)
                views.setInt(R.id.btn_ringer_silent, "setBackgroundResource", if (silentActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_silent, "setColorFilter", if (silentActive) activeTint else inactiveTint)
                views.setInt(R.id.btn_ringer_vibrate, "setBackgroundResource", if (vibrateActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_vibrate, "setColorFilter", if (vibrateActive) activeTint else inactiveTint)
                views.setInt(R.id.btn_ringer_sound, "setBackgroundResource", if (soundActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_sound, "setColorFilter", if (soundActive) activeTint else inactiveTint)
            }

            WidgetThemeStyle.MATERIAL_YOU -> {
                val palette = WidgetMaterialYouPalette.resolve(context)
                val activeBg = R.drawable.ringer_slot_active_you
                val inactiveBg = R.drawable.ringer_slot_inactive_you
                views.setInt(R.id.btn_ringer_silent, "setBackgroundResource", if (silentActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_silent, "setColorFilter", if (silentActive) palette.onPrimary else palette.onSurfaceVariant)
                views.setInt(R.id.btn_ringer_vibrate, "setBackgroundResource", if (vibrateActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_vibrate, "setColorFilter", if (vibrateActive) palette.onPrimary else palette.onSurfaceVariant)
                views.setInt(R.id.btn_ringer_sound, "setBackgroundResource", if (soundActive) activeBg else inactiveBg)
                views.setInt(R.id.btn_ringer_sound, "setColorFilter", if (soundActive) palette.onPrimary else palette.onSurfaceVariant)
            }

            WidgetThemeStyle.COLOR -> {
                views.setInt(
                    R.id.btn_ringer_silent,
                    "setBackgroundResource",
                    if (silentActive) R.drawable.ringer_slot_active_red else R.drawable.ringer_slot_inactive,
                )
                views.setInt(
                    R.id.btn_ringer_silent,
                    "setColorFilter",
                    if (silentActive) Color.WHITE else Color.rgb(215, 25, 33),
                )
                views.setInt(
                    R.id.btn_ringer_vibrate,
                    "setBackgroundResource",
                    if (vibrateActive) R.drawable.ringer_slot_active_dark else R.drawable.ringer_slot_inactive,
                )
                views.setInt(
                    R.id.btn_ringer_vibrate,
                    "setColorFilter",
                    if (vibrateActive) Color.WHITE else Color.rgb(79, 86, 102),
                )
                views.setInt(
                    R.id.btn_ringer_sound,
                    "setBackgroundResource",
                    if (soundActive) R.drawable.ringer_slot_active_green else R.drawable.ringer_slot_inactive,
                )
                views.setInt(
                    R.id.btn_ringer_sound,
                    "setColorFilter",
                    if (soundActive) Color.WHITE else Color.rgb(46, 158, 91),
                )
            }
        }
        return views
    }

    private fun modePendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, javaClass).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val ACTION_SET_SILENT = "app.lawnchair.action.RINGER_SILENT"
        private const val ACTION_SET_VIBRATE = "app.lawnchair.action.RINGER_VIBRATE"
        private const val ACTION_SET_SOUND = "app.lawnchair.action.RINGER_SOUND"

        private val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

class RingerModeAppWidgetProvider : BaseRingerModeAppWidgetProvider(WidgetThemeStyle.COLOR) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            RingerModeAppWidgetProvider::class.java.name,
        )
    }
}

class RingerModeMonochromeAppWidgetProvider : BaseRingerModeAppWidgetProvider(WidgetThemeStyle.MONOCHROME) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            RingerModeMonochromeAppWidgetProvider::class.java.name,
        )
    }
}

class RingerModeMaterialYouAppWidgetProvider : BaseRingerModeAppWidgetProvider(WidgetThemeStyle.MATERIAL_YOU) {
    companion object {
        @JvmField
        val componentName = ComponentName(
            BuildConfig.APPLICATION_ID,
            RingerModeMaterialYouAppWidgetProvider::class.java.name,
        )
    }
}
