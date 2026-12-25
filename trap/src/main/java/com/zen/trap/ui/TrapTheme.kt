package com.zen.trap.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TrapDarkScheme = darkColorScheme(
    primary = Color(0xFF7CE0B8),
    onPrimary = Color(0xFF002116),
    primaryContainer = Color(0xFF0C4D36),
    onPrimaryContainer = Color(0xFFA8F7D5),
    secondary = Color(0xFF8FB8D8),
    onSecondary = Color(0xFF082236),
    secondaryContainer = Color(0xFF1F3E56),
    onSecondaryContainer = Color(0xFFCDE7FF),
    background = Color(0xFF141218),
    onBackground = Color(0xFFEAE6EE),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFEAE6EE),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
    onSurfaceVariant = Color(0xFFA8A3B0),
    outline = Color(0xFF8B8694),
    outlineVariant = Color(0xFF33303A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

private val TrapLightScheme = lightColorScheme(
    primary = Color(0xFF006B4E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA3F2CE),
    onPrimaryContainer = Color(0xFF002116),
    secondary = Color(0xFF316085),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDE5FF),
    onSecondaryContainer = Color(0xFF001E32),
    background = Color(0xFFF6FAF8),
    onBackground = Color(0xFF191C1B),
    surface = Color(0xFFF6FAF8),
    onSurface = Color(0xFF191C1B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F4F2),
    surfaceContainer = Color(0xFFEAEFED),
    surfaceContainerHigh = Color(0xFFE4E9E7),
    surfaceContainerHighest = Color(0xFFDEE3E1),
    onSurfaceVariant = Color(0xFF424945),
    outline = Color(0xFF6E7772),
    outlineVariant = Color(0xFFBFC8C3),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
)

private val TrapShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val TrapTypography = Typography(
    headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TrapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> TrapDarkScheme
        else -> TrapLightScheme
    }
    MaterialExpressiveTheme(
        colorScheme = cs,
        motionScheme = MotionScheme.expressive(),
        shapes = TrapShapes,
        typography = TrapTypography,
        content = content,
    )
}
