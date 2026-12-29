package com.velotrans.screentranslate.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VeloColors {
    val CanvasWhite = Color(0xFFFFFFFF)
    val CardLight = Color(0xFFF6F6F6)
    val CardLightPressed = Color(0xFFEEEEEE)
    val CardDarkTopStart = Color(0xFF666666)
    val CardDarkTopEnd = Color(0xFF474747)
    val CardDarkBottomStart = Color(0xFF5D5D5D)
    val CardDarkBottomEnd = Color(0xFF434343)
    val Charcoal = Color(0xFF2E2E2E)
    val CharcoalDeep = Color(0xFF222222)
    val AccentOrange = Color(0xFFED7326)
    val AccentOrangeSoft = Color(0xFFFFF1E8)
    val ToggleOffTrack = Color(0xFFECECEC)
    val TextPrimary = Color(0xFF1E1E1E)
    val TextSecondary = Color(0xFF8C8C8C)
    val TextTertiary = Color(0xFFB0B0B0)
    val DividerSubtle = Color(0xFFEDEDED)
    val DangerRed = Color(0xFFD32F2F)
    val DangerBg = Color(0xFFFDECEC)
    val SuccessGreen = Color(0xFF2E7D32)
    val SuccessBg = Color(0xFFEAF7EC)
    val DialRingOuter = Color(0xFFC2C7CE)
    val DialRingInner = Color(0xFF9EA4AD)
    val DialFaceDark = Color(0xFF3A3A3A)
}

private val VeloLightColorScheme = lightColorScheme(
    primary = VeloColors.Charcoal,
    onPrimary = Color.White,
    secondary = VeloColors.AccentOrange,
    onSecondary = Color.White,
    background = VeloColors.CanvasWhite,
    onBackground = VeloColors.TextPrimary,
    surface = VeloColors.CanvasWhite,
    onSurface = VeloColors.TextPrimary,
    surfaceVariant = VeloColors.CardLight,
    onSurfaceVariant = VeloColors.TextSecondary,
    outline = VeloColors.DividerSubtle
)

private val VeloTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp,
        color = VeloColors.TextPrimary
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
        color = VeloColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = VeloColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = VeloColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = VeloColors.TextPrimary
    )
)

@Composable
fun VeloTransTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VeloLightColorScheme,
        typography = VeloTypography,
        content = content
    )
}
