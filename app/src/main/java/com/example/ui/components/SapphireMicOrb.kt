package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.viewinterop.AndroidView
import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebResourceError
import android.webkit.RenderProcessGoneDetail
import android.widget.FrameLayout
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ai.AiActivityState
import com.example.ai.MasterIntelligenceCore
import com.example.control.AgentHudBus
import androidx.compose.runtime.collectAsState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Local precision reactor with a distortion-free native geometric fallback. */
@Composable
fun SapphireMicOrb(
    rawAmplitude: Float,
    listeningState: AiActivityState,
    onOrbClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 188.dp,
    pureOrb: Boolean = false,
    fridayIdentity: Boolean = false,
    neuralMatrix: Boolean = false,
    onRendererStatus: (String) -> Unit = {}
) {
    val frame by com.example.voice.AudioSpectrumBus.frame.collectAsState()
    var spectrumFresh by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(frame.time, listeningState, neuralMatrix, pureOrb) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (neuralMatrix && !pureOrb) {
            val remaining = neuralSpectrumRemainingMs(frame.time, now)
            spectrumFresh = listeningState != AiActivityState.STANDBY && remaining > 0L
            if (spectrumFresh) { kotlinx.coroutines.delay(remaining); spectrumFresh = false }
        } else {
            // Preserve the legacy lock-screen and non-neural renderer timing.
            spectrumFresh = listeningState != AiActivityState.STANDBY && frame.time > 0L &&
                now - frame.time in 0L..250L
            if (spectrumFresh) { kotlinx.coroutines.delay(250L); spectrumFresh = false }
        }
    }
    val realSpectrum = if (spectrumFresh) frame.bands.maxOrNull()?.takeIf { it.isFinite() } ?: 0f else 0f
    val neuralFresh = spectrumFresh && neuralSpectrumRemainingMs(frame.time, android.os.SystemClock.elapsedRealtime()) > 0L
    val neuralBands = neuralSpectrumBands(listeningState, frame.playback, neuralFresh, frame.bands)
    val neuralSource = if (neuralMatrix && neuralFresh && listeningState == AiActivityState.LISTENING && !frame.playback) "mic" else if (neuralMatrix && neuralFresh && listeningState == AiActivityState.SPEAKING && frame.playback) "playback" else "none"
    val raw = rawAmplitude.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val amplitude by androidx.compose.animation.core.animateFloatAsState(
        targetValue = when (listeningState) {
            AiActivityState.STANDBY -> 0f
            AiActivityState.SPEAKING -> if (neuralMatrix && !pureOrb) neuralBands.maxOrNull() ?: 0f else if (frame.playback) realSpectrum.coerceIn(0f, 1f) else 0f
            AiActivityState.LISTENING -> if (neuralMatrix && !pureOrb) neuralBands.maxOrNull() ?: 0f else maxOf(raw, realSpectrum).coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = androidx.compose.animation.core.tween(100), label = "voice energy"
    )
    val reduced = LocalReducedRendering.current
    val foreground by AgentHudBus.isAppInForeground.collectAsState()
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val screenInteractive = LocalScreenInteractive.current
    val frameMs = if (reduced) 66L else maxOf(LocalRenderFrameMs.current, core.budget.targetFrameMs, if (neuralMatrix && !pureOrb) 33L else 16L).coerceIn(16L, 100L)
    val speed = when (listeningState.label.lowercase()) { "thinking", "searching" -> 2.2f; "speaking" -> 1.4f; "listening" -> 0.65f; else -> 0.25f }
    val isActive = listeningState != AiActivityState.STANDBY
    var rendererFailed by remember { androidx.compose.runtime.mutableStateOf(false) }
    var retryUsed by remember { androidx.compose.runtime.mutableStateOf(false) }
    var rendererReady by remember { androidx.compose.runtime.mutableStateOf(false) }
    val neuralWeb = neuralMatrix && !pureOrb && !reduced && foreground && screenInteractive && LocalView.current.isHardwareAccelerated && !rendererFailed
    val statusCallback by rememberUpdatedState(onRendererStatus)
    LaunchedEffect(neuralWeb, rendererReady, rendererFailed, retryUsed, reduced, foreground, screenInteractive) {
        if (!neuralWeb) rendererReady = false
        if (neuralMatrix && !pureOrb) statusCallback(when {
            !foreground || !screenInteractive -> "PAUSED"
            rendererFailed -> if (retryUsed) "NATIVE FALLBACK" else "FALLBACK / RETRY PENDING"
            !neuralWeb -> if (reduced) "ECO FALLBACK" else "NATIVE FALLBACK"
            rendererReady -> "WEBGL ACTIVE"
            retryUsed -> "WEBGL RECOVERING"
            else -> "WEBGL STARTING"
        })
    }
    // One bounded retry during foreground standby only; never recreate WebGL during a voice turn.
    LaunchedEffect(neuralMatrix, pureOrb, rendererFailed, retryUsed, isActive, foreground, screenInteractive, reduced) {
        if (neuralMatrix && !pureOrb && rendererFailed && !retryUsed && !isActive && foreground && screenInteractive && !reduced) {
            kotlinx.coroutines.delay(2500L)
            retryUsed = true
            rendererFailed = false
        }
    }
    val currentClick by rememberUpdatedState(onOrbClick)
    // The locked wake surface keeps its existing renderer and click behavior.
    val particleScale = LocalParticleScale.current
    val pixelLimit = if (neuralMatrix && !pureOrb) neuralOrbPixelLimit(particleScale, frameMs) else adaptiveOrbPixelLimit(particleScale, frameMs)
    // Keep the native renderer across moderate budget changes; render into a
    // bounded intermediate layer instead of swapping to WebView mid-turn.
    val gpuEligible = !neuralMatrix && useNativeLiquidShader(android.os.Build.VERSION.SDK_INT,
        LocalView.current.isHardwareAccelerated, reduced, pureOrb)
    val parallax by rememberParallaxOffset(enabled = gpuEligible && foreground && screenInteractive && isActive)
    val gpuRenderer = remember(gpuEligible) {
        if (gpuEligible && android.os.Build.VERSION.SDK_INT >= 33)
            runCatching { LiquidMetalShader() }.getOrNull() else null
    }
    if (!rendererFailed && ((pureOrb && gpuRenderer == null) || neuralWeb)) {
        OriginalEliteOrb(
            modifier = modifier.size(orbSize),
            state = when (listeningState.label.lowercase()) { "listening" -> "listening"; "thinking" -> "thinking"; "searching" -> "searching"; "speaking" -> "speaking"; else -> "idle" },
            amplitude = amplitude,
            running = foreground && screenInteractive && (isActive || !reduced),
            frameMs = if (isActive) frameMs else maxOf(100L, frameMs),
            pixelLimit = if (pureOrb) (if (reduced) 1f else 2f) else pixelLimit,
            neuralMatrix = neuralMatrix && !pureOrb,
            fridayIdentity = fridayIdentity,
            bands = neuralBands,
            audioSource = neuralSource,
            frameToken = if (neuralSource == "none") 0L else frame.time,
            onReady = { rendererReady = true },
            onClick = { currentClick() },
            onFailure = { rendererReady = false; rendererFailed = true }
        )
        return
    }

    // One native canvas: GPU liquid surface where supported, geometry otherwise.
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    // Adaptive FPS animation clock: pauses completely when backgrounded to save battery & GPU
    var timeSeconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(frameMs, foreground, screenInteractive, isActive, reduced, speed, neuralMatrix) {
        if (!foreground || !screenInteractive || (!isActive && !pureOrb && !neuralMatrix) || (!isActive && reduced)) return@LaunchedEffect
        val minFrameNanos = (if (isActive) frameMs else maxOf(frameMs, 100L)) * 1_000_000L
        var lastTick = 0L
        var lastEmit = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastTick == 0L) {
                    lastTick = frameNanos
                    lastEmit = frameNanos
                } else if (frameNanos - lastEmit >= minFrameNanos) {
                    val dt = ((frameNanos - lastTick) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    timeSeconds = (timeSeconds + dt * speed) % 10000f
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
            .pointerInput(Unit) {
                detectDragGestures { change, delta ->
                    change.consume()
                    dragX = (dragX + delta.y * 0.008f) % (2f * PI.toFloat())
                    dragY = (dragY + delta.x * 0.008f) % (2f * PI.toFloat())
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onOrbClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val rendered = if (gpuRenderer != null && android.os.Build.VERSION.SDK_INT >= 33) {
                var drawn = false
                drawIntoCanvas { canvas ->
                    drawn = gpuRenderer.draw(canvas.nativeCanvas, size.width, size.height,
                        amplitude, timeSeconds + dragY, dragX, listeningState,
                         parallax.x / 12f, parallax.y / 12f, particleScale, fridayIdentity, pixelLimit)
                }
                drawn
            } else false
            if (neuralMatrix && !pureOrb) {
                drawNeuralMatrixFallback(center, size.minDimension * 0.36f, amplitude, timeSeconds + dragY,
                    dragX, fridayIdentity, particleScale)
            } else {
                if (!rendered && pureOrb) drawPrecisionReactor(center, size.minDimension * 0.47f, amplitude,
                    timeSeconds + dragY, dragX, listeningState)
                if (!pureOrb) drawTitaniumIris(center, size.minDimension * 0.44f, amplitude, timeSeconds,
                    listeningState, rendered, fridayIdentity)
            }
        }
    }
}

/** Only fresh FFT from the matching audio direction may deform the neural core. */
internal fun neuralSpectrumRemainingMs(frameAtMs: Long, nowMs: Long): Long {
    if (frameAtMs <= 0L || nowMs < frameAtMs) return 0L
    return (250L - (nowMs - frameAtMs)).coerceAtLeast(0L)
}

internal fun neuralSpectrumBands(state: AiActivityState, playback: Boolean, fresh: Boolean, bands: List<Float>): List<Float> {
    val matching = fresh && ((state == AiActivityState.LISTENING && !playback) || (state == AiActivityState.SPEAKING && playback))
    return List(16) { index ->
        if (matching) bands.getOrNull(index)?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f else 0f
    }
}

/** Same cyan/violet filament silhouette in low-power and failed-WebGL states. */
private fun DrawScope.drawNeuralMatrixFallback(center: Offset, radius: Float, amplitude: Float,
    time: Float, tilt: Float, friday: Boolean, quality: Float) {
    if (radius <= 0f) return
    val energy = amplitude.coerceIn(0f, 1f)
    val cyan = if (friday) Color(0xFFCA9BFF) else Color(0xFF68DDF6)
    val violet = if (friday) Color(0xFF9E64F2) else Color(0xFF9675FF)
    drawCircle(Brush.radialGradient(listOf(cyan.copy(alpha = 0.06f), Color.Transparent),
        center = center, radius = radius * 1.25f), radius * 1.25f, center)
    val nucleus = radius * (0.44f + 0.05f * energy)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.33f), cyan.copy(alpha = 0.24f), Color.Transparent), center = center, radius = nucleus), nucleus, center)
    val strands = if (quality <= 0.5f) 9 else 15
    for (k in 0 until strands) {
        val path = Path()
        val angle = k * 2.399f + time * 0.12f
        val inclination = 0.22f + (k % 8) * 0.29f + tilt
        for (j in 0..80) {
            val a = j * (2f * PI.toFloat() / 80f)
            val r = radius * (0.87f + 0.07f * sin(a * 3f + k * 0.9f) + 0.035f * cos(a * 7f - k) + energy * 0.045f * sin(a * 9f + time))
            val x = r * cos(a)
            val y = r * sin(a)
            val z = radius * 0.19f * sin(a * 2f + k * 0.75f)
            val yy = y * cos(inclination) - z * sin(inclination)
            val zz = y * sin(inclination) + z * cos(inclination)
            val perspective = 3.0f / (3.65f - zz / radius)
            val point = center + Offset((x * cos(angle) - yy * sin(angle)) * perspective,
                (x * sin(angle) + yy * cos(angle)) * perspective)
            if (j == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        val color = if (k % 3 == 0) violet else cyan
        drawPath(path, color.copy(alpha = 0.12f + energy * 0.04f), style = Stroke(width = 4.dp.toPx()))
        drawPath(path, color.copy(alpha = 0.62f + energy * 0.15f), style = Stroke(width = 0.9.dp.toPx()))
    }
    drawCircle(Brush.radialGradient(listOf(cyan.copy(alpha = 0.08f), Color.Transparent),
        center = center, radius = radius * 0.78f), radius * 0.78f, center)
}

private fun DrawScope.drawTitaniumIris(center: Offset, radius: Float, amplitude: Float, time: Float,
    state: AiActivityState, rendered: Boolean, friday: Boolean) {
    if (radius <= 0f) return
    val overdrive = state == AiActivityState.THINKING || state == AiActivityState.SEARCHING
    val active = state != AiActivityState.STANDBY
    val tint = if (overdrive || friday) Color(0xFFFF6A1A) else Color(0xFFFF1E42)
    val opening = if (overdrive) 1f else if (active) 0.58f + amplitude * 0.22f else 0.08f
    val hole = radius * (0.14f + opening * 0.34f)
    if (!rendered) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = if (active) 0.75f else 0.25f), Color.Black), center, radius * 0.65f), radius * 0.65f, center)
    drawCircle(Color(0xFF2B303A), radius, center, style = Stroke(radius * 0.065f))
    drawCircle(tint.copy(alpha = 0.8f), radius * 1.05f, center, style = Stroke(radius * 0.012f))
    for (i in 0 until 12) {
        val a = (i * 30f + opening * 22f) * PI.toFloat() / 180f
        fun point(r: Float, offset: Float): Offset = Offset(center.x + cos(a + offset) * r, center.y + sin(a + offset) * r)
        val blade = Path().apply {
            val p = point(hole * 0.74f, -0.20f); moveTo(p.x, p.y)
            val p2 = point(radius * 0.94f, -0.23f); lineTo(p2.x, p2.y)
            val p3 = point(radius * 0.94f, 0.28f); lineTo(p3.x, p3.y)
            val p4 = point(hole * 1.16f, 0.58f); lineTo(p4.x, p4.y); close()
        }
        drawPath(blade, Brush.linearGradient(listOf(Color(0xFF373D46), Color(0xFF14171D), Color(0xFF08090C)), point(radius, -0.2f), point(hole, 0.3f)))
        drawPath(blade, Color(0xFF59616C), style = Stroke(radius * 0.008f))
    }
    for (i in 0 until 4) {
        val a = i * PI.toFloat() / 2f + if (active) time * 0.12f else 0f
        val d = Offset(cos(a), sin(a))
        drawLine(tint, center + d * (radius * 0.98f), center + d * (radius * 1.11f), strokeWidth = radius * 0.016f)
    }
}

