package com.example.ui.components

import android.graphics.RuntimeShader
import android.os.Build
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.AiActivityState
import com.example.ai.MasterIntelligenceCore
import com.example.control.AgentHudBus
import androidx.compose.runtime.collectAsState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Original local ELITE CAM WebGL renderer with native AGSL/Canvas fallback. */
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
    val speed = when (listeningState.label.lowercase()) { "thinking", "searching" -> 2.2f; "speaking" -> 1.4f; "listening" -> 0.65f; else -> 0.25f }
    val isActive = listeningState != AiActivityState.STANDBY
    var rendererFailed by remember { androidx.compose.runtime.mutableStateOf(false) }
    val currentClick by rememberUpdatedState(onOrbClick)
    if (!rendererFailed) {
        OriginalEliteOrb(
            modifier = modifier.size(orbSize),
            state = when (listeningState.label.lowercase()) { "listening" -> "listening"; "thinking" -> "thinking"; "searching" -> "searching"; "speaking" -> "speaking"; else -> "idle" },
            amplitude = amplitude,
            running = foreground && screenInteractive && (isActive || !reduced),
            frameMs = if (isActive) frameMs else maxOf(100L, frameMs),
            reduced = reduced,
            onClick = { currentClick() },
            onFailure = { rendererFailed = true }
        )
        return
    }

    // Load AGSL RuntimeShader once on API 33+
    val orbShader = remember(pureOrb) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val src = context.resources.openRawResource(R.raw.mic_sapphire_orb)
                    .bufferedReader().use { it.readText() }
                RuntimeShader(src)
            }.getOrNull()
        } else {
            null
        }
    }

    val shaderBrush = remember(orbShader) { orbShader?.let { ShaderBrush(it) } }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    // Adaptive FPS animation clock: pauses completely when backgrounded to save battery & GPU
    var timeSeconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(frameMs, foreground, screenInteractive, isActive, reduced, speed) {
        if (!foreground || !screenInteractive || (!isActive && reduced)) return@LaunchedEffect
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
            val minDim = size.minDimension
            val haloRadius = minDim * 0.425f * (1f + amplitude * 0.18f)
            val haloHeight = haloRadius * cos(1.1f)
            val haloTop = Offset(center.x - haloRadius, center.y - haloHeight)
            val telemetryColor = when (listeningState) {
                AiActivityState.THINKING, AiActivityState.SEARCHING -> Color(0xFFFFC65A)
                AiActivityState.SPEAKING -> Color(0xFF23E6B2)
                else -> Color(0xFF38BDF8)
            }
            drawOval(telemetryColor.copy(alpha = 0.35f), topLeft = haloTop,
                size = Size(haloRadius * 2f, haloHeight * 2f), style = Stroke(width = (minDim * 0.006f).coerceAtLeast(1f)))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && orbShader != null) {
                orbShader.setFloatUniform("iResolution", size.width, size.height)
                orbShader.setFloatUniform("iTime", timeSeconds)
                orbShader.setFloatUniform("iAmplitude", amplitude)
                orbShader.setFloatUniform("iQuality", shaderQuality)
                orbShader.setFloatUniform("iActive", if (isActive) 1f else 0f)
                orbShader.setFloatUniform("iPure", 1f)
                orbShader.setFloatUniform("iRotation", dragX, dragY)
                shaderBrush?.let { drawRect(brush = it) }
            } else {
                drawMinimalGlassOrb(center, minDim * 0.324f, amplitude, timeSeconds, isActive, listeningState)
            }
            // Lightweight calibrated outer dial also survives a WebGL/AGSL fallback.
            for (i in 0 until 48) {
                val a = timeSeconds * 0.12f + i * (2f * PI.toFloat() / 48f)
                val unit = Offset(cos(a), sin(a))
                val outer = minDim * 0.465f
                val inner = outer - minDim * (if (i % 4 == 0) 0.027f else 0.012f)
                drawLine(telemetryColor.copy(alpha = if (i % 4 == 0) 0.8f else 0.4f),
                    start = center + unit * inner, end = center + unit * outer,
                    strokeWidth = (minDim * 0.004f).coerceAtLeast(1f))
            }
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
    reduced: Boolean,
    onClick: () -> Unit,
    onFailure: () -> Unit
) {
    val click by rememberUpdatedState(onClick)
    val fail by rememberUpdatedState(onFailure)
    var ready by remember { androidx.compose.runtime.mutableStateOf(false) }
    val safeAmp = amplitude.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val command = "window.JarvisOrb && window.JarvisOrb.update('$state', $safeAmp, $running, ${frameMs.coerceIn(16L, 100L)}, ${if (reduced) 1 else 2});"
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
                        request.url.toString() != "file:///android_asset/orb.html"
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url.toString()
                        if (url == "file:///android_asset/orb.html" || url == "file:///android_asset/three.min.js") return null
                        return WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url == "file:///android_asset/orb.html") {
                            view.evaluateJavascript("typeof window.JarvisOrb === 'object'") { result ->
                                if (result == "true") ready = true else fail()
                            }
                        }
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame || request.url.toString().endsWith("/three.min.js")) fail()
                    }
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        host.removeView(view)
                        runCatching { view.destroy() }
                        fail()
                        return true
                    }
                }
                web.webChromeClient = object : WebChromeClient() {
                    override fun onReceivedTitle(view: WebView, title: String?) {
                        if (title == "JARVIS_ORB_FAILED") fail()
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
                web.loadUrl("file:///android_asset/orb.html")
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
            if (ready && web != null && web.tag != command) {
                web.tag = command
                runCatching { web.evaluateJavascript(command, null) }.onFailure { fail() }
            }
        }
    )
}

/** Native Canvas fallback for devices without RuntimeShader. */
private fun DrawScope.drawMinimalGlassOrb(center: Offset, baseRadius: Float, amplitude: Float, time: Float, active: Boolean, state: AiActivityState) {
    val energy = amplitude.coerceIn(0f, 1f)
    val breath = if (active) 0.008f else 0.012f * sin(time * 1.4f)
    val r = baseRadius * (1f + breath + energy * 0.045f)
    if (r <= 0f) return
    val cyan = Color(0xFF31E8FF)
    val blue = Color(0xFF145BFF)
    val violet = Color(0xFFAA54FF)
    val accent = when (state) {
        AiActivityState.THINKING, AiActivityState.SEARCHING -> Color(0xFFFFC65A)
        AiActivityState.SPEAKING -> Color(0xFF23E6B2)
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
