package com.example.ai

import java.util.Locale

enum class CatalogVerificationState(val label: String) {
    VERIFIED_IN_CATALOG("Catalog available"),
    SUBSTITUTED("Substituted (Closest Official)"),
    UNVERIFIED_KEY_REQUIRED("Key / Discovery Required")
}

data class RequestedBrainModelSpec(
    val displayName: String,
    val officialId: String,
    val provider: String, // "GEMINI" | "OPENAI"
    val fallbackEquivalents: List<String>,
    val specialty: String,
    val freeTierEligible: Boolean
)

data class ResolvedBrainModelStatus(
    val spec: RequestedBrainModelSpec,
    val effectiveModelId: String,
    val state: CatalogVerificationState,
    val note: String
)

data class RequestedVoiceModelSpec(
    val displayName: String,
    val officialId: String,
    val provider: String,
    val endpoint: String,
    val fallbackIds: List<String>,
    val verifiedRole: String
)

/**
 * Official 2026 Model Catalog Policy (Sections 3, 6, 16):
 * - Includes ONLY Google Gemini, OpenAI GPT, and Sarvam AI models.
 * - Excludes removed third-party families (Claude, DeepSeek, Qwen, Grok, Kimi, Mistral, Llama, GPT-OSS).
 * - Never fabricates availability: resolves requested targets strictly against authenticated catalog discovery.
 */
object ModelCatalogPolicy {

    private val EXCLUDED_THIRD_PARTY = listOf(
        "claude", "anthropic", "deepseek", "qwen", "grok", "x-ai", "kimi", "moonshot",
        "mistral", "mixtral", "llama", "meta-llama", "gpt-oss"
    )

    val REQUESTED_BRAIN_MODELS: List<RequestedBrainModelSpec> =
        GeminiModelSelectionPolicy.requestedFreeOrder.map { id ->
            RequestedBrainModelSpec(id, id, "GEMINI",
                GeminiModelSelectionPolicy.requestedFreeOrder.filter { it != id },
                if (id.startsWith("gemma-")) "High-volume text; no Search or tools" else "Free-tier text and reasoning",
                true)
        }

    val REQUESTED_VOICE_MODELS: List<RequestedVoiceModelSpec> = listOf(
        RequestedVoiceModelSpec(
            displayName = "Sarvam Saaras V4",
            officialId = "saaras:v4",
            provider = "SARVAM",
            endpoint = "wss://api.sarvam.ai/speech-to-text-realtime/ws",
            fallbackIds = listOf("saarika:v2.5"),
            verifiedRole = "Streaming TE+EN mixed STT & Online Wake"
        ),
        RequestedVoiceModelSpec(
            displayName = "Gemini 3.8 Live",
            officialId = "gemini-3.8-live",
            provider = "GEMINI",
            endpoint = "BidiGenerateContent",
            fallbackIds = listOf("gemini-2.5-flash-native-audio-preview-12-2025"),
            verifiedRole = "Real-time bidirectional voice conversation"
        ),
        RequestedVoiceModelSpec(
            displayName = "Gemini 3 Flash Live",
            officialId = "gemini-3-flash-live",
            provider = "GEMINI",
            endpoint = "BidiGenerateContent",
            fallbackIds = listOf("gemini-2.5-flash-native-audio-dialog", "gemini-2.5-flash-native-audio-preview-12-2025"),
            verifiedRole = "Real-time bidirectional voice fallback"
        ),
        RequestedVoiceModelSpec(
            displayName = "Gemini 2.5 Native Audio Dialog",
            officialId = "gemini-2.5-flash-native-audio-dialog",
            provider = "GEMINI",
            endpoint = "BidiGenerateContent",
            fallbackIds = listOf("gemini-2.5-flash-native-audio-preview-12-2025"),
            verifiedRole = "Native audio conversation fallback"
        ),
        RequestedVoiceModelSpec(
            displayName = "Gemini 3.8 Live Extended Thinking",
            officialId = "gemini-3.8-live-extended-thinking",
            provider = "GEMINI",
            endpoint = "BidiGenerateContent",
            fallbackIds = listOf("gemini-3.8-live", "gemini-2.5-flash-native-audio-preview-12-2025"),
            verifiedRole = "Complex live reasoning conversation"
        ),
        RequestedVoiceModelSpec(
            displayName = "Gemini 3.5 Transcribe Live",
            officialId = "gemini-3.5-transcribe-live",
            provider = "GEMINI",
            endpoint = "BidiGenerateContent",
            fallbackIds = listOf("gemini-3.8-live"),
            verifiedRole = "Streaming live speech-to-text"
        )
    )

