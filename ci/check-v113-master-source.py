from pathlib import Path
import re

root = Path('app/src/main')
gradle = Path('app/build.gradle.kts').read_text()
manifest = (root / 'AndroidManifest.xml').read_text()

# 1. Verify Package, Version & APK Naming
assert 'applicationId = "com.aistudio.pandubabu.omega.v19ultra"' in gradle
assert 'versionCode = jarvisVersionCode' in gradle and '1000L + finalRunNumber' in gradle
assert 'versionName = "V1000.$finalRunNumber"' in gradle
assert 'JARVIS-V1000-OMEGA-CORE.apk' in Path('ci/sign-release.sh').read_text()
assert 'android:label="@string/app_name"' in manifest
assert 'JARVIS V1000 • OMEGA CORE' in (root / 'res/values/strings.xml').read_text()

# 2. Verify Forbidden Patterns & Hardcoded Secrets
forbidden_main_patterns = [
    r'com\.k2fsa\.sherpa\.onnx',
    r'ACTION_VOICE_SEARCH',
    r'RecognizerIntent\.ACTION_WEB_SEARCH',
    r'com\.termux',
    r'BLUETOOTH_CONNECT',
    r'anthropic/claude',
    r'deepseek/deepseek',
    r'qwen/',
    r'x-ai/grok',
    r'moonshotai/',
    r'mistralai/',
    r'meta-llama/',
    r'gpt-oss',
]

secret_patterns = [
    r'AIza[0-9A-Za-z\-_]{25,}',
    r'ghp_[0-9A-Za-z]{20,}',
    r'github_pat_[0-9A-Za-z_]{20,}',
    r'sk-(?:proj-|ant-)[0-9A-Za-z\-_]{20,}',
]

# The device-control upgrade permits only these reviewed Nearby Devices
# permission references. Bluetooth voice capture/routing remains forbidden
# in all other source files. No secret or other source guard is relaxed.
bluetooth_device_control_lines = {
    'AndroidManifest.xml': [
        '<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />',
    ],
    'java/com/example/MainActivity.kt': [
        'android.Manifest.permission.BLUETOOTH_CONNECT',
    ],
    'java/com/example/control/PhoneControlManager.kt': [
        'Manifest.permission.BLUETOOTH_CONNECT)) return false',
        'context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)',
        '!ensureRuntimePermission(android.Manifest.permission.BLUETOOTH_CONNECT))',
        '!ensureRuntimePermission(android.Manifest.permission.BLUETOOTH_CONNECT))',
        'ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)',
        'ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)',
        'ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)',
    ],
    'java/com/example/ui/components/MicPermissionSetup.kt': [
        'if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)',
        'Manifest.permission.BLUETOOTH_CONNECT to "Nearby devices · Bluetooth",',
    ],
}

for p in root.rglob('*'):
    if p.suffix not in ('.kt', '.xml', '.kts'):
        continue
    txt = p.read_text(errors='ignore')
    if 'ModelCatalogPolicy.kt' not in str(p):
        for pat in forbidden_main_patterns:
            if pat == 'BLUETOOTH_CONNECT':
                actual = [line.strip() for line in txt.splitlines() if re.search(pat, line)]
                expected = bluetooth_device_control_lines.get(p.relative_to(root).as_posix(), [])
                assert sorted(actual) == sorted(expected), f"Unexpected Bluetooth permission reference in {p}"
            else:
                assert not re.search(pat, txt), f"Forbidden pattern '{pat}' found in {p}"
    for sp in secret_patterns:
        assert not re.search(sp, txt), f"Potential hardcoded credential pattern '{sp}' in {p}"

# 3. Verify V113 Master Intelligence Core & All 15 Engine Integrations
mic = (root / 'java/com/example/ai/MasterIntelligenceCore.kt').read_text()
for engine_id in (
    'VOICE', 'AI_BRAIN', 'API', 'SPEECH_RECOGNITION', 'MOBILE_CONTROL',
    'VISION', 'INTERNET_SEARCH', 'UI_RENDERING', 'BATTERY', 'BACKGROUND',
    'SECURITY', 'RECOVERY', 'AUTOMATION', 'PERFORMANCE', 'TESTING'
):
    assert f'{engine_id}(' in mic, f"Missing EngineId.{engine_id} in MasterIntelligenceCore"

