# JARVIS + FRIDAY — Active integration guide

The active Android application uses the existing `com.example` architecture. Do not add duplicate assistants, search routers, accessibility services or microphone pipelines.

- Offline Vosk wake and assistant selection: `omega/FastWakeDetector.kt` (OfflineWakeSession), `omega/OnlineBackgroundVoiceService.kt`, `cognitive/AssistantPersonaMode.kt`.
- Local acknowledgment, microphone handoff and capture: `voice/PreloadedAckPlayer.kt`, `voice/MicLease.kt`, `voice/AudioCapturePolicy.kt`, `voice/VoiceInputController.kt`.
- Shared Live voice, text, local actions and public search: `ai/GeminiLiveDuplexEngine.kt`, `ai/PanduAiRepository.kt`, `ai/SmartAiTaskRouter.kt`, `ai/LocalCommandRouter.kt`, `control/DeviceActionExecutor.kt`, `ai/WebResearchClient.kt`.
- Foreground UI and settings: `ui/PanduViewModel.kt`, `ui/OmegaDashboardApp.kt`, `ui/SettingsScreen.kt`.
- Permissions and accessibility: `AndroidManifest.xml`, `control/PanduAccessibilityService.kt`. System restrictions and user consent remain in force.
- One encrypted Gemini credential, free-only model routing, and optional configured LLM Gateway text route. No dedicated coding providers or repository-writing automation.
- Existing signed APK updates use `autonomous/SecureSelfUpdater.kt` and retain Android installer approval.

The release workflow runs source guards, Python checks and focused Kotlin/JVM regressions before assembly and signing. The full Gradle JUnit diagnostic runs independently of the established release gates; inspect its actual outcome, and reconcile failures before claiming full suite qualification. Physical Android 16 acoustic qualification remains separate. Do not describe source wiring or a successful build as a passed device test.
