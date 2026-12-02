package app.lawnchair.widgets

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.ContextCompat
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.toAndroidColor

/**
 * Shared visual theme variants across custom Launcher widgets (Ringer Mode and Weather).
 */
enum class WidgetThemeStyle {
    COLOR,
    MONOCHROME,
    MATERIAL_YOU,
}

/**
 * Resolved dynamic Android Material You palette (Monet system colors on API 31+,
 * with Lawnchair ThemeProvider fallback on older APIs).
 */
data class WidgetMaterialYouPalette(
    val surface: Int,
    val surfaceVariant: Int,
    val cardElevated: Int,
    val outline: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val tertiary: Int,
    val onTertiary: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
) {
    companion object {
        fun resolve(context: Context): WidgetMaterialYouPalette {
            val isDark = (
                context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                ) == Configuration.UI_MODE_NIGHT_YES

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                fun c(resId: Int) = ContextCompat.getColor(context, resId)
                return if (isDark) {
                    WidgetMaterialYouPalette(
                        surface = c(android.R.color.system_neutral1_900),
                        surfaceVariant = c(android.R.color.system_neutral2_800),
                        cardElevated = c(android.R.color.system_neutral2_700),
                        outline = c(android.R.color.system_neutral2_600),
                        primary = c(android.R.color.system_accent1_200),
                        onPrimary = c(android.R.color.system_accent1_900),
                        primaryContainer = c(android.R.color.system_accent1_700),
                        onPrimaryContainer = c(android.R.color.system_accent1_100),
                        secondary = c(android.R.color.system_accent2_200),
                        onSecondary = c(android.R.color.system_accent2_900),
                        secondaryContainer = c(android.R.color.system_accent2_700),
                        tertiary = c(android.R.color.system_accent3_200),
                        onTertiary = c(android.R.color.system_accent3_900),
                        onSurface = c(android.R.color.system_neutral1_50),
                        onSurfaceVariant = c(android.R.color.system_neutral2_200),
                    )
                } else {
                    WidgetMaterialYouPalette(
                        surface = c(android.R.color.system_neutral1_50),
                        surfaceVariant = c(android.R.color.system_neutral2_100),
                        cardElevated = c(android.R.color.system_neutral2_50),
                        outline = c(android.R.color.system_neutral2_200),
                        primary = c(android.R.color.system_accent1_600),
                        onPrimary = c(android.R.color.system_neutral1_0),
                        primaryContainer = c(android.R.color.system_accent1_100),
                        onPrimaryContainer = c(android.R.color.system_accent1_900),
                        secondary = c(android.R.color.system_accent2_600),
                        onSecondary = c(android.R.color.system_neutral1_0),
                        secondaryContainer = c(android.R.color.system_accent2_100),
                        tertiary = c(android.R.color.system_accent3_600),
                        onTertiary = c(android.R.color.system_neutral1_0),
                        onSurface = c(android.R.color.system_neutral1_900),
                        onSurfaceVariant = c(android.R.color.system_neutral2_700),
                    )
                }
            }

            val scheme = ThemeProvider.INSTANCE.get(context).colorScheme
            return if (isDark) {
                WidgetMaterialYouPalette(
                    surface = scheme.neutral1[900]?.toAndroidColor() ?: -0xededeb,
                    surfaceVariant = scheme.neutral2[800]?.toAndroidColor() ?: -0xdad9d5,
                    cardElevated = scheme.neutral2[700]?.toAndroidColor() ?: -0xc5c4c0,
                    outline = scheme.neutral2[600]?.toAndroidColor() ?: -0x9a9995,
                    primary = scheme.accent1[200]?.toAndroidColor() ?: -0x4d2a01,
                    onPrimary = scheme.accent1[900]?.toAndroidColor() ?: -0xf0e0d0,
                    primaryContainer = scheme.accent1[700]?.toAndroidColor() ?: -0xc09050,
                    onPrimaryContainer = scheme.accent1[100]?.toAndroidColor() ?: -0x1d1001,
                    secondary = scheme.accent2[200]?.toAndroidColor() ?: -0x4d3a20,
                    onSecondary = scheme.accent2[900]?.toAndroidColor() ?: -0xf0e5e0,
                    secondaryContainer = scheme.accent2[700]?.toAndroidColor() ?: -0xc09a80,
                    tertiary = scheme.accent3[200]?.toAndroidColor() ?: -0x2d3a40,
                    onTertiary = scheme.accent3[900]?.toAndroidColor() ?: -0xf0f0f0,
                    onSurface = scheme.neutral1[50]?.toAndroidColor() ?: -0x0d0d0b,
                    onSurfaceVariant = scheme.neutral2[200]?.toAndroidColor() ?: -0x383630,
                )
            } else {
                WidgetMaterialYouPalette(
                    surface = scheme.neutral1[50]?.toAndroidColor() ?: -0x0d0d0b,
                    surfaceVariant = scheme.neutral2[100]?.toAndroidColor() ?: -0x191815,
                    cardElevated = scheme.neutral2[50]?.toAndroidColor() ?: -0x0a0a08,
                    outline = scheme.neutral2[200]?.toAndroidColor() ?: -0x32302c,
                    primary = scheme.accent1[600]?.toAndroidColor() ?: -0xc57505,
                    onPrimary = -0x1,
                    primaryContainer = scheme.accent1[100]?.toAndroidColor() ?: -0x1d1001,
                    onPrimaryContainer = scheme.accent1[900]?.toAndroidColor() ?: -0xf0e0d0,
                    secondary = scheme.accent2[600]?.toAndroidColor() ?: -0xb08060,
                    onSecondary = -0x1,
                    secondaryContainer = scheme.accent2[100]?.toAndroidColor() ?: -0x1f1916,
                    tertiary = scheme.accent3[600]?.toAndroidColor() ?: -0x9080b0,
                    onTertiary = -0x1,
                    onSurface = scheme.neutral1[900]?.toAndroidColor() ?: -0xe7e6e2,
                    onSurfaceVariant = scheme.neutral2[700]?.toAndroidColor() ?: -0xb9b8b4,
                )
            }
        }
    }
}
