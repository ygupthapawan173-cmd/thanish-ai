# JARVIS INFINITY — V113

Native Android (Kotlin / Jetpack Compose), compile/target SDK 36.

- Two encrypted Google Gemini API slots; authenticated model discovery, quota-aware automatic model selection.
- Gemini Live voice and bilingual Telugu/English command recognition; Vosk offline wake phrase and cached local acknowledgement.
- Built-in DuckDuckGo / Google HTML web search; Gemini synthesis of untrusted excerpts, no additional search credential. Public search pages can throttle or change; failure is reported rather than fabricated.
- Local orb assets, Android foreground microphone service, permission and privacy gates, verified APK updates.
- No Sarvam, Tavily, Exa, or OpenAI service credentials; old keys are purged on upgrade.

Build via the active GitHub Actions workflow. Green CI verifies source guards, unit tests, APK assembly and signature checks; it does not establish physical-device voice or lock-screen performance. See ANDROID16-RUNTIME-QUALIFICATION.md.
