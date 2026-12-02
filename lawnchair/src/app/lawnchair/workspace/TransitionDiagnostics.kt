package app.lawnchair.workspace

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.View
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.BuildConfig

/**
 * Discrete, developer-gated transition diagnostics logger.
 * Never logs per-frame callbacks; only discrete launch, lifecycle, and conditional recovery events.
 */
object TransitionDiagnostics {

    private const val TAG = "TransitionDiag"

    @JvmStatic
    fun isEnabled(context: Context): Boolean {
        return runCatching {
            PreferenceManager.getInstance(context).transitionDiagnostics.get()
        }.getOrDefault(false)
    }

    @JvmStatic
    fun logLaunch(
        context: Context,
        mode: LaunchAnimationMode,
        source: LaunchSourceResolver.LaunchSource?,
        sourceRect: Rect,
        isNullView: Boolean,
    ) {
        if (!isEnabled(context)) return
        val sourceDesc = when (source) {
            is LaunchSourceResolver.LaunchSource.LargeFolderSlot ->
                "LargeFolderSlot(idx=${source.slotIndex},direct=${source.isDirectSlot},pkg=${source.item.targetPackage})"

            is LaunchSourceResolver.LaunchSource.FolderChild ->
                "FolderChild(pkg=${source.item?.targetPackage})"

            is LaunchSourceResolver.LaunchSource.WorkspaceIcon ->
                "WorkspaceIcon(pkg=${source.item?.targetPackage})"

            null -> if (isNullView) "NullView" else "Unknown"
        }
        Log.d(
            TAG,
            buildString {
                append("LAUNCH ")
                appendEnv(mode)
                append(" source=").append(sourceDesc)
                append(" rect=").append(sourceRect.toShortString())
            },
        )
    }

    @JvmStatic
    fun logLifecycle(
        launcher: LawnchairLauncher,
        event: String,
        detail: String? = null,
    ) {
        if (!isEnabled(launcher)) return
        val mode = LaunchAnimationMode.fromPrefValue(
            PreferenceManager.getInstance(launcher).launchAnimationMode.get(),
        )
        val ws = launcher.workspace
        val hs = launcher.hotseat
        Log.d(
            TAG,
            buildString {
                append("LIFECYCLE event=").append(event)
                if (!detail.isNullOrEmpty()) append(" (").append(detail).append(')')
                append(' ')
                appendEnv(mode)
                append(" state=").append(launcher.stateManager.state)
                append(" invisibleAll=").append(launcher.isForceInvisible)
                append(" wsVis=").append(visName(ws?.visibility))
                append(" wsAlpha=").append(ws?.alpha ?: -1f)
                append(" hsVis=").append(visName(hs?.visibility))
                append(" hsAlpha=").append(hs?.alpha ?: -1f)
            },
        )
    }

    @JvmStatic
    fun logRecovery(
        launcher: LawnchairLauncher,
        action: String,
        detail: String,
    ) {
        if (!isEnabled(launcher)) return
        val mode = LaunchAnimationMode.fromPrefValue(
            PreferenceManager.getInstance(launcher).launchAnimationMode.get(),
        )
        val ws = launcher.workspace
        val hs = launcher.hotseat
        Log.d(
            TAG,
            buildString {
                append("RECOVERY action=").append(action)
                append(" detail=").append(detail)
                append(' ')
                appendEnv(mode)
                append(" invisibleAll=").append(launcher.isForceInvisible)
                append(" wsVis=").append(visName(ws?.visibility))
                append(" wsAlpha=").append(ws?.alpha ?: -1f)
                append(" hsVis=").append(visName(hs?.visibility))
                append(" hsAlpha=").append(hs?.alpha ?: -1f)
            },
        )
    }

    private fun StringBuilder.appendEnv(mode: LaunchAnimationMode) {
        append("sdk=").append(Build.VERSION.SDK_INT)
        append(" qsRange=").append(BuildConfig.QUICKSTEP_MIN_SDK).append("..").append(BuildConfig.QUICKSTEP_MAX_SDK)
        append(" qsCompat=").append(LawnchairApp.isQuickstepCompatible)
        append(" recentsComp=").append(LawnchairApp.isRecentsComponentConfigured)
        append(" isRecentsEnabled=").append(LawnchairApp.isRecentsEnabled)
        append(" openingMode=").append(mode.name)
    }

    private fun visName(visibility: Int?): String = when (visibility) {
        View.VISIBLE -> "VISIBLE"
        View.INVISIBLE -> "INVISIBLE"
        View.GONE -> "GONE"
        else -> "NULL"
    }
}
