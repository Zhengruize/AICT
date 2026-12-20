package com.aichat.terminal.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aichat.terminal.data.ThemeMode

/** Material 风格的行高比默认值稍宽松，中文段落阅读不拥挤 */
private val ComfortableTypography: Typography = Typography().let { t ->
    Typography(
        displayLarge = t.displayLarge,
        displayMedium = t.displayMedium,
        displaySmall = t.displaySmall,
        headlineLarge = t.headlineLarge,
        headlineMedium = t.headlineMedium,
        headlineSmall = t.headlineSmall.copy(lineHeight = 34.sp),
        titleLarge = t.titleLarge.copy(lineHeight = 30.sp),
        titleMedium = t.titleMedium.copy(lineHeight = 25.sp),
        titleSmall = t.titleSmall.copy(lineHeight = 22.sp),
        bodyLarge = t.bodyLarge.copy(lineHeight = 26.sp),
        bodyMedium = t.bodyMedium.copy(lineHeight = 22.sp),
        bodySmall = t.bodySmall.copy(lineHeight = 19.sp),
        labelLarge = t.labelLarge.copy(lineHeight = 20.sp),
        labelMedium = t.labelMedium.copy(lineHeight = 17.sp),
        labelSmall = t.labelSmall.copy(lineHeight = 16.sp),
    )
}

/** 用用户选择的主题色（seed）派生一套协调的 Material 3 配色 */
fun schemeFromSeed(seedArgb: Long, dark: Boolean): ColorScheme {
    val argb = seedArgb.toInt()
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    val h = hsv[0]
    fun tone(s: Float, l: Float): Color {
        val sat = s.coerceIn(0f, 1f)
        val lig = l.coerceIn(0f, 1f)
        val c = (1f - kotlin.math.abs(2f * lig - 1f)) * sat
        val hp = (h % 360f) / 60f
        val x = c * (1f - kotlin.math.abs(hp % 2f - 1f))
        val (r1, g1, b1) = when (hp.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = lig - c / 2f
        return Color(
            red = (r1 + m).coerceIn(0f, 1f),
            green = (g1 + m).coerceIn(0f, 1f),
            blue = (b1 + m).coerceIn(0f, 1f),
        )
    }
    return if (dark) {
        darkColorScheme(
            primary = tone(0.55f, 0.72f),
            onPrimary = tone(0.60f, 0.12f),
            primaryContainer = tone(0.50f, 0.28f),
            onPrimaryContainer = tone(0.45f, 0.88f),
            secondary = tone(0.28f, 0.68f),
            onSecondary = tone(0.30f, 0.14f),
            secondaryContainer = tone(0.28f, 0.26f),
            onSecondaryContainer = tone(0.25f, 0.86f),
            tertiary = tone(0.38f, 0.68f),
            onTertiary = tone(0.35f, 0.14f),
            tertiaryContainer = tone(0.38f, 0.26f),
            onTertiaryContainer = tone(0.32f, 0.88f),
            surfaceTint = tone(0.55f, 0.72f),
        )
    } else {
        lightColorScheme(
            primary = tone(0.62f, 0.42f),
            onPrimary = Color.White,
            primaryContainer = tone(0.58f, 0.88f),
            onPrimaryContainer = tone(0.65f, 0.18f),
            secondary = tone(0.32f, 0.44f),
            onSecondary = Color.White,
            secondaryContainer = tone(0.34f, 0.88f),
            onSecondaryContainer = tone(0.36f, 0.18f),
            tertiary = tone(0.42f, 0.42f),
            onTertiary = Color.White,
            tertiaryContainer = tone(0.42f, 0.88f),
            onTertiaryContainer = tone(0.42f, 0.18f),
            surfaceTint = tone(0.62f, 0.42f),
        )
    }
}

@Composable
fun resolveDark(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun AppTheme(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    customColorEnabled: Boolean = false,
    customColor: Long = 0xFF6750A4,
    content: @Composable () -> Unit,
) {
    val dark = resolveDark(themeMode)
    val context = LocalContext.current
    val scheme = when {
        customColorEnabled -> schemeFromSeed(customColor, dark)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = ComfortableTypography,
        content = content,
    )
}