// Bound the WebView canvas backing resolution to the current rendering budget.
internal fun adaptiveOrbPixelLimit(particleScale: Float, frameMs: Long): Float = when {
    !particleScale.isFinite() || particleScale <= 0.25f || frameMs >= 50L -> 1f
    particleScale <= 0.5f || frameMs >= 33L -> 1.25f
    particleScale <= 0.75f || frameMs >= 25L -> 1.5f
    else -> 2f
}

internal fun neuralOrbPixelLimit(particleScale: Float, frameMs: Long): Float = when {
    !particleScale.isFinite() || particleScale <= 0.25f || frameMs >= 50L -> 1f
    particleScale <= 0.5f -> 1.25f
    particleScale <= 0.75f -> 1.5f
    else -> 2f
}

internal fun nativeOrbRasterSize(pixels: Float, pixelLimit: Float): Int {
    if (!pixels.isFinite() || pixels <= 0f) return 1
    val scale = (pixelLimit.takeIf { it.isFinite() } ?: 1f).coerceIn(1f, 2f) / 2f
    return kotlin.math.ceil(pixels * scale).toInt().coerceIn(1, 2048)
}

internal fun useNativeLiquidShader(sdk: Int, hardwareAccelerated: Boolean, reduced: Boolean, pureOrb: Boolean): Boolean =
    sdk >= 33 && hardwareAccelerated && !reduced && !pureOrb

