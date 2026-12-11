package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import com.example.security.KeystoreCryptoManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class AiProvider(val displayName: String, val defaultChatModel: String) {
    GEMINI("Google Gemini Direct", "gemini-3.5-flash-lite")
}

enum class IntelligenceMode(val label: String, val description: String) {
    FAST("Fast Intelligence", "Ultra-low-latency direct responses and quick classification"),
    SMART("Smart Intelligence", "Balanced bilingual synthesis, search verification, and tool execution"),
    DEEP("Deep Intelligence", "Extended multi-step reasoning, research synthesis, and STEM analysis");

    companion object {
        fun fromStored(raw: String?): IntelligenceMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SMART
    }
}

data class OmegaSettings(
    val userName: String = "Boss",
    val assistantName: String = "JARVIS V1000 • OMEGA CORE",
    val activeProvider: AiProvider = AiProvider.GEMINI,
    val geminiApiKey: String = "",
    val geminiChatModel: String = "gemini-3.5-flash-lite",
    val geminiLiveVoiceModel: String = "gemini-3.8-live",
    val intelligenceMode: IntelligenceMode = IntelligenceMode.SMART,
    val freeModelPriority: Boolean = true,
    val allowPaidModels: Boolean = false,
    val webSearchGrounding: Boolean = true,
    val deepResearchEnabled: Boolean = true,
    val autoSpeak: Boolean = true,
    val continuousConversation: Boolean = false,
    val geminiTtsVoice: String = "Puck",
    val offlineVoicePreferred: Boolean = false,
    val languageTag: String = "auto",
    val wakeWordEnabled: Boolean = false,
    val screenLockWakeEnabled: Boolean = true,
    val lockedVoiceConversationEnabled: Boolean = false,
    val lockedHardwareControlsEnabled: Boolean = false,
    val onlineWakePriority: Boolean = false,
    val cloudAudioConsentGranted: Boolean = false,
    val useLiveSessionAudio: Boolean = true,
    val micPrivacyMuted: Boolean = false,
    val confirmSensitiveActions: Boolean = true,
    val biometricSafetyLock: Boolean = false,
    val autoCheckVerifiedUpdates: Boolean = false,
    val releaseRepoSlug: String = "ygupthapawan173-cmd/thanish-ai",
    val renderQuality: RenderQuality = RenderQuality.ADAPTIVE,
    val voicePlaybackSpeed: Float = 1f,
    val geminiEnabled: Boolean = true,
    val customWakePhrase: String = "",
    val automaticDiagnostics: Boolean = true,
    val smartOptimization: Boolean = true,
    val roboticCommandVoice: Boolean = false,
    val nativeLiveDeviceControl: Boolean = true,
    val zeroQuotaWebSearch: Boolean = true,
    val privatePriorityAlerts: Boolean = false,
    val silentExecution: Boolean = false,
    val nightWhisperEnabled: Boolean = false,
    val assistantSelection: com.example.cognitive.AssistantSelection = com.example.cognitive.AssistantSelection.JARVIS,
    val activePersona: com.example.cognitive.AssistantPersonaMode = com.example.cognitive.AssistantPersonaMode.JARVIS,
    val savedJarvisVoice: String = "",
    val llmGatewayKey: String = "",
    val llmGatewayEnabled: Boolean = false,
    val researchExaKey: String = "",
    val researchTavilyKey: String = "",
    val researchFirecrawlKey: String = "",
    val researchSerpApiKey: String = "",
    val externalResearchEnabled: Boolean = false
) {
    fun selectAssistant(selection: com.example.cognitive.AssistantSelection): OmegaSettings {
        val target = when (selection) {
            com.example.cognitive.AssistantSelection.JARVIS -> com.example.cognitive.AssistantPersonaMode.JARVIS
            com.example.cognitive.AssistantSelection.FRIDAY -> com.example.cognitive.AssistantPersonaMode.FRIDAY
            com.example.cognitive.AssistantSelection.AUTO -> activePersona
        }
        return withPersona(target).copy(assistantSelection = selection)
    }

    fun selectTaskPersona(text: String): OmegaSettings =
        if (assistantSelection == com.example.cognitive.AssistantSelection.AUTO)
            withPersona(com.example.cognitive.FridayInteractionPolicy.personaForTask(text)) else this

    private fun withPersona(target: com.example.cognitive.AssistantPersonaMode): OmegaSettings {
        if (target == activePersona) return this
        val jarvis = com.example.voice.VoiceSpeechPolicy.geminiVoice(
            if (activePersona == com.example.cognitive.AssistantPersonaMode.JARVIS) geminiTtsVoice else savedJarvisVoice)
        return copy(activePersona = target, savedJarvisVoice = jarvis,
            geminiTtsVoice = if (target == com.example.cognitive.AssistantPersonaMode.FRIDAY) "Aoede" else jarvis)
    }

    fun llmGatewayConfigured(): Boolean = llmGatewayEnabled && validGatewayKey(llmGatewayKey)

    companion object {
        const val LLM_GATEWAY_BASE = "https://api.llmgateway.io/v1"
        fun validGatewayKey(key: String): Boolean =
            key.length in 16..512 && key.all { it.code in 33..126 }
    }

    fun effectiveGeminiKey(): String = if (geminiEnabled) geminiApiKey.trim() else ""

    fun activeChatModel(): String = geminiChatModel.trim().ifEmpty { AiProvider.GEMINI.defaultChatModel }
}

class OmegaPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also { store ->
        // Remove retired repository credentials before loading any settings.
        purgeRetiredRepositoryCredentials(store)
        // Do not forward credentials from arbitrary former gateways. Only migrate an exact LLM Gateway URL.
        if (store.contains("omniroute_https_v1") || store.contains("enc_omniroute_key")) {
            val oldKey = store.getString("enc_omniroute_key", "").orEmpty()
            val editor = store.edit()
            if (!store.contains("enc_llm_gateway_key") &&
                store.getString("omniroute_https_v1", "").orEmpty().trim().trimEnd('/') == OmegaSettings.LLM_GATEWAY_BASE &&
                oldKey.startsWith("ENC1:")) {
                editor.putString("enc_llm_gateway_key", oldKey).putBoolean("llm_gateway_enabled", false)
            }
            editor.remove("omniroute_https_v1").remove("enc_omniroute_key").remove("omniroute_enabled").commit()
        }
    }
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<OmegaSettings> = _settings.asStateFlow()

    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _settings.value = load()
    }

    init {
        prefs.edit().remove("enc_evolution_actions_token").remove(KEY_OPENAI_KEY).remove(KEY_LEGACY_OPENROUTER_KEY)
            .remove(KEY_OPENAI_MODEL).remove(KEY_OPENAI_BASE_URL).remove("openai_live_model")
            .remove(KEY_SARVAM_KEY).remove(KEY_SARVAM_SPEAKER).remove(KEY_SARVAM_MODEL).remove(KEY_TAVILY_SEARCH_KEY).remove(KEY_EXA_SEARCH_KEY)
            .remove("gateway_base_url")
            .remove(KEY_FREE_PRIORITY).remove(KEY_ALLOW_PAID)
            .remove("english_voice_pack").remove("offline_english_speaker")
            .remove("tts_pitch").remove("tts_style").remove("tts_speed")
            .remove("bt_routing").remove("trig_bt").remove("wake_word")
            .remove("offline_fast_cmd").remove("local_brain_mode").remove("local_llm_url")
            .remove(KEY_TINYFISH_KEY).remove("v113_continuous_conversation").remove("custom_wake_phrase_v113")
            .apply()
        prefs.registerOnSharedPreferenceChangeListener(changeListener)
    }

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(changeListener)
    }

    private fun load(): OmegaSettings {
        val provider = AiProvider.GEMINI
        return OmegaSettings(
            userName = prefs.getString(KEY_USER_NAME, "Boss") ?: "Boss",
            assistantName = "JARVIS V1000 • OMEGA CORE",
            activeProvider = provider,
            geminiApiKey = KeystoreCryptoManager.decrypt(prefs.getString(KEY_GEMINI_KEY, "").orEmpty()),
            geminiChatModel = prefs.getString(KEY_GEMINI_CHAT_MODEL, "gemini-3.5-flash-lite")?.ifBlank { "gemini-3.5-flash-lite" } ?: "gemini-3.5-flash-lite",
            geminiLiveVoiceModel = prefs.getString(KEY_GEMINI_LIVE_MODEL, "gemini-3.8-live")?.ifBlank { "gemini-3.8-live" } ?: "gemini-3.8-live",
            intelligenceMode = IntelligenceMode.fromStored(prefs.getString(KEY_INTEL_MODE, null)),
            freeModelPriority = true,
            allowPaidModels = false,
            webSearchGrounding = prefs.getBoolean(KEY_WEB_GROUNDING, true),
            researchExaKey = KeystoreCryptoManager.decrypt(prefs.getString("enc_research_exa_v1", "").orEmpty()),
            researchTavilyKey = KeystoreCryptoManager.decrypt(prefs.getString("enc_research_tavily_v1", "").orEmpty()),
            researchFirecrawlKey = KeystoreCryptoManager.decrypt(prefs.getString("enc_research_firecrawl_v1", "").orEmpty()),
            researchSerpApiKey = KeystoreCryptoManager.decrypt(prefs.getString("enc_research_serpapi_v1", "").orEmpty()),
            externalResearchEnabled = prefs.getBoolean("external_research_free_enabled_v1", false),
            deepResearchEnabled = prefs.getBoolean(KEY_DEEP_RESEARCH, true),
            autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, true),
            voicePlaybackSpeed = prefs.getFloat("voice_playback_speed", 1f).takeIf { it.isFinite() }?.coerceIn(0.8f, 1.2f) ?: 1f,
            continuousConversation = false,
            geminiTtsVoice = if (prefs.getString("assistant_selection_v115", null) == "FRIDAY" ||
                (prefs.getString("assistant_selection_v115", null) == "AUTO" && prefs.getString("active_persona_v115", null) == "FRIDAY")) "Aoede"
            else com.example.voice.VoiceSpeechPolicy.geminiVoice(prefs.getString("gemini_tts_voice", "Puck").orEmpty()),
            assistantSelection = com.example.cognitive.AssistantSelection.fromStored(prefs.getString("assistant_selection_v115", null)),
            activePersona = when (prefs.getString("assistant_selection_v115", null)) {
                "FRIDAY" -> com.example.cognitive.AssistantPersonaMode.FRIDAY
                "AUTO" -> com.example.cognitive.AssistantPersonaMode.entries.firstOrNull { it.name == prefs.getString("active_persona_v115", null) }
                    ?: com.example.cognitive.AssistantPersonaMode.JARVIS
                else -> com.example.cognitive.AssistantPersonaMode.JARVIS
            },
            savedJarvisVoice = prefs.getString("jarvis_voice_before_friday_v115", "").orEmpty(),
            llmGatewayKey = KeystoreCryptoManager.decrypt(prefs.getString("enc_llm_gateway_key", "").orEmpty()),
            llmGatewayEnabled = prefs.getBoolean("llm_gateway_enabled", false),
            offlineVoicePreferred = prefs.getBoolean("offline_voice_preferred", false),

            languageTag = prefs.getString(KEY_LANGUAGE, "auto") ?: "auto",
            geminiEnabled = prefs.getBoolean("gemini_master_enabled", true),
            customWakePhrase = "",
            automaticDiagnostics = prefs.getBoolean("automatic_diagnostics_v113", true),
            smartOptimization = prefs.getBoolean("smart_optimization_v113", true),
            roboticCommandVoice = prefs.getBoolean("robotic_command_voice_v113", false),
            nativeLiveDeviceControl = prefs.getBoolean("native_live_device_control_v113", true),
            zeroQuotaWebSearch = prefs.getBoolean("zero_quota_web_search_v113", true),
            privatePriorityAlerts = prefs.getBoolean("private_priority_alerts_v113", false),
            silentExecution = prefs.getBoolean("silent_execution_v113", false),
            nightWhisperEnabled = prefs.getBoolean("night_whisper_v1000", false),
            wakeWordEnabled = prefs.getBoolean(KEY_WAKE_ENABLED, false),
            screenLockWakeEnabled = prefs.getBoolean(KEY_LOCK_WAKE_ENABLED, true),
            lockedVoiceConversationEnabled = prefs.getBoolean(KEY_LOCK_VOICE_CONSENT, false),
            lockedHardwareControlsEnabled = prefs.getBoolean("locked_hardware_controls_v1000", false),
            onlineWakePriority = prefs.getBoolean("v113_online_wake_consent", false),
            cloudAudioConsentGranted = prefs.getBoolean(KEY_CLOUD_CONSENT, false),
            useLiveSessionAudio = prefs.getBoolean(KEY_LIVE_AUDIO, true),
            micPrivacyMuted = prefs.getBoolean(KEY_MIC_MUTED, false),
            confirmSensitiveActions = true, // Legacy compatibility only; explicit routes own execution.
            biometricSafetyLock = prefs.getBoolean(KEY_BIOMETRIC_LOCK, false),
            autoCheckVerifiedUpdates = prefs.getBoolean("v113_auto_check_verified_updates", false),
            releaseRepoSlug = prefs.getString(KEY_RELEASE_REPO, "ygupthapawan173-cmd/thanish-ai") ?: "ygupthapawan173-cmd/thanish-ai",
            renderQuality = RenderQuality.fromStored(prefs.getString(KEY_RENDER_QUALITY, null))
        )
    }

    private fun protectedSecret(secret: String): String {
        if (secret.isBlank()) return ""
        val encrypted = KeystoreCryptoManager.encrypt(secret.trim())
        check(encrypted.startsWith("ENC1:")) { "Android Keystore unavailable; credential was not saved" }
        return encrypted
    }

    private fun keepOrProtect(newVal: String, prevVal: String, prefKey: String): String {
        val stored = prefs.getString(prefKey, "").orEmpty()
        if (newVal == prevVal && (stored.startsWith("ENC1:") || newVal.isBlank())) return stored
        return protectedSecret(newVal)
    }

    @Synchronized
    fun update(transform: (OmegaSettings) -> OmegaSettings) {
        val old = _settings.value
        val requested = transform(old)
        val u = requested.copy(assistantName = "JARVIS V1000 • OMEGA CORE", activeProvider = AiProvider.GEMINI,
            freeModelPriority = true, allowPaidModels = false, continuousConversation = false,
            geminiTtsVoice = if (requested.activePersona == com.example.cognitive.AssistantPersonaMode.FRIDAY) "Aoede"
                else com.example.voice.VoiceSpeechPolicy.geminiVoice(requested.geminiTtsVoice),
            lockedHardwareControlsEnabled = requested.lockedHardwareControlsEnabled && requested.lockedVoiceConversationEnabled && requested.screenLockWakeEnabled,
            customWakePhrase = "")
        val geminiEnc = keepOrProtect(u.geminiApiKey, old.geminiApiKey, KEY_GEMINI_KEY)
        val gatewayEnc = keepOrProtect(u.llmGatewayKey, old.llmGatewayKey, "enc_llm_gateway_key")

        val editor = prefs.edit()
            .putString(KEY_USER_NAME, u.userName.trim().ifEmpty { "Boss" })
            .putString(KEY_PROVIDER, u.activeProvider.name)
            .putString(KEY_GEMINI_KEY, geminiEnc)
            .putString("enc_llm_gateway_key", gatewayEnc)
            .putString("enc_research_exa_v1", keepOrProtect(u.researchExaKey, old.researchExaKey, "enc_research_exa_v1"))
            .putString("enc_research_tavily_v1", keepOrProtect(u.researchTavilyKey, old.researchTavilyKey, "enc_research_tavily_v1"))
            .putString("enc_research_firecrawl_v1", keepOrProtect(u.researchFirecrawlKey, old.researchFirecrawlKey, "enc_research_firecrawl_v1"))
            .putString("enc_research_serpapi_v1", keepOrProtect(u.researchSerpApiKey, old.researchSerpApiKey, "enc_research_serpapi_v1"))
            .putBoolean("external_research_free_enabled_v1", u.externalResearchEnabled)
            .putBoolean("llm_gateway_enabled", u.llmGatewayEnabled)
            .remove("enc_evolution_actions_token")
            .remove("enc_gh_token")
            .remove(KEY_SARVAM_KEY)
            .remove(KEY_SARVAM_SPEAKER)
            .remove(KEY_SARVAM_MODEL)
            .remove(KEY_TAVILY_SEARCH_KEY)
            .remove(KEY_EXA_SEARCH_KEY)
            .putString(KEY_GEMINI_CHAT_MODEL, u.geminiChatModel.trim().ifEmpty { "gemini-3.5-flash-lite" })
            .putString(KEY_GEMINI_LIVE_MODEL, u.geminiLiveVoiceModel.trim().ifEmpty { "gemini-3.8-live" })
            .putString(KEY_INTEL_MODE, u.intelligenceMode.name)
            .remove(KEY_FREE_PRIORITY)
            .remove(KEY_ALLOW_PAID)
            .putBoolean(KEY_WEB_GROUNDING, u.webSearchGrounding)
            .putBoolean(KEY_DEEP_RESEARCH, u.deepResearchEnabled)
            .putBoolean(KEY_AUTO_SPEAK, u.autoSpeak)
            .putFloat("voice_playback_speed", u.voicePlaybackSpeed.takeIf { it.isFinite() }?.coerceIn(0.8f, 1.2f) ?: 1f)
            .remove("v113_continuous_conversation")
            .putString("gemini_tts_voice", u.geminiTtsVoice)
            .putString("assistant_selection_v115", u.assistantSelection.name)
            .putString("active_persona_v115", u.activePersona.name)
            .putString("jarvis_voice_before_friday_v115", u.savedJarvisVoice)
            .putBoolean("offline_voice_preferred", u.offlineVoicePreferred)
            .remove("english_voice_pack")
            .remove("offline_english_speaker")
            .putString(KEY_LANGUAGE, u.languageTag)
            .putBoolean("gemini_master_enabled", u.geminiEnabled)
            .remove("custom_wake_phrase_v113").remove(KEY_TINYFISH_KEY)
            .putBoolean("automatic_diagnostics_v113", u.automaticDiagnostics)
            .putBoolean("smart_optimization_v113", u.smartOptimization)
            .putBoolean("robotic_command_voice_v113", u.roboticCommandVoice)
            .putBoolean("native_live_device_control_v113", u.nativeLiveDeviceControl)
            .putBoolean("zero_quota_web_search_v113", u.zeroQuotaWebSearch)
            .putBoolean("private_priority_alerts_v113", u.privatePriorityAlerts)
            .putBoolean("silent_execution_v113", u.silentExecution)
            .putBoolean("night_whisper_v1000", u.nightWhisperEnabled)
            .putBoolean(KEY_WAKE_ENABLED, u.wakeWordEnabled)
            .putBoolean(KEY_LOCK_WAKE_ENABLED, u.screenLockWakeEnabled)
            .putBoolean(KEY_LOCK_VOICE_CONSENT, u.lockedVoiceConversationEnabled)
            .putBoolean("locked_hardware_controls_v1000", u.lockedHardwareControlsEnabled)
            .putBoolean("v113_online_wake_consent", u.onlineWakePriority)
            .remove(KEY_ONLINE_WAKE_PRIORITY)
            .putBoolean(KEY_CLOUD_CONSENT, u.cloudAudioConsentGranted)
            .putBoolean(KEY_LIVE_AUDIO, u.useLiveSessionAudio)
            .putBoolean(KEY_MIC_MUTED, u.micPrivacyMuted)
            .remove(KEY_CONFIRM_SENSITIVE)
            .putBoolean(KEY_BIOMETRIC_LOCK, u.biometricSafetyLock)
            .putBoolean("v113_auto_check_verified_updates", u.autoCheckVerifiedUpdates)
            .putString(KEY_RELEASE_REPO, u.releaseRepoSlug.trim().ifEmpty { "ygupthapawan173-cmd/thanish-ai" })
            .putString(KEY_RENDER_QUALITY, u.renderQuality.name)
            // Clean deprecated preference keys from earlier versions
            .remove("prefer_offline_speech")
            .remove("continuous_conv")
            .remove("tts_speed")
            .remove("tts_pitch")
            .remove("tts_style")
            .remove("bt_routing")
            .remove("trig_bt")
            .remove("wake_word")
            .remove("gemini_live_speaker")
            .remove("offline_fast_cmd")
            .remove("visual_theme")
            .remove("orb_color")
            .remove("local_brain_mode")
            .remove("local_llm_url")
        check(editor.commit()) { "Settings persistence failed" }
        _settings.value = u
    }

    /** Internal encrypted snapshot used strictly before self-update APK verification. */
    fun exportEncryptedBackupJson(): String {
        val s = _settings.value
        val obj = JSONObject().apply {
            put("userName", s.userName)
            put("activeProvider", s.activeProvider.name)
            put("geminiChatModel", s.geminiChatModel)
            put("geminiLiveVoiceModel", s.geminiLiveVoiceModel)
            put("intelligenceMode", s.intelligenceMode.name)
            put("releaseRepoSlug", s.releaseRepoSlug)
            put("autoCheckVerifiedUpdates", s.autoCheckVerifiedUpdates)
            put("languageTag", s.languageTag)
        }
        return KeystoreCryptoManager.encrypt(obj.toString())
    }

    companion object {
        private val retiredRepositoryCredentialKeys = listOf(
            "enc_gh_token", "enc_evolution_actions_token", "gh_token", "github_token",
            "github_actions_token", "enc_github_token", "enc_github_actions_token", "releaseAuthToken"
        )

        private fun purgeRetiredRepositoryCredentials(store: SharedPreferences) {
            val present = retiredRepositoryCredentialKeys.filter { store.contains(it) }
            if (present.isEmpty()) return
            val editor = store.edit()
            present.forEach { editor.remove(it) }
            check(editor.commit()) { "Retired repository credential cleanup failed" }
        }

        internal fun purgeRetiredRepositoryCredentials(context: Context) {
            purgeRetiredRepositoryCredentials(context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
        }

        fun smartOptimizationEnabled(context: android.content.Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getBoolean("smart_optimization_v113", true)

        private const val PREFS_NAME = "omega_pandu_v19_auto_prefs"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_PROVIDER = "active_provider"
        private const val KEY_GEMINI_KEY = "enc_gemini_key"
        private const val KEY_TINYFISH_KEY = "enc_tinyfish_search_key"
        private const val KEY_LEGACY_OPENROUTER_KEY = "enc_openrouter_key"
        private const val KEY_OPENAI_KEY = "enc_openai_key"
        private const val KEY_SARVAM_KEY = "enc_sarvam_key"
        private const val KEY_TAVILY_SEARCH_KEY = "enc_tavily_search_key"
        private const val KEY_EXA_SEARCH_KEY = "enc_exa_search_key"
        private const val KEY_SARVAM_SPEAKER = "sarvam_speaker"
        private const val KEY_SARVAM_MODEL = "sarvam_model"
        private const val KEY_GEMINI_CHAT_MODEL = "gemini_chat_model"
        private const val KEY_GEMINI_LIVE_MODEL = "gemini_live_model"
        private const val KEY_OPENAI_MODEL = "openrouter_model"
        private const val KEY_OPENAI_BASE_URL = "openai_base_url"
        private const val KEY_INTEL_MODE = "intelligence_mode"
        private const val KEY_FREE_PRIORITY = "free_model_priority"
        private const val KEY_ALLOW_PAID = "allow_paid_models"
        private const val KEY_WEB_GROUNDING = "web_grounding"
        private const val KEY_DEEP_RESEARCH = "deep_research"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_LANGUAGE = "language_tag"
        private const val KEY_WAKE_ENABLED = "wake_word_enabled"
        private const val KEY_LOCK_WAKE_ENABLED = "screen_lock_wake_enabled"
        private const val KEY_LOCK_VOICE_CONSENT = "locked_voice_conversation_consent"
        private const val KEY_ONLINE_WAKE_PRIORITY = "online_wake_priority"
        private const val KEY_CLOUD_CONSENT = "cloud_audio_consent"
        private const val KEY_LIVE_AUDIO = "use_live_audio"
        private const val KEY_MIC_MUTED = "mic_muted"
        private const val KEY_CONFIRM_SENSITIVE = "confirm_notif_reply"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_RELEASE_REPO = "gh_repo_slug"
        private const val KEY_RENDER_QUALITY = "render_quality"
    }
}
