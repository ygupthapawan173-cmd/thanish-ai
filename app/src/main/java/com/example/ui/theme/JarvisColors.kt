package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object JarvisColors {
    val DeepVoid = Color(0xFF040811)
    val Obsidian = Color(0xFF070C16)
    val GlassMist = Color(0x554F718A)
    val GlassShadow = Color(0xAA101C2C)
    val GlassRim = Color(0x557DBDDC)
    val AbyssBlue = Color(0xFF050E22)
    val GlassSurface = Color(0xCC07152D)
    val GlassSurfaceElevated = Color(0xE00A1D3D)
    val SettingsRowSurface = Color(0xFF0A1426)

    val ElectricCyan = Color(0xFF28E7FF)
    val BrightCyan = Color(0xFF7AF4FF)
    val SapphireBlue = Color(0xFF1A6BFF)
    val DeepSapphire = Color(0xFF0B2F7A)
    val NeonViolet = Color(0xFF8C45FF)
    val SoftViolet = Color(0xFFB37BFF)

    val StatusGreen = Color(0xFF1A6BFF)
    val StatusAmber = Color(0xFFFFB830)
    val StatusCrimson = Color(0xFFFF4D6D)

    val MetallicTop = Color(0xFFFFFFFF)
    val MetallicMid = Color(0xFFD6E6FA)
    val MetallicBottom = Color(0xFF7EA2CC)

    val TextPrimary = Color(0xFFF2F8FF)
    val TextSecondary = Color(0xFF9BB6D6)
    val TextMuted = Color(0xFF627E9F)
    val HairlineBorder = Color(0x4436CFFF)

    val MetallicTextBrush = Brush.verticalGradient(
        colors = listOf(MetallicTop, MetallicMid, MetallicBottom)
    )

    val CyanVioletStrokeBrush = Brush.linearGradient(
        colors = listOf(
            ElectricCyan.copy(alpha = 0.80f),
            SapphireBlue.copy(alpha = 0.45f),
            NeonViolet.copy(alpha = 0.72f)
        )
    )

    val SubtleCardStrokeBrush = Brush.linearGradient(
        colors = listOf(
            ElectricCyan.copy(alpha = 0.55f),
            SapphireBlue.copy(alpha = 0.25f),
            NeonViolet.copy(alpha = 0.40f)
        )
    )

    val ActiveGlowBrush = Brush.horizontalGradient(
        colors = listOf(
            ElectricCyan.copy(alpha = 0.90f),
            SapphireBlue.copy(alpha = 0.85f),
            NeonViolet.copy(alpha = 0.90f)
        )
    )
}
