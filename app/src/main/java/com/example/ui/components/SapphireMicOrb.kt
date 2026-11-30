package com.example.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ai.AiActivityState
import com.example.ai.MasterIntelligenceCore
import com.example.control.AgentHudBus
import androidx.compose.runtime.collectAsState
import com.example.ui.theme.JarvisColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class EnergyParticle(
    val orbitRadiusFactor: Float,
    val baseAngleDeg: Float,
    val speedDegPerSec: Float,
    val sizeDp: Float,
    val isViolet: Boolean,
    val phase: Float
)

/**
 * 3D Animated Sapphire MIC Orb with:
 *  - Native AGSL RuntimeShader volumetric sapphire plasma & Fresnel core (Android 13+/16)
 *  - Automatic Compose Canvas volumetric fallback on Android 10-12
 *  - Counter-rotating segmented holographic HUD rings & cardinal markers
 *  - Dynamic orbital energy particles scaled by adaptive GPU tier
 *  - Holographic light pedestal base
 *  - Real voice amplitude reactivity and lifecycle-aware FPS pacing
 */
@Composable
fun SapphireMicOrb(
    rawAmplitude: Float,
    listeningState: AiActivityState,
    onOrbClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 188.dp,
    pureOrb: Boolean = false
) {
    val frame by com.example.voice.AudioSpectrumBus.frame.collectAsState()
    var spectrumFresh by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(frame.time, listeningState) {
        spectrumFresh = listeningState != AiActivityState.STANDBY && frame.time > 0L &&
            android.os.SystemClock.elapsedRealtime() - frame.time in 0L..250L
        if (spectrumFresh) { kotlinx.coroutines.delay(250L); spectrumFresh = false }
    }
    val realSpectrum = if (spectrumFresh) frame.bands.maxOrNull()?.takeIf { it.isFinite() } ?: 0f else 0f
    val raw = rawAmplitude.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val amplitude by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when (listeningState) {
            AiActivityState.STANDBY -> 0f
            AiActivityState.SPEAKING -> if (frame.playback) realSpectrum.coerceIn(0f, 1f) else 0f
            AiActivityState.LISTENING -> maxOf(raw, realSpectrum).coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = androidx.compose.animation.core.tween(100), label = "voice energy"
    )
    val context = LocalContext.current
    val reduced = LocalReducedRendering.current
    val foreground by AgentHudBus.isAppInForeground.collectAsState()
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val screenInteractive = LocalScreenInteractive.current
    val frameMs = if (reduced) 66L else maxOf(LocalRenderFrameMs.current, core.budget.targetFrameMs).coerceIn(16L, 100L)
    val particleScale = minOf(LocalParticleScale.current, if (reduced) 0.15f else core.budget.particleScale.coerceIn(0f, 1f))
    val shaderQuality = if (reduced) 0.35f else particleScale
    val isActive = listeningState != AiActivityState.STANDBY

    // Load AGSL RuntimeShader once on API 33+
    val orbShader = remember(pureOrb) {
        if (!pureOrb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val src = context.resources.openRawResource(R.raw.mic_sapphire_orb)
                    .bufferedReader().use { it.readText() }
                RuntimeShader(src)
            }.getOrNull()
        } else {
            null
        }
    }

    // Deterministic orbital particles (zero allocation during draw)
    val shaderBrush = remember(orbShader) { orbShader?.let { ShaderBrush(it) } }
    val particles = remember {
        List(36) { idx ->
            EnergyParticle(
                orbitRadiusFactor = 0.36f + (idx % 7) * 0.022f,
                baseAngleDeg = (idx * 37.5f) % 360f,
                speedDegPerSec = (if (idx % 2 == 0) 1f else -1f) * (14f + (idx % 5) * 9f),
                sizeDp = 1.4f + (idx % 3) * 0.9f,
                isViolet = idx % 3 == 0,
                phase = idx * 0.7f
            )
        }
    }

    // Adaptive FPS animation clock: pauses completely when backgrounded to save battery & GPU
    var timeSeconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(frameMs, foreground, screenInteractive, isActive, reduced) {
        if (!foreground || !screenInteractive || (!isActive && reduced)) return@LaunchedEffect
        val minFrameNanos = (if (isActive) frameMs else maxOf(frameMs, 66L)) * 1_000_000L
        var lastTick = 0L
        var lastEmit = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastTick == 0L) {
                    lastTick = frameNanos
                    lastEmit = frameNanos
                } else if (frameNanos - lastEmit >= minFrameNanos) {
                    val dt = ((frameNanos - lastTick) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    timeSeconds += dt
                    lastTick = frameNanos
                    lastEmit = frameNanos
                }
            }
            if (minFrameNanos >= 33_000_000L) kotlinx.coroutines.delay((minFrameNanos / 1_000_000L - 16L).coerceAtLeast(1L))
        }
    }

    Box(
        modifier = modifier
            .size(orbSize)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOrbClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * (if (pureOrb) 0.5f else 0.46f))
            val minDim = size.minDimension

            // 1. Holographic Pedestal Base beneath the Orb
            if (!pureOrb) drawHolographicPedestal(center, minDim, amplitude, timeSeconds)

            // 2. Rotating Holographic HUD Rings & Segmented Radar Ticks
            if (!pureOrb) drawHolographicRings(center, minDim, timeSeconds, amplitude, isActive)

            // 3. 3D Volumetric Sapphire Core (AGSL on API 33+ or Canvas Fallback)
            if (pureOrb) {
                drawMinimalGlassOrb(center, minDim * 0.39f, amplitude, timeSeconds, isActive, listeningState)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && orbShader != null) {
                orbShader.setFloatUniform("iResolution", size.width, size.height)
                orbShader.setFloatUniform("iTime", timeSeconds)
                orbShader.setFloatUniform("iAmplitude", amplitude)
                orbShader.setFloatUniform("iQuality", shaderQuality)
                orbShader.setFloatUniform("iActive", if (isActive) 1.0f else 0.25f)
                orbShader.setFloatUniform("iPure", if (pureOrb) 1f else 0f)
                shaderBrush?.let { drawRect(brush = it) }
            } else {
                drawCanvasFallbackSapphireOrb(center, minDim * (if (pureOrb) 0.40f else 0.33f), timeSeconds, amplitude)
            }

            // State-specific aura, independent of shader fallback. Real activity and amplitude only.
            val aura = when (listeningState.label.lowercase()) {
                "thinking" -> JarvisColors.NeonViolet
                "speaking" -> Color(0xFF8FFFE7)
                "listening" -> JarvisColors.BrightCyan
                else -> Color(0xFF3D8BFF)
            }
            val pulse = if (reduced) 0f else sin(timeSeconds * (if (isActive) 4f else 1.5f)) * 0.012f
            if (!pureOrb) {
            drawCircle(color = aura.copy(alpha = if (isActive) 0.42f else 0.16f), radius = minDim * (0.36f + pulse + amplitude * 0.025f), center = center, style = Stroke(width = 1.8.dp.toPx()))
            drawCircle(color = aura.copy(alpha = if (isActive) 0.18f else 0.06f), radius = minDim * (0.39f + pulse), center = center, style = Stroke(width = 5.dp.toPx()))
            if (!reduced) {
                drawCircle(brush = Brush.sweepGradient(listOf(aura.copy(alpha = 0.04f), aura.copy(alpha = 0.6f), JarvisColors.SoftViolet.copy(alpha = 0.42f), aura.copy(alpha = 0.04f)), center = center), radius = minDim * (0.415f + pulse), center = center, style = Stroke(width = 1.2.dp.toPx()))
            }

            }

            // 4. Adaptive Orbital Energy Particles
            val activeParticles = if (pureOrb) 0 else (particles.size * particleScale).toInt().coerceIn(0, particles.size)
            for (i in 0 until activeParticles) {
                val p = particles[i]
                val angleRad = Math.toRadians((p.baseAngleDeg + timeSeconds * p.speedDegPerSec).toDouble())
                val wobble = sin(timeSeconds * 2.2f + p.phase) * minDim * 0.014f
                val rad = minDim * p.orbitRadiusFactor + wobble + amplitude * minDim * 0.03f
                val px = center.x + cos(angleRad).toFloat() * rad
                val py = center.y + sin(angleRad).toFloat() * rad * 0.96f
                val alpha = (0.45f + 0.55f * sin(timeSeconds * 3f + p.phase).coerceAtLeast(0f))
                    .coerceIn(0.2f, 1f)
                val pColor = if (p.isViolet) JarvisColors.SoftViolet else JarvisColors.BrightCyan
                drawCircle(
                    color = pColor.copy(alpha = alpha * 0.35f),
                    radius = p.sizeDp.dp.toPx() * 2.4f,
                    center = Offset(px, py)
                )
                drawCircle(
                    color = Color.White.copy(alpha = alpha),
                    radius = p.sizeDp.dp.toPx(),
                    center = Offset(px, py)
                )
            }
        }

        // Preserve existing labelled orb elsewhere, but keep the flagship Home sphere pure.
        if (!pureOrb) Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.offset(y = (-6).dp)
        ) {
            Text(
                text = "JARVIS",
                style = TextStyle(
                    brush = Brush.verticalGradient(
                        listOf(Color.White, JarvisColors.BrightCyan, JarvisColors.ElectricCyan)
                    ),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 3.sp
                )
            )
            Text(
                text = "ARC CORE",
                color = JarvisColors.BrightCyan.copy(alpha = 0.92f),
                fontSize = 7.5.sp,
                lineHeight = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Pure Orb Home: liquid sapphire glass, layered cyan/violet silk waves,
 * no face, lettering, bitmap or fake voice meter. Idle motion is decorative;
 * active displacement is controlled by the actual voice amplitude.
 */
private fun DrawScope.drawMinimalGlassOrb(center: Offset, baseRadius: Float, amplitude: Float, time: Float, active: Boolean, state: AiActivityState) {
    val energy = amplitude.coerceIn(0f, 1f)
    val breath = if (active) 0.008f else 0.012f * sin(time * 1.4f)
    val r = baseRadius * (1f + breath + energy * 0.045f)
    if (r <= 0f) return
    val cyan = Color(0xFF31E8FF)
    val blue = Color(0xFF145BFF)
    val violet = Color(0xFFAA54FF)
    val accent = when (state) {
        AiActivityState.THINKING -> violet
        AiActivityState.SPEAKING -> Color(0xFF68EFFF)
        else -> cyan
    }
    // Floating light bloom and elliptical reflection beneath the sphere.
    drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.19f + energy * 0.15f), Color.Transparent),
        center, r * 1.30f), radius = r * 1.30f, center = center)
    val floor = Offset(center.x, center.y + r * 1.10f)
    drawOval(Brush.radialGradient(listOf(blue.copy(alpha = 0.33f), Color.Transparent), floor, r * 0.9f),
        topLeft = Offset(floor.x - r * 0.88f, floor.y - r * 0.09f), size = Size(r * 1.76f, r * 0.18f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF10295D), Color(0xFF040A20), Color(0xFF01030C)),
        Offset(center.x - r * 0.28f, center.y - r * 0.40f), r * 1.42f), radius = r, center = center)
    val globe = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center.x - r, center.y - r, center.x + r, center.y + r)) }
    clipPath(globe) {
        // Two interleaved silk bands. Real speech expands the wave, not the idle animation clock.
        val phase = time * (if (active) 1.7f else 0.48f)
        for (band in 0..1) {
            val count = 19
            for (i in 0 until count) {
                val layer = i.toFloat() / (count - 1)
                val path = Path()
                for (j in 0..42) {
                    val x = j / 42f * 2f - 1f
                    val span = (1f - x * x).coerceAtLeast(0f)
                    val sweep = sin(x * 3.05f + phase + band * 2.1f)
                    val cross = sin(x * 2.1f - phase * 0.65f + layer * 0.7f)
                    val y = (if (band == 0) -0.17f else 0.24f) +
                        sweep * (0.29f + energy * 0.20f) +
                        (layer - 0.5f) * (0.31f + energy * 0.10f) * span +
                        cross * 0.12f * span
                    val px = center.x + x * r
                    val py = center.y + y * r
                    if (j == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                val edge = 0.18f + 0.62f * sin(layer * PI.toFloat()).coerceAtLeast(0f)
                val colors = if (band == 0) listOf(cyan.copy(alpha = edge), blue.copy(alpha = edge * 0.85f), violet.copy(alpha = edge))
                    else listOf(blue.copy(alpha = edge), violet.copy(alpha = edge), cyan.copy(alpha = edge * 0.9f))
                drawPath(path, Brush.horizontalGradient(colors, center.x - r, center.x + r),
                    style = Stroke(width = (0.60f + energy * 0.35f).dp.toPx(), cap = StrokeCap.Round))
            }
        }
        // Fresnel glass rim and a softly shaded lower hemisphere.
        drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color.Transparent, blue.copy(alpha = 0.28f),
            accent.copy(alpha = 0.76f)), center, r), radius = r, center = center)
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.56f), cyan.copy(alpha = 0.19f), Color.Transparent),
            Offset(center.x - r * 0.48f, center.y - r * 0.74f), r * 0.53f), radius = r, center = center)
    }
    drawCircle(Brush.sweepGradient(listOf(cyan, Color(0xFF386AFF), violet, Color(0xFFEFACFF), blue, cyan), center),
        radius = r, center = center, style = Stroke(width = (1.6f + energy).dp.toPx()))
    if (active) drawCircle(accent.copy(alpha = 0.14f + energy * 0.22f), radius = r * (1.07f + energy * 0.05f),
        center = center, style = Stroke(width = 1.4.dp.toPx()))
}

