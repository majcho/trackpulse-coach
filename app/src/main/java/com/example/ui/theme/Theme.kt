package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.HrZone

val SpaceGroteskFont = FontFamily(Font(R.font.space_grotesk, FontWeight.Normal))
val InterFont = FontFamily(Font(R.font.inter, FontWeight.Normal))
val JetBrainsMonoFont = FontFamily(Font(R.font.jetbrains_mono, FontWeight.Normal))

@Immutable
data class TrackPulseColors(
    val bg: Color,
    val bgCard: Color,
    val bgElevated: Color,
    val bgInput: Color,
    val border: Color,
    val text: Color,
    val textMuted: Color,
    val primary: Color,
    val success: Color,
    val danger: Color,
    val warning: Color,
    val accent: Color,
    val tagNewBg: Color,
    val tagNewText: Color,
    val tagNewBorder: Color,
    val tagSheetsBg: Color,
    val tagSheetsText: Color,
    val tagSheetsBorder: Color,
    val tagWarnBg: Color,
    val tagWarnText: Color,
    val tagWarnBorder: Color,
    val logBg: Color,
    val logText: Color,
    val cl831Bg: Color,
    val cl831Border: Color
)

private val DarkTrackPulseColors = TrackPulseColors(
    bg = Color(0xFF0B1120),
    bgCard = Color(0xFF111827),
    bgElevated = Color(0xFF1E293B),
    bgInput = Color(0xFF0F172A),
    border = Color(0xFF334155),
    text = Color(0xFFF8FAFC),
    textMuted = Color(0xFF94A3B8),
    primary = Color(0xFF2563EB),
    success = Color(0xFF16A34A),
    danger = Color(0xFFDC2626),
    warning = Color(0xFFD97706),
    accent = Color(0xFF0EA5E9),
    tagNewBg = Color(0x2E0EA5E9),
    tagNewText = Color(0xFF38BDF8),
    tagNewBorder = Color(0x6638BDF8),
    tagSheetsBg = Color(0x2E16A34A),
    tagSheetsText = Color(0xFF4ADE80),
    tagSheetsBorder = Color(0x664ADE80),
    tagWarnBg = Color(0x2ED97706),
    tagWarnText = Color(0xFFFBBF24),
    tagWarnBorder = Color(0x66FBBF24),
    logBg = Color(0xFF020617),
    logText = Color(0xFFCBD5E1),
    cl831Bg = Color(0x14B45309),
    cl831Border = Color(0xFFB45309)
)

private val SunlightTrackPulseColors = TrackPulseColors(
    bg = Color(0xFFF1F5F9),
    bgCard = Color(0xFFFFFFFF),
    bgElevated = Color(0xFFE2E8F0),
    bgInput = Color(0xFFFFFFFF),
    border = Color(0xFF94A3B8),
    text = Color(0xFF0F172A),
    textMuted = Color(0xFF334155),
    primary = Color(0xFF1D4ED8),
    success = Color(0xFF15803D),
    danger = Color(0xFFB91C1C),
    warning = Color(0xFFB45309),
    accent = Color(0xFF0369A1),
    tagNewBg = Color(0x220369A1),
    tagNewText = Color(0xFF0369A1),
    tagNewBorder = Color(0x660369A1),
    tagSheetsBg = Color(0x2215803D),
    tagSheetsText = Color(0xFF15803D),
    tagSheetsBorder = Color(0x6615803D),
    tagWarnBg = Color(0x22B45309),
    tagWarnText = Color(0xFFB45309),
    tagWarnBorder = Color(0x66B45309),
    logBg = Color(0xFF0F172A),
    logText = Color(0xFFE2E8F0),
    cl831Bg = Color(0x18B45309),
    cl831Border = Color(0xFFB45309)
)

val LocalTrackPulseColors = staticCompositionLocalOf { DarkTrackPulseColors }

fun HrZone.color(): Color = when (this) {
    HrZone.Z1 -> Color(0xFF64748B)
    HrZone.Z2 -> Color(0xFF0284C7)
    HrZone.Z3 -> Color(0xFF16A34A)
    HrZone.Z4 -> Color(0xFFEA580C)
    HrZone.Z5 -> Color(0xFFDC2626)
}

private val TrackPulseTypography = Typography(
    displayLarge = TextStyle(fontFamily = JetBrainsMonoFont, fontWeight = FontWeight.Black, fontSize = 44.sp, letterSpacing = 1.sp),
    headlineSmall = TextStyle(fontFamily = SpaceGroteskFont, fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = SpaceGroteskFont, fontWeight = FontWeight.Bold, fontSize = 16.sp),
    titleSmall = TextStyle(fontFamily = SpaceGroteskFont, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 13.sp),
    labelMedium = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 11.sp)
)

@Composable
fun TrackPulseTheme(
    isSunlight: Boolean,
    content: @Composable () -> Unit
) {
    val tpColors = if (isSunlight) SunlightTrackPulseColors else DarkTrackPulseColors
    val m3Scheme = if (isSunlight) {
        lightColorScheme(
            primary = tpColors.primary,
            onPrimary = Color.White,
            secondary = tpColors.accent,
            onSecondary = Color.White,
            tertiary = tpColors.success,
            background = tpColors.bg,
            onBackground = tpColors.text,
            surface = tpColors.bgCard,
            onSurface = tpColors.text,
            surfaceVariant = tpColors.bgElevated,
            onSurfaceVariant = tpColors.textMuted,
            outline = tpColors.border,
            error = tpColors.danger,
            onError = Color.White
        )
    } else {
        darkColorScheme(
            primary = tpColors.primary,
            onPrimary = Color.White,
            secondary = tpColors.accent,
            onSecondary = Color.White,
            tertiary = tpColors.success,
            background = tpColors.bg,
            onBackground = tpColors.text,
            surface = tpColors.bgCard,
            onSurface = tpColors.text,
            surfaceVariant = tpColors.bgElevated,
            onSurfaceVariant = tpColors.textMuted,
            outline = tpColors.border,
            error = tpColors.danger,
            onError = Color.White
        )
    }

    CompositionLocalProvider(LocalTrackPulseColors provides tpColors) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = TrackPulseTypography,
            content = content
        )
    }
}