assert 'ramAckCache' in (root / 'java/com/example/voice/PreloadedAckPlayer.kt').read_text()
assert 'AdaptiveAcousticProcessor' in (root / 'java/com/example/voice/PcmVadWindow.kt').read_text()
assert 'adaptiveProfile' in (root / 'java/com/example/control/VisionEncodingPolicy.kt').read_text()
assert 'rankAndVerifySources' in (root / 'java/com/example/ai/WebResearchClient.kt').read_text()
assert 'AutomationTaskGraph' in (root / 'java/com/example/omega/QueueRunPolicy.kt').read_text()
assert 'SecurityExecutionPolicy' in (root / 'java/com/example/security/DiagnosticRedaction.kt').read_text()
assert '.omega.OnlineBackgroundVoiceService' in manifest
assert 'sherpa-onnx' not in gradle
assert 'porcupine-android' not in gradle
assert 'android.intent.action.TTS_SERVICE' in manifest
assert 'externalPacksEnabled = false' in (root / 'java/com/example/voice/OfflineHdVoicePacks.kt').read_text()
# Retired provider and native wake components must not reappear.
for removed in ('voice/PorcupineWakeConfig.kt', 'voice/SherpaWakeSession.kt', 'voice/SileroLiveVad.kt', 'ui/components/AiFaceVisualizer.kt', 'ai/GatewayRetryPolicy.kt', 'ai/GatewayStreaming.kt', 'ai/ProviderBudgetPolicy.kt'):
    assert not (root / 'java/com/example' / removed).exists(), f'Retired source still present: {removed}'
assert 'OPENROUTER_API_KEY' not in gradle
assert 'OPENAI_LIVE_TRANSCRIBE' not in (root / 'java/com/example/voice/VoiceEngineSelector.kt').read_text()
assert 'enum class Pack' not in (root / 'java/com/example/voice/OfflineHdVoicePacks.kt').read_text()
# Retired provider code must not reappear. Shared STT state and speech normalization are Gemini-owned.
for retired in ('voice/SarvamRealtimeSttClient.kt', 'voice/SarvamVoiceClient.kt'):
    assert not (root / 'java/com/example' / retired).exists(), f'Retired source: {retired}'
assert 'data class StreamSttState' in (root / 'java/com/example/voice/CloudTranscribeClient.kt').read_text()
assert 'normalizeForSpeech' in (root / 'java/com/example/voice/VoiceSpeechPolicy.kt').read_text()
assert 'const val MAX_SLOTS = 1' in (root / 'java/com/example/data/ApiSlotManager.kt').read_text()
assert 'retainPrimaryGeminiSlot' in (root / 'java/com/example/data/ApiSlotManager.kt').read_text()
prefs_source = (root / 'java/com/example/data/OmegaPreferences.kt').read_text()
assert '.remove(KEY_TINYFISH_KEY)' in prefs_source
assert 'continuousConversation = false' in prefs_source and 'customWakePhrase = ""' in prefs_source
assert 'TinyFish Search API' not in (root / 'java/com/example/ui/SettingsScreen.kt').read_text()
search_source = (root / 'java/com/example/ai/WebResearchClient.kt').read_text()
for endpoint in ('https://api.search.tinyfish.ai', 'https://html.duckduckgo.com/html/', 'https://api.gdeltproject.org', 'https://en.wikipedia.org/w/api.php', 'https://www.wikidata.org/w/api.php', 'https://www.ebi.ac.uk/europepmc', 'https://api.open-meteo.com', 'https://geocoding-api.open-meteo.com'):
    assert endpoint not in search_source, f'Retired search endpoint: {endpoint}'
assert 'private suspend fun googleWebViewSearch' not in search_source
for retired in ('cognitive/FridayCognitiveCore.kt', 'cognitive/FreeTriSourceSearchRouter.kt', 'cognitive/DualCoreVoiceBridge.kt', 'ui/components/DualModeHudBar.kt'):
    assert not (root / 'java/com/example' / retired).exists(), f'Retired duplicate FRIDAY source: {retired}'
for p in root.rglob('*.kt'):
    assert not re.search(r'\b(?:tinyFishApiKey|tinyFishKey|testTinySearch|testTinyFishConnection|setTinyFishKey|setTinyFishApiKey|CognitiveTrace|CognitiveMemoryNode|FreeTriSourceSearchRouter|DualCoreVoiceBridge|FridayCognitiveCore|RoutedSearchBundle|DualModeHudBar)\b', p.read_text()), f'Retired reference: {p}'
