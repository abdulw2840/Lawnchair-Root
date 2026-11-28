package app.lawnchair.qsb

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import android.view.View
import androidx.lifecycle.lifecycleScope
import app.lawnchair.BlankActivity
import app.lawnchair.launcher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.R
import com.android.launcher3.qsb.QsbContainerView
import com.android.launcher3.qsb.QsbWidgetHostView
import com.android.launcher3.widget.util.WidgetSizes
import kotlinx.coroutines.launch

class GoogleQsbContainerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : QsbContainerView(context, attrs, defStyleAttr) {

    private val widgetHost = QsbWidgetHost(
        context,
        QsbFragment.QSB_WIDGET_HOST_ID,
        { c -> QsbWidgetHostView(c) },
        { bindOrShowWidget() },
    )
    private var requestedBindOnce = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        runCatching { widgetHost.startListening() }
        bindOrShowWidget()
    }

    override fun onDetachedFromWindow() {
        runCatching { widgetHost.stopListening() }
        super.onDetachedFromWindow()
    }

    private fun bindOrShowWidget() {
        removeAllViews()
        val info = getSearchWidgetProviderInfo(context, GOOGLE_SEARCH_PACKAGE)
            ?: getSearchWidgetProviderInfo(context)
        if (info == null) {
            val defaultView = QsbWidgetHostView.getDefaultView(this)
            addView(defaultView)
            return
        }

        val idp = LauncherAppState.getIDP(context)
        val opts = WidgetSizes.getWidgetSizeOptions(context, info.provider, idp.numColumns, 1)
        val widgetManager = AppWidgetManager.getInstance(context)
        val prefs = LauncherPrefs.getPrefs(context)

        var widgetId = prefs.getInt(KEY_WIDGET_ID, -1)
        val existingInfo = if (widgetId > -1) widgetManager.getAppWidgetInfo(widgetId) else null
        var isBound = existingInfo != null && existingInfo.provider == info.provider

        if (!isBound) {
            if (widgetId > -1) {
                runCatching { widgetHost.deleteAppWidgetId(widgetId) }
            }
            widgetId = widgetHost.allocateAppWidgetId()
            isBound = widgetManager.bindAppWidgetIdIfAllowed(widgetId, info.profile, info.provider, opts)
            if (isBound) {
                prefs.edit().putInt(KEY_WIDGET_ID, widgetId).apply()
            } else {
                runCatching { widgetHost.deleteAppWidgetId(widgetId) }
                prefs.edit().putInt(KEY_WIDGET_ID, -1).apply()
            }
        }

        if (isBound) {
            val hostView = widgetHost.createView(context, widgetId, info) as QsbWidgetHostView
            hostView.id = R.id.qsb_widget
            hostView.updateAppWidgetOptions(opts)
            addView(hostView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            val defaultView = QsbWidgetHostView.getDefaultView(this)
            val setupBtn = defaultView.findViewById<View>(R.id.btn_qsb_setup)
            setupBtn?.visibility = VISIBLE
            setupBtn?.setOnClickListener { requestBind(info) }
            defaultView.setOnClickListener { requestBind(info) }
            addView(defaultView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            if (!requestedBindOnce) {
                requestedBindOnce = true
                post { requestBind(info) }
            }
        }
    }

    private fun requestBind(info: AppWidgetProviderInfo) {
        val launcher = runCatching { context.launcher }.getOrNull() ?: return
        val newWidgetId = widgetHost.allocateAppWidgetId()
        val idp = LauncherAppState.getIDP(context)
        val opts = WidgetSizes.getWidgetSizeOptions(context, info.provider, idp.numColumns, 1)
        val bindIntent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, newWidgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, opts)

        launcher.lifecycleScope.launch {
            val result = BlankActivity.startBlankActivityForResult(launcher, bindIntent)
            if (result.resultCode == Activity.RESULT_OK) {
                val boundId = result.data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, newWidgetId)
                    ?: newWidgetId
                LauncherPrefs.getPrefs(context).edit().putInt(KEY_WIDGET_ID, boundId).apply()
                bindOrShowWidget()
            } else {
                runCatching { widgetHost.deleteAppWidgetId(newWidgetId) }
            }
        }
    }

    companion object {
        private const val GOOGLE_SEARCH_PACKAGE = "com.google.android.googlequicksearchbox"
        private const val KEY_WIDGET_ID = "qsb_widget_id"
    }
}
