package app.lawnchair.workspace

/**
 * Developer experiment selector for app-opening transitions when Quickstep recents integration
 * is inactive (e.g. non-QuickSwitch setups or Android SDKs outside Quickstep compat bounds).
 */
enum class LaunchAnimationMode {
    SYSTEM_DEFAULT,
    ICON_CLIP_REVEAL,
    ;

    companion object {
        @JvmStatic
        fun fromPrefValue(value: String?): LaunchAnimationMode {
            return entries.firstOrNull { it.name == value } ?: SYSTEM_DEFAULT
        }
    }
}
