package com.example.data

import android.content.Context
import com.example.security.KeystoreCryptoManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class SlotProvider(val label: String, val defaultBaseUrl: String, val defaultModel: String, val defaultPaid: Boolean) {
    GEMINI("Google Gemini Direct", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.5-flash-lite", false),
    OPENAI("OpenAI GPT", "https://api.openai.com/v1", "gpt-6.2-sol", true),
    SARVAM("Sarvam AI Voice", "https://api.sarvam.ai", "bulbul:v3", true);

    companion object {
        fun fromStored(raw: String?): SlotProvider =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: GEMINI
    }
}

enum class SlotStatus(val label: String) {
    UNVERIFIED("Not Verified"),
    TESTING("Testing..."),
    VERIFIED("Verified"),
    INVALID_AUTH("Invalid Key (401/403)"),
    RATE_LIMITED("Rate Limited (429)"),
    UNREACHABLE("Connection Error");

    companion object {
        fun fromStored(raw: String?): SlotStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNVERIFIED
    }
}

data class ApiSlot(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val provider: SlotProvider,
    val baseUrl: String = provider.defaultBaseUrl,
    val apiKey: String = "",
    val preferredModel: String = provider.defaultModel,
    val enabled: Boolean = true,
    val isPaidTier: Boolean = provider.defaultPaid,
    val priority: Int = 10,
    val status: SlotStatus = SlotStatus.UNVERIFIED,
    val lastHttpCode: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastError: String = "",
    val cooldownUntilMs: Long = 0L
) {
    fun maskedKey(): String {
        val k = apiKey.trim()
        return when {
            k.isEmpty() -> "No Key"
            k.length <= 8 -> "****"
            else -> "${k.take(4)}...${k.takeLast(4)}"
        }
    }

    fun isCoolingDown(nowMs: Long = System.currentTimeMillis()): Boolean = cooldownUntilMs > nowMs

    fun managementState(selectedKey: String, nowMs: Long = System.currentTimeMillis()): String = when {
        isCoolingDown(nowMs) -> "COOLDOWN"
        enabled && apiKey.isNotBlank() && apiKey == selectedKey -> "ACTIVE"
        else -> "STANDBY"
    }
}

/**
 * Pure slot ordering & HTTP recovery policy (testable without Android Context).
 * Never rotates credentials on 429 to bypass provider quotas, and never activates
 * paid slots without explicit user authorization.
 */
object ApiSlotSelectionPolicy {
    fun selectChatSlots(
        slots: List<ApiSlot>,
        preferredProvider: AiProvider,
        freePriority: Boolean,
        allowPaidModels: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<ApiSlot> {
        val eligible = slots.filter { slot ->
            slot.enabled &&
                slot.apiKey.isNotBlank() &&
                (slot.provider == SlotProvider.GEMINI || slot.provider == SlotProvider.OPENAI) &&
                slot.status != SlotStatus.INVALID_AUTH &&
                !slot.isCoolingDown(nowMs) &&
                (!slot.isPaidTier || allowPaidModels)
        }
        return eligible.sortedWith(
            compareBy<ApiSlot> { slot ->
                if (freePriority && slot.isPaidTier) 1 else 0
            }.thenBy { slot ->
                val matchesActive = (preferredProvider == AiProvider.GEMINI && slot.provider == SlotProvider.GEMINI) ||
                    (preferredProvider == AiProvider.OPENAI && slot.provider == SlotProvider.OPENAI)
                if (matchesActive) 0 else 1
            }.thenBy { it.priority }
                .thenBy { if (it.lastLatencyMs > 0L) it.lastLatencyMs else Long.MAX_VALUE }
        )
    }

    fun selectSarvamSlot(
        slots: List<ApiSlot>,
        allowPaidModels: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): ApiSlot? = slots.filter { slot ->
        slot.enabled &&
            slot.apiKey.isNotBlank() &&
            slot.provider == SlotProvider.SARVAM &&
            slot.status != SlotStatus.INVALID_AUTH &&
            !slot.isCoolingDown(nowMs) &&
            (!slot.isPaidTier || allowPaidModels)
    }.minByOrNull { it.priority }

    fun backoffMsForHttp(code: Int, attempt: Int): Long = when (code) {
        429 -> 45_000L * (attempt.coerceIn(1, 3))
        500, 502, 503, 504 -> 1_500L * (1 shl attempt.coerceIn(0, 2))
        else -> 0L
    }
}

class ApiSlotManager(context: Context, private val preferences: OmegaPreferences) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _slots = MutableStateFlow(loadSlots())
    val slots: StateFlow<List<ApiSlot>> = _slots.asStateFlow()

    init {
        val selected = preferences.settings.value.geminiApiKey.trim()
        val legacy = _slots.value.filter { it.provider == SlotProvider.GEMINI && it.enabled && it.apiKey.isNotBlank() }
            .sortedWith(compareBy<ApiSlot> { it.priority }.thenBy { it.isPaidTier })
            .firstOrNull()
        if (selected.isBlank() && legacy != null) {
            preferences.update { it.copy(geminiApiKey = legacy.apiKey, geminiChatModel = legacy.preferredModel) }
        }
        syncPrimarySettingsToSlots()
    }

    @Synchronized
    fun reloadFromSettingsIfNeeded() {
        if (_slots.value.isEmpty()) {
            syncPrimarySettingsToSlots()
        }
    }

    @Synchronized
    fun syncPrimarySettingsToSlots() {
        val s = preferences.settings.value
        val key = s.effectiveGeminiKey()
        val existing = loadSlots()
        val next = if (key.isBlank()) emptyList() else {
            val old = existing.firstOrNull { it.provider == SlotProvider.GEMINI && it.apiKey == key }
            listOf((old ?: ApiSlot(id = "primary_gemini", label = "Gemini", provider = SlotProvider.GEMINI, apiKey = key))
                .copy(id = "primary_gemini", label = "Gemini", provider = SlotProvider.GEMINI,
                    baseUrl = SlotProvider.GEMINI.defaultBaseUrl, preferredModel = s.geminiChatModel,
                    enabled = true, priority = 0))
        }
        val count = runCatching { JSONArray(prefs.getString(KEY_SLOTS_JSON, "[]").orEmpty()).length() }.getOrDefault(-1)
        if (next != existing || count != next.size) saveSlots(next) else _slots.value = next
    }

    @Synchronized
    fun upsertSlot(slot: ApiSlot) {
        require(slot.provider == SlotProvider.GEMINI && slot.apiKey.isNotBlank()) { "Only one Gemini key is supported" }
        preferences.update { it.copy(geminiApiKey = slot.apiKey.trim(), geminiChatModel = slot.preferredModel.ifBlank { it.geminiChatModel }) }
        syncPrimarySettingsToSlots()
    }

    @Synchronized
    fun toggleSlot(id: String, enabled: Boolean) {
        val list = _slots.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveSlots(list)
    }

    @Synchronized
    fun deleteSlot(id: String) {
        if (_slots.value.any { it.id == id }) preferences.update { it.copy(geminiApiKey = "") }
        syncPrimarySettingsToSlots()
    }

    @Synchronized
    fun recordOutcome(id: String, httpCode: Int, latencyMs: Long, error: String? = null) {
        val now = System.currentTimeMillis()
        val list = loadSlots().map { slot ->
            if (slot.id != id) slot
            else when {
                httpCode in 200..299 && error == null -> slot.copy(
                    status = SlotStatus.VERIFIED,
                    lastHttpCode = httpCode,
                    lastLatencyMs = latencyMs,
                    lastError = "",
                    cooldownUntilMs = 0L
                )
                httpCode == 401 || httpCode == 403 -> slot.copy(
                    status = SlotStatus.INVALID_AUTH,
                    lastHttpCode = httpCode,
                    lastLatencyMs = latencyMs,
                    lastError = error ?: "Authentication rejected (HTTP $httpCode)",
                    cooldownUntilMs = 0L
                )
                httpCode == 429 -> slot.copy(
                    status = SlotStatus.RATE_LIMITED,
                    lastHttpCode = 429,
                    lastLatencyMs = latencyMs,
                    lastError = error ?: "Provider rate limit reached (HTTP 429)",
                    cooldownUntilMs = now + 45_000L
                )
                else -> slot.copy(
                    status = if (httpCode == 400 || httpCode == 404) SlotStatus.UNVERIFIED else SlotStatus.UNREACHABLE,
                    lastHttpCode = httpCode,
                    lastLatencyMs = latencyMs,
                    lastError = error ?: "HTTP $httpCode"
                )
            }
        }
        saveSlots(list)
        if (httpCode in 200..299 && error == null) {
            com.example.ai.MasterIntelligenceCore.recordSuccess(com.example.ai.EngineId.API, latencyMs, "Slot $id HTTP $httpCode")
        } else if (httpCode > 0 || error != null) {
            com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.API, error ?: "Slot $id HTTP $httpCode", latencyMs)
        }
    }

    fun getOrderedChatSlots(): List<ApiSlot> {
        syncPrimarySettingsToSlots()
        val s = preferences.settings.value
        val baseList = _slots.value.toMutableList()
        if (baseList.none { it.provider == SlotProvider.GEMINI } && s.effectiveGeminiKey().isNotBlank()) {
            baseList.add(ApiSlot("primary_gemini", "Primary Gemini", SlotProvider.GEMINI, apiKey = s.effectiveGeminiKey(), preferredModel = s.geminiChatModel, isPaidTier = false, priority = 0))
        }
        return ApiSlotSelectionPolicy.selectChatSlots(
            slots = baseList.filter { it.provider == SlotProvider.GEMINI },
            preferredProvider = s.activeProvider,
            freePriority = s.freeModelPriority,
            allowPaidModels = s.allowPaidModels
        )
    }

    fun getActiveSarvamKeyAndUrl(): Pair<String, String> {
        val s = preferences.settings.value
        val selected = _slots.value.firstOrNull { it.provider == SlotProvider.SARVAM && it.enabled && it.apiKey.isNotBlank() && it.apiKey == s.effectiveSarvamKey() }
        return if (selected != null) selected.apiKey to selected.baseUrl else s.effectiveSarvamKey() to SlotProvider.SARVAM.defaultBaseUrl
    }

    private fun saveSlots(list: List<ApiSlot>) {
        val arr = JSONArray()
        list.forEach { slot ->
            val encKey = if (slot.apiKey.isBlank()) "" else KeystoreCryptoManager.encrypt(slot.apiKey.trim())
            check(slot.apiKey.isBlank() || encKey.startsWith("ENC1:")) { "Secure credential storage unavailable" }
            arr.put(
                JSONObject().apply {
                    put("id", slot.id)
                    put("label", slot.label)
                    put("provider", slot.provider.name)
                    put("baseUrl", slot.baseUrl)
                    put("apiKey", encKey)
                    put("preferredModel", slot.preferredModel)
                    put("enabled", slot.enabled)
                    put("isPaidTier", slot.isPaidTier)
                    put("priority", slot.priority)
                    put("status", slot.status.name)
                    put("lastHttpCode", slot.lastHttpCode)
                    put("lastLatencyMs", slot.lastLatencyMs)
                    put("lastError", slot.lastError)
                    put("cooldownUntilMs", slot.cooldownUntilMs)
                }
            )
        }
        check(prefs.edit().putString(KEY_SLOTS_JSON, arr.toString()).commit()) { "API slot storage failed" }
        _slots.value = list.toList()
    }

    private fun loadSlots(): List<ApiSlot> {
        val raw = prefs.getString(KEY_SLOTS_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                if (SlotProvider.fromStored(o.optString("provider")) == SlotProvider.OPENAI) return@mapNotNull null
                ApiSlot(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    label = o.optString("label"),
                    provider = SlotProvider.fromStored(o.optString("provider")),
                    baseUrl = o.optString("baseUrl"),
                    apiKey = KeystoreCryptoManager.decrypt(o.optString("apiKey")),
                    preferredModel = o.optString("preferredModel"),
                    enabled = o.optBoolean("enabled", true),
                    isPaidTier = o.optBoolean("isPaidTier", false),
                    priority = o.optInt("priority", 10),
                    status = SlotStatus.fromStored(o.optString("status")),
                    lastHttpCode = o.optInt("lastHttpCode", 0),
                    lastLatencyMs = o.optLong("lastLatencyMs", 0L),
                    lastError = o.optString("lastError"),
                    cooldownUntilMs = o.optLong("cooldownUntilMs", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        const val MAX_SLOTS = 1
        private const val PREFS_NAME = "jarvis_v110_api_slots"
        private const val KEY_SLOTS_JSON = "slots_json"
    }
}
