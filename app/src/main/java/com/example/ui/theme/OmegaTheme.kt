package com.example.ui.theme

import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.Switch
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.composed
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** V111 Liquid Sapphire palette. Frosted gradient surfaces, no expensive live blur. */
object OmegaColors {
    val DeepNavy = Color(0xFF000000)
    val SurfaceNavy = Color(0xFF080F1C)
    val ElevatedNavy = Color(0xFF112338)
    val SapphireCyan = Color(0xFF00C8FF)
    val FridayGold = Color(0xFFFFB454)
    val BorderBlue = Color(0xFF00E5FF)

    val NeonBlue = Color(0xFF00E5FF)
    val VioletAccent = Color(0xFFA78BFA)
    val NeonCyan = Color(0xFF00E5FF)
    val IceWhite = Color(0xFFF8FAFC)
    val MutedSlate = Color(0xFF94A3B8)

    val EmeraldLive = Color(0xFF32E6B0)
    val AmberWarn = Color(0xFFFFAB00)
    val CrimsonErr = Color(0xFFFF738D)
}

/** ID 274: Adaptive UI density composition local for compact vs expanded Bento layouts. */
val LocalUiDensityCompact = staticCompositionLocalOf { false }

private val LocalCosmicGlass = staticCompositionLocalOf { false }
private val cosmicBackdrop = Brush.verticalGradient(listOf(Color.Black, Color(0xFF080F1C), Color.Black))
private val cosmicBorder = Brush.linearGradient(listOf(Color(0x887ACDFF), Color(0x335B8CFF), Color(0x664275DE)))
private val cosmicCard = Brush.linearGradient(listOf(Color(0xE0122025), Color(0xF0081115), Color(0xF0080A0D)))
private val cosmicSelectedCard = Brush.linearGradient(listOf(Color(0xF0163038), Color(0xF00B2025), Color(0xF0080A0D)))
private val cosmicSelectedBorder = Brush.linearGradient(listOf(Color(0xCC7AF4FF), Color(0x775B8CFF), Color(0xCC2979FF)))

@Composable
fun CosmicSecondaryStyle(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCosmicGlass provides true, content = content)
}

@Composable
fun omegaSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = OmegaColors.IceWhite,
    checkedTrackColor = if (LocalCosmicGlass.current) Color(0xFF00E5FF) else OmegaColors.NeonBlue,
    checkedBorderColor = OmegaColors.NeonCyan,
    uncheckedThumbColor = OmegaColors.MutedSlate,
    uncheckedTrackColor = Color(0xFF3B4252),
    uncheckedBorderColor = Color(0xFF626B7A)
)

@Composable
fun CosmicSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val secondary = LocalCosmicGlass.current
    val view = LocalView.current
    val scale by animateFloatAsState(
        if (pressed && !reduced) (if (secondary) 0.97f else 0.93f) else 1f,
        animationSpec = if (reduced) androidx.compose.animation.core.snap() else spring(
            dampingRatio = if (secondary) Spring.DampingRatioNoBouncy else Spring.DampingRatioLowBouncy,
            stiffness = if (secondary) Spring.StiffnessMedium else Spring.StiffnessLow
        ),
        label = "Switch spring"
    )
    Switch(checked = checked, onCheckedChange = { value ->
        onCheckedChange(value)
        if (secondary) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }, interactionSource = source,
        modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }, colors = omegaSwitchColors())
}

fun Modifier.cosmicClickable(onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val secondary = LocalCosmicGlass.current
    val scale by animateFloatAsState(if (pressed && !reduced) 0.98f else 1f,
        animationSpec = if (reduced) androidx.compose.animation.core.snap() else spring(
            dampingRatio = if (secondary) Spring.DampingRatioNoBouncy else Spring.DampingRatioLowBouncy,
            stiffness = if (secondary) Spring.StiffnessMedium else Spring.StiffnessLow
        ),
        label = "Card spring")
    Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
}

@Composable
fun omegaTextFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = OmegaColors.NeonCyan,
    unfocusedBorderColor = OmegaColors.BorderBlue,
    focusedContainerColor = OmegaColors.SurfaceNavy,
    unfocusedContainerColor = OmegaColors.DeepNavy,
    focusedTextColor = OmegaColors.IceWhite,
    unfocusedTextColor = OmegaColors.IceWhite.copy(alpha = 0.9f),
    focusedLabelColor = OmegaColors.NeonCyan,
    unfocusedLabelColor = OmegaColors.MutedSlate,
    cursorColor = OmegaColors.NeonCyan
)

@Composable
fun OmegaNavyBackdrop(
    modifier: Modifier = Modifier,
    cosmic: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val backdrop = if (cosmic && !reduced) cosmicBackdrop else remember {
        Brush.verticalGradient(listOf(Color.Black, Color.Black))
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backdrop)
            .drawBehind {
                if (cosmic && !reduced && size.width > 0f && size.height > 0f) {
                    val cyanCenter = Offset(size.width * 0.12f, size.height * 0.16f)
                    val goldCenter = Offset(size.width * 0.90f, size.height * 0.83f)
                    drawRect(Brush.radialGradient(listOf(OmegaColors.NeonCyan.copy(alpha = 0.13f), Color.Transparent), cyanCenter, size.width * 0.85f))
                    drawRect(Brush.radialGradient(listOf(OmegaColors.AmberWarn.copy(alpha = 0.09f), Color.Transparent), goldCenter, size.width * 0.80f))
                }
            }
    ) {
        content()
    }
}

/** IDs 258-260: Elastic glass card interaction respecting LocalReducedRendering. */
fun Modifier.elasticGlassCard(
    cornerRadius: Dp = 18.dp,
    highlighted: Boolean = false,
    onClick: () -> Unit
): Modifier = composed {
    omegaGlassCard(cornerRadius = cornerRadius, highlighted = highlighted).cosmicClickable(onClick)
}

fun Modifier.omegaGlassCard(
    cornerRadius: Dp = 18.dp,
    highlighted: Boolean = false
): Modifier = composed {
    val reduced = com.example.ui.components.LocalReducedRendering.current
    if (reduced) {
        val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
        Modifier.clip(shape).background(OmegaColors.SurfaceNavy)
            .border(1.dp, if (highlighted) OmegaColors.SapphireCyan.copy(alpha = 0.55f)
                else OmegaColors.ElevatedNavy, shape)
    } else if (LocalCosmicGlass.current) {
        val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
        Modifier.clip(shape)
            .background(if (highlighted) cosmicSelectedCard else cosmicCard)
            .border(1.2.dp, if (highlighted) cosmicSelectedBorder else cosmicBorder, shape)
    } else legacyGlassCard(cornerRadius, highlighted)
}

private fun legacyGlassCard(cornerRadius: Dp, highlighted: Boolean): Modifier = Modifier
    .clip(RoundedCornerShape(cornerRadius))
    .background(Brush.linearGradient(
        if (highlighted) listOf(Color(0x884B7691), JarvisColors.GlassShadow, Color(0xB51A344B))
        else listOf(JarvisColors.GlassMist, Color(0x88203043), JarvisColors.GlassShadow)
    ))
    .border(
        width = 1.dp,
        brush = Brush.linearGradient(if (highlighted) listOf(OmegaColors.NeonCyan.copy(alpha = 0.45f), Color.White.copy(alpha = 0.10f), JarvisColors.GlassRim) else listOf(Color.White.copy(alpha = 0.22f), JarvisColors.GlassRim, Color.White.copy(alpha = 0.06f))),
        shape = RoundedCornerShape(cornerRadius)
    )
