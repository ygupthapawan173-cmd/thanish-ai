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
                if (running) onFailure()
            } catch (error: LinkageError) {
                Log.e("JarvisSherpa", "Native wake library unavailable", error)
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
        internal fun createDetector(context: Context): KeywordSpotter {
            val dir = "sherpa-kws"
            for (file in listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt", "keywords.txt")) {
                context.assets.open("$dir/$file").use { check(it.read() != -1) { "Empty wake asset: $file" } }
            }
            check(context.assets.open("$dir/keywords.txt").bufferedReader().use { it.readText().contains("@HEY_JARVIS") })
            val kws = KeywordSpotter(context.assets, KeywordSpotterConfig(
                featConfig = getFeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$dir/encoder.int8.onnx",
                        decoder = "$dir/decoder.int8.onnx",
                        joiner = "$dir/joiner.int8.onnx"),
                    tokens = "$dir/tokens.txt", numThreads = 1, provider = "cpu", modelType = "zipformer2"),
                keywordsFile = "$dir/keywords.txt", keywordsThreshold = 0.25f, numTrailingBlanks = 2
            ))
            return kws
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