/** Local AGSL procedural surface. No camera, network, or microphone access. */
@androidx.annotation.RequiresApi(33)
private class LiquidMetalShader {
    private val shader = android.graphics.RuntimeShader("""
        uniform float2 resolution;
        uniform float phase;
        uniform float energy;
        uniform float tilt;
        uniform float3 accent;
        uniform float2 parallax;
        uniform float particleBudget;
        float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
        half4 main(float2 fragCoord) {
            float scale = max(1.0, min(resolution.x, resolution.y));
            float2 p = (fragCoord - resolution * 0.5) / scale + parallax * 0.018;
            float r = length(p);
            float a = atan(p.y, p.x);
            float wave = sin(a * 5.0 + phase * 0.8) * 0.010
                + sin(a * 11.0 - phase * 1.4) * (0.003 + energy * 0.014);
            float radius = 0.325 + wave + energy * 0.016;
            float2 q = p / radius;
            float z = sqrt(max(0.0, 1.0 - dot(q, q)));
            float3 normal = normalize(float3(q, max(z, 0.001)));
            float3 light = normalize(float3(-0.45 + sin(tilt) * 0.20 + parallax.x * 0.3, -0.55 + parallax.y * 0.3, 0.85));
            float diffuse = max(0.0, dot(normal, light));
            float specular = pow(max(0.0, dot(reflect(-light, normal), float3(0.0, 0.0, 1.0))), 26.0);
            float fresnel = pow(1.0 - clamp(z, 0.0, 1.0), 2.5);
            float bands = 0.5 + 0.5 * sin(18.0 * q.y + 7.0 * sin(q.x * 3.5 + phase * 0.4)
                + 5.0 * z + phase);
            float crystal = pow(bands, 6.0) * 0.32;
            float3 metal = accent * (0.12 + diffuse * 0.48 + fresnel * 0.62 + crystal)
                + float3(0.82, 0.94, 1.0) * (specular * 0.82 + crystal * 0.25);
            float body = 1.0 - smoothstep(radius - 0.003, radius + 0.003, r);
            float halo = exp(-abs(r - radius) * 26.0) * (0.15 + energy * 0.24);
            float ringRadius = 0.415 + energy * 0.012;
            float ring = exp(-abs(r - ringRadius) * 310.0);
            float pulse = 0.35 + 0.65 * pow(0.5 + 0.5 * cos(a * 3.0 - phase), 3.0);
            float ticks = pow(0.5 + 0.5 * cos(a * 48.0), 12.0)
                * exp(-abs(r - 0.452) * 170.0);
            // Procedural optical effects and bounded particles; no claim of physical refraction.
            float caustic = pow(abs(sin(q.x * 12.0 + phase) * cos(q.y * 11.0 - phase)), 3.0);
            float dispersion = 0.015 * fresnel;
            float3 prism = float3(sin((q.x + dispersion) * 18.0 + phase),
                sin(q.x * 18.0 + phase), sin((q.x - dispersion) * 18.0 + phase)) * 0.035;
            float3 rgb = (metal + accent * caustic * particleBudget * 0.11 + prism) * body
                + accent * (halo + ring * pulse * 0.52 + ticks * 0.22);
            for (int i = 0; i < 12; ++i) {
                if (float(i) < particleBudget * 12.0) {
                    float seed = hash(float2(float(i), 19.31));
                    float angle = seed * 6.28318 + phase * (0.35 + seed * 0.4);
                    float2 point = float2(cos(angle), sin(angle)) * (0.39 + seed * 0.06);
                    float2 delta = p - point;
                    rgb += accent * min(0.25, 0.000045 / (dot(delta, delta) + 0.00016));
                }
            }
            return half4(half3(clamp(rgb, 0.0, 1.0)), 1.0);
        }
    """.trimIndent())
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.shader = this@LiquidMetalShader.shader
    }
    private var failed = false
    private val layer = android.graphics.RenderNode("JARVIS-Liquid-Orb").apply {
        setUseCompositingLayer(true, null)
    }

    fun draw(canvas: android.graphics.Canvas, width: Float, height: Float, amplitude: Float,
             time: Float, tilt: Float, state: AiActivityState,
              parallaxX: Float, parallaxY: Float, particleScale: Float, fridayIdentity: Boolean, pixelLimit: Float): Boolean {
        if (failed || !canvas.isHardwareAccelerated || width <= 0f || height <= 0f) return false
        return runCatching {
            val accent = if (fridayIdentity) floatArrayOf(1f, 0.60f, 0.16f) else when (state) {
                AiActivityState.THINKING, AiActivityState.SEARCHING -> floatArrayOf(1f, 0.67f, 0.28f)
                AiActivityState.SPEAKING -> floatArrayOf(1f, 0.30f, 0.40f)
                else -> floatArrayOf(1f, 0.12f, 0.26f)
            }
            val rw = nativeOrbRasterSize(width, pixelLimit)
            val rh = nativeOrbRasterSize(height, pixelLimit)
            shader.setFloatUniform("resolution", rw.toFloat(), rh.toFloat())
            shader.setFloatUniform("phase", time)
            shader.setFloatUniform("energy", amplitude.coerceIn(0f, 1f))
            shader.setFloatUniform("tilt", tilt)
            shader.setFloatUniform("accent", accent)
            shader.setFloatUniform("parallax", parallaxX.coerceIn(-1f, 1f), parallaxY.coerceIn(-1f, 1f))
            shader.setFloatUniform("particleBudget", particleScale.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f)
            if (rw.toFloat() == width && rh.toFloat() == height) {
                canvas.drawRect(0f, 0f, width, height, paint)
            } else {
                layer.setPosition(0, 0, rw, rh)
                val target = layer.beginRecording(rw, rh)
                try { target.drawRect(0f, 0f, rw.toFloat(), rh.toFloat(), paint) }
                finally { layer.endRecording() }
                val saved = canvas.save()
                try {
                    canvas.scale(width / rw, height / rh)
                    canvas.drawRenderNode(layer)
                } finally { canvas.restoreToCount(saved) }
            }
            true
        }.getOrElse {
            failed = true
            false
        }
    }
}

