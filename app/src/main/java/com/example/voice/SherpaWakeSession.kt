package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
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
    @Volatile var lastFailure: String = "Unknown wake failure"
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        synchronized(lock) {
            check(!running)
            running = true
        }
        Thread({
            var detector: KeywordSpotter? = null
            var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
            var failure: String? = null
            var stage = "model assets"
            try {
                val kws = createDetector(context)
                detector = kws
                stage = "native keyword stream"
                val input = kws.createStream()
                stream = input
                stage = "microphone initialization"
                val rec = synchronized(lock) {
                    if (!running) return@Thread
                    val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    check(min > 0) { "Unsupported microphone buffer" }
                    val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200))
                    record = r
                    check(r.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
                    r.startRecording()
                    check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone start rejected" }
                    r
                }
                stage = "microphone capture"
                onReady()
                val pcm = ShortArray(512)
                val samples = FloatArray(pcm.size)
                var empty = 0
                while (running) {
                    val n = rec.read(pcm, 0, pcm.size)
                    if (!running) break
                    check(n >= 0) { "AudioRecord read code $n" }
                    if (n == 0) {
                        check(++empty < 100) { "Microphone stalled" }
                        Thread.sleep(10)
                        continue
                    }
                    empty = 0
                    for (i in 0 until n) samples[i] = pcm[i] / 32768f
                    input.acceptWaveform(if (n == samples.size) samples else samples.copyOf(n), 16000)
                    while (running && kws.isReady(input)) {
                        kws.decode(input)
                        val result = kws.getResult(input).keyword
                        if (result.isNotBlank()) {
                            kws.reset(input)
                            // Model contains only the configured Hey JARVIS phrase.
                            onWake()
                            return@Thread
                        }
                    }
                }
            } catch (error: Exception) {
                Log.e("JarvisSherpa", "Wake initialization/capture failed", error)
                if (running) failure = "$stage: ${error.javaClass.simpleName}"
            } catch (error: LinkageError) {
                Log.e("JarvisSherpa", "Native wake library unavailable", error)
                if (running) failure = "native library: ${error.javaClass.simpleName}"
            } finally {
                synchronized(lock) {
                    running = false
                    runCatching { record?.stop() }
                    runCatching { record?.release() }
                    record = null
                }
                runCatching { stream?.release() }
                runCatching { detector?.release() }
                failure?.let { reason ->
                    lastFailure = reason
                    onFailure()
                }
            }
        }, "jarvis-sherpa-kws").start()
    }

    companion object {
        private val modelLock = Any()
        private const val ASSET_DIR = "sherpa-kws"
        private val modelFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "keywords.txt")

        private fun digest(file: java.io.File): String {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }

        // Use verified private filesystem paths, not compressed APK asset handles.
        // The packaged SHA256SUMS is generated by the pinned KWS provisioning script.
        private fun verifiedModels(context: Context): java.io.File = synchronized(modelLock) {
            val sums = context.assets.open("$ASSET_DIR/SHA256SUMS.txt").bufferedReader().use { reader ->
                reader.readLines().filter { it.isNotBlank() }.associate { line ->
                    val parts = line.trim().split(Regex("\\s+"), limit = 2)
                    check(parts.size == 2)
                    parts[1].removePrefix("*") to parts[0]
                }
            }
            check(modelFiles.all { sums[it]?.matches(Regex("[a-f0-9]{64}")) == true }) { "Missing wake model checksums" }
            val root = java.io.File(context.noBackupFilesDir, "sherpa-kws-${com.example.BuildConfig.VERSION_CODE}")
            fun valid(folder: java.io.File): Boolean = modelFiles.all { name ->
                val file = java.io.File(folder, name)
                file.isFile && file.length() > 0 && digest(file) == sums[name]
            }
            if (!valid(root)) {
                val tmp = java.io.File(root.parentFile, root.name + ".partial")
                try {
                    check(!tmp.exists() || tmp.deleteRecursively())
                    check(tmp.mkdirs())
                    for (name in modelFiles) {
                        context.assets.open("$ASSET_DIR/$name").use { input ->
                            java.io.File(tmp, name).outputStream().use { output -> input.copyTo(output, 65536) }
                        }
                    }
                    check(valid(tmp)) { "Wake asset integrity verification failed" }
                    check(!root.exists() || root.deleteRecursively())
                    check(tmp.renameTo(root)) { "Wake model installation failed" }
                } finally { if (tmp.exists()) tmp.deleteRecursively() }
            }
            root
        }

        internal fun createDetector(context: Context): KeywordSpotter {
            val dir = verifiedModels(context)
            fun path(name: String) = java.io.File(dir, name).absolutePath
            check(java.io.File(dir, "keywords.txt").readText().contains("@HEY_JARVIS"))
            return KeywordSpotter(null, KeywordSpotterConfig(
                featConfig = getFeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = path("encoder.int8.onnx"),
                        decoder = path("decoder.int8.onnx"),
                        joiner = path("joiner.int8.onnx")),
                    tokens = path("tokens.txt"), numThreads = 1, provider = "cpu", modelType = "zipformer2"),
                keywordsFile = path("keywords.txt"), keywordsThreshold = 0.25f, numTrailingBlanks = 2
            ))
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
