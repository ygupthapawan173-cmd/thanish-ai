package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.cognitive.AssistantPersonaMode
import com.example.cognitive.DualCoreVoiceBridge

@Composable
fun DualModeHudBar(
    bridge: DualCoreVoiceBridge,
    modifier: Modifier = Modifier
) {
    val activeMode by bridge.activeMode.collectAsState()
    val statusText by bridge.stageStatus.collectAsState()

    val primaryGlow by animateColorAsState(
        targetValue = Color(activeMode.hudPrimaryHex),
        label = "dual_core_glow"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xD9070B14), // Titanium Black glass
        border = BorderStroke(1.dp, primaryGlow.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "${activeMode.displayName} CORE",
                        color = primaryGlow,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = activeMode.subtitle,
                        color = Color(0xFF90A4AE),
                        fontSize = 10.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistantPersonaMode.entries.forEach { modeOption ->
                        val isSelected = activeMode == modeOption
                        val chipColor = Color(modeOption.hudPrimaryHex)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSelected) chipColor.copy(alpha = 0.22f)
                                    else Color(0x22FFFFFF)
                                )
                                .clickable { bridge.switchPersona(modeOption) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = modeOption.displayName,
                                color = if (isSelected) chipColor else Color(0xFFB0BEC5),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            Text(
                text = statusText,
                color = Color(0xFFCFD8DC),
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x40000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}
