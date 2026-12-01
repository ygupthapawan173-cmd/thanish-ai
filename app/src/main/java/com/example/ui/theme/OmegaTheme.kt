package com.example.ui.theme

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** V111 Liquid Sapphire palette. Frosted gradient surfaces, no expensive live blur. */
object OmegaColors {
    val DeepNavy = Color(0xFF070914)
    val SurfaceNavy = Color(0xFF141B3D)
    val ElevatedNavy = Color(0xFF1E2858)
    val BorderBlue = Color(0xFF5B8CFF)

    val NeonBlue = Color(0xFF5B8CFF)
    val VioletAccent = Color(0xFFA78BFA)
    val NeonCyan = Color(0xFF22D3EE)
    val IceWhite = Color(0xFFF8FAFC)
    val MutedSlate = Color(0xFF94A3B8)

    val EmeraldLive = Color(0xFF5B8CFF)
    val AmberWarn = Color(0xFFFFC467)
    val CrimsonErr = Color(0xFFFF738D)
}

private val LocalCosmicGlass = staticCompositionLocalOf { false }
private val cosmicBackdrop = Brush.verticalGradient(listOf(Color(0xFF070914), Color(0xFF111633), Color(0xFF0B1028), Color(0xFF070914)))
private val cosmicBorder = Brush.linearGradient(listOf(Color(0x4D5B8CFF), Color(0x3322D3EE), Color(0x4DA78BFA)))

@Composable
fun CosmicSecondaryStyle(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalCosmicGlass provides true, content = content)
}

@Composable
fun omegaSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = OmegaColors.IceWhite,
    checkedTrackColor = if (LocalCosmicGlass.current) Color(0xFF5B8CFF) else OmegaColors.NeonBlue,
    checkedBorderColor = OmegaColors.NeonCyan,
    uncheckedThumbColor = OmegaColors.MutedSlate,
    uncheckedTrackColor = OmegaColors.ElevatedNavy,
    uncheckedBorderColor = OmegaColors.BorderBlue
)

@Composable
fun CosmicSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val scale by animateFloatAsState(
        if (pressed && !reduced) 0.93f else 1f,
        animationSpec = if (reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "Switch spring"
    )
    Switch(checked = checked, onCheckedChange = onCheckedChange, interactionSource = source,
        modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }, colors = omegaSwitchColors())
}

fun Modifier.cosmicClickable(onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = com.example.ui.components.LocalReducedRendering.current
    val scale by animateFloatAsState(if (pressed && !reduced) 0.98f else 1f,
        animationSpec = if (reduced) androidx.compose.animation.core.snap() else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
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
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                if (cosmic) cosmicBackdrop else Brush.verticalGradient(
                    colors = listOf(Color(0xFF070914), Color(0xFF070914), Color(0xFF0B1028), Color(0xFF070914))
                )
            )
    ) {
        content()
    }
}

fun Modifier.omegaGlassCard(
    cornerRadius: Dp = 18.dp,
    highlighted: Boolean = false
): Modifier = composed {
    if (LocalCosmicGlass.current) {
        Modifier.clip(RoundedCornerShape(cornerRadius))
            .background(Brush.linearGradient(listOf(Color(0x4D1B2654), Color(0x1A0F1733))))
            .border(1.2.dp, Color(0x4D5B8CFF), RoundedCornerShape(cornerRadius))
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
