package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.example.security.CrashRecoveryHandler
import java.io.IOException
import java.security.MessageDigest
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.getFeatureConfig

class SherpaWakeSession(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onWake: () -> Unit,
    private val onFailure: () -> Unit
) {
    private val lock = Any()
    @Volatile private var running = false
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start() {
        synchronized(lock) {
            check(!running)
            running = true
        }
        Thread({
            var detector: KeywordSpotter? = null
            var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
            try {
                val kws = createDetector(context)
                detector = kws
                val input = kws.createStream()
                stream = input
                val rec = synchronized(lock) {
                    if (!running) return@Thread
                    val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    check(min > 0)
                    val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200))
                    record = r
                    check(r.state == AudioRecord.STATE_INITIALIZED)
                    r.startRecording()
                    check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    r
                }
                onReady()
                val pcm = ShortArray(512)
                val samples = FloatArray(pcm.size)
                var empty = 0
                while (running) {
                    val n = rec.read(pcm, 0, pcm.size)
                    if (!running) break
                    check(n >= 0)
                    if (n == 0) {
                        check(++empty < 100)
                        Thread.sleep(10)
                        continue
                    }
                    empty = 0
                    for (i in 0 until n) samples[i] = pcm[i] / 32768f
                    input.acceptWaveform(if (n == samples.size) samples else samples.copyOf(n), 16000)
                    while (running && kws.isReady(input)) {
                        kws.decode(input)
                        val result = kws.getResult(input).keyword
                        if (result.equals("HEY_JARVIS", ignoreCase = true)) {
                            kws.reset(input)
                            synchronized(lock) {
                                runCatching { record?.stop() }
                                runCatching { record?.release() }
                                record = null
                            }
                            if (running) onWake()
                            return@Thread
                        }
                    }
                }
            } catch (error: Exception) {
                Log.e("JarvisSherpa", "Wake initialization/capture failed", error)
                CrashRecoveryHandler.recordRecoverable(context, "Sherpa wake", error.message ?: error.javaClass.simpleName)
                if (running) onFailure()
            } catch (error: LinkageError) {
                Log.e("JarvisSherpa", "Native wake library unavailable", error)
                CrashRecoveryHandler.recordRecoverable(context, "Sherpa wake JNI", error.message ?: error.javaClass.simpleName)
                if (running) onFailure()
            } catch (error: OutOfMemoryError) {
                CrashRecoveryHandler.recordRecoverable(context, "Sherpa wake", "Insufficient memory for wake model")
                if (running) onFailure()
            } finally {
                synchronized(lock) {
                    running = false
                    runCatching { record?.stop() }
                    runCatching { record?.release() }
                    record = null
                }
                runCatching { stream?.release() }
                runCatching { detector?.release() }
            }
        }, "jarvis-sherpa-kws").start()
    }

    companion object {
        private val modelLock = Any()
        @Volatile private var verifiedPaths: Map<String, String>? = null

        private fun verifyAssets(context: Context): Map<String, String> = synchronized(modelLock) {
            verifiedPaths?.let { return@synchronized it }
            val files = linkedMapOf<String, String>()
            fun visit(path: String, depth: Int) {
                check(depth <= 6 && files.size < 256) { "Wake asset folder exceeds validation limits" }
                val children = context.assets.list(path).orEmpty()
                if (children.isEmpty()) {
                    files[path] = path.substringAfterLast('/')
                } else {
                    for (child in children) visit("$path/$child", depth + 1)
                }
            }
            visit("sherpa-kws", 0)
            fun locate(name: String, predicate: (String) -> Boolean = { it == name }): String {
                val exact = "sherpa-kws/$name"
                if (files.containsKey(exact)) return exact
                return files.filterValues(predicate).keys.singleOrNull()
                    ?: throw IOException("Missing or ambiguous wake asset: $name")
            }
            val paths = linkedMapOf(
                "encoder" to locate("encoder.int8.onnx") { it.startsWith("encoder") && it.endsWith(".onnx") },
                "decoder" to locate("decoder.int8.onnx") { it.startsWith("decoder") && it.endsWith(".onnx") },
                "joiner" to locate("joiner.int8.onnx") { it.startsWith("joiner") && it.endsWith(".onnx") },
                "tokens" to locate("tokens.txt"),
                "keywords" to locate("keywords.txt")
            )
            val manifestPath = locate("SHA256SUMS.txt")
            val manifest = context.assets.open(manifestPath).bufferedReader().useLines { lines ->
                lines.take(64).mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 2)
                    if (parts.size == 2 && parts[0].matches(Regex("[0-9a-fA-F]{64}"))) {
                        parts[1].trim().removePrefix("*").substringAfterLast('/') to parts[0].lowercase()
                    } else null
                }.toMap()
            }
            val buffer = ByteArray(65536)
            for ((kind, path) in paths) {
                val md = MessageDigest.getInstance("SHA-256")
                var count = 0L
                context.assets.open(path).use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        check(count <= 200_000_000L) { "Wake asset too large: $path" }
                        md.update(buffer, 0, n)
                    }
                }
                val minimum = if (kind in listOf("encoder", "decoder", "joiner")) 1025L else 1L
                check(count >= minimum) { "Wake asset too small: $path ($count bytes)" }
                val digest = md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                check(manifest[path.substringAfterLast('/')] == digest) { "Wake asset SHA-256 mismatch: $path" }
            }
            check(context.assets.open(paths.getValue("keywords")).bufferedReader().useLines { lines -> lines.any { "@HEY_JARVIS" in it } }) { "Wake keyword @HEY_JARVIS is missing" }
            paths.also { verifiedPaths = it }
        }

        internal fun createDetector(context: Context): KeywordSpotter {
            val paths = verifyAssets(context)
            val guard = context.getSharedPreferences("sherpa_native_guard", Context.MODE_PRIVATE)
            val guardKey = "init_" + com.example.BuildConfig.VERSION_CODE
            check(!guard.getBoolean(guardKey, false)) { "Previous Sherpa native initialization did not complete; use Porcupine or update the app" }
            check(guard.edit().putBoolean(guardKey, true).commit()) { "Cannot persist Sherpa initialization guard" }
            return try { KeywordSpotter(context.assets, KeywordSpotterConfig(
                featConfig = getFeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = paths.getValue("encoder"),
                        decoder = paths.getValue("decoder"),
                        joiner = paths.getValue("joiner")),
                    tokens = paths.getValue("tokens"), numThreads = 1, provider = "cpu", modelType = "zipformer2"),
                keywordsFile = paths.getValue("keywords"), keywordsThreshold = 0.25f, numTrailingBlanks = 2
            )) } finally { guard.edit().remove(guardKey).commit() }
        }
    }

    fun stop() {
        synchronized(lock) {
            running = false
            runCatching { record?.stop() }
            runCatching { record?.release() }
            record = null
        }
    }
}
