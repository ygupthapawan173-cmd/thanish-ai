package com.example.cognitive

import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects existing JARVIS GeminiLiveDuplexEngine & OnlineBackgroundVoiceService
 * directly to the Unified JARVIS + FRIDAY Cognitive Core and Android Device Tools.
 */
class DualCoreVoiceBridge(
    val cognitiveCore: FridayCognitiveCore,
    private val onDeviceHardwareCommand: suspend (action: String, target: String) -> String = { _, _ ->
        "Device action unavailable: no executor configured; nothing was executed."
    }
) {
    private val _activeMode = MutableStateFlow(AssistantPersonaMode.JARVIS)
    val activeMode: StateFlow<AssistantPersonaMode> = _activeMode.asStateFlow()

    private val _stageStatus = MutableStateFlow("STANDBY • SYSTEM 1 READY")
    val stageStatus: StateFlow<String> = _stageStatus.asStateFlow()

    private val _latestCitations = MutableStateFlow<List<SearchCitation>>(emptyList())
    val latestCitations: StateFlow<List<SearchCitation>> = _latestCitations.asStateFlow()

    private val _personaSwitchEvents = MutableSharedFlow<AssistantPersonaMode>(extraBufferCapacity = 4)
    val personaSwitchEvents: SharedFlow<AssistantPersonaMode> = _personaSwitchEvents.asSharedFlow()

    fun switchPersona(target: AssistantPersonaMode) {
        if (_activeMode.value == target) return
        _activeMode.value = target
        _stageStatus.value = "ACTIVE CORE: ${target.displayName} (${target.subtitle})"
        _personaSwitchEvents.tryEmit(target)
    }

    /**
     * Returns the tools JSON array to embed inside GeminiLiveDuplexEngine's setup frame.
     */
    fun buildGeminiLiveToolsArray(): JSONArray {
        val declarations = JSONArray().apply {
            put(JSONObject().apply {
                put("name", "cognitive_execute")
                put(
                    "description",
                    "Searches the live internet (weather, gold rates, news, facts) and runs JARVIS System 1 or FRIDAY System 2 cognitive reasoning."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Search or research query.")
                        })
                    })
                    put("required", JSONArray().put("query"))
                })
            })
            put(JSONObject().apply {
                put("name", "switch_persona_mode")
                put(
                    "description",
                    "Switches assistant core and voice between JARVIS (fast tactical) and FRIDAY (deep cognitive)."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("mode", JSONObject().apply {
                            put("type", "STRING")
                            put("description", "Target mode: JARVIS or FRIDAY")
                        })
                    })
                    put("required", JSONArray().put("mode"))
                })
            })
            put(JSONObject().apply {
                put("name", "android_device_control")
                put(
                    "description",
                    "Executes local Android hardware or app actions (open app, call contact, set alarm, toggle flashlight/wifi/bluetooth)."
                )
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("action", JSONObject().put("type", "STRING"))
                        put("target", JSONObject().put("type", "STRING"))
                    })
                    put("required", JSONArray().put("action").put("target"))
                })
            })
        }

        return JSONArray().put(JSONObject().apply {
            put("functionDeclarations", declarations)
        })
    }

    /**
     * Executes an incoming Gemini Live toolCall frame and returns the complete toolResponse JSON string.
     */
    suspend fun executeToolCall(
        callId: String,
        functionName: String,
        args: JSONObject,
        lat: Double = 16.9565,
        lon: Double = 81.1167
    ): String {
        val resultString = when (functionName) {
            "switch_persona_mode" -> {
                val requested = args.optString("mode", "JARVIS").uppercase()
                val nextMode = if (requested.contains("FRIDAY")) {
                    AssistantPersonaMode.FRIDAY
                } else {
                    AssistantPersonaMode.JARVIS
                }
                switchPersona(nextMode)
                "Switched active core to ${nextMode.displayName}."
            }
            "cognitive_execute" -> {
                val query = args.optString("query")
                val trace = cognitiveCore.processCognitiveCycle(
                    query = query,
                    mode = _activeMode.value,
                    lat = lat,
                    lon = lon,
                    onStageUpdate = { status -> _stageStatus.value = status }
                )
                _latestCitations.value = trace.citations
                _stageStatus.value = "${trace.systemPath} • confidence not calibrated • ${trace.latencyMs}ms"
                trace.finalAnswer
            }
            "android_device_control" -> {
                val action = args.optString("action")
                val target = args.optString("target")
                _stageStatus.value = "HARDWARE ACTION: $action -> $target"
                onDeviceHardwareCommand(action, target)
            }
            else -> "Unsupported tool: $functionName"
        }

        return JSONObject().apply {
            put("toolResponse", JSONObject().apply {
                put("functionResponses", JSONArray().put(JSONObject().apply {
                    put("id", callId)
                    put("name", functionName)
                    put("response", JSONObject().put("result", resultString))
                }))
            })
        }.toString()
    }
}
