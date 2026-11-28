package com.example.ui.theme

import androidx.compose.foundation.background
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** V111 Liquid Sapphire palette. Frosted gradient surfaces, no expensive live blur. */
object OmegaColors {
    val DeepNavy = Color(0xFF030817)
    val SurfaceNavy = Color(0xFF0B1932)
    val ElevatedNavy = Color(0xFF152C4E)
    val BorderBlue = Color(0xFF287EAA)

    val NeonBlue = Color(0xFF235FE0)
    val VioletAccent = Color(0xFFB29AFF)
    val NeonCyan = Color(0xFF65E9FF)
    val IceWhite = Color(0xFFE8F4FF)
    val MutedSlate = Color(0xFFA9BED9)

    val EmeraldLive = Color(0xFF42E5AD)
    val AmberWarn = Color(0xFFFFC467)
    val CrimsonErr = Color(0xFFFF738D)
}

@Composable
fun omegaSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = OmegaColors.IceWhite,
    checkedTrackColor = OmegaColors.NeonBlue,
    checkedBorderColor = OmegaColors.NeonCyan,
    uncheckedThumbColor = OmegaColors.MutedSlate,
    uncheckedTrackColor = OmegaColors.ElevatedNavy,
    uncheckedBorderColor = OmegaColors.BorderBlue
)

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
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(OmegaColors.DeepNavy, Color(0xFF0B1E39), Color(0xFF18112D), OmegaColors.DeepNavy)
                )
            )
    ) {
        content()
    }
}

fun Modifier.omegaGlassCard(
    cornerRadius: Dp = 18.dp,
    highlighted: Boolean = false
): Modifier = this
    .clip(RoundedCornerShape(cornerRadius))
    .background(Brush.linearGradient(
        if (highlighted) listOf(Color(0xFF173958), Color(0xFF202348), Color(0xFF101B32))
        else listOf(Color(0xFF11243D), Color(0xFF141D35), Color(0xFF0B1326))
    ))
    .border(
        width = 1.dp,
        brush = Brush.linearGradient(if (highlighted) listOf(OmegaColors.NeonCyan.copy(alpha = 0.55f), OmegaColors.NeonBlue.copy(alpha = 0.28f), OmegaColors.VioletAccent.copy(alpha = 0.55f)) else listOf(OmegaColors.BorderBlue.copy(alpha = 0.55f), OmegaColors.VioletAccent.copy(alpha = 0.18f))),
        shape = RoundedCornerShape(cornerRadius)
    )