assert not list(Path('.').glob('JARVIS*.zip')), 'Patch archives must not be tracked in the active checkout'
assert not list(root.rglob('integration')), 'Duplicate integration folders must not be shipped'
assert not list(root.rglob('JARVIS*.zip')), 'Patch archives must not be packaged in Android source'
assert 'https://news.google.com/rss/search' in search_source
assert 'searchKeyless' in (root / 'java/com/example/ai/WebResearchClient.kt').read_text()
for p in root.rglob('*.kt'):
    text = p.read_text()
    assert 'api.sarvam.ai' not in text, f'Retired voice endpoint in {p}'
    if p != root / 'java/com/example/ai/WebResearchClient.kt':
        assert all(host not in text for host in ('api.tavily.com', 'api.exa.ai', 'api.firecrawl.dev', 'serpapi.com/search.json')), f'Research endpoint outside approved client: {p}'
assert 'externalResearchEnabled' in prefs_source and 'reserveExternalResearch' in search_source
assert all(host in search_source for host in ('api.tavily.com', 'api.exa.ai', 'api.firecrawl.dev', 'serpapi.com/search.json'))
assert 'KotlinPcmVad' in (root / 'java/com/example/voice/PcmVadWindow.kt').read_text()
input_source = (root / 'java/com/example/voice/VoiceInputController.kt').read_text()
wake_source = (root / 'java/com/example/omega/OnlineBackgroundVoiceService.kt').read_text()
assert 'createOnDeviceSpeechRecognizer' not in input_source + wake_source
assert 'createSpeechRecognizer' not in input_source + wake_source
assert 'continuousWake = true' not in wake_source and 'CloudTranscribeClient' not in wake_source
assert 'OfflineWakeSession' in wake_source and 'offlineCaptureAllowed' in wake_source
assert 'vosk-android:0.3.75@aar' in gradle and 'jna:5.18.1@aar' in gradle
assert 'onnxruntime-android' not in gradle
assert 'org.vosk.Recognizer' in (root / 'java/com/example/omega/FastWakeDetector.kt').read_text()
assert 'SoundPool' in (root / 'java/com/example/voice/PreloadedAckPlayer.kt').read_text()
assert (root / 'res/raw/yes_boss.wav').is_file()
for name in ('am/final.mdl', 'graph/HCLr.fst', 'graph/Gr.fst', 'conf/model.conf'):
    assert (root / 'assets/vosk-wake' / name).is_file()
# Telugu wake is retired; preserve English offline wake and Gemini Live speech.
assert not (root / 'assets/vosk-wake-te').exists(), 'Retired Telugu wake assets must not be packaged'
detector = (root / 'java/com/example/omega/FastWakeDetector.kt').read_text()
capture_policy = (root / 'java/com/example/voice/AudioCapturePolicy.kt').read_text()
assert 'teluguRecognizer' not in detector and 'teluguModel' not in detector
assert 'acceptsTeluguWake' not in capture_policy
assert 'Recognizer(model, 16000f, grammar)' in detector
# The wake service uses one cached spoken acknowledgement, not a network-generated greeting.
assert 'startNativeLiveIfAllowed(wakeGreeting = true)' not in wake_source
assert 'live.connect(singleTurnMode = !continuous)' in wake_source
assert 'captureStartAllowed = { !ackPlaying }' in wake_source
# Text gateway availability must never disable either persona's native wake audio.
native_start = wake_source.split('private fun startNativeLiveIfAllowed()', 1)[1].split('override fun onBind', 1)[0]
assert 'llmGatewayConfigured' not in native_start and 'activePersona' not in native_start
assert 'live.connect(singleTurnMode = !continuous)' in native_start
repository_source = (root / 'java/com/example/ai/PanduAiRepository.kt').read_text()
confirmed_route = repository_source.split('internal fun requiresCommandRouting(', 1)[1].split('internal suspend fun executeLiveDeviceCommand', 1)[0]
assert confirmed_route.index('if (SmartAiTaskRouter.isCasualConversation(prompt)) return false') < confirmed_route.index('if (s.llmGatewayConfigured()')
assert 'shouldRouteConfirmedInput = { repository.requiresCommandRouting(it) }' in wake_source
ack_handler = wake_source.split('private fun handleWakeTriggered', 1)[1].split('private fun startNativeLiveIfAllowed', 1)[0]
assert ack_handler.count('PreloadedAckPlayer.playImmediateAck(') == 1
assert 'PreloadedAckPlayer.playWakeChime(' not in ack_handler
assert ack_handler.index('PreloadedAckPlayer.playImmediateAck(') < ack_handler.index('startNativeLiveIfAllowed()')
assert 'if (!ackPlaying) listen(forceTranscription = true)' in wake_source
# The voice service must retain microphone ownership and declare its actual audio reply purpose.
import xml.etree.ElementTree as ET
ns = '{http://schemas.android.com/apk/res/android}'
manifest_root = ET.fromstring(manifest)
application = manifest_root.find('application')
assert application is not None
assert application.get(ns + 'allowBackup') == 'false', 'Android system backup must remain disabled'
assert application.get(ns + 'usesCleartextTraffic') == 'false', 'Cleartext traffic must remain disabled'
voice_service = next(n for n in application.iter('service')
                     if n.get(ns + 'name') == '.omega.OnlineBackgroundVoiceService')
