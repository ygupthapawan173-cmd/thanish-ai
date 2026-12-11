package com.example.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Hardened Cross-App Accessibility Automation Service (Section 11):
 * - Reactive connection state & defensive exception guards on window/node tree traversal
 * - Strict bitmap & hardware buffer lifecycle cleanup
 * - Screen-lock safety boundary; NO Screen Reader narration.
 */
class PanduAccessibilityService : AccessibilityService() {

    private var haptics: HapticFeedbackHelper? = null
    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var feedJob: kotlinx.coroutines.Job? = null
    private var feedPackage: String? = null
    private var lastFeedPackage: String? = null
    private var feedIntervalMs = 10_000L
    private val feedPackages = setOf("com.instagram.android", "com.google.android.youtube")
    private val actionMemory = LinkedHashMap<String, String>()

    private fun stopFeed() {
        feedJob?.cancel()
        feedJob = null
        feedPackage = null
    }

    private fun feedAllowed(pkg: String): Boolean = available() && pkg.isNotBlank() && pkg != packageName &&
        runCatching { rootInActiveWindow?.packageName?.toString() == pkg &&
            packageManager.getLaunchIntentForPackage(pkg) != null &&
            getSystemService(android.os.PowerManager::class.java)?.isInteractive == true }.getOrDefault(false)

