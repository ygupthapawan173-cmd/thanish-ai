package com.example.ai

/**
 * Provider-neutral free coding catalogue.
 *
 * This mirrors `tools/evo/coding_network.py` so the app can show honest,
 * key-free status without embedding credentials or provider secrets. Gemini is
 * absent by design: it stays reserved for the conversation/voice pipeline.
 */
enum class CodingAccess { OPENAI_COMPATIBLE, CLI, MANUAL_ONLY }

enum class CodingSupport { DOCUMENTED, UNVERIFIED, MANUAL_ONLY }

data class CodingProvider(
    val slug: String,
    val name: String,
    val access: CodingAccess,
    val support: CodingSupport,
    val baseUrl: String = "",
    val authEnv: String = "",
    val docsUrl: String = "",
    val keyless: Boolean = false,
    val freeModelSuffixes: List<String> = emptyList(),
    val note: String = ""
) {
    val automated: Boolean get() = access == CodingAccess.OPENAI_COMPATIBLE || access == CodingAccess.CLI
    val requiresKey: Boolean get() = automated && !keyless
    val supportsKeySlot: Boolean get() = automated && authEnv.isNotBlank()
}

object CodingProviderCatalog {
    val all: List<CodingProvider> = listOf(
        CodingProvider(
            slug = "kilo", name = "Kilo Code / Kilo Gateway",
            access = CodingAccess.OPENAI_COMPATIBLE, support = CodingSupport.DOCUMENTED,
            baseUrl = "https://ai-gateway.kilo.ai/api/v1", authEnv = "KILO_API_KEY",
            docsUrl = "https://kilo.ai/docs/gateway/api-reference", keyless = true,
            freeModelSuffixes = listOf(":free"),
            note = "Free models are tagged ':free'; anonymous access is IP rate-limited."
        ),
        CodingProvider(
            slug = "nvidia_nim", name = "NVIDIA NIM",
            access = CodingAccess.OPENAI_COMPATIBLE, support = CodingSupport.DOCUMENTED,
            baseUrl = "https://integrate.api.nvidia.com/v1", authEnv = "NVIDIA_API_KEY",
            docsUrl = "https://docs.nvidia.com/nim/large-language-models/latest/api-reference.html",
            note = "OpenAI-compatible; only explicitly allowlisted free models are used."
        ),
        CodingProvider(
            slug = "aihubmix", name = "AIHubMix",
            access = CodingAccess.OPENAI_COMPATIBLE, support = CodingSupport.DOCUMENTED,
            baseUrl = "https://aihubmix.com/v1", authEnv = "AIHUBMIX_API_KEY",
            docsUrl = "https://docs.aihubmix.com/en/api/reference/openai-compatible/create-a-chat-completion",
            note = "Pay-per-use gateway: blocked unless a model is explicitly allowlisted as free."
        ),
        CodingProvider(
            slug = "opencode_zen", name = "OpenCode CLI",
            access = CodingAccess.CLI, support = CodingSupport.DOCUMENTED,
            docsUrl = "https://opencode.ai/docs/cli/commands", keyless = true,
            note = "Keyless cloud CLI; only explicit free models; verified by GitHub runner."
        )
    )

    val automated: List<CodingProvider> = all.filter { it.automated }
    val manualOnly: List<CodingProvider> = all.filterNot { it.automated }
    val keyed: List<CodingProvider> = automated.filter { it.requiresKey }
    val keySlots: List<CodingProvider> = automated.filter { it.supportsKeySlot }

    fun bySlug(slug: String): CodingProvider? = all.firstOrNull { it.slug == slug }
}

/** Pure, JVM-testable policy. No network, no Android dependencies. */
object CodingProviderPolicy {
    private val forbiddenModelMarkers = listOf("gemini")

    fun isForbiddenModel(model: String): Boolean =
        forbiddenModelMarkers.any { model.lowercase().contains(it) }

    /**
     * Free status must be provable: an explicit allowlist entry or a documented
     * free model suffix. Unknown/pay-per-use models are never guessed free.
     */
    fun isFreeModel(
        provider: CodingProvider,
        model: String,
        allowlist: Map<String, Set<String>> = emptyMap()
    ): Boolean {
        if (!provider.automated || model.isBlank() || isForbiddenModel(model)) return false
        if (provider.access == CodingAccess.CLI) return model in setOf(
            "opencode/deepseek-v4.1-flash-free",
            "opencode/mimo-v2.6-flash-free",
            "opencode/nemotron-3.5-lightning-free"
        )
        if (allowlist[provider.slug]?.contains(model) == true) return true
        return provider.freeModelSuffixes.any { model.endsWith(it) }
    }

    fun freeModels(
        provider: CodingProvider,
        models: List<String>,
        allowlist: Map<String, Set<String>> = emptyMap()
    ): List<String> = models.filter { isFreeModel(provider, it, allowlist) }.distinct()

    /** Null means eligible; otherwise a short human-readable blocking reason. */
    fun blockedReason(
        provider: CodingProvider,
        hasCredential: Boolean,
        freeModels: List<String>,
        circuitOpen: Boolean = false,
        quotaRemaining: Int? = null
    ): String? = when {
        !provider.automated -> "Manual only"
        provider.requiresKey && !hasCredential -> "No credential"
        circuitOpen -> "Circuit open"
        quotaRemaining != null && quotaRemaining <= 0 -> "Quota exhausted"
        freeModels.isEmpty() -> "No proven-free model"
        else -> null
    }

    fun eligible(
        provider: CodingProvider,
        hasCredential: Boolean,
        freeModels: List<String>,
        circuitOpen: Boolean = false,
        quotaRemaining: Int? = null
    ): Boolean = blockedReason(provider, hasCredential, freeModels, circuitOpen, quotaRemaining) == null

    fun maskedKey(key: String): String {
        val trimmed = key.trim()
        return when {
            trimmed.isEmpty() -> "No key"
            trimmed.length <= 8 -> "****"
            else -> trimmed.take(4) + "…" + trimmed.takeLast(4)
        }
    }

    /** Returns an error message, or null when the key is structurally usable. */
    fun validateKey(key: String): String? {
        val trimmed = key.trim()
        return when {
            trimmed.isEmpty() -> "Enter a key"
            trimmed.length < 8 -> "Key looks too short"
            trimmed.length > 512 -> "Key is too long"
            trimmed.any { it.isWhitespace() || it.isISOControl() } -> "Key contains invalid characters"
            else -> null
        }
    }
}
