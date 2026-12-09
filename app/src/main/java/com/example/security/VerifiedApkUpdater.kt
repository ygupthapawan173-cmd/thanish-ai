package com.example.security

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest

/**
 * Verified APK Self-Update Helper (v18 Supreme):
 * Verifies SHA-256 checksum of a downloaded APK file before launching the Android package installer.
 */
object VerifiedApkUpdater {

    fun sha256OfFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyAndInstall(context: Context, apkFile: File, expectedSha256: String? = null): String {
        val verifiedFile = com.example.autonomous.UpdateTransferPolicy.verifiedApkPath(context.filesDir, apkFile)
        val originalLength = verifiedFile.length()
        val originalModified = verifiedFile.lastModified()
        require(originalLength in 1L..com.example.autonomous.UpdateTransferPolicy.MAX_APK_BYTES) { "APK size outside supported range" }
        val expected = expectedSha256?.trim().orEmpty()
        require(Regex("[0-9a-fA-F]{64}").matches(expected)) { "Mandatory SHA-256 missing or invalid" }
        require(sha256OfFile(verifiedFile).equals(expected, ignoreCase = true)) { "SHA-256 mismatch" }
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val incoming = pm.getPackageArchiveInfo(verifiedFile.absolutePath, flags) ?: throw SecurityException("Unreadable APK")
        require(incoming.packageName == context.packageName) { "APK package mismatch" }
        val currentSigners = signers(installed)
        require(currentSigners.isNotEmpty() && currentSigners == signers(incoming)) { "APK signer mismatch" }
        require(version(incoming) > version(installed)) { "APK must have a newer version code" }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            error("Verified in-app updates require Android 8 or newer.")
        }
        require(pm.canRequestPackageInstalls()) { "Allow installation from this app in Android settings" }
        // The verified private file must remain unchanged while package metadata is read.
        require(com.example.autonomous.UpdateTransferPolicy.verifiedApkPath(context.filesDir, apkFile) == verifiedFile &&
            verifiedFile.length() == originalLength && verifiedFile.lastModified() == originalModified &&
            sha256OfFile(verifiedFile).equals(expected, ignoreCase = true)) { "APK changed during verification" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", verifiedFile)
        // Confirm that the same content URI handed to the installer is readable.
        // ClipData preserves the read grant on Android/OEM intent hand-offs.
        context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            require(descriptor.statSize == originalLength) { "Installer URI size mismatch" }
        } ?: throw java.io.FileNotFoundException("Installer URI unavailable")
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            clipData = android.content.ClipData.newRawUri("Verified JARVIS update", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return "Checksum, package and signing identity verified; Android installer opened for approval."
    }
    /** Run off the main thread. Never remove an incoming newer installer. */
    internal fun cleanupInstalledUpdates(context: Context): Int {
        val pm = context.packageManager
        val installed = version(pm.getPackageInfo(context.packageName, 0))
        // Clean installed versions from both the legacy cache and persistent staging area.
        return listOf(context.cacheDir, context.filesDir).map { it.canonicalFile }.distinct().sumOf { root ->
            val dir = File(root, "updates")
            if (!dir.isDirectory || dir.canonicalFile != dir.absoluteFile) return@sumOf 0
            dir.listFiles().orEmpty().take(256).count { file ->
            runCatching {
                if (!file.isFile || file.canonicalFile != file.absoluteFile ||
                    file.parentFile != dir || !file.name.startsWith("infinity-update-") ||
                    !file.name.endsWith(".apk")) return@runCatching false
                val incoming = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return@runCatching false
                incoming.packageName == context.packageName && version(incoming) <= installed && file.delete()
            }.getOrDefault(false)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun version(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }
}
