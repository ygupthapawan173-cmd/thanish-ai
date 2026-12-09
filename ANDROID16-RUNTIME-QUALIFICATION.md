# Android 16 runtime qualification

The active workflow builds the candidate APK, executes focused standalone Kotlin/JVM voice regressions, Python checks and source guards, verifies the signature and checksums, and publishes a signed build if configured. It provisions the Vosk wake assets and fixed local acknowledgement.

Physical-device testing is separate. Use a ten-minute stability check on the actual Android 16 device: foreground/minimized/screen-lock/offline wake, acknowledgement latency, microphone ownership, reconnect, bilingual recognition, natural Telugu voice, web search with citations, the configured encrypted Gemini slot and model switching, navigation and crash/ANR review. Never treat an emulator or successful Gradle compile as proof of acoustic accuracy or device-specific behavior.

Cloud audio requires user permission and consent. Do not inject API keys into an APK or disable quota and lock-screen protections. No physical-device test is implied by CI success.

The full Gradle JUnit suite now runs as a non-gating diagnostic. Check its explicit outcome and test reports before claiming full software qualification. Any diagnostic failure remains unresolved. Focused CI checks do not exercise Android microphone hardware, cloud recognition or lock-screen behavior.
