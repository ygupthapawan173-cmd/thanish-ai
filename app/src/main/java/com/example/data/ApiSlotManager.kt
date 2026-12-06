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
    GEMINI("Google Gemini Direct", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.5-flash-lite", false);

    companion object {
        fun fromStored(raw: String?): SlotProvider? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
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
        status == SlotStatus.INVALID_AUTH -> "INVALID"
        !enabled -> "DISABLED"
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
    // Debounced Settings writes must not replace an existing key with a partial
    // standard Google API key. Other credential formats remain structurally checked.
    internal fun validAutoSaveKey(raw: String): Boolean {
        val key = raw.trim()
        if (key.length !in 16..256 || key.any { it.code !in 33..126 }) return false
        return !key.startsWith("AIza") || Regex("AIza[A-Za-z0-9_-]{35}").matches(key)
    }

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
                slot.provider == SlotProvider.GEMINI &&
                slot.status != SlotStatus.INVALID_AUTH &&
                !slot.isCoolingDown(nowMs) &&
                (!slot.isPaidTier || allowPaidModels)
        }
        return eligible.sortedWith(
            compareBy<ApiSlot> { slot ->
                if (freePriority && slot.isPaidTier) 1 else 0
            }.thenBy { it.priority }
                .thenBy { if (it.lastLatencyMs > 0L) it.lastLatencyMs else Long.MAX_VALUE }
        )
    }

    // The selected Gemini credential wins the one-time migration, including a
    // selection that existed only in the primary settings before slot storage.
    internal fun retainPrimaryGeminiSlot(
        slots: List<ApiSlot>,
        selectedKey: String,
        preferredModel: String,
        restoreSelected: Boolean
    ): List<ApiSlot> {
        val eligible = slots.filter { it.provider == SlotProvider.GEMINI && it.apiKey.isNotBlank() }
            .sortedWith(compareBy<ApiSlot> { if (it.apiKey == selectedKey) 0 else 1 }
                .thenBy { if (it.enabled && it.status != SlotStatus.INVALID_AUTH) 0 else 1 }
                .thenBy { it.priority })
        val selected = eligible.firstOrNull { it.apiKey == selectedKey }
        return when {
            selected != null -> listOf(selected.copy(preferredModel = preferredModel,
                baseUrl = SlotProvider.GEMINI.defaultBaseUrl))
            restoreSelected && selectedKey.isNotBlank() -> listOf(ApiSlot(label = "Gemini",
                provider = SlotProvider.GEMINI, apiKey = selectedKey, preferredModel = preferredModel, priority = 0))
            else -> eligible.take(1)
        }
    }

    fun backoffMsForHttp(code: Int, attempt: Int): Long = when (code) {
        429 -> 60_000L * (attempt.coerceIn(1, 3))
        500, 502, 503, 504 -> 1_500L * (1 shl attempt.coerceIn(0, 2))
        else -> 0L
    }
}

