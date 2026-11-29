package com.example.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Opt-in downloads. No cloud credentials or user text are sent to model hosts. */
object OfflineHdVoicePacks {
    enum class Pack(val id: String, val label: String, val archive: String, val sha: String, val size: Long) {
        TELUGU("telugu", "SYSPIN Telugu male (experimental)", "", "", 0),
        KITTEN("kitten", "Kitten Nano English INT8", "kitten-nano-en-v0_8-int8.tar.bz2", "6fa5be852612ce761094ba74ee6123b4fc4acfefa79bf64dc63acae4a83af2fd", 31220690),
        KOKORO("kokoro", "Kokoro English INT8", "kokoro-int8-en-v0_19.tar.bz2", "c9f0dd393615805b0bab050c340834d5e684e732aec91c0e860cd30e982c08bd", 103248205)
    }
    private const val RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"
    private const val HF = "https://huggingface.co"
    private const val TEL = "codebucketsolutions/bolo-syspin-telugu-male"
    private val mutex = Mutex()
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES).followSslRedirects(false).build()
    private var engine: OfflineTts? = null
    private var active: Pack? = null
    private fun dir(context: Context, pack: Pack) = File(context.filesDir, "hd-voices/" + pack.id)
    private fun model(pack: Pack) = if (pack == Pack.TELUGU) "model.onnx" else "model.int8.onnx"
    private fun required(pack: Pack) = if (pack == Pack.TELUGU) listOf(model(pack), "tokens.txt") else listOf(model(pack), "tokens.txt", "voices.bin", "lexicon-en-us.txt")
    fun installed(context: Context, pack: Pack): Boolean = File(dir(context, pack), "READY").isFile &&
        required(pack).all { File(dir(context, pack), it).let { f -> f.isFile && f.length() > 0 } }
    fun choose(context: Context, lang: String, english: String): Pack? =
        if (lang.startsWith("te")) Pack.TELUGU.takeIf { installed(context, it) }
        else listOf(if (english == "kokoro") Pack.KOKORO else Pack.KITTEN, Pack.KITTEN, Pack.KOKORO).distinct().firstOrNull { installed(context, it) }

    private fun hash(file: File, algorithm: String = "SHA-256"): String {
        val md = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private suspend fun download(url: String, out: File, limit: Long, expected: String? = null) {
        val md = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful && response.request.url.isHttps) { "Voice model download HTTP " + response.code }
            val body = response.body ?: throw IOException("Empty model download")
            body.byteStream().use { input -> out.outputStream().use { output ->
                val buf = ByteArray(65536)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    check(total <= limit) { "Model exceeds download limit" }
                    md.update(buf, 0, n)
                    output.write(buf, 0, n)
                }
                output.flush()
                check(total > 0) { "Empty model file" }
            } }
        }
        if (expected != null) check(md.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected) { "Model SHA-256 mismatch" }
    }

    suspend fun install(context: Context, pack: Pack): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (installed(context, pack)) return@withLock Result.success(Unit)
            val dest = dir(context, pack)
            val tmp = File(dest.parentFile, pack.id + ".partial")
            try {
                // Filesystem failures must be returned to the UI, not escape the coroutine.
                check(!tmp.exists() || tmp.deleteRecursively()) { "Could not clear incomplete voice download" }
                check(tmp.mkdirs()) { "Could not create voice download folder" }
                val minFree = if (pack.size > 0L) pack.size * 3L + 20_000_000L else 220_000_000L
                check(tmp.usableSpace >= minFree) { "Not enough free storage for voice files" }
                if (pack == Pack.TELUGU) {
                    // Resolve one immutable HF revision, verify LFS weight digest from its metadata.
                    val meta = File(tmp, "metadata.json")
                    download("$HF/api/models/$TEL?blobs=true", meta, 2_000_000)
                    val json = JSONObject(meta.readText())
                    val revision = json.getString("sha")
                    check(revision.matches(Regex("[0-9a-f]{40}")))
                    val siblings = json.getJSONArray("siblings")
                    for (name in required(pack)) {
                        val entry = (0 until siblings.length()).map { siblings.getJSONObject(it) }.first { it.optString("rfilename") == name }
                        val expectedSize = entry.optLong("size", -1)
                        check(expectedSize in 1..200_000_000L)
                        val lfs = entry.optJSONObject("lfs")
                        val digest = lfs?.optString("sha256")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                        if (name.endsWith(".onnx")) check(digest != null) { "No verified model weight digest" }
                        val out = File(tmp, name)
                        download("$HF/$TEL/resolve/$revision/$name", out, expectedSize, digest)
                        check(out.length() == expectedSize)
                        if (digest == null) {
                            val blob = entry.optString("blobId")
                            check(blob.matches(Regex("[0-9a-f]{40}")))
                            val md = MessageDigest.getInstance("SHA-1")
                            md.update(("blob " + out.length() + "\u0000").toByteArray())
                            out.inputStream().use { input ->
                                val buffer = ByteArray(65536)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    md.update(buffer, 0, n)
                                }
                            }
                            check(md.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == blob)
                        }
                    }
                    check(File(tmp, "tokens.txt").readText().any { it in '\u0C00'..'\u0C7F' }) { "Telugu tokenizer not supported by this build" }
                    meta.delete()
                } else {
                    val archive = File(tmp, "download.tar.bz2")
                    download(RELEASE + pack.archive, archive, pack.size, pack.sha)
                    val allowed = setOf(model(pack), "tokens.txt", "voices.bin")
                    TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val entry = tar.nextTarEntry ?: break
                            val name = entry.name.substringAfterLast('/')
                            if (!entry.isFile || name !in allowed) continue
                            check(entry.size in 1..200_000_000L)
                            val out = File(tmp, name)
                            check(!out.exists())
                            out.outputStream().use { output ->
                                val buffer = ByteArray(65536)
                                var remaining = entry.size
                                while (remaining > 0L) {
                                    coroutineContext.ensureActive()
                                    val n = tar.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                    check(n > 0) { "Truncated voice archive" }
                                    output.write(buffer, 0, n)
                                    remaining -= n
                                }
                            }
                            check(out.length() == entry.size)
                        }
                    }
                    archive.delete()
                    download(RELEASE + "lexicon-en-us.txt", File(tmp, "lexicon-en-us.txt"), 6305773, "8b67ae549a465eee78f92ecb74644ad90c3c58ce65f19c68baf85878a10ef73a")
                }
                check(required(pack).all { File(tmp, it).let { f -> f.isFile && f.length() > 0 } })
                File(tmp, "READY").writeText("1")
                val backup = File(dest.parentFile, pack.id + ".backup")
                if (backup.exists() && !dest.exists()) check(backup.renameTo(dest))
                check(!backup.exists() || backup.deleteRecursively())
                if (dest.exists()) check(dest.renameTo(backup)) { "Could not stage previous voice files" }
                if (!tmp.renameTo(dest)) {
                    if (backup.exists()) check(backup.renameTo(dest)) { "Voice recovery requires retry" }
                    error("Could not install voice files")
                }
                runCatching { backup.deleteRecursively() }
                Result.success(Unit)
            } catch (e: Exception) {
                runCatching { tmp.deleteRecursively() }
                if (e is CancellationException) throw e
                Result.failure(e)
            }
        }
    }

    suspend fun remove(context: Context, pack: Pack) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (active == pack) { engine?.release(); engine = null; active = null }
            dir(context, pack).deleteRecursively()
        }
    }

    suspend fun synthesize(context: Context, pack: Pack, text: String, sid: Int): Result<ByteArray> = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                check(installed(context, pack)) { "Download the selected voice pack first" }
                val d = dir(context, pack)
                fun path(name: String) = File(d, name).absolutePath
                if (active != pack || engine == null) {
                    engine?.release(); engine = null; active = null
                    val config = when (pack) {
                        Pack.TELUGU -> OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = path(model(pack)), tokens = path("tokens.txt")), numThreads = 2)
                        Pack.KITTEN -> OfflineTtsModelConfig(kitten = OfflineTtsKittenModelConfig(model = path(model(pack)), voices = path("voices.bin"), tokens = path("tokens.txt"), lexicon = path("lexicon-en-us.txt")), numThreads = 2)
                        Pack.KOKORO -> OfflineTtsModelConfig(kokoro = OfflineTtsKokoroModelConfig(model = path(model(pack)), voices = path("voices.bin"), tokens = path("tokens.txt"), lexicon = path("lexicon-en-us.txt")), numThreads = 2)
                    }
                    engine = OfflineTts(config = OfflineTtsConfig(model = config))
                    active = pack
                }
                val tts = checkNotNull(engine)
                // Sherpa 2.0.3 JNI expects callback.invoke(float[]): Integer.
                // Kotlin indy lambdas can expose only invoke(Object), causing a native SIGABRT
                // (confirmed in Android 16 runtime run 46146237461).
                // Use the callback-free API for every pack; cancellation is checked before
                // and after native inference, not while the blocking JNI call is running.
                coroutineContext.ensureActive()
                val speaker = if (pack == Pack.TELUGU) 0 else sid.coerceIn(0, (tts.numSpeakers() - 1).coerceAtLeast(0))
                val audio = tts.generate(text.take(1500), speaker, 1.0f)
                coroutineContext.ensureActive()
                check(audio.samples.isNotEmpty()) { "Local model generated no audio" }
                val pcm = java.nio.ByteBuffer.allocate(audio.samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                audio.samples.forEach { pcm.putShort((it.coerceIn(-1f, 1f) * 32767f).toInt().toShort()) }
                Result.success(GeminiSpeechOutput.wav(pcm.array(), audio.sampleRate))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure(e) }
            catch (e: LinkageError) { Result.failure(IOException("Offline neural runtime unavailable", e)) }
        }
    }
}
