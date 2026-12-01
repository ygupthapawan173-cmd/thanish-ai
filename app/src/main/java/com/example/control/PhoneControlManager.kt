package com.example.control

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.ai.SmartActionPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class PhoneControlManager(private val context: Context) {

    private val contactsHelper = ContactsHelper(context)
    private companion object { val torchMutex = Mutex() }

    fun getBatterySummary(): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (pct !in 0..100) return "Battery status unavailable."
        return "Battery is at $pct% (${if (bm.isCharging) "charging" else "on battery"})."
    }

    fun getBatteryPercent(): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }

    fun getInstalledLauncherApps(): List<SmartActionPolicy.App> {
        val pm = context.packageManager
        return runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { SmartActionPolicy.App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
                .distinctBy { it.packageId }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
        }.getOrDefault(emptyList())
    }

    fun setFlashlight(enabled: Boolean): String = try {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = cm.cameraIdList.firstOrNull { id ->
            val c = cm.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: return "No rear flashlight found."
        cm.setTorchMode(camId, enabled)
        "Flashlight request submitted; state not verified."
    } catch (e: Exception) {
        "Flashlight error: ${e.message}"
    }

    /** Callback-confirmed torch operation, without blocking the main thread. */
    suspend fun setFlashlightVerified(enabled: Boolean): String = torchMutex.withLock {
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(CameraManager::class.java)
                ?: return@withContext "Flashlight error: camera service unavailable."
            val id = try {
                cm.cameraIdList.firstOrNull { camera ->
                    val c = cm.getCameraCharacteristics(camera)
                    c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                        c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
            } catch (e: Exception) { return@withContext "Flashlight error: camera unavailable." }
                ?: return@withContext "No rear flashlight found."
            val events = Channel<Boolean?>(Channel.CONFLATED)
            val callback = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, active: Boolean) {
                    if (cameraId == id) events.trySend(active)
                }
                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == id) events.trySend(null)
                }
            }
            val thread = android.os.HandlerThread("jarvis-torch-check")
            thread.start()
            try {
                cm.registerTorchCallback(callback, android.os.Handler(thread.looper))
                val before = withTimeoutOrNull(1000L) { events.receive() }
                val success = if (enabled) "Flashlight turned ON." else "Flashlight turned OFF."
                if (before == enabled) return@withContext success
                kotlin.coroutines.coroutineContext.ensureActive()
                cm.setTorchMode(id, enabled)
                val confirmed = withTimeoutOrNull(1500L) {
                    while (events.receive() != enabled) { kotlin.coroutines.coroutineContext.ensureActive() }
                    true
                } == true
                if (confirmed) success else "Flashlight requested; hardware confirmation unavailable."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { "Flashlight error: " + e.message.orEmpty() }
            finally {
                runCatching { cm.unregisterTorchCallback(callback) }
                events.close()
                thread.quitSafely()
            }
        }
    }

    fun getMediaVolumePercent(): Int = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max > 0) (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / max else 0
    }.getOrDefault(0)

    fun setMediaVolume(percent: Int, showSystemUi: Boolean = true): String = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val clamped = percent.coerceIn(0, 100)
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((clamped / 100f) * maxVol).toInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, if (showSystemUi) AudioManager.FLAG_SHOW_UI else 0)
        if (maxVol <= 0 || am.getStreamVolume(AudioManager.STREAM_MUSIC) != target) "Volume request not verified."
        else "Media volume set to ${getMediaVolumePercent()}%."
    } catch (e: Exception) {
        "Volume error: ${e.message}"
    }

    fun openAppByName(appName: String): String {
        val apps = getInstalledLauncherApps()
        val matches = SmartActionPolicy.matchApp(appName, apps)
        if (matches.isEmpty()) return "No installed app matched '$appName'."
        if (matches.size > 1) return "Multiple apps matched: ${matches.take(5).joinToString { it.label }}."
        val match = matches.single()
        val launch = context.packageManager.getLaunchIntentForPackage(match.packageId)
            ?: return "Unable to launch '${match.label}'."
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opened ${match.label}."
    }

    /** Verify a launch against the actual active accessibility window when consented. */
    suspend fun openAppVerified(appName: String): String = withContext(Dispatchers.Main) {
        val matches = SmartActionPolicy.matchApp(appName, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched '$appName'."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val unlocked = runCatching {
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        }.getOrDefault(false)
        if (!unlocked) return@withContext "Device locked; app launch blocked."
        val match = matches.single()
        val launch = context.packageManager.getLaunchIntentForPackage(match.packageId)
            ?: return@withContext "Unable to launch '${match.label}'."
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val svc = PanduAccessibilityService.instance
            ?: return@withContext "App launch requested: ${match.label}; foreground not verified."
        val observed = withTimeoutOrNull(1_800L) {
            while (!svc.foregroundPackageMatches(match.packageId)) kotlinx.coroutines.delay(100L)
            true
        } == true
        if (observed) "App foreground verified: ${match.label}."
        else "App launch requested: ${match.label}; foreground not verified."
    }

    fun adjustMediaVolume(direction: String): String {
        if (direction !in setOf("up", "down")) return "Invalid volume direction."
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return "Volume request not verified."
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (direction == "up") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val verified = if (direction == "up") after > before || (before == max && after == max)
            else after < before || (before == 0 && after == 0)
        return if (verified && after in 0..max) "Media volume set to ${after * 100 / max}%."
            else "Volume request not verified."
    }

    fun dialForConfirmation(target: String): String {
        val q = target.trim()
        val number = if (q.matches(Regex("[+0-9 ()-]{3,30}"))) {
            q.filter { it.isDigit() || it == '+' }
        } else {
            if (!contactsHelper.hasPermission()) return "Contacts permission not granted."
            val matches = contactsHelper.findContacts(q, limit = 10)
                .filter { it.displayName.equals(q, true) }
                .distinctBy { it.phoneNumber }
            if (matches.size != 1) return "Contact missing or ambiguous. Say exact contact name or phone number."
            matches.single().phoneNumber
        }
        if (!number.matches(Regex("[+]?[0-9]{3,20}"))) return "Invalid phone number."
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Dialer opened for confirmation."
    }

    fun callContactOrNumber(contactOrNumber: String): String {
        val resolved = contactsHelper.resolvePhoneOrName(contactOrNumber)
            ?: return "Could not find contact '$contactOrNumber'."
        val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (hasCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:${resolved.phoneNumber}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (hasCall) "Calling ${resolved.displayName}." else "Opened dialer for ${resolved.displayName}."
    }

    fun sendSmsDraft(numberOrContact: String, message: String): String = try {
        val resolved = contactsHelper.resolvePhoneOrName(numberOrContact)
        val num = resolved?.phoneNumber ?: numberOrContact.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(num)}")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened SMS draft for ${resolved?.displayName ?: num}. Confirm Send in Messages."
    } catch (e: Exception) {
        "SMS error: ${e.message}"
    }

    fun setAlarm(hour24: Int, minute: Int, label: String): String = try {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "JARVIS INFINITY Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        String.format("Alarm request opened for %02d:%02d.", hour24.coerceIn(0, 23), minute.coerceIn(0, 59))
    } catch (e: Exception) {
        "Alarm error: ${e.message}"
    }

    fun setTimer(seconds: Int, label: String): String = try {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "JARVIS INFINITY Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Timer opened for ${seconds.coerceAtLeast(1)} seconds."
    } catch (e: Exception) {
        "Timer error: ${e.message}"
    }

    fun lookupContact(nameQuery: String): String {
        if (!contactsHelper.hasPermission()) return "Contacts permission not granted."
        val matches = contactsHelper.findContacts(nameQuery, limit = 5)
        if (matches.isEmpty()) return "No contacts found matching '$nameQuery'."
        return matches.joinToString("; ") { "${it.displayName}: ${it.phoneNumber}" }
    }

    fun readUpcomingCalendarEvents(daysAhead: Int = 2): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Calendar permission not granted."
        }
        val now = System.currentTimeMillis()
        val end = now + (daysAhead.coerceIn(1, 14) * 24L * 60L * 60L * 1000L)
        val fmt = SimpleDateFormat("EEE hh:mm a", Locale.getDefault())
        val items = mutableListOf<String>()
        val projection = arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART)
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        runCatching {
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                arrayOf(now.toString(), end.toString()),
                "${CalendarContract.Events.DTSTART} ASC"
            )?.use { c ->
                while (c.moveToNext() && items.size < 6) {
                    val title = c.getString(0).orEmpty().ifBlank { "Untitled Event" }
                    items.add("${fmt.format(Date(c.getLong(1)))}: $title")
                }
            }
        }
        return if (items.isEmpty()) "No upcoming calendar events." else items.joinToString("\n")
    }

    fun createCalendarEvent(title: String, description: String): String = try {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title.ifBlank { "JARVIS INFINITY Event" })
            putExtra(CalendarContract.Events.DESCRIPTION, description)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        "Opened Calendar to add '$title'."
    } catch (e: Exception) {
        "Calendar error: ${e.message}"
    }

    fun openSystemSetting(section: String): String {
        val action = when (section.lowercase()) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "internet" -> Settings.ACTION_WIRELESS_SETTINGS
            "brightness", "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume", "dnd" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opened $section settings."
    }
}
