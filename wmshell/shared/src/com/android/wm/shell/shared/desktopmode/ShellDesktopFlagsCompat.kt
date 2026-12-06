/*
 * Copyright (C) 2026 Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.wm.shell.shared.desktopmode

import android.window.DesktopExperienceFlags
import android.window.DesktopModeFlags
import java.util.concurrent.ConcurrentHashMap

/**
 * Reflection-safe lookup for [DesktopExperienceFlags] and [DesktopModeFlags] constants
 * that were removed or graduated in Android 17 (API 37).
 */
object ShellDesktopFlagsCompat {
    private val experienceCache = ConcurrentHashMap<String, Boolean>()
    private val modeCache = ConcurrentHashMap<String, Boolean>()

    @JvmStatic
    @JvmOverloads
    fun isExperienceFlagTrue(fieldName: String, fallback: Boolean = true): Boolean =
        experienceCache.getOrPut(fieldName) {
            try {
                val flag = DesktopExperienceFlags::class.java.getField(fieldName).get(null)
                (flag as? DesktopExperienceFlags)?.isTrue ?: fallback
            } catch (_: Throwable) {
                fallback
            }
        }

    @JvmStatic
    @JvmOverloads
    fun isModeFlagTrue(fieldName: String, fallback: Boolean = true): Boolean =
        modeCache.getOrPut(fieldName) {
            try {
                val flag = DesktopModeFlags::class.java.getField(fieldName).get(null)
                (flag as? DesktopModeFlags)?.isTrue ?: fallback
            } catch (_: Throwable) {
                fallback
            }
        }
}
