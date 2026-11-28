package app.lawnchair.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class RootHiddenPackageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_PACKAGE_CHANGED && action != Intent.ACTION_PACKAGE_ADDED) return
        val pkg = intent.data?.schemeSpecificPart ?: return

        val hidden = PreferenceManager2.getInstance(context).rootHiddenApps.firstCached()
        if (pkg !in hidden) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RootHelperManager.INSTANCE.get(context).rehideIfExposed(context, pkg)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