private fun DrawScope.drawHolographicPedestal(
    orbCenter: Offset,
    minDim: Float,
    amplitude: Float,
    timeSec: Float
) {
    val pedestalCenter = Offset(orbCenter.x, size.height * 0.88f)
    val glowPulse = 0.72f + 0.18f * sin(timeSec * 3f) + amplitude * 0.25f

    // Upward vertical holographic emitter beam
    val beamWidth = minDim * 0.34f
    val beamPath = Path().apply {
        moveTo(pedestalCenter.x - beamWidth * 0.55f, pedestalCenter.y)
        lineTo(orbCenter.x - beamWidth * 0.72f, orbCenter.y + minDim * 0.24f)
        lineTo(orbCenter.x + beamWidth * 0.72f, orbCenter.y + minDim * 0.24f)
        lineTo(pedestalCenter.x + beamWidth * 0.55f, pedestalCenter.y)
        close()
    }
    drawPath(
        path = beamPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                JarvisColors.ElectricCyan.copy(alpha = 0.22f * glowPulse),
                JarvisColors.BrightCyan.copy(alpha = 0.45f * glowPulse)
            ),
            startY = orbCenter.y + minDim * 0.22f,
            endY = pedestalCenter.y
        )
    )

    // Concentric elliptical glowing pedestal rings
    val ringWidths = listOf(0.84f, 0.62f, 0.38f)
    val ringHeights = listOf(0.14f, 0.095f, 0.055f)
    ringWidths.forEachIndexed { idx, wf ->
        val w = minDim * wf
        val h = minDim * ringHeights[idx]
        drawOval(
            color = if (idx == 2) JarvisColors.BrightCyan.copy(alpha = 0.85f)
            else JarvisColors.ElectricCyan.copy(alpha = 0.42f + idx * 0.14f),
            topLeft = Offset(pedestalCenter.x - w / 2f, pedestalCenter.y - h / 2f),
            size = Size(w, h),
            style = Stroke(width = (2.2f - idx * 0.4f).dp.toPx())
        )
    }
}

