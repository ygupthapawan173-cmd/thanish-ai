package com.example.control

import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

object BiometricSafetyGate {
    fun authenticate(
        context: Context,
        title: String = "Confirm Sensitive Action",
        subtitle: String = "Verify fingerprint or face to proceed",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) = authenticateWithSignal(context, title, subtitle, CancellationSignal(), onSuccess, onError)

    internal suspend fun authenticateAwait(context: Context, title: String, subtitle: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            withTimeoutOrNull(30_000L) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    val signal = CancellationSignal()
                    continuation.invokeOnCancellation { signal.cancel() }
                    if (continuation.isActive) {
                        authenticateWithSignal(context, title, subtitle, signal,
                            onSuccess = { if (continuation.isActive) continuation.resume(true) },
                            onError = { if (continuation.isActive) continuation.resume(false) })
                    }
                }
            } == true
        }

    private fun authenticateWithSignal(
        context: Context, title: String, subtitle: String, signal: CancellationSignal,
        onSuccess: () -> Unit, onError: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onError("Biometric verification is unavailable on this Android version.")
            return
        }
        val executor = ContextCompat.getMainExecutor(context)
        val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
        fun successOnce() { if (delivered.compareAndSet(false, true)) onSuccess() }
        fun errorOnce(message: String) { if (delivered.compareAndSet(false, true)) onError(message) }
        try {
            val prompt = BiometricPrompt.Builder(context)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Cancel", executor) { _, _ -> errorOnce("Cancelled by user.") }
                .build()

            prompt.authenticate(
                signal,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = successOnce()
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        errorOnce(errString?.toString() ?: "Biometric verification failed.")
                    }
                }
            )
        } catch (e: Exception) {
            errorOnce(e.message ?: "Biometric hardware unavailable.")
        }
    }
}
