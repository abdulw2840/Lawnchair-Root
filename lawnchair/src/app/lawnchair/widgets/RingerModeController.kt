package app.lawnchair.widgets

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.widget.Toast
import app.lawnchair.root.RootHelperManager
import com.android.launcher3.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Switches the system ringer mode cleanly between Silent (0), Vibrate (1), and Sound (2)
 * without triggering Do Not Disturb (zen_mode).
 */
object RingerModeController {

    const val INDEX_SILENT = 0
    const val INDEX_VIBRATE = 1
    const val INDEX_SOUND = 2

    fun indexToRingerMode(index: Int): Int = when (index.coerceIn(0, 2)) {
        INDEX_SILENT -> AudioManager.RINGER_MODE_SILENT
        INDEX_VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
        else -> AudioManager.RINGER_MODE_NORMAL
    }

    fun ringerModeToIndex(ringerMode: Int): Int = when (ringerMode) {
        AudioManager.RINGER_MODE_SILENT -> INDEX_SILENT
        AudioManager.RINGER_MODE_VIBRATE -> INDEX_VIBRATE
        else -> INDEX_SOUND
    }

    fun getCurrentIndex(context: Context): Int {
        val am = context.getSystemService(AudioManager::class.java) ?: return INDEX_SOUND
        return ringerModeToIndex(am.ringerMode)
    }

    fun setModeByIndex(
        context: Context,
        targetIndex: Int,
        scope: CoroutineScope,
        onApplied: (actualIndex: Int) -> Unit,
    ) {
        val targetMode = indexToRingerMode(targetIndex)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                applyRingerModeWithoutDnd(context.applicationContext, targetMode)
            }
            if (!result.succeeded && result.showNeedsRootOrAccessToast) {
                Toast.makeText(
                    context,
                    R.string.ringer_mode_dnd_permission_needed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
            onApplied(ringerModeToIndex(result.actualMode))
        }
    }

    private data class ApplyResult(
        val succeeded: Boolean,
        val actualMode: Int,
        val showNeedsRootOrAccessToast: Boolean,
    )

    private suspend fun applyRingerModeWithoutDnd(context: Context, targetMode: Int): ApplyResult {
        val am = context.getSystemService(AudioManager::class.java)
            ?: return ApplyResult(false, AudioManager.RINGER_MODE_NORMAL, false)

        if (am.ringerMode == targetMode) {
            return ApplyResult(true, targetMode, false)
        }

        // Primary path: UID 0 internal AudioService call switches Silent/Vibrate/Sound
        // without activating Android Do Not Disturb (zen_mode).
        val rootManager = RootHelperManager.INSTANCE.get(context)
        if (rootManager.isAvailable()) {
            val applied = rootManager.setRingerModeInternal(targetMode)
            if (applied) {
                if (am.ringerMode != targetMode) {
                    delay(35L)
                }
                return ApplyResult(true, am.ringerMode, false)
            }
            if (am.ringerMode == targetMode) {
                return ApplyResult(true, targetMode, false)
            }
        }

        // Non-root safe path for Vibrate & Sound (neither triggers DND on Android).
        if (targetMode != AudioManager.RINGER_MODE_SILENT) {
            runCatching { am.ringerMode = targetMode }
            return ApplyResult(am.ringerMode == targetMode, am.ringerMode, false)
        }

        // For Silent without root: try internal reflective API first without invoking DND.
        val silentAppliedInternally = tryInProcessInternalMode(am, AudioManager.RINGER_MODE_SILENT) &&
            !isZenModeEnabled(context) &&
            am.ringerMode == AudioManager.RINGER_MODE_SILENT

        return ApplyResult(
            succeeded = silentAppliedInternally,
            actualMode = am.ringerMode,
            showNeedsRootOrAccessToast = !silentAppliedInternally,
        )
    }

    private fun tryInProcessInternalMode(am: AudioManager, mode: Int): Boolean {
        return try {
            val method = AudioManager::class.java.getMethod("setRingerModeInternal", Int::class.javaPrimitiveType)
            method.invoke(am, mode)
            am.ringerMode == mode
        } catch (_: Throwable) {
            false
        }
    }

    private fun isZenModeEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, "zen_mode", 0) != 0
        } catch (_: Throwable) {
            false
        }
    }
}
