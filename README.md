# JARVIS V1000 — OMEGA CORE

Native Android (Kotlin / Jetpack Compose), compile/target SDK 36.

- One encrypted Google Gemini API slot; free-only model policy and authenticated catalog discovery.
- JARVIS / FRIDAY / AUTO modes, shared AI routing and bounded expert analysis.
- Fixed offline Hey JARVIS wake with cached acknowledgement; retired follow-up preference is forced off. Background voice lifecycle remains device-test dependent.
- Google News RSS public headlines, explicit browser search and supported Gemini routes where eligible. No automated Google result scraping or alternate search provider. Headline excerpts are not verified live quotes.
- Local utilities, device control, optional phone automation, privacy protections and local diagnostics. Repository self-modification and dedicated coding-provider credentials are not supported.
- Android offline speech fallback depends on installed voice data. Verified signed APK updates retain installer approval.

Build using GitHub Actions. Green QA verifies source guards, Python checks, focused standalone Kotlin/JVM voice regressions and APK assembly, not physical-device performance. The complete Gradle JUnit suite runs as an explicitly non-gating diagnostic, with its actual outcome in the Actions job summary and test reports when available. A green release does not establish a passing full suite; any failure still needs reconciliation. Production publishing requires the existing owner signing certificate. See ANDROID16-RUNTIME-QUALIFICATION.md.