assert voice_service.get(ns + 'exported') == 'false', 'Voice service must not be externally callable'
wake_activity = next(n for n in application.iter('activity') if n.get(ns + 'name') == '.WakeOrbActivity')
assert wake_activity.get(ns + 'exported') == 'false'
assert wake_activity.get(ns + 'showWhenLocked') == 'true' and wake_activity.get(ns + 'turnScreenOn') == 'true'
provider = next(n for n in application.iter('provider') if n.get(ns + 'name') == 'androidx.core.content.FileProvider')
assert provider.get(ns + 'exported') == 'false' and provider.get(ns + 'grantUriPermissions') == 'true'
assert provider.get(ns + 'authorities') == '${applicationId}.fileprovider'
paths_meta = next(n for n in provider.iter('meta-data') if n.get(ns + 'name') == 'android.support.FILE_PROVIDER_PATHS')
assert paths_meta.get(ns + 'resource') == '@xml/file_provider_paths'
provider_paths = ET.parse(root / 'res/xml/file_provider_paths.xml').getroot()
assert len(provider_paths) == 2
assert {(n.tag, n.get('name'), n.get('path')) for n in provider_paths} == {
    ('files-path', 'updates', 'updates/'), ('files-path', 'backups', 'backups/')
}, 'FileProvider must expose only the narrow update and encrypted-backup directories'
assert set(voice_service.get(ns + 'foregroundServiceType', '').split('|')) == {'microphone', 'mediaPlayback'}
assert voice_service.get(ns + 'stopWithTask') == 'false'
assert 'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK' in manifest
assert 'AudioRecord.READ_BLOCKING' in (root / 'java/com/example/omega/FastWakeDetector.kt').read_text()
assert 'FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK' in wake_source
assert 'android:showWhenLocked="true"' in manifest and 'android:turnScreenOn="true"' in manifest
assert 'armSherpaWake' not in (root / 'java/com/example/omega/OnlineBackgroundVoiceService.kt').read_text()

# F17 protects the verified voice contracts without freezing an untested APK.
live_source = (root / 'java/com/example/ai/GeminiLiveDuplexEngine.kt').read_text()
assert 'val nativeToolsAllowed = !backgroundOwned' in live_source
assert 'Continuous reply drained; listening resumed' in live_source
assert 'SmartAiTaskRouter.safeAutomaticVoiceSearch(confirmed)' in live_source
assert 'executor(confirmed)' in live_source
assert 'replyDeadline == 0L && !prefs.settings.value.continuousConversation' not in wake_source
orb_source = (root / 'assets/orb.html').read_text()
assert 'window.JarvisOrb' in orb_source and 'document.hidden' in orb_source
print('PASS: JARVIS V1000 OMEGA CORE source audit passed')

# Local device integration: preserve priority, OS permissions and secure lock restrictions.
_control_root = root / "java/com/example"
_local_parser = (_control_root / "ai/DirectDeviceCommand.kt").read_text()
_local_route = (_control_root / "ai/SmartAiTaskRouter.kt").read_text()
_local_repo = (_control_root / "ai/PanduAiRepository.kt").read_text()
_local_args = (_control_root / "ai/LocalCommandRouter.kt").read_text()
_access = (_control_root / "control/PanduAccessibilityService.kt").read_text()
_phone = (_control_root / "control/PhoneControlManager.kt").read_text()
assert "DirectDeviceCommand.priorityLocalCommand(raw)" in _local_route
assert "if (DirectDeviceCommand.priorityLocalCommand(prompt)) return true" in _local_repo
assert _local_parser.index('"stop auto scroll"') < _local_parser.index('"auto scroll", "auto scrolling"')
assert '"social_feed_control" -> put("action", action.argument as String)' in _local_args
assert "AccessibilityNodeInfo.ACTION_SCROLL_FORWARD" in _access
assert "pkg != packageName" in _access and "rootInActiveWindow?.packageName?.toString() == pkg" in _access
assert "Device locked; app launch blocked." in _phone
print("PASS: local device command wiring source checks")
