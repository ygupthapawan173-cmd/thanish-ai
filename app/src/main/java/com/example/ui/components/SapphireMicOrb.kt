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
    val reduced = LocalReducedRendering.current
    val foreground by AgentHudBus.isAppInForeground.collectAsState()
    val core by MasterIntelligenceCore.snapshot.collectAsState()
    val screenInteractive = LocalScreenInteractive.current
    val frameMs = if (reduced) 66L else maxOf(LocalRenderFrameMs.current, core.budget.targetFrameMs).coerceIn(16L, 100L)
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

    // Keep a single native geometric renderer when WebGL is unavailable.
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
            drawPrecisionReactor(center, size.minDimension * 0.47f, amplitude,
                timeSeconds + dragY, dragX, listeningState)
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