/** This renderer loads exactly two bundled assets. No remote URLs, JS bridge or device APIs. */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun OriginalEliteOrb(
    modifier: Modifier,
    state: String,
    amplitude: Float,
    running: Boolean,
    frameMs: Long,
    pixelLimit: Float,
    neuralMatrix: Boolean,
    fridayIdentity: Boolean,
    bands: List<Float>,
    audioSource: String,
    frameToken: Long,
    onReady: () -> Unit,
    onClick: () -> Unit,
    onFailure: () -> Unit
) {
    val click by rememberUpdatedState(onClick)
    val fail by rememberUpdatedState(onFailure)
    val reportReady by rememberUpdatedState(onReady)
    var bridgeBusy by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(neuralMatrix, bridgeBusy) {
        if (neuralMatrix && bridgeBusy) {
            kotlinx.coroutines.delay(1800L)
            if (bridgeBusy) fail()
        }
    }
    var ready by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(neuralMatrix, ready) {
        if (neuralMatrix && !ready) {
            kotlinx.coroutines.delay(4500L)
            if (!ready) fail()
        }
    }
    val safeAmp = amplitude.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val orbUrl = if (neuralMatrix) "file:///android_asset/orb.html#neural" else "file:///android_asset/orb.html"
    val command = if (neuralMatrix) {
        val values = bands.joinToString(",", "[", "]")
        "window.JarvisOrb && window.JarvisOrb.update('$state', $safeAmp, $running, ${frameMs.coerceIn(16L, 100L)}, $pixelLimit, $fridayIdentity, $values, '$audioSource', $frameToken);"
    } else "window.JarvisOrb && window.JarvisOrb.update('$state', $safeAmp, $running, ${frameMs.coerceIn(16L, 100L)}, ${pixelLimit}, $fridayIdentity);"
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val host = FrameLayout(context)
            var created: WebView? = null
            runCatching {
                val web = WebView(context)
                created = web
                web.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                web.isVerticalScrollBarEnabled = false
                web.isHorizontalScrollBarEnabled = false
                web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
                web.contentDescription = "JARVIS voice orb. Tap to speak; drag to rotate."
                web.isFocusable = true
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    blockNetworkLoads = true
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    setSupportZoom(false)
                }
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.url.toString() != orbUrl
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url.toString()
                        if (url == orbUrl || url == "file:///android_asset/orb.html" || url == "file:///android_asset/three.min.js") return null
                        return WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url == orbUrl || url == "file:///android_asset/orb.html") {
                            val probe = if (neuralMatrix) "typeof window.JarvisOrb === 'object' && window.JarvisOrb.diagnostics().painted > 0" else "typeof window.JarvisOrb === 'object'"
                            view.evaluateJavascript(probe) { result ->
                                if (view.parent === host) {
                                    if (result == "true") { ready = true; if (neuralMatrix) reportReady() } else fail()
                                }
                            }
                        }
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if ((!neuralMatrix || view.parent === host) && (request.isForMainFrame || request.url.toString().endsWith("/three.min.js"))) fail()
                    }
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        val wasAttached = view.parent === host
                        if (wasAttached) host.removeView(view)
                        runCatching { view.destroy() }
                        if (!neuralMatrix || wasAttached) fail()
                        return true
                    }
                }
                web.webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView, title: String?) {
                        if (title == "JARVIS_ORB_FAILED" && (!neuralMatrix || view.parent === host)) fail()
                    }
                }
                val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
                var downX = 0f
                var downY = 0f
                var dragged = false
                var downAt = 0L
                var lastClick = 0L
                web.setOnClickListener {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastClick >= 350L) {
                        lastClick = now
                        click()
                    }
                }
                web.setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = event.x; downY = event.y; downAt = event.eventTime; dragged = false
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(event.x - downX) > slop || kotlin.math.abs(event.y - downY) > slop) dragged = true
                        MotionEvent.ACTION_POINTER_DOWN -> dragged = true
                        MotionEvent.ACTION_UP -> {
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            if (!dragged && event.eventTime - downAt < 500L) view.performClick()
                        }
                        MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                host.addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                web.loadUrl(orbUrl)
            }.onFailure {
                created?.let { web -> host.removeView(web); runCatching { web.destroy() } }
                fail()
            }
            host
        },
        onReset = null,
        onRelease = { host ->
            (host.getChildAt(0) as? WebView)?.let { web ->
                host.removeView(web)
                runCatching { web.stopLoading() }
                runCatching { web.destroy() }
            }
        },
        update = { host ->
            val web = host.getChildAt(0) as? WebView
            if (ready && web != null && web.tag != command && (!neuralMatrix || !bridgeBusy)) {
                web.tag = command
                if (neuralMatrix) {
                    bridgeBusy = true
                    runCatching {
                        web.evaluateJavascript(command) { result ->
                            if (web.parent === host) {
                                bridgeBusy = false
                                if (result != "true") fail()
                            }
                        }
                    }.onFailure { bridgeBusy = false; fail() }
                } else runCatching { web.evaluateJavascript(command, null) }.onFailure { fail() }
            }
        }
    )
}

