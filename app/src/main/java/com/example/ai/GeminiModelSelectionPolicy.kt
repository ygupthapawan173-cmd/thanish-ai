package com.example.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.json.JSONArray

/** Prefer the current key's actual discovered chat models. Do not inject unlisted IDs
 * into a successful discovery result. Use documented current defaults only without discovery. */
internal object GeminiModelSelectionPolicy {
    val VERIFIED_FALLBACK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-26b-a4b-it")

    data class Limits(val rpm: Int, val tpm: Int, val rpd: Int)
    val requestedFreeOrder = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite",
        "gemma-4-31b-it", "gemma-4-26b-a4b-it", "gemini-4-hydrogen", "gemini-3.8-flash",
        "gemini-3.6-flash", "gemini-3-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite")
    val requestedLiveOrder = listOf("gemini-3.8-live", "gemini-3-flash-live",
        "gemini-2.5-flash-native-audio-dialog", "gemini-3.8-live-extended-thinking")
    val requestedTranscriptionOrder = listOf("gemini-3.5-transcribe-live")
    fun transcriptionQueue(discovered: List<String>) = queue(requestedTranscriptionOrder, discovered)
    val requestedTtsOrder = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts",
        "gemini-3.1-flash-tts", "gemini-2.5-flash-tts")
    val freeSearchOrder = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite")
    val requestedSearchOrder = requestedFreeOrder.filter { it.startsWith("gemini-") }
    // Conservative shared local ceiling, not a promise of account entitlement.
    const val SEARCH_DAILY_LIMIT = 500
    private val aliases = mapOf("gemma-4-31b" to "gemma-4-31b-it", "gemma-4-26b" to "gemma-4-26b-a4b-it",
        "gemma-4-26b-it" to "gemma-4-26b-a4b-it",
        "gemini-2.5-flash-native-audio-preview-12-2025" to "gemini-2.5-flash-native-audio-dialog",
        "gemini-2.5-flash-preview-tts" to "gemini-2.5-flash-tts",
        "gemini-3-flash-preview" to "gemini-3-flash",
        "gemini-3.1-flash-live-preview" to "gemini-3-flash-live",
        "gemini-3.1-flash-tts-preview" to "gemini-3.1-flash-tts")
    fun canonical(id: String): String {
        val clean = id.trim().removePrefix("models/")
        return aliases[clean] ?: clean
    }
    fun isFreeTextModel(id: String) = canonical(id) in requestedFreeOrder
    fun isZeroQuota(id: String): Boolean {
        val clean = canonical(id).lowercase(java.util.Locale.ROOT)
        return clean in setOf("gemini-4-neon", "gemini-4-carbon", "gemini-4-argon", "gemini-3.1-pro",
            "gemini-2.5-pro", "gemini-2.5-pro-tts", "gemini-2-flash", "gemini-2-flash-lite",
            "genie-4", "gemini-omni-1.1-flash", "gemini-omni-1.2-flash", "lyria-3-pro", "lyria-3-clip",
            "deep-research-pro-preview", "computer-use-preview") || clean.contains("nano-banana") ||
            listOf("gemini-4-neon-", "gemini-4-carbon-", "gemini-4-argon-", "gemini-2.5-pro-",
                "gemini-3.1-pro-", "gemini-2-flash-", "genie-4-", "lyria-3", "deep-research", "computer-use")
                .any { clean.startsWith(it) }
    }
    private fun queue(order: List<String>, discovered: List<String>): List<String> {
        val available = discovered.map { it.trim().removePrefix("models/") }.toSet()
        return order.mapNotNull { target ->
            val documented = when (target) {
                "gemini-3-flash" -> "gemini-3-flash-preview"
                "gemini-3-flash-live" -> "gemini-3.1-flash-live-preview"
                "gemini-3.1-flash-tts" -> "gemini-3.1-flash-tts-preview"
                else -> target
            }
            when {
                documented in available -> documented
                target in available -> target
                else -> available.sorted().firstOrNull { canonical(it) == target }
            }
        }
    }
    fun orderedFreeQueue(discovered: List<String>) = queue(requestedFreeOrder, discovered)
    fun freeQueue(discovered: List<String>) = orderedFreeQueue(discovered)
    fun prioritize(discovered: List<String>, preferred: String): List<String> {
        val chosen = discovered.firstOrNull { canonical(it) == canonical(preferred) } ?: return discovered
        return listOf(chosen) + discovered.filterNot { it == chosen }
    }
    fun liveQueue(discovered: List<String>, preferred: String = "") = prioritize(queue(requestedLiveOrder, discovered), preferred)

    /** Background single-shot voice prioritizes a discovered Flash Live alternative
     * when 3.8 realtime turns are unreliable. No undiscovered model is injected. */
    fun backgroundLiveQueue(discovered: List<String>, preferred: String): List<String> {
        val candidates = liveQueue(discovered, preferred)
        val requested = canonical(preferred)
        return if (requested.isBlank() || requested == "gemini-3.8-live")
            prioritize(candidates, "gemini-3-flash-live")
        else candidates
    }
    // Google redirects the legacy Flash endpoint to a newer model from December 1.
    // Do not treat a redirected endpoint as independent available quota or free grounding.
    fun runtimeEligible(id: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        canonical(id) != "gemini-2.5-flash" || nowMs < 1796083200000L
    fun runtimeTextQueue(discovered: List<String>, nowMs: Long = System.currentTimeMillis()) =
        orderedFreeQueue(discovered).filter { runtimeEligible(it, nowMs) }
    fun ttsQueue(discovered: List<String>) = queue(requestedTtsOrder, discovered)
    // Gemini 3+ grounding is billable; never infer authorization from discovery.
    fun searchQueue(discovered: List<String>, allowPaid: Boolean) =
        queue(if (allowPaid) requestedSearchOrder else freeSearchOrder, discovered)
    fun isSearchModel(id: String, allowPaid: Boolean = false) =
        canonical(id) in (if (allowPaid) requestedSearchOrder else freeSearchOrder)
    private fun limits(model: String): Limits? = when (canonical(model)) {
        "gemini-3.5-flash-lite", "gemini-3.1-flash-lite" -> Limits(15, 250_000, 500)
        "gemma-4-31b-it", "gemma-4-26b-a4b-it" -> Limits(30, 16_000, 14_400)
        "gemini-2.5-flash-lite" -> Limits(10, 250_000, 20)
        in requestedFreeOrder -> Limits(5, 250_000, 20)
        in requestedTtsOrder -> Limits(3, 10_000, 10)
        else -> null
    }
    // Ranking uses bounded task-specific transport observations, never invented accuracy.
    private data class Observation(val samples: Int = 0, val failures: Int = 0, val latencyMs: Double = 0.0)
    private val observations = mutableMapOf<Pair<KnowledgeDomain, String>, Observation>()
    private val _rankingDiagnostics = MutableStateFlow("No observed model ranking yet")
    val rankingDiagnostics = _rankingDiagnostics.asStateFlow()
    private var learningWriter: ((String) -> Unit)? = null
    private var learningAttached = false
    private var decisions = 0L

    @Synchronized
    fun attachLearning(load: () -> String, store: (String) -> Unit) {
        if (learningAttached) return
        learningAttached = true
        runCatching {
            val root = JSONObject(load().ifBlank { "{}" })
            for (domain in KnowledgeDomain.entries) {
                val group = root.optJSONObject(domain.name) ?: continue
                for (id in requestedFreeOrder) {
                    val row = group.optJSONObject(id) ?: continue
                    val count = row.optInt("samples").coerceIn(0, 32)
                    val latency = row.optDouble("latency", 0.0)
                    if (count > 0 && latency.isFinite()) observations[domain to id] = Observation(
                        count, row.optInt("failures").coerceIn(0, count), latency.coerceIn(0.0, 120_000.0))
                }
            }
        }
        learningWriter = store
    }

    private fun persistLearning() {
        val writer = learningWriter ?: return
        runCatching {
            val root = JSONObject()
            observations.forEach { (key, value) ->
                val group = root.optJSONObject(key.first.name) ?: JSONObject().also { root.put(key.first.name, it) }
                group.put(key.second, JSONObject().put("samples", value.samples).put("failures", value.failures).put("latency", value.latencyMs))
            }
            writer(root.toString())
        }
    }

    internal fun learningAdjustment(samples: Int, failures: Int, latencyMs: Double): Double {
        if (samples < 3) return 0.0
        // Bounded feedback; poor observed reliability rolls preference back below safer alternatives.
        if (failures.toDouble() / samples >= 0.5) return -24.0
        return (4.0 - 12.0 * failures / samples - (latencyMs / 2000.0).coerceAtMost(8.0)).coerceIn(-12.0, 4.0)
    }

    internal fun deepReviewEligible(plan: BrainTaskPlan, question: String, draft: String): Boolean =
        plan.intelligenceMode == com.example.data.IntelligenceMode.DEEP &&
            !plan.requiresWebSearch && plan.extractedUrl == null && plan.releaseAction == null &&
            plan.domain in setOf(KnowledgeDomain.MATHEMATICS, KnowledgeDomain.LOGICAL_THINKING,
                KnowledgeDomain.PROGRAMMING, KnowledgeDomain.SCIENTIFIC, KnowledgeDomain.PROBLEM_SOLVING) &&
            question.length in 3..2000 && draft.length in 3..4000 &&
            com.example.security.DiagnosticRedaction.clean(question) == question &&
            com.example.security.DiagnosticRedaction.clean(draft) == draft

    internal fun parseDeepReview(raw: String, original: String): String? {
        if (raw.length > 6000) return null
        return runCatching {
            val json = JSONObject(raw)
            when (json.optString("verdict")) {
                "agree" -> original
                "revise" -> json.optString("answer").trim().takeIf { it.length in 3..4000 &&
                    !it.contains("ACTION_V1|") && com.example.security.DiagnosticRedaction.clean(it) == it }
                else -> null
            }
        }.getOrNull()
    }

    internal fun quotaRankingPenalty(pressure: Double): Double {
        val bounded = if (pressure.isFinite()) pressure.coerceIn(0.0, 1.0) else 1.0
        return 16.0 * bounded + if (bounded >= 0.9) 24.0 * bounded else 0.0
    }

    @Synchronized
    fun rankForTask(plan: BrainTaskPlan, discovered: List<String>, publish: Boolean = true, allowExploration: Boolean = false): List<String> {
        val candidates = runtimeTextQueue(discovered)
        val reasoning = plan.intelligenceMode == com.example.data.IntelligenceMode.DEEP ||
            plan.domain in setOf(KnowledgeDomain.PROGRAMMING, KnowledgeDomain.MATHEMATICS, KnowledgeDomain.LOGICAL_THINKING, KnowledgeDomain.PROBLEM_SOLVING)
        val knowledge = !reasoning && plan.intelligenceMode != com.example.data.IntelligenceMode.FAST &&
            plan.domain in setOf(KnowledgeDomain.SCIENTIFIC, KnowledgeDomain.HISTORY, KnowledgeDomain.INDIAN_HISTORY_MYTHOLOGY)
        val order = when {
            reasoning -> listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-26b-a4b-it", "gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3-flash")
            knowledge -> listOf("gemma-4-26b-a4b-it", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemma-4-31b-it")
            else -> listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
        } + requestedFreeOrder
        val scored = candidates.map { id ->
            val canonicalId = canonical(id)
            val o = observations[plan.domain to canonicalId]
            val base = 100.0 - order.indexOf(canonicalId).coerceAtLeast(0) * 4.0
            val adjustment = o?.let { learningAdjustment(it.samples, it.failures, it.latencyMs) } ?: 0.0
            val pressure = requestBudget.quotaPressure(id)
            // Quota saturation is a stronger signal than a static model preference.
            // Reservation/actual provider checks still happen at execution.
            Triple(id, base + adjustment - quotaRankingPenalty(pressure), o)
        }.sortedByDescending { it.second }
        // At most one in twenty ordinary text turns explores a nearby compatible candidate.
        // No additional request, no exploration for deep reasoning, vision, tools or speech.
        val explore = if (publish && allowExploration && !reasoning && !knowledge && !plan.requiresWebSearch &&
            plan.domain == KnowledgeDomain.GENERAL_KNOWLEDGE && ++decisions % 20L == 0L) {
            scored.drop(1).firstOrNull { candidate ->
                candidate.third == null && canonical(candidate.first) in listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite") &&
                    scored.first().second - candidate.second <= 8.0 && requestBudget.quotaPressure(candidate.first) < 0.5
            }
        } else null
        val ranked = if (explore != null) listOf(explore) + scored.filterNot { it.first == explore.first } else scored
        if (publish) _rankingDiagnostics.value = buildString {
            append(plan.domain.label).append(" • Observed transport ranking, not answer accuracy")
            if (explore != null) append(" • Bounded exploration")
            ranked.forEach { (id, _, o) ->
                append("\n").append(id).append(" • ").append(o?.samples ?: 0).append(" samples")
                if (o != null) append(" • ").append(o.failures).append(" failures • ").append(o.latencyMs.toLong()).append(" ms")
            }
        }
        return ranked.map { it.first }
    }

    @Synchronized
    fun observeTask(plan: BrainTaskPlan, model: String, latencyMs: Long, failure: Boolean) {
        val id = canonical(model)
        if (!isFreeTextModel(id)) return
        val key = plan.domain to id
        val old = observations[key] ?: Observation()
        val retained = if (old.samples >= 32) 31 else old.samples
        val failures = if (old.samples >= 32) (old.failures * 31 / 32) else old.failures
        val elapsed = latencyMs.coerceIn(0L, 120_000L).toDouble()
        observations[key] = Observation(retained + 1, failures + if (failure) 1 else 0,
            if (old.samples == 0) elapsed else old.latencyMs * 0.8 + elapsed * 0.2)
        persistLearning()
    }

    // Local conservative estimates, shared across credentials with unknown project identity.
    class RequestBudget {
        private data class Event(val time: Long, val tokens: Int)
        private data class Usage(var day: Long, var requests: Int = 0,
            val events: java.util.ArrayDeque<Event> = java.util.ArrayDeque())
        private val usage = mutableMapOf<String, Usage>()
        private var searchDay = Long.MIN_VALUE
        private var searchRequests = 0
        // Shared project scope: do not reset provider cooldowns on process restart.
        private val providerCooldowns = mutableMapOf<String, Long>()
        private var save: ((String) -> Boolean)? = null
        private var persistenceHealthy = false
        private val _diagnostics = MutableStateFlow("Local Gemini quota estimates — initializing")
        val diagnostics = _diagnostics.asStateFlow()

        private fun day(nowMs: Long) = java.time.Instant.ofEpochMilli(nowMs)
            .atZone(java.time.ZoneId.of("America/Los_Angeles")).toLocalDate().toEpochDay()

        @Synchronized fun attach(load: () -> String, store: (String) -> Boolean) {
            if (save != null) return
            save = store
            persistenceHealthy = runCatching {
                val raw = load()
                if (raw.isNotBlank()) {
                    val json = JSONObject(raw)
                    searchDay = json.optLong("searchDay", Long.MIN_VALUE)
                    searchRequests = json.optInt("searchRequests").coerceIn(0, SEARCH_DAILY_LIMIT)
                    val models = json.optJSONObject("models") ?: JSONObject()
                    val cooldowns = json.optJSONObject("providerCooldowns") ?: JSONObject()
                    for (id in requestedFreeOrder + requestedTtsOrder + requestedLiveOrder + listOf("*")) {
                        val deadline = cooldowns.optLong(id, 0L)
                        if (deadline > System.currentTimeMillis()) providerCooldowns[id] = deadline
                    }
                    for (id in requestedFreeOrder + requestedTtsOrder) {
                        val entry = models.optJSONObject(id)
                            ?: (if (id == "gemma-4-26b-a4b-it") models.optJSONObject("gemma-4-26b-it") else null)
                            ?: continue
                        val cap = limits(id) ?: continue
                        val item = Usage(entry.getLong("day"), entry.optInt("requests").coerceIn(0, cap.rpd))
                        val events = entry.optJSONArray("events") ?: JSONArray()
                        for (i in 0 until minOf(events.length(), cap.rpm)) {
                            val event = events.optJSONArray(i) ?: continue
                            val tokens = event.optInt(1, -1)
                            if (tokens in 0..cap.tpm) item.events.addLast(Event(event.getLong(0), tokens))
                        }
                        usage[id] = item
                    }
                }
                true
            }.getOrDefault(false)
            refresh()
        }

        private fun persist() {
            val writer = save ?: return
            persistenceHealthy = runCatching {
                val models = JSONObject()
                usage.forEach { (id, item) ->
                    val events = JSONArray()
                    item.events.forEach { events.put(JSONArray().put(it.time).put(it.tokens)) }
                    models.put(id, JSONObject().put("day", item.day).put("requests", item.requests).put("events", events))
                }
                val cooldowns = JSONObject()
                providerCooldowns.forEach { (id, deadline) -> cooldowns.put(id, deadline) }
                writer(JSONObject().put("searchDay", searchDay).put("searchRequests", searchRequests)
                    .put("models", models).put("providerCooldowns", cooldowns).toString())
            }.getOrDefault(false)
        }

        private fun current(id: String, nowMs: Long): Usage {
            val today = day(nowMs)
            val item = usage.getOrPut(id) { Usage(today) }
            if (item.day < today) { item.day = today; item.requests = 0 }
            while (true) {
                val oldest = item.events.peekFirst() ?: break
                if (oldest.time > nowMs - 60_000L) break
                item.events.removeFirst()
            }
            return item
        }

        private fun reserveModel(model: String, tokens: Int, nowMs: Long): Boolean {
            val cap = limits(model) ?: return false
            if (tokens < 0 || tokens > cap.tpm) return false
            val item = current(canonical(model), nowMs)
            if (item.requests >= cap.rpd || item.events.size >= cap.rpm ||
                item.events.sumOf { it.tokens.toLong() } + tokens > cap.tpm) return false
            item.requests++
            item.events.addLast(Event(nowMs, tokens))
            return true
        }

        // Read-only pressure estimate: no quota reservation or provider request.
        @Synchronized fun quotaPressure(model: String, nowMs: Long = System.currentTimeMillis()): Double {
            val cap = limits(model) ?: return 1.0
            if (providerBlocked(model, nowMs)) return 1.0
            val item = usage[canonical(model)] ?: return 0.0
            val recent = item.events.filter { it.time > nowMs - 60_000L }
            val daily = if (item.day >= day(nowMs)) item.requests else 0
            return maxOf(daily.toDouble() / cap.rpd, recent.size.toDouble() / cap.rpm,
                recent.sumOf { it.tokens.toLong() }.toDouble() / cap.tpm).coerceIn(0.0, 1.0)
        }

        @Synchronized fun providerBlocked(model: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            return (providerCooldowns["*"] ?: 0L) > nowMs ||
                (providerCooldowns[canonical(model)] ?: 0L) > nowMs
        }

        @Synchronized fun markProviderCooldown(model: String, nowMs: Long, delayMs: Long) {
            val id = canonical(model)
            if (id != "*" && id !in requestedFreeOrder && id !in requestedTtsOrder && id !in requestedLiveOrder) return
            if (nowMs < 0 || delayMs <= 0L) return
            val deadline = nowMs + delayMs.coerceAtMost(Long.MAX_VALUE - nowMs)
            providerCooldowns[id] = maxOf(providerCooldowns[id] ?: 0L, deadline)
            persist()
        }

        @Synchronized fun reserve(model: String, tokens: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
            val allowed = !providerBlocked(model, nowMs) && reserveModel(model, tokens, nowMs)
            if (allowed) persist()
            refresh(nowMs)
            return allowed
        }

        @Synchronized fun reserveSearch(model: String, tokens: Int, nowMs: Long = System.currentTimeMillis(), allowPaid: Boolean = false): Boolean {
            if (!isSearchModel(model, allowPaid)) return false
            val today = day(nowMs)
            if (searchDay < today) { searchDay = today; searchRequests = 0 }
            val allowed = !providerBlocked(model, nowMs) && searchRequests < SEARCH_DAILY_LIMIT && reserveModel(model, tokens, nowMs)
            if (allowed) { searchRequests++; persist() }
            refresh(nowMs)
            return allowed
        }

        @Synchronized fun refresh(nowMs: Long = System.currentTimeMillis()) {
            val today = day(nowMs)
            val lines = (requestedFreeOrder + requestedTtsOrder).mapNotNull { id ->
                val cap = limits(id) ?: return@mapNotNull null
                val item = usage[id]
                val recent = item?.events?.filter { it.time > nowMs - 60_000L }.orEmpty()
                val daily = if (item != null && item.day >= today) item.requests else 0
                val remaining = maxOf(providerCooldowns[id] ?: 0L, providerCooldowns["*"] ?: 0L) - nowMs
                "$id: RPM ${recent.size}/${cap.rpm} | est. TPM ${recent.sumOf { it.tokens.toLong() }}/${cap.tpm} | RPD $daily/${cap.rpd}" +
                    if (remaining > 0L) " | Cooldown ${(remaining + 999L) / 1000L}s" else if (!runtimeEligible(id, nowMs)) " | Retired endpoint" else ""
            }
            val search = if (searchDay >= today) searchRequests else 0
            _diagnostics.value = (listOf("Local estimates, shared project scope; reset midnight PT",
                "Persistence: ${if (persistenceHealthy) "OK" else "not verified"}",
                "Search RPD $search/$SEARCH_DAILY_LIMIT (also uses text budget)") + lines).joinToString("\n")
        }
    }
    val requestBudget = RequestBudget()
    // The foreground and background repositories share this in-process provider cooldown ledger.
    val textCooldown = ModelCooldownLedger()
    fun estimatedTokens(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun quotaDelayMs(message: String, nowMs: Long = System.currentTimeMillis()): Long {
        val m = message.lowercase(java.util.Locale.ROOT)
        val daily = listOf("perday", "per_day", "per day", "daily", "requestsperday", "rpd", "tokensperday").any { it in m }
        val base = if (daily) {
            val zone = java.time.ZoneId.of("America/Los_Angeles")
            val now = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
            (now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - nowMs).coerceAtLeast(60_000L)
        } else 60_000L
        val retry = Regex("retry(?:after|delay)[^0-9]{0,12}([0-9]{1,6})", RegexOption.IGNORE_CASE)
            .find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()?.times(1000L) ?: 0L
        return maxOf(base, retry)
    }

    fun isQuota(message: String): Boolean = ConnectionRecoveryManager.isQuotaError(message)

    // Generic quota messages routinely mention billing; that is not a project-wide block.
    fun isProjectWideQuota(message: String): Boolean {
        val m = message.lowercase(java.util.Locale.ROOT)
        return listOf("project-wide", "project wide", "billing disabled", "billing is disabled", "spend limit").any { it in m }
    }

    fun buildCandidates(
        primary: String,
        discoveredModels: List<String>,
        maxDiscovered: Int = Int.MAX_VALUE
    ): List<String> {
        val cleanPrimary = primary.trim().removePrefix("models/")
        val valid = orderedFreeQueue(discoveredModels).filter { SmartModelPolicy.validId(it) && !isZeroQuota(it) }
        if (valid.isNotEmpty()) {
            val ordered = LinkedHashSet<String>()
            if (cleanPrimary in valid) ordered.add(cleanPrimary)
            ordered.addAll(valid)
            return ordered.take(maxDiscovered.coerceAtLeast(1))
        }
        // A nonempty discovery result containing only excluded models must fail closed.
        if (discoveredModels.isNotEmpty()) return emptyList()
        val defaults = LinkedHashSet<String>()
        if (cleanPrimary in VERIFIED_FALLBACK_MODELS) defaults.add(cleanPrimary)
        defaults.addAll(VERIFIED_FALLBACK_MODELS)
        return defaults.toList()
    }
}
