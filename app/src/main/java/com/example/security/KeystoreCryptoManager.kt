package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encryption for API keys & personal memory.
 */
object KeystoreCryptoManager {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "omega_v18_master_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Synchronized private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(spec)
        return gen.generateKey()
    }

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            "ENC1:" + Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
        } catch (_: Exception) {
            throw IllegalStateException("Android Keystore encryption failed; data was not saved")
        }
    }

    /** Strict decoder for migrated database columns. Never returns an empty value on auth failure. */
    fun decryptStrict(stored: String): String {
        if (stored.isEmpty()) return ""
        require(stored.startsWith("ENC1:")) { "Encrypted database value required" }
        val parts = stored.removePrefix("ENC1:").split(":")
        require(parts.size == 2) { "Invalid encrypted value" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val data = Base64.decode(parts[1], Base64.NO_WRAP)
        require(iv.size == 12 && data.size >= 16) { "Invalid encrypted value" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val existing = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IllegalStateException("Original encryption key unavailable")
        cipher.init(Cipher.DECRYPT_MODE, existing, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    fun decrypt(stored: String): String {
        if (!stored.startsWith("ENC1:")) return stored // legacy preference compatibility
        return runCatching { decryptStrict(stored) }.getOrDefault("")
    }
}


/** Local single-note vault. UI requires biometric verification; no model, export or cloud route. */
internal object PrivateNoteVault {
    private fun file(context: android.content.Context) =
        android.util.AtomicFile(java.io.File(context.noBackupFilesDir, "private-note.enc"))

    /** Explicit local lexical retrieval; never uploads text, retains no index or query history. */
    internal fun findReferenceLines(note: String, query: String): List<String> {
        val tokens = query.trim().lowercase(java.util.Locale.ROOT)
            .split(Regex("\\s+")).filter { it.isNotBlank() }.distinct().take(12)
        if (tokens.isEmpty()) return emptyList()
        return note.take(4000).lineSequence().mapIndexed { index, line ->
            val lower = line.lowercase(java.util.Locale.ROOT)
            Triple(index + 1, line, tokens.count { lower.contains(it) })
        }.filter { it.third > 0 }.sortedWith(compareByDescending<Triple<Int, String, Int>> { it.third }.thenBy { it.first })
            .take(5).map { "Line ${it.first}: ${it.second.take(360)}" }.toList()
    }
    private var deniedCount = 0
    private var blockedUntil = 0L

    @Synchronized fun remainingLockMs(now: Long): Long = (blockedUntil - now).coerceAtLeast(0L)
    @Synchronized fun recordAuthentication(success: Boolean, now: Long): Boolean {
        if (remainingLockMs(now) > 0L) return false
        if (success) {
            deniedCount = 0
            return true
        }
        if (++deniedCount >= 3) {
            deniedCount = 0
            blockedUntil = now + 60_000L
        }
        return false
    }

    internal fun sessionValid(started: Long, now: Long, foreground: Boolean, unlocked: Boolean): Boolean =
        started >= 0L && now >= started && now - started < 30_000L && foreground && unlocked

    fun deviceUnlocked(context: android.content.Context): Boolean =
        runCatching {
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false &&
                context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
        }.getOrDefault(false)

    @Synchronized fun read(context: android.content.Context, authorized: () -> Boolean): String {
        check(authorized())
        val atomic = file(context)
        val encrypted = try {
            atomic.openRead().use { input ->
                require(input.available() in 1..32_000)
                val bytes = input.readBytes()
                require(bytes.size in 1..32_000)
                bytes.toString(Charsets.UTF_8)
            }
        } catch (e: java.io.FileNotFoundException) {
            if (atomic.baseFile.exists()) throw e
            return ""
        }
        val value = KeystoreCryptoManager.decryptStrict(encrypted)
        require(value.length <= 4000 && authorized())
        return value
    }

    @Synchronized fun save(context: android.content.Context, value: String, authorized: () -> Boolean): Boolean {
        if (!authorized() || value.length > 4000) return false
        val atomic = file(context)
        if (value.isEmpty()) {
            // Explicit authenticated clear; do not leave a plaintext copy.
            atomic.delete()
            return !atomic.baseFile.exists()
        }
        val encrypted = KeystoreCryptoManager.encrypt(value)
        if (!authorized()) return false
        val output = atomic.startWrite()
        try {
            output.write(encrypted.toByteArray(Charsets.UTF_8))
            if (!authorized()) {
                atomic.failWrite(output)
                return false
            }
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
        return read(context, authorized) == value
    }
}