class ApiSlotManager(context: Context, private val preferences: OmegaPreferences) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private data class RoutingSnapshot(val raw: String, val slots: List<ApiSlot>, val atMs: Long)
    private var routingSnapshot: RoutingSnapshot? = null
    private val _slots = MutableStateFlow(loadSlots())
    private val slotListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KEY_SLOTS_JSON) _slots.value = loadSlots()
    }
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
        prefs.registerOnSharedPreferenceChangeListener(slotListener)
    }

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(slotListener)
        synchronized(SLOT_LOCK) { routingSnapshot = null }
    }

    @Synchronized
    fun reloadFromSettingsIfNeeded() {
        if (_slots.value.isEmpty()) {
            syncPrimarySettingsToSlots()
        }
    }

    fun syncPrimarySettingsToSlots(): Unit = synchronized(SLOT_LOCK) {
        val s = preferences.settings.value
        val existing = loadSlots()
        val selectedKey = s.geminiApiKey.trim()
        val geminiMigration = !prefs.getBoolean(KEY_SLOTS_MIGRATED, false)
        val singleSlotMigration = !prefs.getBoolean(KEY_SINGLE_SLOT_MIGRATED, false)
        val next = ApiSlotSelectionPolicy.retainPrimaryGeminiSlot(existing, selectedKey,
            s.geminiChatModel, geminiMigration || singleSlotMigration)
        val count = runCatching { JSONArray(prefs.getString(KEY_SLOTS_JSON, "[]").orEmpty()).length() }.getOrDefault(-1)
        if (next != existing || count != next.size) saveSlots(next) else _slots.value = next
        if (geminiMigration || singleSlotMigration || prefs.contains(KEY_SARVAM_SLOTS_MIGRATED)) {
            prefs.edit().putBoolean(KEY_SLOTS_MIGRATED, true).putBoolean(KEY_SINGLE_SLOT_MIGRATED, true)
                .remove(KEY_SARVAM_SLOTS_MIGRATED).apply()
        }
        // Never retain a selected key outside the one stored Gemini slot.
        if (selectedKey.isNotBlank() && next.none { it.apiKey == selectedKey }) {
            val replacement = next.firstOrNull { it.enabled && it.status != SlotStatus.INVALID_AUTH }
            preferences.update { it.copy(geminiApiKey = replacement?.apiKey.orEmpty(),
                geminiChatModel = replacement?.preferredModel ?: it.geminiChatModel) }
        }
    }

    fun upsertSlot(slot: ApiSlot): Unit = synchronized(SLOT_LOCK) {
        require(slot.provider == SlotProvider.GEMINI && slot.apiKey.isNotBlank()) { "Configure an eligible provider key" }
        val list = loadSlots().toMutableList()
        val index = list.indexOfFirst { it.id == slot.id }
        require(index < 0 || list[index].provider == slot.provider) { "Cannot change slot provider" }
        require(index >= 0 || list.count { it.provider == slot.provider } < MAX_SLOTS) { "Provider slot limit reached" }
        require(list.none { it.id != slot.id && it.provider == slot.provider && it.apiKey == slot.apiKey.trim() }) { "Duplicate provider key" }
        val normalized = slot.copy(apiKey = slot.apiKey.trim(), baseUrl = slot.provider.defaultBaseUrl)
        if (index >= 0) list[index] = normalized else list.add(normalized)
        saveSlots(list)
    }

    fun toggleSlot(id: String, enabled: Boolean): Unit = synchronized(SLOT_LOCK) {
        val next = loadSlots().map { if (it.id == id) it.copy(enabled = enabled) else it }
        saveSlots(next)
        val selected = preferences.settings.value.geminiApiKey.trim()
        if (selected.isBlank() || next.none { it.enabled && it.apiKey == selected }) {
            val replacement = next.firstOrNull { it.enabled && it.status != SlotStatus.INVALID_AUTH && !it.isCoolingDown() }
            preferences.update { it.copy(geminiApiKey = replacement?.apiKey.orEmpty(),
                geminiChatModel = replacement?.preferredModel ?: it.geminiChatModel) }
        }
    }

    fun deleteSlot(id: String): Unit = synchronized(SLOT_LOCK) {
        val current = loadSlots()
        if (current.none { it.id == id }) return@synchronized
        val next = current.filterNot { it.id == id }
        saveSlots(next)
        val s = preferences.settings.value
        val selected = s.geminiApiKey.trim()
        if (selected.isBlank() || next.none { it.apiKey == selected }) {
            val replacement = next.firstOrNull { it.enabled && it.status != SlotStatus.INVALID_AUTH && !it.isCoolingDown() }
            preferences.update {
                it.copy(geminiApiKey = replacement?.apiKey.orEmpty(), geminiChatModel = replacement?.preferredModel ?: it.geminiChatModel)
            }
        }
    }

    fun recordOutcome(id: String, httpCode: Int, latencyMs: Long, error: String? = null): Unit = synchronized(SLOT_LOCK) {
        val now = System.currentTimeMillis()
        val current = loadSlots()
        val target = current.firstOrNull { it.id == id } ?: return@synchronized
        val safeError = error?.let { com.example.security.DiagnosticRedaction.clean(it).let { cleaned -> if (target.apiKey.isNotBlank()) cleaned.replace(target.apiKey, "[REDACTED]") else cleaned } }
        val list = current.map { slot ->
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
                    lastError = safeError ?: "Authentication rejected (HTTP $httpCode)",
                    cooldownUntilMs = 0L
                )
                httpCode == 429 -> slot.copy(
                    status = SlotStatus.RATE_LIMITED,
                    lastHttpCode = 429,
                    lastLatencyMs = latencyMs,
                    lastError = safeError ?: "Provider rate limit reached (HTTP 429)",
                    cooldownUntilMs = now + 60_000L
                )
                else -> slot.copy(
                    status = if (httpCode == 400 || httpCode == 404) SlotStatus.UNVERIFIED else SlotStatus.UNREACHABLE,
                    lastHttpCode = httpCode,
                    lastLatencyMs = latencyMs,
                    lastError = safeError ?: "HTTP $httpCode"
                )
            }
        }
        saveSlots(list)
        if (httpCode in 200..299 && error == null) {
            com.example.ai.MasterIntelligenceCore.recordSuccess(com.example.ai.EngineId.API, latencyMs, "Slot $id HTTP $httpCode")
        } else if (httpCode > 0 || error != null) {
            com.example.ai.MasterIntelligenceCore.recordFailure(com.example.ai.EngineId.API, safeError ?: "Slot $id HTTP $httpCode", latencyMs)
        }
    }

    // Reuse a recent decoded snapshot only while the persisted encrypted JSON is identical.
    // Every mutation continues to read current storage; failed/empty decryptions are never cached.
    private fun loadSlotsForRouting(): List<ApiSlot> = synchronized(SLOT_LOCK) {
        val raw = prefs.getString(KEY_SLOTS_JSON, "").orEmpty()
        val now = android.os.SystemClock.elapsedRealtime()
        routingSnapshot?.takeIf { it.raw == raw && now - it.atMs in 0L until 2_000L }
            ?.let { return@synchronized it.slots }
        val decoded = loadSlots(raw)
        routingSnapshot = if (decoded.isNotEmpty() && decoded.all { it.apiKey.isNotBlank() })
            RoutingSnapshot(raw, decoded, now) else null
        decoded
    }

    fun getOrderedChatSlots(): List<ApiSlot> {
        val s = preferences.settings.value
        val baseList = loadSlotsForRouting().also { _slots.value = it }
        if (!s.geminiEnabled) return emptyList()
        return ApiSlotSelectionPolicy.selectChatSlots(
            slots = baseList.filter { it.provider == SlotProvider.GEMINI },
            preferredProvider = s.activeProvider,
            freePriority = s.freeModelPriority,
            allowPaidModels = s.allowPaidModels
        ).sortedWith(compareBy<ApiSlot> { if (s.freeModelPriority && it.isPaidTier) 1 else 0 }
            .thenBy { if (it.apiKey == s.effectiveGeminiKey()) 0 else 1 })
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

    private fun loadSlots(raw: String = prefs.getString(KEY_SLOTS_JSON, "").orEmpty()): List<ApiSlot> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                // Retired and unknown providers are discarded before decryption; never reinterpret their keys as Gemini.
                val provider = SlotProvider.fromStored(o.optString("provider"))?.takeIf { it == SlotProvider.GEMINI } ?: return@mapNotNull null
                ApiSlot(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    label = o.optString("label"),
                    provider = provider,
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
        private const val KEY_SLOTS_MIGRATED = "gemini_multislot_migrated"
        private const val KEY_SINGLE_SLOT_MIGRATED = "gemini_single_slot_migrated_v1000"
        private const val KEY_SARVAM_SLOTS_MIGRATED = "sarvam_multislot_migrated"
        private val SLOT_LOCK = Any()
    }
}
