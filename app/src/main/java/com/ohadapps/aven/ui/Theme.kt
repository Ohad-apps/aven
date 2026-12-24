package com.ohadapps.aven.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Sage = Color(0xFF6E9B7E)
val SageDark = Color(0xFF2E4036)
val WarmWhite = Color(0xFFF7F3EA)
val Ink = Color(0xFF1E2B23)

private val LightColors = lightColorScheme(
    primary = SageDark,
    onPrimary = WarmWhite,
    secondary = Sage,
    onSecondary = Color.White,
    background = WarmWhite,
    onBackground = Ink,
    surface = Color(0xFFFFFCF4),
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7E2D2),
    onSurfaceVariant = SageDark,
    outline = Color(0xFFB9C4B4),
)

private val DarkColors = darkColorScheme(
    primary = Sage,
    onPrimary = SageDark,
    secondary = Sage,
    onSecondary = SageDark,
    background = Color(0xFF16211B),
    onBackground = WarmWhite,
    surface = Color(0xFF1E2B23),
    onSurface = WarmWhite,
    surfaceVariant = Color(0xFF2E4036),
    onSurfaceVariant = WarmWhite,
    outline = Color(0xFF4A5D50),
)

private val AvenTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun AvenTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AvenTypography,
        content = content,
    )
}