/** Clean, bounded 2D projection of the same reactor for devices without WebGL. */
private fun DrawScope.drawPrecisionReactor(center: Offset, radius: Float, amplitude: Float, time: Float, tilt: Float, state: AiActivityState) {
    if (radius <= 0f) return
    val energy = amplitude.coerceIn(0f, 1f)
    val reasoning = state == AiActivityState.THINKING || state == AiActivityState.SEARCHING
    val accent = when {
        reasoning -> Color(0xFFFFC65A)
        state == AiActivityState.SPEAKING -> Color(0xFF23E6B2)
        else -> Color(0xFF38D8FF)
    }
    val secondary = when {
        reasoning -> Color(0xFFCC284A)
        state == AiActivityState.SPEAKING -> Color(0xFF27CFFF)
        else -> Color(0xFF235AC9)
    }
    val tau = 2f * PI.toFloat()
    fun point(r: Float, a: Float, aspect: Float = 1f): Offset =
        center + Offset(cos(a) * r, sin(a) * r * aspect)
    drawCircle(Color.Black, radius = radius, center = center)
    for (ring in 0..2) {
        val r = radius * (0.76f + ring * 0.11f)
        val aspect = if (ring == 2) 1f else (0.80f + 0.12f * cos(tilt + ring)).coerceIn(0.65f, 1f)
        drawOval(if (ring == 1) secondary else accent, topLeft = center - Offset(r, r * aspect),
            size = Size(r * 2, r * aspect * 2), style = Stroke(width = (radius * 0.013f).coerceAtLeast(1f)))
        for (i in 0 until 72) {
            val a = i * tau / 72f + time * 0.08f * (if (ring == 1) -1 else 1)
            val length = radius * if (i % 6 == 0) 0.054f else 0.024f
            drawLine(accent.copy(alpha = if (i % 6 == 0) 0.9f else 0.45f),
                start = point(r - length, a, aspect), end = point(r, a, aspect),
                strokeWidth = (radius * 0.007f).coerceAtLeast(1f))
        }
    }
    for (wheel in 0..1) {
        val r = radius * (0.53f + wheel * 0.16f)
        val teeth = if (wheel == 0) 18 else 28
        val phase = time * (if (wheel == 0) 0.45f else -0.29f)
        val outline = Path().apply {
            for (i in 0 until teeth * 4) {
                val toothRadius = if (i % 4 in 1..2) r else r - radius * 0.045f
                val pt = point(toothRadius, i * tau / (teeth * 4) + phase)
                if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
            close()
        }
        val color = if (wheel == 0) accent else secondary
        drawPath(outline, color, style = Stroke(width = (radius * 0.035f).coerceAtLeast(1f)))
        drawCircle(color.copy(alpha = 0.65f), radius = r - radius * 0.085f, center = center,
            style = Stroke(width = (radius * 0.018f).coerceAtLeast(1f)))
    }
    val core = radius * 0.36f * (1f + energy * 0.12f +
        if (state == AiActivityState.STANDBY) sin(time * 1.4f) * 0.018f else 0f)
    val phase = time * 0.3f
    for (i in 0 until 6) {
        val a = point(core, i * tau / 6f + phase)
        val b = point(core, (i + 1) * tau / 6f + phase)
        val face = Path().apply { moveTo(center.x, center.y); lineTo(a.x, a.y); lineTo(b.x, b.y); close() }
        drawPath(face, Brush.linearGradient(listOf(accent.copy(alpha = 0.8f), secondary.copy(alpha = 0.65f)),
            start = center - Offset(core, core), end = center + Offset(core, core)))
        drawPath(face, accent.copy(alpha = 0.85f), style = Stroke(width = (radius * 0.006f).coerceAtLeast(1f)))
    }
}