private fun DrawScope.drawHolographicRings(
    center: Offset,
    minDim: Float,
    timeSec: Float,
    amplitude: Float,
    isActive: Boolean
) {
    val speedMult = if (isActive) 1.35f + amplitude * 0.8f else 0.75f
    val outerRadius = minDim * 0.455f
    val midRadius = minDim * 0.415f
    val innerRadius = minDim * 0.378f

    // Outer segmented cyan/violet arc ring (clockwise)
    rotate(degrees = timeSec * 18f * speedMult, pivot = center) {
        val rectTopLeft = Offset(center.x - outerRadius, center.y - outerRadius)
        val rectSize = Size(outerRadius * 2, outerRadius * 2)
        val strokeOuter = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = JarvisColors.ElectricCyan.copy(alpha = 0.85f),
            startAngle = 15f,
            sweepAngle = 72f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = strokeOuter
        )
        drawArc(
            color = JarvisColors.NeonViolet.copy(alpha = 0.88f),
            startAngle = 115f,
            sweepAngle = 82f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = strokeOuter
        )
        drawArc(
            color = JarvisColors.ElectricCyan.copy(alpha = 0.78f),
            startAngle = 220f,
            sweepAngle = 68f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = strokeOuter
        )
        drawArc(
            color = JarvisColors.SoftViolet.copy(alpha = 0.75f),
            startAngle = 310f,
            sweepAngle = 48f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = strokeOuter
        )
    }

    // Middle calibrated HUD tick marks (counter-clockwise)
    rotate(degrees = -timeSec * 12f * speedMult, pivot = center) {
        val tickCount = 60
        for (i in 0 until tickCount) {
            val angle = (i * 360f / tickCount) * (PI / 180.0)
            val isMajor = i % 5 == 0
            val rStart = midRadius - if (isMajor) 5.dp.toPx() else 2.5.dp.toPx()
            val rEnd = midRadius + if (isMajor) 2.5.dp.toPx() else 1.dp.toPx()
            val tickColor = if (i % 15 < 7) JarvisColors.ElectricCyan else JarvisColors.NeonViolet
            drawLine(
                color = tickColor.copy(alpha = if (isMajor) 0.78f else 0.34f),
                start = Offset(
                    center.x + cos(angle).toFloat() * rStart,
                    center.y + sin(angle).toFloat() * rStart
                ),
                end = Offset(
                    center.x + cos(angle).toFloat() * rEnd,
                    center.y + sin(angle).toFloat() * rEnd
                ),
                strokeWidth = if (isMajor) 1.5.dp.toPx() else 0.9.dp.toPx()
            )
        }
    }

    // Inner glowing orbital energy ring (fast clockwise)
    rotate(degrees = timeSec * 32f * speedMult, pivot = center) {
        val rectTopLeft = Offset(center.x - innerRadius, center.y - innerRadius)
        val rectSize = Size(innerRadius * 2, innerRadius * 2)
        drawArc(
            brush = Brush.sweepGradient(
                colors = listOf(
                    Color.Transparent,
                    JarvisColors.BrightCyan,
                    JarvisColors.NeonViolet,
                    Color.Transparent
                ),
                center = center
            ),
            startAngle = 0f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private fun DrawScope.drawCanvasFallbackSapphireOrb(
    center: Offset,
    radius: Float,
    timeSec: Float,
    amplitude: Float
) {
    val r = radius * (1f + amplitude * 0.06f)
    // Outer halo
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                JarvisColors.ElectricCyan.copy(alpha = 0.50f),
                JarvisColors.NeonViolet.copy(alpha = 0.25f),
                Color.Transparent
            ),
            center = center,
            radius = r * 1.48f
        ),
        radius = r * 1.48f,
        center = center
    )
    // Volumetric sapphire sphere
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0xFF0A2463),
                Color(0xFF0D44B8),
                JarvisColors.ElectricCyan
            ),
            center = Offset(center.x - r * 0.18f, center.y - r * 0.2f),
            radius = r * 1.05f
        ),
        radius = r,
        center = center
    )
    // Animated neural arcs inside sphere
    rotate(degrees = timeSec * 28f, pivot = center) {
        drawOval(
            color = JarvisColors.BrightCyan.copy(alpha = 0.45f),
            topLeft = Offset(center.x - r * 0.86f, center.y - r * 0.42f),
            size = Size(r * 1.72f, r * 0.84f),
            style = Stroke(width = 1.4.dp.toPx())
        )
    }
    rotate(degrees = -timeSec * 22f + 55f, pivot = center) {
        drawOval(
            color = JarvisColors.SoftViolet.copy(alpha = 0.45f),
            topLeft = Offset(center.x - r * 0.82f, center.y - r * 0.36f),
            size = Size(r * 1.64f, r * 0.72f),
            style = Stroke(width = 1.2.dp.toPx())
        )
    }
    // Crisp specular glass rim
    drawCircle(
        color = JarvisColors.BrightCyan.copy(alpha = 0.88f),
        radius = r,
        center = center,
        style = Stroke(width = 2.dp.toPx())
    )
}
