package app.lawnchair.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.widget.Toast
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.util.MainThreadInitializedObject
import com.android.launcher3.R
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

class RootHelperManager(private val context: Context) {
    private val scope = MainScope() + CoroutineName("RootHelperManager")
    private val prefs = PreferenceManager.getInstance(context)
    private var rootHelperDeferred: Deferred<IRootHelper>? = null

    suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (runCatching { Shell.getShell().isRoot }.getOrDefault(false)) return@withContext true
        runCatching { Shell.getCachedShell()?.close() }
        if (runCatching { Shell.getShell().isRoot }.getOrDefault(false)) return@withContext true
        runCatching {
            val process = ProcessBuilder("su", "-c", "id").start()
            process.waitFor() == 0
        }.getOrDefault(false)
    }

    private suspend fun runRootCommand(cmd: String): Boolean = withContext(Dispatchers.IO) {
        if (runCatching { Shell.getShell().isRoot }.getOrDefault(false)) {
            if (runCatching { Shell.cmd(cmd).exec().isSuccess }.getOrDefault(false)) {
                return@withContext true
            }
        } else {
            runCatching { Shell.getCachedShell()?.close() }
            if (runCatching { Shell.getShell().isRoot }.getOrDefault(false) &&
                runCatching { Shell.cmd(cmd).exec().isSuccess }.getOrDefault(false)
            ) {
                return@withContext true
            }
        }
        runCatching {
            val process = ProcessBuilder("su", "-c", cmd).start()
            process.waitFor() == 0
        }.getOrDefault(false)
    }

    suspend fun hideAppWithRoot(packageName: String, hide: Boolean): Boolean = withContext(Dispatchers.IO) {
        val cmd = if (hide) {
            "pm disable $packageName && pm hide $packageName"
        } else {
            "pm unhide $packageName && pm enable $packageName"
        }
        runRootCommand(cmd)
    }

    suspend fun rehideIfExposed(context: Context, packageName: String) = withContext(Dispatchers.IO) {
        val isEnabled = runCatching {
            val flags = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES
            context.packageManager.getApplicationInfo(packageName, flags).enabled
        }.getOrDefault(false)
        if (isEnabled) {
            hideAppWithRoot(packageName, true)
        }
    }

    fun enforceHiddenPackages(context: Context) {
        val hidden = PreferenceManager2.getInstance(context).rootHiddenApps.firstCached()
        if (hidden.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            hidden.forEach { pkg ->
                rehideIfExposed(context, pkg)
            }
        }
    }

    suspend fun freezeApp(packageName: String, freeze: Boolean): Boolean = withContext(Dispatchers.IO) {
        val cmd = if (freeze) "pm disable-user --user 0 $packageName" else "pm enable $packageName"
        runRootCommand(cmd)
    }

    fun handleFrozenAppClickIfNeeded(activityContext: Context, packageName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        val prefs2 = PreferenceManager2.getInstance(activityContext)
        val frozen = prefs2.rootFrozenApps.firstCached()
        if (packageName !in frozen) return false

        scope.launch {
            val ok = freezeApp(packageName, false)
            if (ok) {
                val updated = prefs2.rootFrozenApps.firstCached().toMutableSet().apply {
                    remove(packageName)
                }
                prefs2.rootFrozenApps.set(updated)
                withContext(Dispatchers.Main) {
                    val launchIntent = activityContext.packageManager.getLaunchIntentForPackage(packageName)
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        activityContext.startActivity(launchIntent)
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    Toast.makeText(activityContext, R.string.root_required_freeze, Toast.LENGTH_SHORT).show()
                }
            }
        }
        return true
    }

    suspend fun setRingerModeInternal(mode: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            getService().setRingerModeInternal(mode)
        } catch (_: Throwable) {
            false
        }
    }

    @Throws(RootNotAvailableException::class)
    suspend fun getService(): IRootHelper {
        prefs.autoLaunchRoot.set(isAvailable())

        if (!isAvailable()) throw RootNotAvailableException()

        if (rootHelperDeferred == null) {
            rootHelperDeferred = scope.async {
                bindImpl { rootHelperDeferred = null }
            }
        }
        return rootHelperDeferred!!.await()
    }

    private suspend fun bindImpl(onDisconnected: () -> Unit): IRootHelper {
        return withContext(Dispatchers.IO) {
            val intent = Intent(context, RootHelper::class.java)
            suspendCoroutine {
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, service: IBinder) {
                        it.resume(IRootHelper.Stub.asInterface(service))
                    }

                    override fun onServiceDisconnected(name: ComponentName) {
                        onDisconnected()
                    }
                }
                RootService.bind(intent, connection)
            }
        }
    }

    companion object {
        @JvmField
        val INSTANCE = MainThreadInitializedObject(::RootHelperManager)
    }
}