    /** Explicit feed actions only. Never operate in a different app or a locked window. */
    internal suspend fun socialFeedControl(action: String, authorized: () -> Boolean): String = withContext(Dispatchers.Main.immediate) {
        if (!authorized()) return@withContext "Feed action blocked: authorization expired."
        if (action == "stop") {
            stopFeed()
            return@withContext "Auto scroll stopped."
        }
        val pkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (!feedAllowed(pkg)) return@withContext "Feed action blocked: open an unlocked, launcher-visible app first."
        when (action) {
            "faster", "slower" -> {
                if (feedJob?.isActive != true || feedPackage != pkg)
                    return@withContext "Feed action blocked: start auto scroll in this app first."
                feedIntervalMs = (feedIntervalMs + if (action == "faster") -2_000L else 2_000L)
                    .coerceIn(2_000L, 30_000L)
                "Auto scroll interval set to ${feedIntervalMs / 1_000L} seconds."
            }
            "next" -> {
                stopFeed()
                feedSwipe(pkg, authorized)
            }
            "like" -> {
                stopFeed()
                if (pkg !in feedPackages) return@withContext "Feed action blocked: Like is supported only in YouTube or Instagram."
                if (pkg == "com.google.android.youtube") return@withContext youtubeAccessibilityAction("like")
                val root = rootInActiveWindow ?: return@withContext "Feed action blocked: no active window."
                val already = nodeMatching(root, listOf("unlike"), emptyList()) != null
                if (already) return@withContext "Reel is already liked."
                if (!feedAllowed(pkg) || !authorized()) return@withContext "Feed action blocked: context changed."
                if (clickNodeByText("Like", pkg).startsWith("Clicked"))
                    "Reel like requested; state not verified."
                else "Could not find a unique visible Like control."
            }
            "start", "resume" -> {
                if (action == "resume" && lastFeedPackage != pkg)
                    return@withContext "Feed action blocked: resume in the previous app or say start auto scroll."
                if (feedJob?.isActive == true && feedPackage == pkg)
                    return@withContext "Auto scroll already running."
                stopFeed()
                val generation = AgentHudBus.currentAbortGeneration()
                feedPackage = pkg
                lastFeedPackage = pkg
                // Assign the job before its first swipe so Stop can always cancel it.
                feedJob = serviceScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    try {
                        while (true) {
                            if (!feedAllowed(pkg) || generation != AgentHudBus.currentAbortGeneration()) return@launch
                            if (!feedSwipe(pkg) { generation == AgentHudBus.currentAbortGeneration() }.startsWith("Feed swipe completed")) return@launch
                            delay(feedIntervalMs)
                        }
                    } finally { if (feedJob === coroutineContext[kotlinx.coroutines.Job]) { feedPackage = null; feedJob = null } }
                }
                feedJob?.start()
                "Auto scroll started; continues until stopped or the active app changes."
            }
            else -> "Invalid feed action."
        }
    }

    private suspend fun feedSwipe(pkg: String, authorized: () -> Boolean): String {
        if (!feedAllowed(pkg) || !authorized()) return "Feed action blocked: context changed."
        if (pkg !in feedPackages) {
            // For other apps use a real scrollable accessibility node, never blind tapping.
            val root = rootInActiveWindow ?: return "Feed action blocked: no active window."
            val target = findBounded(root) { node ->
                node.packageName?.toString() == pkg && node.isVisibleToUser && node.isEnabled &&
                    !node.isPassword && node.isScrollable &&
                    node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
            } ?: return "Scroll unavailable: no visible scrollable content."
            if (!feedAllowed(pkg) || !authorized()) return "Feed action blocked: context changed."
            return if (runCatching { target.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }.getOrDefault(false))
                "Feed swipe completed; content change not verified." else "Scroll cancelled."
        }
        val m = resources.displayMetrics
        if (m.widthPixels <= 0 || m.heightPixels <= 0) return "Scroll unavailable: invalid display."
        val path = Path().apply { moveTo(m.widthPixels * 0.5f, m.heightPixels * 0.78f); lineTo(m.widthPixels * 0.5f, m.heightPixels * 0.22f) }
        val ok = withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                if (!feedAllowed(pkg) || !authorized()) { cont.resume(false); return@suspendCancellableCoroutine }
                val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 260L)).build()
                val dispatched = runCatching { dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                    override fun onCancelled(gestureDescription: GestureDescription?) { if (cont.isActive) cont.resume(false) }
                }, null) }.getOrDefault(false)
                if (!dispatched && cont.isActive) cont.resume(false)
            }
        } == true
        return if (ok && feedAllowed(pkg)) "Feed swipe completed; content change not verified." else "Scroll cancelled."
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        stopFeed()
        lastFeedPackage = null
        feedIntervalMs = 10_000L
        runCatching { serviceScope.cancel() }
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        instance = this
        _isConnected.value = true
        haptics = runCatching { HapticFeedbackHelper(this) }.getOrNull()

        serviceScope.launch {
            AgentHudBus.abortSignal.collect {
                stopFeed()
                runCatching { haptics?.abortPulse() }
                AgentHudBus.updateState(AgentHudState.Hidden)
            }
        }
    }

    private fun available(): Boolean = runCatching {
        instance === this && !(getSystemService(KeyguardManager::class.java)?.isDeviceLocked ?: true)
    }.getOrDefault(false)

    /** Launch only an explicitly resolved installed app from an enabled, unlocked service. */
    internal suspend fun launchResolvedApp(packageId: String, authorized: () -> Boolean = { true }): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!available() || !authorized()) return@withContext false
        val intent = packageManager.getLaunchIntentForPackage(packageId) ?: return@withContext false
        if (intent.component?.packageName != packageId || !available() || !authorized()) return@withContext false
        runCatching {
            startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Only an explicit, system-resolved Android Settings activity; no setting is changed. */
    internal fun launchResolvedSystemSettings(intent: android.content.Intent, authorized: () -> Boolean): Boolean {
        if (!available() || !authorized() || intent.action?.startsWith("android.settings.") != true ||
            intent.data != null || intent.selector != null) return false
        val component = intent.component ?: return false
        val info = runCatching { packageManager.getActivityInfo(component, 0) }.getOrNull() ?: return false
        val systemFlags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
            android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        if (!info.exported || (info.applicationInfo.flags and systemFlags) == 0) return false
        if (!available() || !authorized()) return false
        return runCatching {
            startActivity(android.content.Intent(intent).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Exact, locally resolved WhatsApp draft only. Never launches an arbitrary URI. */
    internal suspend fun launchWhatsAppDraft(packageId: String, number: String, message: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!available() || packageId !in setOf("com.whatsapp", "com.whatsapp.w4b") ||
                !number.matches(Regex("[0-9]{7,15}")) || message.isBlank() || message.length > 500 ||
                message.any { it.isISOControl() }) return@withContext false
            val uri = android.net.Uri.parse("https://api.whatsapp.com/send").buildUpon()
                .appendQueryParameter("phone", number).appendQueryParameter("text", message).build()
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                .setPackage(packageId).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(packageManager)?.packageName != packageId || !available())
                return@withContext false
            runCatching { startActivity(intent); true }.getOrDefault(false)
        }

    /** Only the already-authorized YouTube play route may use this fixed-package public link. */
    internal suspend fun launchYouTubeLink(url: String): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!available() || url.length > 2048) return@withContext false
        val uri = android.net.Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "www.youtube.com" || uri.userInfo != null ||
            uri.port != -1 || uri.fragment != null) return@withContext false
        val valid = when (uri.path) {
            "/watch" -> uri.queryParameterNames == setOf("v") &&
                uri.getQueryParameter("v")?.matches(Regex("[A-Za-z0-9_-]{11}")) == true
            "/results" -> uri.queryParameterNames == setOf("search_query", "gl", "hl") &&
                (uri.getQueryParameter("search_query")?.length ?: 0) in 1..160 &&
                uri.getQueryParameter("gl") == "IN" && uri.getQueryParameter("hl") == "en"
            else -> false
        }
        if (!valid || !available()) return@withContext false
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
            .setPackage("com.google.android.youtube")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(packageManager)?.packageName != "com.google.android.youtube") return@withContext false
        runCatching { startActivity(intent); true }.getOrDefault(false)
    }

    /** Window-level observation, not proof that an individual UI task succeeded. */
    internal suspend fun foregroundPackageMatches(packageId: String): Boolean = withContext(Dispatchers.Main) {
        available() && runCatching { rootInActiveWindow?.packageName?.toString() == packageId }.getOrDefault(false)
    }

    suspend fun performVisualTap(x: Float, y: Float, label: String, highlightBox: Rect? = null): Boolean =
        withContext(Dispatchers.Main) {
            val metrics = resources.displayMetrics
            if (!available() || !x.isFinite() || !y.isFinite() ||
                x < 0f || y < 0f || x >= metrics.widthPixels || y >= metrics.heightPixels
            ) return@withContext false

            runCatching { haptics?.softTap() }
            withTimeoutOrNull(2_500L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    runCatching {
                        AgentHudBus.updateState(AgentHudState.Active(label, highlightBox = highlightBox, audioAmplitude = 0.6f))
                        AgentHudBus.emitEvent(HudVisualEvent.TapRipple(x, y))
                        val path = Path().apply { moveTo(x, y) }
                        val gesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                            .build()
                        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(true)
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(false)
                            }
                        }, null)
                        if (!ok && cont.isActive) cont.resume(false)
                    }.onFailure {
                        if (cont.isActive) cont.resume(false)
                    }
                }
            } ?: false
        }

    suspend fun tapNormalizedCoordinates(xNorm: Int, yNorm: Int, label: String): String {
        val m = resources.displayMetrics
        val px = (xNorm.coerceIn(0, 1000) / 1000f) * m.widthPixels
        val py = (yNorm.coerceIn(0, 1000) / 1000f) * m.heightPixels
        val box = Rect((px - 42).toInt(), (py - 42).toInt(), (px + 42).toInt(), (py + 42).toInt())
        val ok = performVisualTap(px, py, label.ifBlank { "Tap ($xNorm,$yNorm)" }, box)
        delay(220)
        return if (ok) "Tapped ($xNorm, $yNorm)." else "Tap cancelled or blocked."
    }

    /** ID 044: Bounded Accessibility long-press gesture at normalized coordinates. */
    suspend fun longPressNormalizedCoordinates(xNorm: Int, yNorm: Int, label: String): String =
        withContext(Dispatchers.Main) {
            val m = resources.displayMetrics
            if (!available() || m.widthPixels <= 0 || m.heightPixels <= 0) {
                return@withContext "Accessibility unavailable or device locked."
            }
            val px = (xNorm.coerceIn(0, 1000) / 1000f) * m.widthPixels
            val py = (yNorm.coerceIn(0, 1000) / 1000f) * m.heightPixels
            val ok = withTimeoutOrNull(3_000L) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    runCatching {
                        val path = Path().apply { moveTo(px, py) }
                        val gesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(path, 0L, 650L))
                            .build()
                        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(true)
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (cont.isActive) cont.resume(false)
                            }
                        }, null)
                        if (!dispatched && cont.isActive) cont.resume(false)
                    }.onFailure { if (cont.isActive) cont.resume(false) }
                }
            } == true
            if (ok) "Long-pressed ${label.ifBlank { "($xNorm, $yNorm)" }}; UI outcome not verified."
            else "Long press cancelled or blocked."
        }

    /** ID 046: Dual-finger pinch-in / pinch-out gesture via Accessibility GestureDescription. */
    suspend fun pinchZoomNormalized(zoomIn: Boolean): String = withContext(Dispatchers.Main) {
        val m = resources.displayMetrics
        if (!available() || m.widthPixels <= 0 || m.heightPixels <= 0) {
            return@withContext "Accessibility unavailable or device locked."
        }
        val cx = m.widthPixels * 0.5f
        val cy = m.heightPixels * 0.5f
        val inner = minOf(m.widthPixels, m.heightPixels) * 0.08f
        val outer = minOf(m.widthPixels, m.heightPixels) * 0.30f
        val (s1, e1) = if (zoomIn) (cx - inner) to (cx - outer) else (cx - outer) to (cx - inner)
        val (s2, e2) = if (zoomIn) (cx + inner) to (cx + outer) else (cx + outer) to (cx + inner)
        val ok = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                runCatching {
                    val p1 = Path().apply { moveTo(s1, cy); lineTo(e1, cy) }
                    val p2 = Path().apply { moveTo(s2, cy); lineTo(e2, cy) }
                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(p1, 0L, 380L))
                        .addStroke(GestureDescription.StrokeDescription(p2, 0L, 380L))
                        .build()
                    val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    }, null)
                    if (!dispatched && cont.isActive) cont.resume(false)
                }.onFailure { if (cont.isActive) cont.resume(false) }
            }
        } == true
        if (ok) "Pinch ${if (zoomIn) "zoom in" else "zoom out"} dispatched; zoom level not verified."
        else "Pinch gesture cancelled or blocked."
    }

    /** ID 048: Inspect active multi-window panes visible to Accessibility. */
    suspend fun inspectMultiWindowSummary(): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        val activeWindows = runCatching { windows.orEmpty() }.getOrDefault(emptyList())
        val apps = activeWindows.mapNotNull { w ->
            runCatching { w.root?.packageName?.toString() }.getOrNull()?.takeIf { it.isNotBlank() }
        }.distinct()
        "Multi-window inspection observed: ${activeWindows.size} windows, active packages=${apps.joinToString().ifBlank { "none" }}."
    }

    /** IDs 164-169: Bounded voice text editing, cursor positioning, find/replace, and formatting on focused non-password input. */
    suspend fun editFocusedText(operation: String, argument: String = ""): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        val root = rootInActiveWindow ?: return@withContext "No active window found."
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return@withContext "No focused editable text field found."
        if (focused.isPassword || !focused.isEditable || !focused.isEnabled || !focused.isVisibleToUser) {
            return@withContext "Protected or non-editable field."
        }
        val hint = if (Build.VERSION.SDK_INT >= 26) focused.hintText?.toString().orEmpty() else ""
        val desc = focused.contentDescription?.toString().orEmpty()
        val protectedLabel = Regex("""(?i)\b(?:password|passcode|pin|otp|cvv|card|upi|verification|security code|payment|amount|bank|account|transfer|beneficiary|recipient)\b|పాస్‌వర్డ్|ఓటీపీ|పిన్|డబ్బు|చెల్లింపు""")
        val targetPackage = root.packageName?.toString() ?: return@withContext "No active app."
        if (protectedLabel.containsMatchIn("$hint $desc") || !available() || rootInActiveWindow?.packageName?.toString() != targetPackage)
            return@withContext "Protected field or active app changed."
        val current = focused.text?.toString().orEmpty()
        if (com.example.security.DiagnosticRedaction.clean(current) != current)
            return@withContext "Protected text; edit manually."
        if (operation == "cursor_start" || operation == "cursor_end" || operation == "select_all") {
            val start = if (operation == "cursor_end") current.length else 0
            val end = if (operation == "cursor_start") 0 else current.length
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
            }
            return@withContext if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs) &&
                focused.refresh() && focused.textSelectionStart == start && focused.textSelectionEnd == end) {
                "Selection updated ($operation)."
            } else {
                "Unable to update cursor selection."
            }
        }
        val updated = com.example.ai.AutomationWorkflowCompiler.transformText(operation, current, argument)
            ?: return@withContext "Unsupported text edit or invalid argument."
        if (updated.length > 4000 || com.example.security.DiagnosticRedaction.clean(updated) != updated ||
            !available() || rootInActiveWindow?.packageName?.toString() != targetPackage)
            return@withContext "Text edit blocked by safety policy."
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        if (!focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Unable to update text."
        else if (focused.refresh() && focused.text?.toString() == updated &&
            rootInActiveWindow?.packageName?.toString() == targetPackage) "Text updated and verified."
        else "Text updated; readback unverified."
    }

    suspend fun typeTextIntoFocusedField(text: String): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        if (text.length > 4000) return@withContext "Invalid text length."
        runCatching {
            val root = rootInActiveWindow ?: return@withContext "No active window found."
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return@withContext "No focused editable text field found."
            if (focused.isPassword || !focused.isEditable || !focused.isEnabled || !focused.isVisibleToUser)
                return@withContext "Protected or non-editable field."
            val hint = if (Build.VERSION.SDK_INT >= 26) focused.hintText?.toString().orEmpty() else ""
            val desc = focused.contentDescription?.toString().orEmpty()
            val protectedLabel = Regex("""(?i)\b(?:password|passcode|pin|otp|cvv|card|upi|verification|security code|payment|amount|bank|account|transfer|beneficiary|recipient)\b|పాస్‌వర్డ్|ఓటీపీ|పిన్|డబ్బు|చెల్లింపు""")
            if (protectedLabel.containsMatchIn("$hint $desc") || com.example.security.DiagnosticRedaction.clean(text) != text)
                return@withContext "Protected field or input; enter manually."
            val targetPackage = root.packageName?.toString() ?: return@withContext "No active app."
            if (!available() || rootInActiveWindow?.packageName?.toString() != targetPackage)
                return@withContext "Active app changed; action blocked."
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            if (!focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Unable to type."
            else if (focused.refresh() && focused.text?.toString() == text &&
                rootInActiveWindow?.packageName?.toString() == targetPackage) "Typed text; field value verified."
            else "Typed text; outcome unverified."
        }.getOrElse { "Accessibility window busy: ${it.message ?: "retry"}" }
    }

    /** Exact and unique editable target in the approved package. */
    internal suspend fun typeTextIntoLabeledField(label: String, targetPackage: String, text: String): String =
        withContext(Dispatchers.Main) {
            val q = label.trim()
            if (!available() || q.length !in 1..120 || targetPackage.isBlank() || text.length !in 1..4000)
                return@withContext "Invalid or unauthorized labeled input."
            val protectedLabel = Regex("""(?i)\b(?:password|passcode|pin|otp|cvv|card|upi|verification|security code|payment|amount|bank|account|transfer|beneficiary|recipient)\b|పాస్‌వర్డ్|ఓటీపీ|పిన్|డబ్బు|చెల్లింపు""")
            if (protectedLabel.containsMatchIn(q) || com.example.security.DiagnosticRedaction.clean(text) != text)
                return@withContext "Protected field or input; enter manually."
            runCatching {
                val root = rootInActiveWindow ?: return@withContext "No active window."
                if (root.packageName?.toString() != targetPackage) return@withContext "Approved app is not active."
                val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
                pending.add(root)
                val matches = mutableListOf<AccessibilityNodeInfo>()
                var visited = 0
                while (pending.isNotEmpty() && visited++ < 1200) {
                    val node = pending.removeLast()
                    val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
                    val desc = node.contentDescription?.toString().orEmpty()
                    if (node.isEditable && node.isEnabled && node.isVisibleToUser && !node.isPassword &&
                        !protectedLabel.containsMatchIn("$hint $desc") &&
                        (hint.equals(q, true) || desc.equals(q, true))) matches.add(node)
                    if (matches.size > 1) return@withContext "Multiple matching fields; specify a unique field."
                    if (node.childCount > 200 || pending.size + visited + node.childCount > 1200)
                        return@withContext "Window too complex; use manual input."
                    for (i in 0 until node.childCount) node.getChild(i)?.let { pending.add(it) }
                }
                if (pending.isNotEmpty()) return@withContext "Window too complex; use manual input."
                val field = matches.singleOrNull() ?: return@withContext "No unique editable field matched."
                if (!available() || rootInActiveWindow?.packageName?.toString() != targetPackage)
                    return@withContext "Active app changed; action blocked."
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
                if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Unable to type."
                else if (field.refresh() && field.text?.toString() == text &&
                    rootInActiveWindow?.packageName?.toString() == targetPackage) "Typed text; field value verified."
                else "Typed text; outcome unverified."
            }.getOrElse { "Unable to type into labeled field." }
        }

    private fun findBounded(root: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 1200) {
            val node = pending.removeLast()
            val matched = runCatching { matches(node) }.getOrDefault(false)
            if (matched) return node
            val childCount = runCatching { node.childCount }.getOrDefault(0)
            for (i in minOf(childCount, 200) - 1 downTo 0) {
                if (pending.size + visited >= 1200) break
                runCatching { node.getChild(i) }.getOrNull()?.let { pending.add(it) }
            }
        }
        return null
    }

    /** ELITE CAM scroll distances: small (gentle line-by-line), medium (half screen), large (full page). */
    suspend fun scrollScreen(direction: String, distance: String = "small",
        authorized: () -> Boolean = { true }): String = withContext(Dispatchers.Main) {
        if (!authorized()) return@withContext "Device action authorization expired."
        val dir = direction.lowercase(java.util.Locale.ROOT)
        val size = distance.lowercase(java.util.Locale.ROOT)
        if (!available() || dir !in setOf("up", "down", "left", "right") ||
            size !in setOf("small", "medium", "large")) {
            return@withContext "Scroll unavailable or invalid direction or distance."
        }
        val m = resources.displayMetrics
        if (m.widthPixels <= 0 || m.heightPixels <= 0) return@withContext "Scroll unavailable: invalid display."
        val fraction = when (size) { "small" -> 0.18f; "large" -> 0.45f; else -> 0.28f }
        val delta = fraction * m.heightPixels
        val duration = if (size == "small") 600L else if (size == "large") 400L else 550L
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        when (dir) {
            "up" -> {
                startX = m.widthPixels * 0.5f; startY = m.heightPixels * 0.42f
                endX = startX; endY = (startY + delta).coerceAtMost(m.heightPixels * 0.95f)
            }
            "down" -> {
                startX = m.widthPixels * 0.5f; startY = m.heightPixels * 0.58f
                endX = startX; endY = (startY - delta).coerceAtLeast(m.heightPixels * 0.05f)
            }
            "left" -> {
                startX = m.widthPixels * (0.5f + fraction / 2); startY = m.heightPixels * 0.5f
                endX = m.widthPixels * (0.5f - fraction / 2); endY = startY
            }
            else -> {
                startX = m.widthPixels * (0.5f - fraction / 2); startY = m.heightPixels * 0.5f
                endX = m.widthPixels * (0.5f + fraction / 2); endY = startY
            }
        }
        if (!authorized() || !available()) return@withContext "Device action authorization expired."
        val activePackage = rootInActiveWindow?.packageName?.toString()
            ?: return@withContext "Scroll unavailable: no active window."
        AgentHudBus.emitEvent(HudVisualEvent.SwipeTrail(startX, startY, endX, endY))
        val ok = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                if (!authorized() || !available() || rootInActiveWindow?.packageName?.toString() != activePackage) {
                    cont.resume(false)
                    return@suspendCancellableCoroutine
                }
                runCatching {
                    val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
                    val gesture = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
                        .build()
                    val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    }, null)
                    if (!dispatched && cont.isActive) cont.resume(false)
                }.onFailure {
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false
        if (ok) "Scrolled $dir ($size)." else "Scroll cancelled."
    }

    private data class ScreenElement(
        val label: String,
        val description: String,
        val className: String,
        val bounds: Rect,
        val clickable: Boolean,
        val editable: Boolean,
        val toggleable: Boolean,
        val viewId: String
    )

    @Volatile private var lastElements: List<ScreenElement> = emptyList()
    @Volatile private var lastElementsPackage: String = ""
    @Volatile private var lastElementsAtMs: Long = 0L

    private fun collectScreenElements(root: AccessibilityNodeInfo): List<ScreenElement> {
        val out = mutableListOf<ScreenElement>()
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < 1200 && out.size < 120) {
            val node = pending.removeLast()
            runCatching {
                val label = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val cls = node.className?.toString().orEmpty()
                if ((label.isNotBlank() || desc.isNotBlank()) && node.isVisibleToUser && !node.isPassword) {
                    val rect = Rect().also { node.getBoundsInScreen(it) }
                    if (!rect.isEmpty) {
                        out.add(ScreenElement(
                            label = label.ifBlank { desc },
                            description = desc,
                            className = cls,
                            bounds = rect,
                            clickable = node.isClickable,
                            editable = node.isEditable,
                            toggleable = node.isCheckable,
                            viewId = node.viewIdResourceName.orEmpty().take(120)
                        ))
                    }
                }
                val childCount = node.childCount
                for (i in minOf(childCount, 200) - 1 downTo 0) {
                    if (pending.size + visited >= 1200) break
                    node.getChild(i)?.let { pending.add(it) }
                }
            }
        }
        return out
    }

    /** ELITE CAM inspect_screen: foreground app, screen title and accessible element list. */
    suspend fun inspectScreen(): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Screen context unavailable: Accessibility Service is not active."
        val root = rootInActiveWindow ?: return@withContext "Screen context unavailable: Screen is blank or inaccessible."
        val pkg = root.packageName?.toString().orEmpty()
        val elements = collectScreenElements(root)
        lastElements = elements
        lastElementsPackage = pkg
        lastElementsAtMs = android.os.SystemClock.elapsedRealtime()
        val title = elements.firstOrNull { it.label.isNotBlank() && it.className.contains("TextView", true) }?.label.orEmpty()
        val body = if (elements.isEmpty()) {
            "Screen context unavailable: Screen is blank or inaccessible."
        } else {
            elements.take(60).mapIndexed { i, e ->
                val flags = buildList {
                    if (e.clickable) add("clickable")
                    if (e.editable) add("editable")
                    if (e.toggleable) add("toggle")
                }
                val desc = if (e.description.isNotBlank() && e.description != e.label) " desc=\"${e.description.take(60)}\"" else ""
                val flagText = if (flags.isEmpty()) "" else " [${flags.joinToString(",")}]"
                val id = e.viewId.substringAfterLast("/").take(60)
                val mark = if (id.isBlank()) "" else " id=$id"
                "${i + 1}. \"${e.label.take(80)}\"$desc$flagText$mark"
            }.joinToString("; ")
        }
        "Screen inspected successfully. App: ${pkg.ifBlank { "(unknown)" }}. Screen title: ${title.ifBlank { "(unknown)" }}. Visible elements: $body"
    }

    private fun nodeMatching(root: AccessibilityNodeInfo, required: List<String>, excluded: List<String>): AccessibilityNodeInfo? =
        findBounded(root) { n ->
            if (!n.isVisibleToUser || !n.isEnabled || n.isPassword) false else {
                val label = (n.text?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty())
                    .lowercase(java.util.Locale.ROOT)
                required.any { label.contains(it) } && excluded.none { label.contains(it) }
            }
        }

    private suspend fun clickFirstMatching(pkg: String, required: List<String>, excluded: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != pkg) return false
        val node = nodeMatching(root, required, excluded) ?: return false
        if (!foregroundPackageMatches(pkg)) return false
        return clickVisibleNode(node)
    }

    private fun youtubePackage(): String? =
        listOf("com.google.android.youtube", "app.revanced.android.youtube").firstOrNull { pkg ->
            runCatching { rootInActiveWindow?.packageName?.toString() == pkg }.getOrDefault(false)
        }

    /** ELITE CAM youtube_accessibility_action: skip_ad, like, subscribe, open_channel, fullscreen, click_first. */
    suspend fun youtubeAccessibilityAction(action: String): String = withContext(Dispatchers.Main) {
        val pkg = youtubePackage() ?: return@withContext "Open YouTube first."
        when (action.trim().lowercase(java.util.Locale.ROOT)) {
            "subscribe" -> youtubeSubscribe()
            "fullscreen" -> youtubeFullscreen()
            "click_first" -> youtubeFirstResult()
            "skip_ad" -> if (clickFirstMatching(pkg, listOf("skip ad", "skip ads", "skip"), emptyList()))
                "Skipped the ad." else "Could not find a Skip Ad control."
            "like" -> {
                val root = rootInActiveWindow
                val alreadyLiked = root != null && nodeMatching(root, listOf("unlike"), emptyList()) != null
                if (alreadyLiked) "Video is already liked."
                else if (clickFirstMatching(pkg, listOf("like"), listOf("dislike"))) "Liked this video."
                else "Could not find the Like control."
            }
            "open_channel" -> {
                val root = rootInActiveWindow
                val channel = root?.let { r ->
                    findBounded(r) { n ->
                        n.isVisibleToUser && n.isClickable && !n.isPassword &&
                            (n.text?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty())
                                .contains("channel", true)
                    }
                }
                if (channel != null && foregroundPackageMatches(pkg) && clickVisibleNode(channel)) "Opened the channel."
                else if (clickFirstMatching(pkg, listOf("subscribe"), emptyList())) "Opened the channel."
                else "Could not find a channel control."
            }
            else -> "Unknown YouTube action: $action"
        }
    }

    /** ELITE CAM click_ui_element: current element_id, exact label, or normalized visual coordinates. */
    suspend fun clickUiElement(
        targetName: String,
        elementId: Int?,
        isToggle: Boolean,
        x: Int?,
        y: Int?,
        description: String
    ): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        val pkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (elementId != null) {
            val fresh = pkg == lastElementsPackage &&
                android.os.SystemClock.elapsedRealtime() - lastElementsAtMs in 0L..30_000L
            val element = if (fresh) lastElements.getOrNull(elementId - 1) else null
            if (element == null) return@withContext "Element $elementId is stale; inspect the screen again."
            if (targetName.isNotBlank() &&
                !element.label.contains(targetName, true) &&
                !element.description.contains(targetName, true))
                return@withContext "Element $elementId does not match '$targetName'; inspect again."
            if (!foregroundPackageMatches(pkg)) return@withContext "Active app changed; action blocked."
            val tapped = performVisualTap(
                element.bounds.exactCenterX(), element.bounds.exactCenterY(),
                "Tapping '${element.label}'", element.bounds)
            return@withContext if (tapped) "Tapped '${element.label}' (element $elementId)."
            else "Tap cancelled or blocked."
        }
        if (x != null && y != null) {
            return@withContext tapNormalizedCoordinates(x, y, targetName.ifBlank { description })
        }
        if (targetName.isBlank()) return@withContext "Target empty."
        clickNodeByText(targetName)
    }

    /** ELITE CAM type_text: named input or focused field, with optional submit. */
    suspend fun typeTextElite(
        text: String,
        targetInputName: String,
        submit: Boolean,
        x: Int?,
        y: Int?
    ): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        if (text.isBlank() || text.length > 4000) return@withContext "Invalid text length."
        if (x != null && y != null) {
            val focus = tapNormalizedCoordinates(x, y, "Focus input")
            if (focus.startsWith("Tap cancelled")) return@withContext focus
            delay(180L)
        }
        val typed = if (targetInputName.isNotBlank()) {
            val root = rootInActiveWindow ?: return@withContext "No active window."
            val target = findBounded(root) { n ->
                if (!n.isVisibleToUser || !n.isEditable || !n.isEnabled || n.isPassword) false else {
                    val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString().orEmpty() else ""
                    hint.equals(targetInputName, true) ||
                        n.contentDescription?.toString().orEmpty().equals(targetInputName, true) ||
                        n.text?.toString().orEmpty().equals(targetInputName, true)
                }
            } ?: return@withContext "No matching input field found."
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (!target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Unable to type."
            else if (target.refresh() && target.text?.toString() == text) "Typed text; field value verified."
            else "Typed text; outcome unverified."
        } else typeTextIntoFocusedField(text)
        if (submit && typed == "Typed text; field value verified.") {
            val root = rootInActiveWindow
            val submitLabels = setOf("search", "send", "go", "submit", "generate", "next", "done", "enter")
            val submitNode = root?.let { r ->
                findBounded(r) { n ->
                    n.isVisibleToUser && n.isClickable && !n.isPassword &&
                        (n.text?.toString().orEmpty().lowercase(java.util.Locale.ROOT) in submitLabels ||
                            n.contentDescription?.toString().orEmpty().lowercase(java.util.Locale.ROOT) in submitLabels)
                }
            }
            if (submitNode != null) submitNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            else if (Build.VERSION.SDK_INT >= 30)
                root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        typed
    }

    /** Send at most once after spoken approval, only in the bound WhatsApp chat. */
    internal suspend fun sendApprovedWhatsAppDraft(pkg: String,recipientLabel: String,number: String,message: String): Boolean =
        withContext(Dispatchers.Main) {
            if (pkg !in setOf("com.whatsapp","com.whatsapp.w4b") || number.isBlank() ||
                recipientLabel.isBlank() || message.isBlank() || message.length > 500) return@withContext false
            fun digits(value: String): String = value.filter { it in '0'..'9' }
            fun targetMatches(value: String): Boolean {
                if (value.isBlank()) return false
                val phoneLike = value.all { it.isDigit() || it in "+ ()-" }
                return if (phoneLike) {
                    val actual = digits(value)
                    actual == number || (number.length==12 && number.startsWith("91") && actual==number.drop(2))
                } else recipientLabel.equals(value.trim(),true)
            }
            withTimeoutOrNull(7_000L) {
                while (available()) {
                    val root = rootInActiveWindow
                    if (root != null && root.packageName?.toString() == pkg) {
                        val headers = listOf("conversation_contact_name","conversation_contact","conversation_contact_name_text")
                            .flatMap { root.findAccessibilityNodeInfosByViewId(pkg+":id/"+it).orEmpty() }
                        val matchedHeader = headers.any { node ->
                            node.isVisibleToUser && targetMatches(node.text?.toString().orEmpty())
                        }
                        val entry = root.findAccessibilityNodeInfosByViewId(pkg+":id/entry").orEmpty()
                            .filter { it.isVisibleToUser && it.isEditable && !it.isPassword }.singleOrNull()
                        val buttons = listOf("send","send_btn")
                            .flatMap { root.findAccessibilityNodeInfosByViewId(pkg+":id/"+it).orEmpty() }
                            .filter { it.isVisibleToUser && it.isEnabled && it.isClickable && !it.isPassword &&
                                !it.contentDescription?.toString().orEmpty().contains("voice",true) &&
                                !it.contentDescription?.toString().orEmpty().contains("microphone",true) }
                            .distinct()
                        if (matchedHeader && entry?.text?.toString()==message && buttons.size==1 &&
                            available() && rootInActiveWindow?.packageName?.toString()==pkg) {
                            // Never retry a dispatched send, even if the UI does not update.
                            return@withTimeoutOrNull buttons.single().performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                    }
                    delay(150L)
                }
                false
            } == true
        }

    private fun clickVisibleNode(node: AccessibilityNodeInfo): Boolean {
        var candidate: AccessibilityNodeInfo? = node
        repeat(6) {
            val n = candidate ?: return false
            if (n.isVisibleToUser && n.isEnabled && n.isClickable && !n.isPassword)
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            candidate = n.parent
        }
        return false
    }

    internal suspend fun youtubeSubscribe(): String = withContext(Dispatchers.Main) {
        val pkg = youtubePackage() ?: return@withContext "Open the YouTube channel first."
        val nodes = rootInActiveWindow?.findAccessibilityNodeInfosByViewId(pkg+":id/subscribe_button").orEmpty()
            .filter { it.isVisibleToUser && it.isEnabled }
        if (nodes.any { (it.text?.toString().orEmpty()+" "+it.contentDescription?.toString().orEmpty()).contains("subscribed",true) })
            return@withContext "Already subscribed to this channel."
        val node = nodes.singleOrNull()
        if (node!=null && foregroundPackageMatches(pkg)) {
            return@withContext if(clickVisibleNode(node)) "Subscribing to this channel; state not verified." else "Could not subscribe."
        }
        clickNodeByText("Subscribe",pkg)
    }

    private fun youtubeResultNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val pkg = root.packageName?.toString() ?: return emptyList()
        if (pkg !in setOf("com.google.android.youtube", "app.revanced.android.youtube")) return emptyList()
        // Original ELITE CAM uses these renderer IDs in its first-result path.
        val ids = listOf("thumbnail","video_thumbnail","video_info","video_title","title","compact_renderer","compact_video_renderer","video_with_context_renderer")
        for(id in ids) {
            val found = root.findAccessibilityNodeInfosByViewId(pkg+":id/"+id).orEmpty().filter { node ->
                if (!node.isVisibleToUser || !node.isEnabled) false else {
                    val label = (node.text?.toString().orEmpty()+" "+node.contentDescription?.toString().orEmpty()+
                        " "+node.parent?.contentDescription?.toString().orEmpty()).lowercase(java.util.Locale.ROOT)
                    !label.contains("sponsored") && !label.contains("advertisement") && !label.startsWith("ad ")
                }
            }
            if(found.isNotEmpty()) return found.sortedBy { n -> Rect().also { n.getBoundsInScreen(it) }.top }
        }
        return emptyList()
    }
    internal suspend fun youtubeFirstResult(): String = withContext(Dispatchers.Main) {
        val pkg = youtubePackage() ?: return@withContext "Open YouTube search results first."
        val root = rootInActiveWindow
        if (root == null) return@withContext "Open YouTube search results first."
        if (root.findAccessibilityNodeInfosByViewId(pkg+":id/search_edit_text").orEmpty().none { it.isVisibleToUser })
            return@withContext "Open YouTube search results first."
        val first = youtubeResultNodes(root).firstOrNull()
            ?: return@withContext "Could not find a YouTube video result."
        if (foregroundPackageMatches(pkg) && clickVisibleNode(first)) "First YouTube video requested; playback not verified."
        else "Could not open first video."
    }

    internal suspend fun selectYouTubeSearchResult(query: String): String = withContext(Dispatchers.Main) {
        val wanted = query.trim()
        if (wanted.isBlank()) return@withContext "Invalid YouTube search."
        val pkg = youtubePackage() ?: return@withContext "Open YouTube search results first."
        fun canonical(value: String): String = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
            .replace(Regex("[\\u200C\\u200D]"), "").trim().replace(Regex("\\s+"), " ")
            .lowercase(java.util.Locale.ROOT)
        val expected = canonical(wanted)
        val clicked = withTimeoutOrNull(8_000L) {
            while (available()) {
                val root = rootInActiveWindow
                if (root != null && root.packageName?.toString() == pkg) {
                    val fields = listOf("search_edit_text", "search_query", "search_box").flatMap { id ->
                        root.findAccessibilityNodeInfosByViewId(pkg + ":id/" + id).orEmpty()
                    }
                    if (fields.any { it.isVisibleToUser && canonical(it.text?.toString().orEmpty()) == expected }) {
                        val first = youtubeResultNodes(root).firstOrNull()
                        if (first != null && foregroundPackageMatches(pkg)) {
                            // Dispatch at most one click for the confirmed search query.
                            return@withTimeoutOrNull clickVisibleNode(first)
                        }
                    }
                }
                delay(180L)
            }
            false
        } == true
        if(clicked) "YouTube playback requested for $wanted; player state not verified."
        else "YouTube search opened for $wanted; select the intended video."
    }

    private fun whatsappHeaderMatches(root: AccessibilityNodeInfo,pkg: String,label: String,number: String): Boolean {
        val ids = listOf("conversation_contact_name","conversation_contact","conversation_contact_name_text")
        return ids.flatMap { root.findAccessibilityNodeInfosByViewId(pkg+":id/"+it).orEmpty() }.any { node ->
            val value = node.text?.toString().orEmpty().trim()
            val digits = value.filter { it in '0'..'9' }
            node.isVisibleToUser && value.isNotBlank() &&
                (if (value.all { it.isDigit() || it in "+ ()-" })
                    digits==number || (number.length==12 && number.startsWith("91") && digits==number.drop(2))
                else label.isNotBlank() && value.equals(label,true))
        }
    }

    internal suspend fun waitForWhatsAppChat(pkg: String,label: String,number: String): Boolean = withContext(Dispatchers.Main) {
        if (pkg !in setOf("com.whatsapp","com.whatsapp.w4b")) return@withContext false
        withTimeoutOrNull(5_000L) {
            while (available()) {
                val root = rootInActiveWindow
                if (root != null && root.packageName?.toString()==pkg && whatsappHeaderMatches(root,pkg,label,number)) return@withTimeoutOrNull true
                delay(150L)
            }
            false
        } == true
    }

    internal suspend fun requestWhatsAppCall(pkg: String,label: String,number: String,video: Boolean): Boolean = withContext(Dispatchers.Main) {
        if (!waitForWhatsAppChat(pkg,label,number)) return@withContext false
        val root = rootInActiveWindow ?: return@withContext false
        if (root.packageName?.toString()!=pkg || !whatsappHeaderMatches(root,pkg,label,number)) return@withContext false
        val labels = if(video) setOf("video call") else setOf("voice call","audio call","call")
        val ids = if(video) listOf("video_call_btn","video_call") else listOf("voice_call_btn","voice_call","call_btn")
        val direct = ids.flatMap { root.findAccessibilityNodeInfosByViewId(pkg+":id/"+it).orEmpty() }
            .filter { it.isVisibleToUser && it.isEnabled }.distinct()
        val node = if(direct.size==1) direct.single() else findBounded(root) { n ->
            n.isVisibleToUser && n.isEnabled && n.contentDescription?.toString()?.lowercase(java.util.Locale.ROOT) in labels
        }
        if (node==null || !foregroundPackageMatches(pkg)) return@withContext false
        clickVisibleNode(node)
    }

    internal suspend fun openSelectedWhatsAppDelete(mode: String): String = withContext(Dispatchers.Main) {
        val root = rootInActiveWindow ?: return@withContext "Open a WhatsApp chat first."
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg !in setOf("com.whatsapp","com.whatsapp.w4b") || !foregroundPackageMatches(pkg))
            return@withContext "Open a WhatsApp chat first."
        // Use WhatsApp's own selected-message delete menu. Do not long-press
        // an arbitrary visible bubble, or confirm an unknown destructive target.
        val button = root.findAccessibilityNodeInfosByViewId(pkg+":id/menuitem_delete").orEmpty()
            .filter { it.isVisibleToUser && it.isEnabled }.singleOrNull()
        if (button==null) return@withContext "Select the message in WhatsApp, then choose $mode."
        if (!foregroundPackageMatches(pkg) || !clickVisibleNode(button)) return@withContext "Could not open WhatsApp delete options."
        "WhatsApp delete options opened. Choose $mode."
    }

    internal suspend fun youtubeFullscreen(): String = withContext(Dispatchers.Main) {
        val pkg = youtubePackage() ?: return@withContext "Open a YouTube video first."
        val button = rootInActiveWindow?.findAccessibilityNodeInfosByViewId(pkg+":id/fullscreen_button").orEmpty()
            .filter { it.isVisibleToUser && it.isEnabled && it.isClickable }.singleOrNull()
        if (button != null && foregroundPackageMatches(pkg)) {
            return@withContext if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                "YouTube fullscreen requested; player state not verified." else "Could not switch fullscreen."
        }
        val labels = listOf("Full screen","Enter full screen","Fullscreen","ఫుల్ స్క్రీన్")
        for (label in labels) {
            if (!foregroundPackageMatches(pkg)) return@withContext "YouTube is no longer active."
            val result = clickNodeByText(label,pkg)
            if (!result.startsWith("Could not find control")) return@withContext result
        }
        "Could not find YouTube fullscreen control."
    }

    suspend fun clickNodeByText(targetText: String, requiredPackage: String? = null): String = withContext(Dispatchers.Main) {
        if (!available()) return@withContext "Accessibility unavailable or device locked."
        val q = targetText.trim()
        if (q.isEmpty()) return@withContext "Target empty."
        runCatching {
            val root = rootInActiveWindow ?: return@withContext "No active window."
            if (requiredPackage != null && root.packageName?.toString()!=requiredPackage)
                return@withContext "Approved app is not active."
            val exact = mutableListOf<AccessibilityNodeInfo>()
            val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
            pending.add(root)
            var visited = 0
            while (pending.isNotEmpty() && visited++ < 1200) {
                val node = pending.removeLast()
                val isMatch = runCatching {
                    node.isVisibleToUser && !node.isPassword &&
                        (node.text?.toString()?.equals(q, true) == true ||
                            node.contentDescription?.toString()?.equals(q, true) == true)
                }.getOrDefault(false)
                if (isMatch) exact.add(node)
                if (exact.size > 1) break
                val childCount = runCatching { node.childCount }.getOrDefault(0)
                for (i in minOf(childCount, 200) - 1 downTo 0) {
                    if (pending.size + visited >= 1200) break
                    runCatching { node.getChild(i) }.getOrNull()?.let { pending.add(it) }
                }
            }
            if (pending.isNotEmpty() && exact.size < 2) return@withContext "Window too complex; be more specific."
            if (exact.size > 1) return@withContext "Multiple matching controls; specify a unique target."
            val memoryKey = "${root.packageName}|$q"
            val matched = exact.singleOrNull() ?: run {
                actionMemory.remove(memoryKey)
                return@withContext "Could not find control '$q'."
            }
            val actualId = matched.viewIdResourceName.orEmpty()
            if (actionMemory[memoryKey] != actualId) actionMemory.remove(memoryKey)
            val rect = Rect()
            runCatching { matched.getBoundsInScreen(rect) }
            var node: AccessibilityNodeInfo? = matched
            var depth = 0
            while (node != null && !node.isClickable && depth++ < 64) {
                node = runCatching { node.parent }.getOrNull()
            }
            val target = node
            if (!available() || (requiredPackage != null && rootInActiveWindow?.packageName?.toString()!=requiredPackage))
                return@withContext "Action authorization expired."
            if (target != null && target.isClickable && target.isEnabled && target.isVisibleToUser && !target.isPassword) {
                // Prefer semantic node dispatch. Never retry a possibly dispatched gesture.
                if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    if (actualId.isNotBlank()) {
                        if (actionMemory.size >= 64) actionMemory.remove(actionMemory.keys.first())
                        actionMemory[memoryKey] = actualId
                    }
                    "Clicked '$q'."
                }
                else "Could not click '$q'."
            } else if (!rect.isEmpty && matched.isEnabled && !matched.isPassword) {
                val tapped = performVisualTap(rect.exactCenterX(), rect.exactCenterY(), "Tapping '$q'", rect)
                if (tapped) "Tapped '$q'." else "Tap cancelled or blocked."
            } else "Could not click '$q'."
        }.getOrElse { "Control tap interrupted: ${it.message ?: "retry"}" }
    }

    fun performDeviceNavigation(action: String, authorized: () -> Boolean = { true }): String {
        if (!authorized()) return "Device action authorization expired."
        if (!available()) return "Accessibility unavailable or device locked."
        val code = when (action.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "split_screen" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            "lock_screen" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return "Lock screen requires Android 9+."
            else -> return "Unknown action: $action"
        }
        if (Build.VERSION.SDK_INT >= 30 && runCatching { systemActions.none { it.id == code } }.getOrDefault(true))
            return "Navigation unavailable on this device."
        if (!authorized() || !available()) return "Device action authorization expired."
        return if (runCatching { performGlobalAction(code) }.getOrDefault(false))
            "Navigation requested: $action; resulting screen not verified." else "Failed $action."
    }

    suspend fun captureScreenBase64Jpeg(): String? = withContext(Dispatchers.Main) {
        if (!available() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext null
        withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine<String?> { cont ->
                runCatching {
                    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            var hw: Bitmap? = null
                            var sw: Bitmap? = null
                            try {
                                val buffer = screenshot.hardwareBuffer
                                hw = try {
                                    if (cont.isActive) Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace) else null
                                } finally {
                                    runCatching { buffer.close() }
                                }
                                if (hw != null) {
                                    sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                                    val b64 = if (sw != null) VisionHelper.bitmapToBase64Jpeg(sw) else null
                                    if (cont.isActive) cont.resume(b64)
                                } else if (cont.isActive) {
                                    cont.resume(null)
                                }
                            } catch (_: Exception) {
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                runCatching { hw?.recycle() }
                                runCatching { sw?.recycle() }
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        // One abort per physical press; do not consume or remap the owner's volume key.
        if (event?.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0) {
            com.example.ai.AutomationWorkflowCompiler.triggerHumanTakeover("Volume-down abort")
            AgentHudBus.triggerHardwareAbort()
        }
        // IDs 136-140: Zero-conflict foreground hardware shortcut observer.
        // Never steals MicLease, collides with active TTS/Live/lock-continuity, or hijacks calls/media.
        if (event != null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val isCtrlShiftJ = event.keyCode == KeyEvent.KEYCODE_J && event.isCtrlPressed && event.isShiftPressed
            val isHeadsetHook = event.keyCode == KeyEvent.KEYCODE_HEADSETHOOK
            val isControllerStart = event.keyCode == KeyEvent.KEYCODE_BUTTON_START
            if (isCtrlShiftJ || isHeadsetHook || isControllerStart) {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                val audio = runCatching { getSystemService(android.media.AudioManager::class.java) }.getOrNull()
                val canTrigger = com.example.ai.AutomationWorkflowCompiler.HardwareShortcutPolicy.canTriggerShortcut(
                    serviceAvailable = available(),
                    appInForeground = AgentHudBus.isAppInForeground.value,
                    mainMicBusy = AgentHudBus.isMainMicBusy.value,
                    micLeaseBusy = com.example.voice.VoiceMic.lease.isBusy(),
                    ttsBusy = AgentHudBus.isTtsBusy.value,
                    wakeAcousticBlocked = AgentHudBus.wakeAcousticBlocked(),
                    backgroundLiveActive = com.example.omega.OnlineBackgroundVoiceService.serviceLiveState.value != null,
                    lockContinuityArmed = com.example.voice.VoiceLockContinuity.isArmed(),
                    isHeadsetButton = isHeadsetHook,
                    audioModeNormal = audio?.mode == android.media.AudioManager.MODE_NORMAL,
                    musicActive = audio?.isMusicActive == true,
                    lastTriggeredMs = com.example.ai.AutomationWorkflowCompiler.lastShortcutTimestampMs(),
                    nowMs = nowMs
                )
                if (canTrigger) {
                    com.example.ai.AutomationWorkflowCompiler.markShortcutTriggered(nowMs)
                    AgentHudBus.emitWakeTrigger("", nowMs)
                }
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        stopFeed()
        actionMemory.clear()
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        runCatching { serviceScope.cancel() }
        AgentHudBus.updateState(AgentHudState.Hidden)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopFeed()
        actionMemory.clear()
        if (instance === this) {
            instance = null
            _isConnected.value = false
        }
        runCatching { serviceScope.cancel() }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            lastElements = emptyList()
            lastElementsAtMs = 0L
        }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val expected = feedPackage
            if (expected != null && !feedAllowed(expected)) stopFeed()
        }
    }
    override fun onInterrupt() {
        stopFeed()
        AgentHudBus.updateState(AgentHudState.Hidden)
    }

    companion object {
        @Volatile
        var instance: PanduAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