    fun isSupportedProviderModel(id: String): Boolean {
        val low = id.trim().lowercase(Locale.ROOT).removePrefix("google/").removePrefix("openai/")
        if (low.isBlank()) return false
        if (EXCLUDED_THIRD_PARTY.any { it in low }) return false
        if (GeminiModelSelectionPolicy.isZeroQuota(low)) return false
        if (low.startsWith("gemini-") || low.startsWith("gemma-")) {
            val canonical = GeminiModelSelectionPolicy.canonical(low)
            return GeminiModelSelectionPolicy.isFreeTextModel(canonical) ||
                canonical in GeminiModelSelectionPolicy.requestedLiveOrder ||
                canonical in GeminiModelSelectionPolicy.requestedTtsOrder ||
                canonical == "gemini-3.5-transcribe-live"
        }
        return false
    }

    fun evaluateCatalog(
        discoveredGemini: List<String>,
        discoveredOpenAi: List<String>,
        hasGeminiKey: Boolean,
        hasOpenAiKey: Boolean
    ): List<ResolvedBrainModelStatus> {
        val cleanGem = discoveredGemini.map { it.removePrefix("models/").trim() }.toSet()
        return REQUESTED_BRAIN_MODELS.map { spec ->
            resolveSingle(spec, cleanGem, hasGeminiKey, "gemini-2.5-flash-lite")
        }
    }

    private fun resolveSingle(
        spec: RequestedBrainModelSpec,
        discovered: Set<String>,
        hasKey: Boolean,
        safeFallback: String
    ): ResolvedBrainModelStatus {
        if (!hasKey) {
            return ResolvedBrainModelStatus(
                spec = spec,
                effectiveModelId = spec.officialId,
                state = CatalogVerificationState.UNVERIFIED_KEY_REQUIRED,
                note = "Configure ${spec.provider} key to verify availability"
            )
        }
        if (discovered.isEmpty()) {
            return ResolvedBrainModelStatus(
                spec = spec,
                effectiveModelId = spec.officialId,
                state = CatalogVerificationState.UNVERIFIED_KEY_REQUIRED,
                note = "Run Discover Models to verify account access"
            )
        }
        val exact = spec.officialId.takeIf { it in discovered }
            ?: if (spec.provider == "GEMINI") discovered.firstOrNull {
                GeminiModelSelectionPolicy.canonical(it) == spec.officialId
            } else null
        if (exact != null) {
            return ResolvedBrainModelStatus(
                spec = spec,
                effectiveModelId = exact,
                state = CatalogVerificationState.VERIFIED_IN_CATALOG,
                note = "Listed by authenticated catalog; generation not yet verified"
            )
        }
        val substitute = spec.fallbackEquivalents.firstOrNull { it in discovered && isSupportedProviderModel(it) }
            ?: discovered.firstOrNull { GeminiModelSelectionPolicy.isFreeTextModel(it) }
            ?: safeFallback.takeIf { it in discovered }
            ?: return ResolvedBrainModelStatus(spec, spec.officialId, CatalogVerificationState.UNVERIFIED_KEY_REQUIRED,
                "No eligible model discovered for this account")
        return ResolvedBrainModelStatus(
            spec = spec,
            effectiveModelId = substitute,
            state = CatalogVerificationState.SUBSTITUTED,
            note = "${spec.officialId} unavailable on account; substituted $substitute"
        )
    }
}
