# JARVIS + FRIDAY Dual-Core Integration Guide (`com.example`)

## Included Drop-In Files
1. `app/src/main/java/com/example/cognitive/AssistantPersonaMode.kt`
2. `app/src/main/java/com/example/cognitive/FreeTriSourceSearchRouter.kt`
3. `app/src/main/java/com/example/cognitive/FridayCognitiveCore.kt`
4. `app/src/main/java/com/example/cognitive/DualCoreVoiceBridge.kt`
5. `app/src/main/java/com/example/ui/components/DualModeHudBar.kt`

## 3-Point Wiring into Your Existing JARVIS Voice Pipeline
1. **Instantiate `DualCoreVoiceBridge` once (e.g., in `OmegaApplication` or `PanduViewModel`):**
   ```kotlin
   val searchRouter = FreeTriSourceSearchRouter(
       tinySearchApiKey = BuildConfig.TINYSEARCH_API_KEY // Optional; works free without it via Open-Meteo + Google News RSS
   )
   val cognitiveCore = FridayCognitiveCore(
       geminiApiKey = activeGeminiKey,
       searchRouter = searchRouter
   )
   val dualCoreBridge = DualCoreVoiceBridge(
       cognitiveCore = cognitiveCore,
       onDeviceHardwareCommand = { action, target ->
           // Forward to your existing DeviceActionExecutor / LocalCommandRouter
           deviceActionExecutor.execute(action, target)
       }
   )
   ```
2. **Connect to `GeminiLiveDuplexEngine.kt`:**
   - Add `dualCoreBridge.buildGeminiLiveToolsArray()` into your Gemini Live `setup` JSON (`"tools"` field).
   - Set `"voiceName"` in `prebuiltVoiceConfig` to `dualCoreBridge.activeMode.value.geminiVoiceName` (`"Charon"` for JARVIS, `"Aoede"` for FRIDAY).
   - When `toolCall` arrives on the WebSocket, call `dualCoreBridge.executeToolCall(id, name, args)` and send the returned JSON back on the WebSocket.
   - Collect `dualCoreBridge.personaSwitchEvents` to reconnect the Live WebSocket when switching between JARVIS and FRIDAY.
3. **Display `DualModeHudBar(bridge = dualCoreBridge)` inside `OmegaDashboardApp.kt`.**
