package com.example.control

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Authorized native backend gateway, failover selector, live system state snapshotter,
 * reversible system setting transaction store, and non-secret policy exporter
 * (IDs 108, 109, 116, 118, 120, 150, 159, 160).
 */
class JarvisManagedDeviceAdminReceiver : android.app.admin.DeviceAdminReceiver()
internal object SystemBackendGateway {

    enum class ExecutionBackend {
        NATIVE_DIRECT,
        ACCESSIBILITY_SERVICE,
        SYSTEM_SETTINGS_HANDOFF,
        UNAVAILABLE
    }

    data class BackendResolution(
        val primary: ExecutionBackend,
        val fallback: ExecutionBackend,
        val reason: String
    )

    data class LiveSystemSnapshot(
        val batteryPercent: Int,
        val charging: Boolean,
        val interactive: Boolean,
        val powerSaveMode: Boolean,
        val thermalStatus: Int,
        val ringerMode: Int,
        val networkValidated: Boolean
    )

    data class ReversibleSettingState(
        val key: String,
        val previousIntValue: Int,
        val capturedAtMs: Long
    )

    private val lastReversibleSetting = AtomicReference<ReversibleSettingState?>(null)

    /** ID 109 & ID 118: Select authorized backend with deterministic failover chain. */
    fun resolveBackend(
        operationCategory: String,
        canWriteSettings: Boolean,
        accessibilityConnected: Boolean,
        notificationPolicyGranted: Boolean
    ): BackendResolution {
        return when (operationCategory.lowercase(Locale.ROOT)) {
            "display_setting" -> if (canWriteSettings) {
                BackendResolution(
                    ExecutionBackend.NATIVE_DIRECT,
                    ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                    "WRITE_SETTINGS granted for direct Settings.System write"
                )
            } else {
                BackendResolution(
                    ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                    ExecutionBackend.UNAVAILABLE,
                    "WRITE_SETTINGS not granted; handing off to native Settings"
                )
            }
            "dnd_policy" -> if (notificationPolicyGranted) {
                BackendResolution(
                    ExecutionBackend.NATIVE_DIRECT,
                    ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                    "Notification policy access granted for direct DND control"
                )
            } else {
                BackendResolution(
                    ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                    ExecutionBackend.UNAVAILABLE,
                    "Notification policy access not granted; handing off to Settings"
                )
            }
            "ui_navigation", "screen_gesture", "lock_screen" -> if (accessibilityConnected) {
                BackendResolution(
                    ExecutionBackend.ACCESSIBILITY_SERVICE,
                    ExecutionBackend.UNAVAILABLE,
                    "Accessibility service active for UI navigation/gestures"
                )
            } else {
                BackendResolution(
                    ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                    ExecutionBackend.UNAVAILABLE,
                    "Accessibility service inactive; owner enablement required"
                )
            }
            "radio_restricted" -> BackendResolution(
                ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                ExecutionBackend.UNAVAILABLE,
                "Privileged radio mutation requires system Settings handoff"
            )
            else -> BackendResolution(
                ExecutionBackend.NATIVE_DIRECT,
                ExecutionBackend.SYSTEM_SETTINGS_HANDOFF,
                "Default native Android API execution"
            )
        }
    }

    /** ID 116: On-demand unified system state observer snapshot (no persistent polling). */
    fun observeLiveSystemState(context: Context): LiveSystemSnapshot {
        val bm = runCatching { context.getSystemService(BatteryManager::class.java) }.getOrNull()
        val pm = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
        val am = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        val pct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrNull()
            ?.takeIf { it in 0..100 } ?: -1
        val charging = runCatching { bm?.isCharging }.getOrNull() ?: false
        val interactive = runCatching { pm?.isInteractive }.getOrNull() ?: false
        val powerSave = runCatching { pm?.isPowerSaveMode }.getOrNull() ?: false
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            runCatching { pm?.currentThermalStatus }.getOrNull() ?: -1
        } else -1
        val ringer = runCatching { am?.ringerMode }.getOrNull() ?: -1
        val validated = runCatching {
            cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        return LiveSystemSnapshot(pct, charging, interactive, powerSave, thermal, ringer, validated)
    }

    /** ID 120: Capture prior modifiable setting value before mutating so rollback is possible. */
    @Synchronized fun recordPreviousSetting(key: String, previousValue: Int, nowMs: Long = System.currentTimeMillis()) {
        if (key.isNotBlank()) {
            lastReversibleSetting.set(ReversibleSettingState(key, previousValue, nowMs))
        }
    }

    fun peekLastReversibleSetting(): ReversibleSettingState? = lastReversibleSetting.get()

    fun consumeLastReversibleSetting(): ReversibleSettingState? = lastReversibleSetting.getAndSet(null)

    /** ID 120: Roll back the last captured reversible system setting via authorized Android API. */
    @Synchronized fun rollbackLastSetting(context: Context): String {
        val prev = peekLastReversibleSetting()
            ?: return "No reversible system setting transaction recorded."
        val outcome = try {
            when (prev.key) {
                "media_volume" -> {
                    val am = context.getSystemService(AudioManager::class.java)
                        ?: return "Audio service unavailable for rollback."
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    if (max <= 0) return "Media volume rollback unavailable."
                    val target = prev.previousIntValue.coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == target)
                        "Rolled back media volume; verified."
                    else "Media volume rollback requested; not verified."
                }
                Settings.System.ACCELEROMETER_ROTATION,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_OFF_TIMEOUT,
                Settings.System.SCREEN_BRIGHTNESS -> {
                    if (!Settings.System.canWrite(context)) {
                        return "Modify system settings permission required for rollback."
                    }
                    val ok = Settings.System.putInt(context.contentResolver, prev.key, prev.previousIntValue) &&
                        Settings.System.getInt(context.contentResolver, prev.key, Int.MIN_VALUE) == prev.previousIntValue
                    if (ok) "Rolled back ${prev.key}; verified." else "Rollback request not verified."
                }
                else -> "Unsupported rollback key."
            }
        } catch (_: Exception) {
            "Rollback failed: system restricted modification."
        }
        if (outcome.endsWith("; verified.")) lastReversibleSetting.compareAndSet(prev, null)
        return outcome
    }

    /** IDs 108, 150, 159, 160: Build non-secret local policy & permission status snapshot JSON. */
    fun buildPolicySnapshotJson(context: Context): String {
        val state = observeLiveSystemState(context)
        val canWrite = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
        val nm = runCatching { context.getSystemService(android.app.NotificationManager::class.java) }.getOrNull()
        val dndAccess = if (Build.VERSION.SDK_INT >= 23) {
            runCatching { nm?.isNotificationPolicyAccessGranted == true }.getOrDefault(false)
        } else false
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        val metered = runCatching { cm?.activeNetwork != null && cm.isActiveNetworkMetered }.getOrDefault(false)
        return JSONObject()
            .put("schema", 1)
            .put("type", "jarvis_policy_snapshot")
            .put("writeSettingsGranted", canWrite)
            .put("dndPolicyAccessGranted", dndAccess)
            .put("accessibilityConnected", PanduAccessibilityService.isConnected.value)
            .put("notificationListenerConnected", NotificationInbox.listenerConnected)
            .put("networkValidated", state.networkValidated)
            .put("networkMetered", metered)
            .put("powerSaveMode", state.powerSaveMode)
            .put("credentialsIncluded", false)
            .toString(2)
    }
}
