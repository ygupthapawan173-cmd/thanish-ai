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

/** Bounded owner-entered raw IR codes, not a guessed brand/power-code database. */
internal object IrPulsePolicy {
    data class Frame(val frequency: Int, val pulses: IntArray)

    /** Compare an observed frame with owner-labeled references; shared protocols may be ambiguous. */
    internal fun matchingProfiles(observed: String, profiles: Map<String, String>): List<String> {
        val sample = parse(observed)?.singleOrNull() ?: return emptyList()
        if (sample.pulses.size < 8 || profiles.size > 16) return emptyList()
        return profiles.entries.filter { (name, raw) ->
            val ref = parse(raw)?.singleOrNull() ?: return@filter false
            name.isNotBlank() && name.length <= 64 &&
                sample.pulses.size == ref.pulses.size &&
                kotlin.math.abs(sample.frequency - ref.frequency) <= maxOf(1000, ref.frequency / 20) &&
                sample.pulses.indices.all { index ->
                    val expected = ref.pulses[index]
                    kotlin.math.abs(sample.pulses[index] - expected) <= maxOf(120, expected / 4)
                }
        }.map { it.key }.sorted()
    }

    /** Require a measured crossing, rather than firing on the initial sensor sample. */
    internal class DarknessCrossing(private val threshold: Float) {
        init { require(threshold.isFinite() && threshold in 1f..1000f) }
        private var armed = false
        private var fired = false
        fun sample(lux: Float): Boolean {
            if (fired || !lux.isFinite() || lux < 0f) return false
            if (lux >= threshold + maxOf(2f, threshold * 0.1f)) armed = true
            if (!armed || lux >= threshold) return false
            fired = true
            return true
        }
    }
    /** Import only raw Flipper IR records. Parsed protocols require verified encoders. */
    fun importRaw(raw: String): String? {
        if (raw.length !in 1..24000) return null
        val rows = raw.lineSequence().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }.toList()
        if (rows.size < 7 || rows[0] != "Filetype: IR signals file" || rows[1] != "Version: 1") return null
        val frames = mutableListOf<String>()
        var fields = linkedMapOf<String, String>()
        fun finish(): Boolean {
            if (fields.keys != setOf("name", "type", "frequency", "duty_cycle", "data") ||
                fields["name"].orEmpty().length !in 1..100 || fields["type"] != "raw") return false
            val duty = fields["duty_cycle"]?.toDoubleOrNull() ?: return false
            if (!duty.isFinite() || duty !in 0.25..0.40) return false
            val line = fields.getValue("frequency") + ": " + fields.getValue("data")
            if (parse(line)?.size != 1 || frames.size >= 4) return false
            frames.add(line)
            fields = linkedMapOf()
            return true
        }
        for (row in rows.drop(2)) {
            val pair = row.split(':', limit = 2)
            if (pair.size != 2 || pair[0] !in setOf("name", "type", "frequency", "duty_cycle", "data")) return null
            if (pair[0] == "name" && fields.isNotEmpty() && !finish()) return null
            if (fields.put(pair[0], pair[1].trim()) != null) return null
        }
        if (!finish()) return null
        return frames.joinToString("\n").takeIf { parse(it) != null }
    }

    fun parse(raw: String): List<Frame>? {
        if (raw.length !in 1..12000) return null
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size !in 1..4) return null
        val frames = mutableListOf<Frame>()
        for (line in lines) {
            val parts = line.split(':', limit = 2)
            if (parts.size != 2) return null
            val frequency = parts[0].trim().toIntOrNull() ?: return null
            if (frequency !in 20_000..100_000) return null
            val tokens = parts[1].trim().split(Regex("[,\\s]+"))
            if (tokens.size !in 2..512 || tokens.size % 2 != 0) return null
            val pulses = tokens.map { it.toIntOrNull()?.takeIf { n -> n in 1..100_000 } ?: return null }.toIntArray()
            if (pulses.sumOf { it.toLong() } > 500_000L) return null
            frames.add(Frame(frequency, pulses))
        }
        return frames
    }
}

/** Process-bound owner consent; an old WorkManager job cannot send after process death or reboot. */
internal object OwnedIrSleepTimer {
    internal data class Request(val token: String, val raw: String, val due: Long, val generation: Long)
    private var pending: Request? = null
    private var claimed = false
    private val _status = kotlinx.coroutines.flow.MutableStateFlow("No background IR timer armed.")
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status
    internal fun withinWindow(due: Long, now: Long): Boolean =
        due >= 0L && now >= due && now - due <= 300_000L

    @Synchronized fun arm(context: Context, raw: String, minutes: Int): Boolean {
        val control = PhoneControlManager(context)
        if (pending != null || minutes !in 1..120 || IrPulsePolicy.parse(raw)?.size != 1 ||
            !control.irSessionAllowed() || !control.hasIrEmitter()) return false
        val delay = minutes * 60_000L
        val request = Request(java.util.UUID.randomUUID().toString(), raw,
            android.os.SystemClock.elapsedRealtime() + delay, AgentHudBus.currentAbortGeneration())
        pending = request
        claimed = false
        return try {
            val work = androidx.work.OneTimeWorkRequestBuilder<com.example.evo.OwnedIrSleepWorker>()
                .setInitialDelay(delay, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setInputData(androidx.work.workDataOf("token" to request.token)).build()
            androidx.work.WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "jarvis-owned-ir-sleep", androidx.work.ExistingWorkPolicy.REPLACE, work)
            _status.value = "Armed for approximately $minutes minute(s); one send only."
            true
        } catch (_: Exception) {
            pending = null
            _status.value = "Unable to schedule IR."
            false
        }
    }

    @Synchronized fun claim(token: String): Request? {
        val request = pending ?: return null
        if (request.token != token || claimed) return null
        if (!stillAuthorized(request)) {
            finish(token)
            _status.value = "Timer expired or stopped; no IR sent."
            return null
        }
        claimed = true
        _status.value = "Scheduled IR transmission starting."
        return request
    }

    @Synchronized fun stillAuthorized(request: Request): Boolean =
        pending == request && request.generation == AgentHudBus.currentAbortGeneration() &&
            withinWindow(request.due, android.os.SystemClock.elapsedRealtime())

    @Synchronized fun finish(token: String) {
        if (pending?.token != token) return
        pending = null
        claimed = false
        _status.value = "Timer consumed; appliance response not verified."
    }

    @Synchronized fun cancel(context: Context) {
        pending = null
        claimed = false
        _status.value = "Background IR timer cancelled."
        runCatching { androidx.work.WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork("jarvis-owned-ir-sleep") }
    }
}

/** USB host contract for owner-built IR firmware, not a universal USB/serial driver.
 * Vendor interface class 255, subclass 74, protocol 1. UTF-8 newline-terminated messages:
 * HELLO JARVIS_IR_V1 -> READY JARVIS_IR_V1; SEND <frequency>:<comma-separated pulses> -> OK.
 * One bounded frame per explicit owner click; no shell or arbitrary byte payload. */
internal object OwnedUsbIrBridge {
    private val mutex = Mutex()
    const val PERMISSION_ACTION = "com.example.jarvis.USB_IR_PERMISSION"
    internal data class Device(val name: String, val id: Int, val vendor: Int, val product: Int)
    private data class Port(val intf: android.hardware.usb.UsbInterface,
        val input: android.hardware.usb.UsbEndpoint, val output: android.hardware.usb.UsbEndpoint)

    private fun port(device: android.hardware.usb.UsbDevice): Port? {
        val ports = (0 until device.interfaceCount).mapNotNull { index ->
            val intf = device.getInterface(index)
            if (intf.interfaceClass != 255 || intf.interfaceSubclass != 74 || intf.interfaceProtocol != 1)
                return@mapNotNull null
            val endpoints = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
                .filter { it.type == android.hardware.usb.UsbConstants.USB_ENDPOINT_XFER_BULK }
            val input = endpoints.singleOrNull { it.direction == android.hardware.usb.UsbConstants.USB_DIR_IN }
                ?: return@mapNotNull null
            val output = endpoints.singleOrNull { it.direction == android.hardware.usb.UsbConstants.USB_DIR_OUT }
                ?: return@mapNotNull null
            Port(intf, input, output)
        }
        return ports.singleOrNull()
    }

    private fun manager(context: Context) = context.getSystemService(android.hardware.usb.UsbManager::class.java)
    private fun identity(device: android.hardware.usb.UsbDevice) =
        Device(device.deviceName, device.deviceId, device.vendorId, device.productId)
    private fun resolve(manager: android.hardware.usb.UsbManager, selected: Device) =
        manager.deviceList[selected.name]?.takeIf { identity(it) == selected && port(it) != null }

    fun devices(context: Context): List<Device> = runCatching {
        manager(context)?.deviceList?.values.orEmpty().filter { port(it) != null }
            .map(::identity).sortedBy { it.name }.take(16)
    }.getOrDefault(emptyList())

    fun permitted(context: Context, selected: Device): Boolean = runCatching {
        val usb = manager(context) ?: return@runCatching false
        val device = resolve(usb, selected) ?: return@runCatching false
        usb.hasPermission(device)
    }.getOrDefault(false)

    fun requestPermission(context: Context, selected: Device): Boolean = runCatching {
        if (!PhoneControlManager(context).irSessionAllowed()) return@runCatching false
        val usb = manager(context) ?: return@runCatching false
        val device = resolve(usb, selected) ?: return@runCatching false
        val intent = Intent(PERMISSION_ACTION).setPackage(context.packageName)
        val result = android.app.PendingIntent.getBroadcast(context, selected.id, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        usb.requestPermission(device, result)
        true
    }.getOrDefault(false)

    internal fun payload(raw: String): String? =
        IrPulsePolicy.parse(raw)?.singleOrNull()?.let {
            "SEND " + it.frequency + ":" + it.pulses.joinToString(",") + "\n"
        }

    suspend fun transmit(context: Context, selected: Device, raw: String, generation: Long): String =
        withContext(Dispatchers.IO) {
            val message = payload(raw) ?: return@withContext "Use one valid raw IR frame."
            val usb = manager(context) ?: return@withContext "USB host unavailable."
            val device = resolve(usb, selected) ?: return@withContext "Selected bridge disconnected."
            val endpoints = port(device) ?: return@withContext "Unsupported bridge interface."
            val control = PhoneControlManager(context)
            fun allowed() = control.irSessionAllowed() && AgentHudBus.currentAbortGeneration() == generation &&
                resolve(usb, selected) != null && usb.hasPermission(device)
            if (!allowed()) return@withContext "Unlock JARVIS and grant selected USB device access."
            if (!mutex.tryLock()) return@withContext "Bridge busy."
            try {
                val connection = usb.openDevice(device) ?: return@withContext "USB bridge could not open."
                try {
                    if (!connection.claimInterface(endpoints.intf, false)) return@withContext "USB interface busy."
                    try {
                        fun write(value: String): Boolean {
                            val bytes = value.toByteArray(Charsets.UTF_8)
                            return bytes.size <= 8192 && allowed() &&
                                connection.bulkTransfer(endpoints.output, bytes, bytes.size, 1500) == bytes.size
                        }
                        fun read(expected: String): Boolean {
                            val buffer = ByteArray(128)
                            val count = connection.bulkTransfer(endpoints.input, buffer, buffer.size, 1500)
                            return count == expected.toByteArray(Charsets.UTF_8).size &&
                                String(buffer, 0, count, Charsets.UTF_8) == expected
                        }
                        if (!write("HELLO JARVIS_IR_V1\n") || !read("READY JARVIS_IR_V1\n"))
                            return@withContext "Bridge protocol handshake failed; no IR command sent."
                        kotlin.coroutines.coroutineContext.ensureActive()
                        if (!write(message)) return@withContext "Bridge write incomplete; target state unknown. Do not retry automatically."
                        if (read("OK\n")) "Bridge acknowledged frame; appliance response not verified."
                        else "No bridge acknowledgement; target state unknown. Do not retry automatically."
                    } finally { connection.releaseInterface(endpoints.intf) }
                } finally { connection.close() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { "USB bridge unavailable or interrupted; target state unknown." }
            finally { mutex.unlock() }
        }
}

class PhoneControlManager(private val context: Context) {

    private val contactsHelper = ContactsHelper(context)
    private companion object { val torchMutex = Mutex(); val irMutex = Mutex() }

    internal fun irSessionAllowed(): Boolean = AgentHudBus.isAppInForeground.value && runCatching {
        context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
    }.getOrDefault(false)

    internal fun hasIrEmitter(): Boolean = runCatching {
        context.getSystemService(android.hardware.ConsumerIrManager::class.java)?.hasIrEmitter() == true
    }.getOrDefault(false)

    /** Explicit foreground UI action only. Transmission does not verify the target state. */
    internal suspend fun transmitOwnedIr(raw: String,
        expectedGeneration: Long = AgentHudBus.currentAbortGeneration()): String =
        transmitIr(raw) { irSessionAllowed() && AgentHudBus.currentAbortGeneration() == expectedGeneration }

    /** Only the one-shot, owner-armed timer may use the background route. */
    internal suspend fun transmitScheduledIr(token: String): String {
        val request = OwnedIrSleepTimer.claim(token) ?: return "Scheduled IR expired or cancelled."
        return try {
            transmitIr(request.raw) { OwnedIrSleepTimer.stillAuthorized(request) }
        } finally { OwnedIrSleepTimer.finish(request.token) }
    }

    private suspend fun transmitIr(raw: String, allowed: () -> Boolean): String = withContext(Dispatchers.IO) {
        val frames = IrPulsePolicy.parse(raw) ?: return@withContext "Invalid IR codes. Use frequency: on,off pulses (microseconds), up to four lines."
        if (!allowed()) return@withContext "IR action cancelled or device locked."
        val ir = context.getSystemService(android.hardware.ConsumerIrManager::class.java)
            ?: return@withContext "No Android IR service."
        if (!hasIrEmitter()) return@withContext "This phone has no supported IR emitter."
        if (!irMutex.tryLock()) return@withContext "IR transmission already in progress."
        try {
            val ranges = ir.carrierFrequencies.orEmpty()
            if (ranges.isEmpty() || frames.any { frame -> ranges.none { frame.frequency in it.minFrequency..it.maxFrequency } })
                return@withContext "IR carrier frequency not supported by this emitter."
            var sent = 0
            for (frame in frames) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!allowed()) return@withContext "IR stopped after $sent frames; target state not verified."
                ir.transmit(frame.frequency, frame.pulses)
                sent++
                if (sent < frames.size) kotlinx.coroutines.delay(150L)
            }
            "IR transmitted: $sent frame(s). Check your appliance; response cannot be verified by the emitter."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { "IR transmission failed or was interrupted; target state unknown." }
        finally { irMutex.unlock() }
    }

    /** One owner-armed light-to-dark crossing, maximum 60 seconds. No background listener. */
    internal suspend fun awaitDarknessAndTransmit(raw: String, threshold: Float,
        generation: Long): String = withContext(Dispatchers.Main) {
        if (IrPulsePolicy.parse(raw) == null || !threshold.isFinite() || threshold !in 1f..1000f)
            return@withContext "Invalid IR scene or light threshold."
        fun allowed() = irSessionAllowed() && AgentHudBus.currentAbortGeneration() == generation
        if (!allowed() || !hasIrEmitter()) return@withContext "IR or unlocked session unavailable."
        val manager = context.getSystemService(android.hardware.SensorManager::class.java)
            ?: return@withContext "Light sensor unavailable."
        val sensor = manager.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT)
            ?: return@withContext "Light sensor unavailable."
        val samples = Channel<Float>(Channel.CONFLATED)
        val crossing = IrPulsePolicy.DarknessCrossing(threshold)
        val listener = object : android.hardware.SensorEventListener {
            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                event.values.firstOrNull()?.let { samples.trySend(it) }
            }
        }
        val triggered = try {
            if (!manager.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL))
                return@withContext "Light sensor registration failed."
            val deadline = android.os.SystemClock.elapsedRealtime() + 60_000L
            var matched = false
            while (!matched && allowed() && android.os.SystemClock.elapsedRealtime() < deadline) {
                val value = withTimeoutOrNull(250L) { samples.receive() }
                if (value != null) matched = crossing.sample(value)
            }
            matched && allowed()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false }
        finally { manager.unregisterListener(listener); samples.close() }
        if (!triggered) return@withContext "Sensor trigger expired or cancelled; no IR sent."
        transmitOwnedIr(raw, generation)
    }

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

    internal suspend fun ensureRuntimePermission(permission: String): Boolean {
        if (permission !in setOf(Manifest.permission.CAMERA, Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS,
                Manifest.permission.BLUETOOTH_CONNECT)) return false
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return true
        return com.example.MainActivity.requestRuntimePermissionAwait(permission) &&
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    internal suspend fun ensureRecipientPermission(target: String): Boolean {
        val value = target.trim()
        if (value.length !in 1..80) return false
        if (value.matches(Regex("[+0-9 ()-]{7,30}"))) return true
        return ensureRuntimePermission(Manifest.permission.READ_CONTACTS)
    }

    private fun torchCameraPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun requestMissingTorchCameraPermission(): String =
        if (com.example.MainActivity.requestTorchCameraPermission())
            "Camera permission not granted. Allow Camera if prompted, then repeat the flashlight command. If no prompt appears, enable Camera in app settings."
        else "Camera permission not granted. Open unlocked JARVIS and repeat the flashlight command to request permission."

    // Skip unreadable camera characteristics instead of abandoning the entire scan.
    private fun rearTorchId(cm: CameraManager): String? =
        cm.cameraIdList.firstOrNull { id ->
            runCatching {
                val c = cm.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        }

    fun setFlashlight(enabled: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = rearTorchId(cm) ?: return "No rear flashlight found."
            cm.setTorchMode(camId, enabled)
            "Flashlight request submitted; state not verified."
        } catch (e: SecurityException) {
            if (!torchCameraPermissionGranted()) requestMissingTorchCameraPermission()
            else "Flashlight error: Android denied torch access."
        } catch (e: Exception) {
            "Flashlight error: ${e.message}"
        }
    }

    /** Callback-confirmed torch operation, without blocking the main thread. */
    suspend fun setFlashlightVerified(enabled: Boolean): String =
        setFlashlightVerified(enabled, allowPermissionRequest = true, authorized = { true })

    internal suspend fun setFlashlightVerified(enabled: Boolean, allowPermissionRequest: Boolean,
        authorized: () -> Boolean): String = torchMutex.withLock {
        if (!authorized()) return@withLock "Flashlight command no longer authorized."
        // Torch mode does not open the camera. Let Android enforce actual access.
        // Only request CAMERA after a real platform denial; never replay the command.
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(CameraManager::class.java)
                ?: return@withContext "Flashlight error: camera service unavailable."
            val id = try {
                rearTorchId(cm)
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
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!authorized()) return@withContext "Flashlight command no longer authorized."
                // Even an already-OFF callback is not a substitute for the explicit OFF request.
                cm.setTorchMode(id, enabled)
                val confirmed = if (before == enabled) {
                    // Same-state calls need not emit another callback. Check for contradictory
                    // hardware events during a bounded settling window.
                    var latest: Boolean? = before
                    withTimeoutOrNull(250L) {
                        while (true) { latest = events.receive() }
                    }
                    latest == enabled
                } else withTimeoutOrNull(1500L) {
                    while (events.receive() != enabled) { kotlin.coroutines.coroutineContext.ensureActive() }
                    true
                } == true
                if (confirmed) success else "Flashlight requested; hardware confirmation unavailable."
            } catch (e: CancellationException) { throw e }
            catch (e: android.hardware.camera2.CameraAccessException) {
                "Flashlight unavailable: close other apps using the camera and retry."
            }
            catch (e: SecurityException) {
                if (!torchCameraPermissionGranted()) {
                    if (allowPermissionRequest && authorized()) {
                        withContext(Dispatchers.Main) {
                            if (authorized()) requestMissingTorchCameraPermission()
                        }
                    }
                    "Camera permission not granted by Android. Check app permissions and repeat the flashlight command."
                } else "Flashlight error: Android denied torch access."
            }
            catch (e: Exception) { "Flashlight error: " + e.message.orEmpty() }
            finally {
                runCatching { cm.unregisterTorchCallback(callback) }
                events.close()
                thread.quitSafely()
            }
        }
    }

    /** Observe the rear torch without toggling it; strength changes require explicit input. */
    internal suspend fun inspectOrSetTorchStrength(percent: Int? = null): String = torchMutex.withLock {
        if (percent != null && percent !in 1..100) return@withLock "Invalid torch brightness."
        if (percent != null && android.os.Build.VERSION.SDK_INT < 33)
            return@withLock "Torch brightness control unavailable on this Android version."
        if (!torchCameraPermissionGranted()) return@withLock "Camera permission not granted."
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(CameraManager::class.java)
                ?: return@withContext "Flashlight error: camera service unavailable."
            val id = runCatching { rearTorchId(cm) }.getOrNull()
                ?: return@withContext "No rear flashlight found."
            val events = Channel<Boolean?>(Channel.CONFLATED)
            val callback = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == id) events.trySend(enabled)
                }
                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId == id) events.trySend(null)
                }
            }
            val thread = android.os.HandlerThread("jarvis-torch-strength")
            thread.start()
            try {
                cm.registerTorchCallback(callback, android.os.Handler(thread.looper))
                val before = withTimeoutOrNull(1000L) { events.receive() }
                    ?: return@withContext "Flashlight status unavailable."
                if (percent == null) return@withContext if (before) "Flashlight status verified: ON." else "Flashlight status verified: OFF."
                if (android.os.Build.VERSION.SDK_INT < 33)
                    return@withContext "Torch brightness control unavailable on this Android version."
                val maximum = cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                if (maximum <= 1) return@withContext "Torch brightness control unsupported by this camera."
                val level = ((percent.toLong() * maximum + 50) / 100).toInt().coerceIn(1, maximum)
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!torchCameraPermissionGranted() ||
                    context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
                    return@withContext "Device locked; action blocked."
                cm.turnOnTorchWithStrengthLevel(id, level)
                var active: Boolean? = before
                withTimeoutOrNull(1500L) {
                    while (active != true || cm.getTorchStrengthLevel(id) != level) {
                        val next = withTimeoutOrNull(100L) { events.receiveCatching() }
                        if (next != null) active = next.getOrNull()
                        kotlinx.coroutines.delay(25L)
                    }
                }
                // Drain any queued mode changes before reporting an observed result.
                while (true) {
                    val next = events.tryReceive()
                    if (!next.isSuccess) break
                    active = next.getOrNull()
                }
                if (active == true && cm.getTorchStrengthLevel(id) == level)
                    "Torch brightness verified: level $level of $maximum."
                else "Torch brightness request not verified."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { "Flashlight error: brightness or status unavailable." }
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
        val previous = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val target = kotlin.math.round(clamped * maxVol / 100.0).toInt().coerceIn(0,maxVol)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, if (showSystemUi) AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND else 0)
        if (maxVol <= 0 || am.getStreamVolume(AudioManager.STREAM_MUSIC) != target) "Volume request not verified."
        else {
            if (previous != target) SystemBackendGateway.recordPreviousSetting("media_volume", previous)
            "Media volume set to ${getMediaVolumePercent()}%."
        }
    } catch (e: Exception) {
        "Volume error: ${e.message}"
    }

    fun openAppByName(appName: String): String {
        val matches = launchMatches(appName)
        if (matches.isEmpty()) return "No installed app matched '$appName'."
        if (matches.size > 1) return "Multiple apps matched: ${matches.take(5).joinToString { it.label }}."
        val match = matches.single()
        val launch = context.packageManager.getLaunchIntentForPackage(match.packageId)
            ?: return "Unable to launch '${match.label}'."
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opened ${match.label}."
    }

    // Resolve the common explicit app names by exact package even when OEM launcher
    // enumeration omits them. Never redirect a missing known app to a fuzzy match.
    private fun launchMatches(name: String): List<SmartActionPolicy.App> {
        val canonical = SmartActionPolicy.canonicalAppLabel(name)
        val pkg = when (canonical) {
            "whatsapp", "whats app", "com.whatsapp" -> "com.whatsapp"
            "youtube", "yt", "com.google.android.youtube" -> "com.google.android.youtube"
            "chrome", "com.android.chrome" -> "com.android.chrome"
            "instagram", "insta", "com.instagram.android" -> "com.instagram.android"
            else -> null
        }
        if (pkg != null) {
            val pm = context.packageManager
            val installedPkg = if (pkg == "com.whatsapp" && pm.getLaunchIntentForPackage(pkg) == null &&
                pm.getLaunchIntentForPackage("com.whatsapp.w4b") != null) "com.whatsapp.w4b" else pkg
            if (pm.getLaunchIntentForPackage(installedPkg) == null) return emptyList()
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(installedPkg, 0)).toString() }
                .getOrDefault(canonical)
            return listOf(SmartActionPolicy.App(label, installedPkg))
        }
        return SmartActionPolicy.matchApp(name, getInstalledLauncherApps())
    }

    /** Only launcher-visible apps and exact labels/known aliases; no private app data. */
    internal suspend fun inspectInstalledApp(appName: String, openInfo: Boolean): String = withContext(Dispatchers.Main) {
        if (appName.length !in 1..80) return@withContext "Invalid app name."
        fun unlocked(): Boolean = context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        if (!unlocked()) return@withContext "Device locked; app inspection blocked."
        val matches = SmartActionPolicy.exactAppMatches(appName, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched the exact name."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val app = matches.single()
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!unlocked()) return@withContext "Device locked; app inspection blocked."
        if (openInfo) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageId, null))
            return@withContext if (startNative(intent)) "App info requested for ${app.label}; foreground not verified."
                else "Settings error: app info page unavailable."
        }
        try {
            val info = context.packageManager.getPackageInfo(app.packageId, 0)
            val version = info.versionName?.filterNot { it.isISOControl() }?.take(80)?.takeIf { it.isNotBlank() }
                ?: return@withContext "Installed app version unavailable."
            if (!unlocked()) return@withContext "Device locked; app inspection blocked."
            "Installed app version verified: ${app.label.filterNot { it.isISOControl() }.take(80)} $version."
        } catch (e: Exception) {
            "App version error: unavailable."
        }
    }

    /** User-visible app administration; never alter another package silently. */
    internal suspend fun openAppManagement(appName: String, operation: String): String = withContext(Dispatchers.Main) {
        if (appName.length !in 1..80 || operation !in setOf("force stop", "clear cache for", "update app", "uninstall app", "freeze app", "unfreeze app", "suspend app", "resume app"))
            return@withContext "Invalid app management request."
        fun ownerVisible(): Boolean = AgentHudBus.isAppInForeground.value &&
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        if (!ownerVisible()) return@withContext "Device locked or JARVIS hidden; app management blocked."
        val matches = SmartActionPolicy.exactAppMatches(appName, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched the exact name."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val app = matches.single()
        val label = app.label.filterNot { it.isISOControl() }.take(80)
        if (operation in setOf("freeze app", "unfreeze app", "suspend app", "resume app"))
            return@withContext "App management unsupported: $operation requires authorized system or device-owner capabilities. No changes made."
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!ownerVisible()) return@withContext "Device locked or JARVIS hidden; app management blocked."
        if (operation == "update app") {
            val market = Uri.Builder().scheme("market").authority("details").appendQueryParameter("id", app.packageId).build()
            val intent = Intent(Intent.ACTION_VIEW, market).setPackage("com.android.vending")
            return@withContext if (startNative(intent)) "App update page requested for $label; availability and installation not verified."
                else "Could not open the app update page."
        }
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageId, null))
        if (startNative(intent)) "App management page requested for $label; use Android settings for $operation. No changes made by JARVIS."
        else "Could not open the app management page."
    }

    /** Only a user-supplied HTTPS link and an exact installed app, no browser fallback. */
    internal suspend fun openAppDeepLink(appName: String, url: String): String = withContext(Dispatchers.Main) {
        val safeUrl = com.example.ai.DirectDeviceCommand.supportedAppLink(url)
            ?: return@withContext "Invalid app link."
        fun ownerVisible(): Boolean = AgentHudBus.isAppInForeground.value &&
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        if (!ownerVisible()) return@withContext "Device locked or JARVIS hidden; app link blocked."
        if (appName.length !in 1..80) return@withContext "Invalid app name."
        val matches = SmartActionPolicy.exactAppMatches(appName, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched the exact name."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val app = matches.single()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageId)
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!ownerVisible()) return@withContext "Device locked or JARVIS hidden; app link blocked."
        if (intent.resolveActivity(context.packageManager)?.packageName != app.packageId)
            return@withContext "Could not resolve link in the selected app."
        if (startNative(intent)) "App link requested for ${app.label.filterNot { it.isISOControl() }.take(80)}; destination not verified."
        else "Could not open the app link."
    }

    /** On-demand package metadata, never private data or permission mutations. */
    internal suspend fun inspectAppMetadata(appName: String, kind: String): String = withContext(Dispatchers.IO) {
        if (appName.length !in 1..80 || kind !in setOf("package", "permissions", "install", "certificate", "splits", "components"))
            return@withContext "Invalid app inspection request."
        fun ownerVisible(): Boolean = AgentHudBus.isAppInForeground.value &&
            runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false }.getOrDefault(false)
        if (!ownerVisible()) return@withContext "Open and unlock JARVIS for app metadata."
        val matches = SmartActionPolicy.exactAppMatches(appName, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched the exact name."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val app = matches.single()
        val label = app.label.filterNot { it.isISOControl() }.take(80)
        try {
            val pm = context.packageManager
            val result = when (kind) {
                "package" -> {
                    val info = pm.getPackageInfo(app.packageId, 0)
                    "Installed package verified: $label; ${info.packageName}."
                }
                "permissions" -> {
                    val info = pm.getPackageInfo(app.packageId, PackageManager.GET_PERMISSIONS)
                    val names = info.requestedPermissions.orEmpty()
                    val flags = info.requestedPermissionsFlags
                    if (names.isNotEmpty() && (flags == null || flags.size != names.size))
                        "Installed app permission status unavailable."
                    else {
                        val granted = names.indices.count { i ->
                            ((flags?.get(i) ?: 0) and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                        }
                        "Installed app permission flags verified: $label; $granted of ${names.size} declared permissions granted. AppOps and effective access not measured."
                    }
                }
                "components" -> {
                    val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
                    val info = pm.getPackageInfo(app.packageId, flags)
                    "Installed app component metadata verified: $label; activities ${info.activities?.size ?: 0}; services ${info.services?.size ?: 0}; receivers ${info.receivers?.size ?: 0}; providers ${info.providers?.size ?: 0}. Manifest metadata only; running components not inspected."
                }
                "certificate" -> {
                    @Suppress("DEPRECATION")
                    val signatures = if (android.os.Build.VERSION.SDK_INT >= 28) {
                        pm.getPackageInfo(app.packageId, PackageManager.GET_SIGNING_CERTIFICATES)
                            .signingInfo?.apkContentsSigners
                    } else pm.getPackageInfo(app.packageId, PackageManager.GET_SIGNATURES).signatures
                    if (signatures.isNullOrEmpty() || signatures.size > 8)
                        "Installed app signing certificate unavailable."
                    else {
                        val fingerprints = signatures.map { signature ->
                            java.security.MessageDigest.getInstance("SHA-256")
                                .digest(signature.toByteArray()).joinToString("") { byte ->
                                    String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
                                }
                        }.distinct().sorted()
                        "Installed app signing certificate fingerprints verified: $label; SHA-256 " +
                            fingerprints.joinToString(", ") +
                            ". Android package metadata only; publisher trust or APK integrity not independently verified."
                    }
                }
                "splits" -> {
                    val names = pm.getPackageInfo(app.packageId, 0).splitNames.orEmpty()
                    val visible = names.take(32).map { name ->
                        name.filter { it.isLetterOrDigit() || it in "._-" }.take(80).ifBlank { "unavailable" }
                    }
                    "Installed app split metadata verified: $label; base APK plus ${names.size} splits. " +
                        (if (visible.isEmpty()) "No split names reported." else visible.joinToString(", ") + ".") +
                        (if (names.size > visible.size) " Additional split names omitted." else "") +
                        " File contents and integrity not inspected."
                }
                else -> {
                    val info = pm.getPackageInfo(app.packageId, 0)
                    val installed = if (info.firstInstallTime > 0L) java.time.Instant.ofEpochMilli(info.firstInstallTime).toString() else "unknown"
                    val updated = if (info.lastUpdateTime > 0L) java.time.Instant.ofEpochMilli(info.lastUpdateTime).toString() else "unknown"
                    "Installed app details verified: $label; first install $installed; last update $updated; split APK count ${info.splitNames?.size ?: 0}."
                }
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            if (ownerVisible()) result else "Device locked or JARVIS hidden; app inspection blocked."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { "App metadata error: unavailable." }
    }

    /** Verify a launch against the actual active accessibility window when consented. */
    suspend fun openAppVerified(appName: String, authorized: () -> Boolean = { true }): String = withContext(Dispatchers.Main) {
        if (!authorized()) return@withContext "App launch authorization expired."
        val canonical = SmartActionPolicy.canonicalAppLabel(appName).let { if (it == "cam") "camera" else it }
        if (canonical in setOf("camera","gallery","settings")) {
            val unlocked = runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false }.getOrDefault(false)
            if (!unlocked) return@withContext "Device locked; app launch blocked."
            val native = when (canonical) {
                "camera" -> Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                "gallery" -> Intent(Intent.ACTION_VIEW).setType("image/*")
                else -> Intent(Settings.ACTION_SETTINGS)
            }
            if (!authorized()) return@withContext "App launch authorization expired."
            if (AgentHudBus.isAppInForeground.value && com.example.MainActivity.launchVisibleDeviceActivity(native))
                return@withContext "App launch requested: $canonical; foreground not verified."
        }
        val matches = launchMatches(appName)
        if (matches.isEmpty()) return@withContext "No installed app matched '$appName'."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val unlocked = runCatching {
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
        }.getOrDefault(false)
        if (!unlocked) return@withContext "Device locked; app launch blocked."
        val match = matches.single()
        val launch = context.packageManager.getLaunchIntentForPackage(match.packageId)
            ?: return@withContext "Unable to launch '${match.label}'."
        val svc = PanduAccessibilityService.instance
        if (svc?.foregroundPackageMatches(match.packageId) == true) return@withContext "App foreground verified: ${match.label}."
        if (!authorized()) return@withContext "App launch authorization expired."
        // ELITE CAM direct Activity launch while visible; enabled Accessibility
        // service for background starts. A blind application-context background
        // start can be silently suppressed by Android 14/15/16.
        val launchedFromForeground = AgentHudBus.isAppInForeground.value &&
            com.example.MainActivity.launchVisibleDeviceActivity(launch)
        val launchedByService = !launchedFromForeground && authorized() &&
            svc?.launchResolvedApp(match.packageId, authorized) == true
        if (!launchedFromForeground && !launchedByService) {
            if (!authorized()) return@withContext "App launch authorization expired."
            if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
                return@withContext "Device locked; app launch blocked."
            return@withContext if (svc == null)
                "Accessibility Automation Service is OFF or reconnecting. Open JARVIS or enable Accessibility in Android settings, then repeat."
            else "Unable to launch ${match.label}: Android restricted the activity start or the active window changed."
        }
        if (svc == null) return@withContext "App launch requested: ${match.label}; foreground not verified."
        val observed = withTimeoutOrNull(3_000L) {
            while (!svc.foregroundPackageMatches(match.packageId)) {
                if (!authorized() || context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
                    return@withTimeoutOrNull false
                kotlinx.coroutines.delay(100L)
            }
            true
        } == true
        if (observed) "App foreground verified: ${match.label}."
        else "App launch requested: ${match.label}; foreground not verified. Check whether Android allowed the activity start."
    }

    fun adjustMediaVolume(direction: String): String = adjustMediaVolume(direction, showSystemUi = true)

    internal fun adjustMediaVolume(direction: String, showSystemUi: Boolean): String {
        if (direction !in setOf("up", "down")) return "Invalid volume direction."
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return "Volume request not verified."
        val step = java.lang.Math.round(max * 0.15).toInt().coerceAtLeast(1)
        val target = (before + if (direction == "up") step else -step).coerceIn(0,max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC,target,if (showSystemUi) AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_PLAY_SOUND else 0)
        val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val verified = after == target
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
        val resolved = resolveExplicitRecipient(contactOrNumber)
            ?: return "Contact missing or ambiguous. Say exact contact name or phone number."
        val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (hasCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:${resolved.phoneNumber}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return if (hasCall) "Calling ${resolved.displayName}." else "Opened dialer for ${resolved.displayName}."
    }

    /** Exact local SMS dispatch only; never retry or claim delivery without OS evidence. */
    internal suspend fun sendSmsDirect(number: String, message: String, authorized: () -> Boolean = { true }): String {
        if (!SmartActionPolicy.autoApproveResolvedCommunication("send_sms", number, message, false))
            return "Invalid SMS recipient or message."
        if (runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false }.getOrDefault(true))
            return "Device locked; SMS blocked."
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            return "SMS permission not granted."
        return try {
            val subscription = android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId()
            if (subscription < 0 || subscription == Int.MAX_VALUE) return "Could not send SMS: select a default SMS SIM."
            @Suppress("DEPRECATION")
            val manager = android.telephony.SmsManager.getSmsManagerForSubscriptionId(subscription)
            val parts = manager.divideMessage(message)
            if (parts.isEmpty() || parts.size > 6) return "Invalid SMS length."
            val app = context.applicationContext
            val token = app.packageName + ".SMS_SENT." + java.util.UUID.randomUUID().toString()
            val deliveryToken = "$token.DELIVERY"
            val results = Channel<Triple<Int, Int, Boolean>>(parts.size * 2)
            val received = mutableSetOf<Pair<Int, Boolean>>()
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    val delivery = action.startsWith("$deliveryToken.")
                    val prefix = if (delivery) deliveryToken else token
                    val index = action.removePrefix("$prefix.").toIntOrNull() ?: return
                    if (index !in parts.indices || action != "$prefix.$index") return
                    if (!delivery) {
                        if (received.add(index to false)) results.trySend(Triple(index, resultCode, false))
                        return
                    }
                    // An accepted send is not a delivery receipt. Verify only a successful
                    // 3GPP status report; unsupported or absent reports remain unknown.
                    val pdu = intent.getByteArrayExtra("pdu") ?: return
                    if (pdu.size !in 1..1024 || intent.getStringExtra("format") != "3gpp" ||
                        resultCode != android.app.Activity.RESULT_OK) return
                    val report = runCatching { android.telephony.SmsMessage.createFromPdu(pdu, "3gpp") }.getOrNull()
                    if (report?.isStatusReportMessage == true && report.status == 0 && received.add(index to true))
                        results.trySend(Triple(index, android.app.Activity.RESULT_OK, true))
                }
            }
            val filter = android.content.IntentFilter().apply {
                parts.indices.forEach { addAction("$token.$it"); addAction("$deliveryToken.$it") }
            }
            val sent = ArrayList<android.app.PendingIntent>(parts.size)
            val deliveries = ArrayList<android.app.PendingIntent>(parts.size)
            var registered = false
            try {
                ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                registered = true
                parts.indices.forEach { index ->
                    sent.add(android.app.PendingIntent.getBroadcast(app, index,
                        Intent("$token.$index").setPackage(app.packageName),
                        android.app.PendingIntent.FLAG_ONE_SHOT or android.app.PendingIntent.FLAG_IMMUTABLE))
                    // The carrier needs to attach its status-report PDU. Scope the mutable
                    // one-shot intent to our own package and unique private broadcast action.
                    val deliveryFlags = android.app.PendingIntent.FLAG_ONE_SHOT or
                        (if (android.os.Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
                    deliveries.add(android.app.PendingIntent.getBroadcast(app, index,
                        Intent("$deliveryToken.$index").setPackage(app.packageName), deliveryFlags))
                }
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!authorized() || runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false }.getOrDefault(true))
                    return "Device action authorization expired; SMS not dispatched."
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
                    return "SMS permission not granted."
                if (parts.size == 1) manager.sendTextMessage(number, null, message, sent.single(), deliveries.single())
                else manager.sendMultipartTextMessage(number, null, parts, sent, deliveries)
                val observed = mutableMapOf<Int, Int>()
                val delivered = mutableSetOf<Int>()
                // No extra wait beyond the existing four-second command deadline.
                withTimeoutOrNull(4_000L) {
                    while (observed.size < parts.size || delivered.size < parts.size) {
                        val (index, code, isDelivery) = results.receive()
                        if (isDelivery) delivered.add(index) else {
                            observed[index] = code
                            if (code != android.app.Activity.RESULT_OK) break
                        }
                    }
                }
                com.example.ai.AgentExecutionPolicy.smsReceiptMessage(
                    parts.size, observed.size,
                    observed.values.any { it != android.app.Activity.RESULT_OK }, delivered.size)

            } finally {
                if (registered) runCatching { app.unregisterReceiver(receiver) }
                (sent + deliveries).forEach { runCatching { it.cancel() } }
                results.close()
            }
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { "SMS permission denied or revoked; outcome unknown." }
        catch (_: Exception) {
            "SMS error: dispatch unavailable."
        }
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

    internal fun setTomorrowAlarm(hour24: Int, minute: Int, label: String): String {
        if (!com.example.ai.DirectDeviceCommand.nextAlarmIsTomorrow(hour24, minute, java.time.LocalTime.now()))
            return "Could not safely schedule tomorrow with this Clock interface. Choose tomorrow's date in Clock; no alarm was requested."
        return setAlarm(hour24, minute, label, true)
    }

    fun setAlarm(hour24: Int, minute: Int, label: String): String = setAlarm(hour24, minute, label, false)

    internal fun setAlarm(hour24: Int, minute: Int, label: String, skipUi: Boolean): String = try {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "JARVIS INFINITY Alarm" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        String.format(if (skipUi) "Alarm requested for %02d:%02d; system state not verified." else "Alarm request opened for %02d:%02d.", hour24.coerceIn(0, 23), minute.coerceIn(0, 59))
    } catch (e: Exception) {
        "Alarm error: ${e.message}"
    }

    fun setTimer(seconds: Int, label: String): String = setTimer(seconds, label, false)

    internal fun setTimer(seconds: Int, label: String, skipUi: Boolean): String = try {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "JARVIS INFINITY Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        if (skipUi) "Timer requested for ${seconds.coerceAtLeast(1)} seconds; system state not verified."
        else "Timer opened for ${seconds.coerceAtLeast(1)} seconds."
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

    private fun startNative(intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) { false }

    internal fun resolveExplicitRecipient(target: String): ContactMatch? {
        val name = target.trim()
        if (name.matches(Regex("[+0-9 ()-]{7,30}"))) {
            val number = name.filter { it in '0'..'9' || it == '+' }
            return number.takeIf { it.matches(Regex("\\+?[0-9]{7,15}")) }?.let { ContactMatch(name,it) }
        }
        if (!contactsHelper.hasPermission() || name.length !in 1..80) return null
        return contactsHelper.exactContact(name)
    }

    internal fun explicitRecipientChoices(target: String): List<ContactMatch> {
        resolveExplicitRecipient(target)?.let { return listOf(it) }
        val name = target.trim()
        if (name.isBlank() || name.length > 80 || name.any { it=='%' || it=='_' }) return emptyList()
        val matches = runCatching { contactsHelper.findContacts(name,limit=20) }.getOrDefault(emptyList())
            .filter { it.phoneNumber.matches(Regex("\\+?[0-9]{7,15}")) }.distinctBy { it.phoneNumber }
        val exact = matches.filter { it.displayName.equals(name,true) }
        return (if(exact.isNotEmpty()) exact else matches).take(3)
    }

    /** Use only launcher profiles that Android exposes to this app. */
    suspend fun openAppInstance(appName: String, instanceNumber: Int): String = withContext(Dispatchers.Main) {
        if (instanceNumber !in 1..2 || appName.isBlank()) return@withContext "Invalid app instance."
        val launcher = context.getSystemService(android.content.pm.LauncherApps::class.java)
            ?: return@withContext "Launcher service unavailable."
        // LauncherApps#getProfiles exists only from API 26 while minSdk is 24;
        // fall back to the current user instead of crashing on Android 7.
        val profiles = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
            launcher.profiles else listOf(android.os.Process.myUserHandle())
        val activities = runCatching {
            profiles.flatMap { user ->
                runCatching { launcher.getActivityList(null,user) }.getOrDefault(emptyList())
            }
        }.getOrDefault(emptyList())
        val candidates = activities.map { SmartActionPolicy.App(it.label.toString(),it.componentName.packageName) }
        val matches = SmartActionPolicy.matchApp(appName,candidates)
        if (matches.size != 1) return@withContext "No unique installed app matched '$appName'."
        val chosenPackage = matches.single().packageId
        val currentUser = android.os.Process.myUserHandle()
        val instances = activities.filter { it.componentName.packageName == chosenPackage }
            .distinctBy { it.user }
            .sortedWith(compareBy<android.content.pm.LauncherActivityInfo> { it.user != currentUser }.thenBy { it.user.hashCode() })
        val chosen = instances.getOrNull(instanceNumber-1)
        if (chosen==null) {
            // Some OEM clone apps are published with a separate launcher label/package.
            if (instanceNumber==2) {
                val variants = activities.filter {
                    val label = SmartActionPolicy.normalizeLabel(it.label.toString())
                    val original = SmartActionPolicy.normalizeLabel(appName)
                    label in setOf(original+"2",original+"clone",original+"dual",original+"parallel")
                }.distinctBy { it.componentName to it.user }
                val variant = variants.singleOrNull() ?: return@withContext "App instance 2 is not available to Android launcher."
                return@withContext runCatching {
                    launcher.startMainActivity(variant.componentName,variant.user,null,null)
                    "App instance 2 launch requested: ${variant.label}."
                }.getOrElse { "Could not open app instance 2." }
            }
            return@withContext "App instance not available."
        }
        runCatching {
            launcher.startMainActivity(chosen.componentName,chosen.user,null,null)
            "App instance $instanceNumber launch requested: ${chosen.label}."
        }.getOrElse { "Could not open app instance $instanceNumber." }
    }

    private fun brightnessPercent(): Int? = runCatching {
        val resolver = context.contentResolver
        val modern = runCatching { Settings.System.getFloat(resolver,"screen_brightness_float") }.getOrNull()
        if (modern != null && modern.isFinite() && modern in 0f..1f) java.lang.Math.round(modern*100f)
        else java.lang.Math.round(Settings.System.getInt(resolver,Settings.System.SCREEN_BRIGHTNESS).coerceIn(0,255)*100.0/255).toInt()
    }.getOrNull()

    fun setBrightness(percent: Int): String {
        if (percent !in 0..100) return "Invalid brightness argument."
        if (!Settings.System.canWrite(context)) {
            if (AgentHudBus.isAppInForeground.value) startNative(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,Uri.parse("package:"+context.packageName)))
            return "System Settings permission not granted. Allow modify system settings once for brightness."
        }
        return try {
            val resolver = context.contentResolver
            val raw = kotlin.math.round(percent * 255.0 / 100).toInt().coerceIn(1,255)
            val mode = Settings.System.putInt(resolver,Settings.System.SCREEN_BRIGHTNESS_MODE,Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            runCatching { Settings.System.putFloat(resolver,"screen_brightness_float",percent/100f) }
            val write = Settings.System.putInt(resolver,Settings.System.SCREEN_BRIGHTNESS,raw)
            if (mode && write && Settings.System.getInt(resolver,Settings.System.SCREEN_BRIGHTNESS) == raw)
                "Screen brightness set to $percent%." else "Brightness request not verified."
        } catch (e: Exception) { "Brightness error: "+(e.message ?: "unavailable") }
    }
    // Only public Settings.System keys, with the existing owner-granted access.
    // No shell, hidden API or secure-lock setting is used.
    private fun writeVerifiedDisplaySetting(key: String, value: Int, success: String): String {
        if (!Settings.System.canWrite(context)) {
            if (AgentHudBus.isAppInForeground.value)
                startNative(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + context.packageName)))
            return "System Settings permission not granted. Allow modify system settings once."
        }
        return try {
            val resolver = context.contentResolver
            val prior = Settings.System.getInt(resolver, key, Int.MIN_VALUE)
            if (Settings.System.putInt(resolver, key, value) &&
                Settings.System.getInt(resolver, key, Int.MIN_VALUE) == value) {
                if (prior != Int.MIN_VALUE && prior != value) SystemBackendGateway.recordPreviousSetting(key, prior)
                success
            } else "Display setting request not verified."
        } catch (e: Exception) {
            "Display setting error: unavailable."
        }
    }

    /** ID 003: Bounded screen wake pulse; releases wake lock immediately in finally. */
    @Suppress("DEPRECATION")
    internal fun pulseScreenWake(): String {
        return try {
            val power = context.getSystemService(android.os.PowerManager::class.java)
                ?: return "Power service unavailable."
            if (power.isInteractive) return "Screen is already interactive."
            val lock = power.newWakeLock(
                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "jarvis:screen_wake_pulse"
            )
            try {
                lock.acquire(3_000L)
            } finally {
                if (lock.isHeld) lock.release()
            }
            "Screen wake requested; interactive state=${power.isInteractive}."
        } catch (_: Exception) {
            "Screen wake unavailable."
        }
    }

    /** ID 069: Verified ringer mode switching (normal / vibrate / silent). */
    internal fun setRingerModeVerified(modeName: String): String {
        return try {
            val am = context.getSystemService(AudioManager::class.java)
                ?: return "Audio service unavailable."
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
            val target = when (modeName.lowercase(Locale.ROOT)) {
                "normal" -> AudioManager.RINGER_MODE_NORMAL
                "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                "silent" -> AudioManager.RINGER_MODE_SILENT
                else -> return "Invalid ringer mode."
            }
            if (target == AudioManager.RINGER_MODE_SILENT &&
                android.os.Build.VERSION.SDK_INT >= 23 && nm?.isNotificationPolicyAccessGranted != true) {
                if (AgentHudBus.isAppInForeground.value) {
                    startNative(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                }
                return "Do Not Disturb policy access required for silent mode."
            }
            am.ringerMode = target
            if (am.ringerMode == target) "Ringer mode set to ${modeName.lowercase(Locale.ROOT)}; verified."
            else "Ringer mode change not verified."
        } catch (_: Exception) {
            "Ringer mode restricted by system policy."
        }
    }

    /** ID 070: Verified Do Not Disturb interruption filter control when authorized. */
    internal fun setDoNotDisturbVerified(enabled: Boolean): String {
        return try {
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
                ?: return "Notification service unavailable."
            val backend = SystemBackendGateway.resolveBackend("dnd_policy",
                Settings.System.canWrite(context), PanduAccessibilityService.isConnected.value, nm.isNotificationPolicyAccessGranted)
            if (backend.primary != SystemBackendGateway.ExecutionBackend.NATIVE_DIRECT) {
                val opened = AgentHudBus.isAppInForeground.value && startNative(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                return if (opened) "Do Not Disturb policy access not granted; opened access settings."
                    else "Do Not Disturb policy access not granted; enable it in Settings."
            }
            val filter = if (enabled) android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else android.app.NotificationManager.INTERRUPTION_FILTER_ALL
            nm.setInterruptionFilter(filter)
            if (android.os.Build.VERSION.SDK_INT >= 35 && context.applicationInfo.targetSdkVersion >= 35)
                return "JARVIS DND rule requested; global DND state not verified."
            if (nm.currentInterruptionFilter == filter) {
                if (enabled) "Do Not Disturb enabled; verified." else "Do Not Disturb disabled; verified."
            } else {
                "Do Not Disturb state not verified."
            }
        } catch (_: Exception) {
            "Do Not Disturb control unavailable."
        }
    }

    /** IDs 054, 055, 056, 072: Authorized communication audio routing and call mic mute toggle. */
    internal fun setCommunicationAudioRoute(route: String): String {
        return try {
            val am = context.getSystemService(AudioManager::class.java)
                ?: return "Audio service unavailable."
            if (am.mode != AudioManager.MODE_IN_CALL && am.mode != AudioManager.MODE_IN_COMMUNICATION)
                return "Call audio control requires an active call."
            if (AgentHudBus.isMainMicBusy.value || com.example.voice.VoiceMic.lease.isBusy() || AgentHudBus.isTtsBusy.value)
                return "Call audio control blocked while assistant audio is active."
            // AudioManager microphone mute is global, not a Telecom call-specific mute.
            if (route.lowercase(Locale.ROOT) in setOf("mute", "unmute"))
                return "Call-specific microphone mute requires an authorized dialer backend."
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val wantedType = when (route.lowercase(Locale.ROOT)) {
                    "speaker" -> android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    "earpiece" -> android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    "bluetooth" -> android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    else -> return "Invalid audio route."
                }
                val device = am.availableCommunicationDevices.firstOrNull { it.type == wantedType }
                    ?: return "Requested communication audio device ($route) not connected."
                if (am.setCommunicationDevice(device) && am.communicationDevice?.type == wantedType) {
                    "Communication audio routed to $route; verified."
                } else {
                    "Communication audio route requested ($route); active route not verified."
                }
            } else {
                @Suppress("DEPRECATION")
                when (route.lowercase(Locale.ROOT)) {
                    "speaker" -> {
                        am.isSpeakerphoneOn = true
                        "Speakerphone enabled; legacy route."
                    }
                    "earpiece" -> {
                        am.isSpeakerphoneOn = false
                        "Earpiece selected; legacy route."
                    }
                    else -> "Bluetooth call routing requires Android 12+."
                }
            }
        } catch (_: Exception) {
            "Communication audio routing unavailable."
        }
    }

    /** Read only this app's AppOps/traffic, or owner-authorized public network state. */
    @Suppress("DEPRECATION")
    internal fun backendStatus(kind: String): String {
        return try {
            when (kind) {
                "device_owner" -> {
                    val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
                        ?: return "Device policy service unavailable."
                    val admin = android.content.ComponentName(context, JarvisManagedDeviceAdminReceiver::class.java)
                    "Backend status observed: device owner=${dpm.isDeviceOwnerApp(context.packageName)}; receiver active=${dpm.isAdminActive(admin)}."
                }
                "bluetooth" -> {
                    val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
                        ?: return "Bluetooth adapter unavailable."
                    if (android.os.Build.VERSION.SDK_INT >= 31 &&
                        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                        return "Bluetooth status requires Nearby devices permission."
                    "Backend status observed: Bluetooth enabled=${adapter.isEnabled}; paired devices=${adapter.bondedDevices.size}."
                }
                "network" -> {
                    val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
                        ?: return "Network service unavailable."
                    val network = cm.activeNetwork ?: return "No active network."
                    val caps = cm.getNetworkCapabilities(network) ?: return "Network capabilities unavailable."
                    val vpn = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
                    val dns = if (android.os.Build.VERSION.SDK_INT >= 28)
                        cm.getLinkProperties(network)?.isPrivateDnsActive?.toString() ?: "unknown" else "unsupported"
                    "Backend status observed: active transport VPN=$vpn; private DNS active=$dns."
                }
                "appops" -> {
                    val ops = context.getSystemService(android.app.AppOpsManager::class.java)
                        ?: return "AppOps unavailable."
                    val uid = android.os.Process.myUid()
                    val pkg = context.packageName
                    val names = listOf(android.app.AppOpsManager.OPSTR_RECORD_AUDIO,
                        android.app.AppOpsManager.OPSTR_CAMERA, android.app.AppOpsManager.OPSTR_GET_USAGE_STATS)
                    val modes = names.joinToString("; ") { op -> "$op=${ops.checkOpNoThrow(op, uid, pkg)}" }
                    "Backend status observed: own UID AppOps modes ($modes). Modes are not runtime permission grants."
                }
                "traffic" -> {
                    val uid = android.os.Process.myUid()
                    val rx = android.net.TrafficStats.getUidRxBytes(uid)
                    val tx = android.net.TrafficStats.getUidTxBytes(uid)
                    if (rx < 0 || tx < 0) return "Own UID traffic counters unavailable."
                    "Backend status observed: JARVIS UID received $rx bytes; transmitted $tx bytes since boot."
                }
                else -> "Unknown backend diagnostic."
            }
        } catch (_: Exception) { "Backend diagnostic unavailable or permission denied." }
    }

    /** Only an explicitly provisioned Device Owner can execute these managed-device operations. */
    @Suppress("DEPRECATION")
    internal suspend fun executeManagedDeviceAction(operation: String): String {
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
            ?: return "Device lock state unavailable."
        fun authorized() = AgentHudBus.isAppInForeground.value && !km.isDeviceLocked
        if (!authorized()) return "Open unlocked JARVIS for managed-device operations."
        val dpm = context.getSystemService(android.app.admin.DevicePolicyManager::class.java)
            ?: return "Device policy service unavailable."
        val admin = android.content.ComponentName(context, JarvisManagedDeviceAdminReceiver::class.java)
        fun owner() = dpm.isDeviceOwnerApp(context.packageName) && dpm.isAdminActive(admin)
        if (!owner()) return "Device Owner provisioning required; no change made."
        if (operation.startsWith("bluetooth_") && android.os.Build.VERSION.SDK_INT >= 31 &&
            !ensureRuntimePermission(android.Manifest.permission.BLUETOOTH_CONNECT))
            return "Nearby devices permission not granted."
        if (!authorized() || !owner()) return "Managed action authorization expired."
        return try {
            when (operation) {
                "wifi_on", "wifi_off" -> {
                    val target = operation == "wifi_on"
                    val wifi = context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                        ?: return "Wi-Fi service unavailable."
                    if (wifi.isWifiEnabled != target && !wifi.setWifiEnabled(target))
                        return "Managed Wi-Fi request rejected."
                    repeat(20) {
                        if (!authorized() || !owner()) return "Managed Wi-Fi readback interrupted; outcome unknown."
                        val state = wifi.wifiState
                        if (state == if (target) android.net.wifi.WifiManager.WIFI_STATE_ENABLED else android.net.wifi.WifiManager.WIFI_STATE_DISABLED)
                            return "Managed action observed: Wi-Fi enabled=$target; verified."
                        kotlinx.coroutines.delay(150L)
                    }
                    "Managed Wi-Fi request dispatched; final state not verified."
                }
                "bluetooth_on", "bluetooth_off" -> {
                    if (AgentHudBus.isMainMicBusy.value || com.example.voice.VoiceMic.lease.isBusy() || AgentHudBus.isTtsBusy.value)
                        return "Voice audio busy; repeat after the voice session ends."
                    val audio = context.getSystemService(AudioManager::class.java)
                        ?: return "Audio service unavailable."
                    if (audio.mode != AudioManager.MODE_NORMAL || audio.isMusicActive)
                        return "Call or media active; Bluetooth change blocked."
                    val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
                        ?: return "Bluetooth adapter unavailable."
                    val target = operation == "bluetooth_on"
                    // Check the actual runtime grant immediately before the privileged call.
                    if (android.os.Build.VERSION.SDK_INT >= 31 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                        return "Nearby devices permission not granted."
                    if (adapter.isEnabled != target && !(if (target) adapter.enable() else adapter.disable()))
                        return "Managed Bluetooth request rejected."
                    repeat(20) {
                        if (!authorized() || !owner()) return "Managed Bluetooth readback interrupted; outcome unknown."
                        if (android.os.Build.VERSION.SDK_INT >= 31 &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                            return "Nearby devices permission revoked; Bluetooth outcome unknown."
                        if (adapter.state == if (target) android.bluetooth.BluetoothAdapter.STATE_ON else android.bluetooth.BluetoothAdapter.STATE_OFF)
                            return "Managed action observed: Bluetooth enabled=$target; verified."
                        kotlinx.coroutines.delay(150L)
                    }
                    "Managed Bluetooth request dispatched; final state not verified."
                }
                "dns_auto" -> {
                    if (android.os.Build.VERSION.SDK_INT < 29) return "Managed Private DNS requires Android 10+."
                    withContext(Dispatchers.IO) {
                        if (!authorized() || !owner()) return@withContext "Managed action authorization expired."
                        val result = dpm.setGlobalPrivateDnsModeOpportunistic(admin)
                        if (result == android.app.admin.DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR &&
                            dpm.getGlobalPrivateDnsMode(admin) == android.app.admin.DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC)
                            "Managed action observed: Private DNS automatic mode; verified."
                        else "Private DNS mode change not verified."
                    }
                }
                else -> {
                    val parts = operation.split(':', limit = 2)
                    if (parts.size != 2 || parts[0] !in setOf("suspend", "resume")) return "Invalid managed operation."
                    val pkg = parts[1]
                    if (!Regex("""[a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z][a-zA-Z0-9_]*)+""").matches(pkg) || pkg == context.packageName)
                        return "Invalid or protected package."
                    val pm = context.packageManager
                    val info = pm.getApplicationInfo(pkg, 0)
                    if (info.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                        pm.getLaunchIntentForPackage(pkg) == null) return "Only non-system launchable apps are eligible."
                    if (dpm.activeAdmins.orEmpty().any { it.packageName == pkg }) return "Device administrator package protected."
                    val suspendApp = parts[0] == "suspend"
                    if (!authorized() || !owner()) return "Managed action authorization expired."
                    val failed = dpm.setPackagesSuspended(admin, arrayOf(pkg), suspendApp)
                    if (failed.isEmpty() && dpm.isPackageSuspended(admin, pkg) == suspendApp)
                        "Managed action observed: $pkg suspended=$suspendApp; verified."
                    else "Managed app suspension change not verified."
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { "Managed device permission denied or revoked; outcome unknown." }
        catch (_: Exception) { "Managed device action unavailable or restricted." }
    }

    /** Android's own consent dialog; never silently enable or disable Bluetooth. */
    internal suspend fun requestBluetoothEnable(): String {
        if (!AgentHudBus.isAppInForeground.value) return "Open JARVIS before requesting Bluetooth."
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
            ?: return "Device lock state unavailable."
        if (km.isDeviceLocked) return "Unlock the device before requesting Bluetooth."
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            !ensureRuntimePermission(android.Manifest.permission.BLUETOOTH_CONNECT))
            return "Nearby devices permission not granted."
        return withContext(Dispatchers.Main) {
            if (!AgentHudBus.isAppInForeground.value || km.isDeviceLocked)
                return@withContext "Bluetooth request authorization expired."
            try {
                val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
                    ?: return@withContext "Bluetooth adapter unavailable."
                if (android.os.Build.VERSION.SDK_INT >= 31 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                    return@withContext "Nearby devices permission not granted."
                if (adapter.isEnabled) return@withContext "Bluetooth already enabled."
                if (startNative(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)))
                    "Bluetooth enable consent requested; state not verified."
                else "Bluetooth consent dialog unavailable."
            } catch (_: Exception) { "Bluetooth enable request unavailable." }
        }
    }

    /** IDs 024, 102, 148: Bounded DNS resolution and HTTPS HEAD latency probe on Dispatchers.IO. */
    internal suspend fun measureNetworkLatency(): String = withContext(Dispatchers.IO) {
        try {
            val dnsStart = android.os.SystemClock.elapsedRealtime()
            val addresses = java.net.InetAddress.getAllByName("www.google.com")
            val dnsMs = (android.os.SystemClock.elapsedRealtime() - dnsStart).coerceAtLeast(0L)
            val httpStart = android.os.SystemClock.elapsedRealtime()
            val conn = (java.net.URL("https://www.google.com/generate_204").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 3_000
                readTimeout = 3_000
                instanceFollowRedirects = false
            }
            val code = try { conn.responseCode } finally { conn.disconnect() }
            val rttMs = (android.os.SystemClock.elapsedRealtime() - httpStart).coerceAtLeast(0L)
            "Network latency observed: DNS=${dnsMs}ms (${addresses.size} records), HTTPS HEAD=${rttMs}ms (HTTP $code)."
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "Network latency probe unavailable or offline."
        }
    }

    /** IDs 114, 115, 155, 157: Installed app intent discovery, shared libraries, and certificate integrity check. */
    internal suspend fun inspectAppIntentsAndIntegrity(
        appQuery: String,
        expectedDigest: String? = null
    ): String = withContext(Dispatchers.IO) {
        if (appQuery.length !in 1..80) return@withContext "Invalid app name."
        val matches = SmartActionPolicy.exactAppMatches(appQuery, getInstalledLauncherApps())
        if (matches.isEmpty()) return@withContext "No installed app matched '$appQuery'."
        if (matches.size != 1) return@withContext "Multiple apps matched; specify one app."
        val pkg = matches.single().packageId
        val pm = context.packageManager
        val viewIntent = Intent(Intent.ACTION_VIEW).setPackage(pkg)
        val handlers = runCatching { pm.queryIntentActivities(viewIntent, 0).size }.getOrDefault(0)
        val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
        val sharedLibs = appInfo?.sharedLibraryFiles?.size ?: 0
        @Suppress("DEPRECATION")
        val info = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return@withContext "Package metadata unavailable for $pkg."
        @Suppress("DEPRECATION")
        val certs = if (android.os.Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners.orEmpty()
        } else {
            info.signatures.orEmpty()
        }
        val digest = certs.firstOrNull()?.toByteArray()?.let { bytes ->
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
        }.orEmpty()
        if (!expectedDigest.isNullOrBlank()) {
            val matched = digest.isNotBlank() && digest.equals(expectedDigest.trim(), ignoreCase = true)
            if (matched) "Installed app integrity verified for $pkg: SHA-256 signer matches expected digest."
            else "Installed app integrity mismatch for $pkg: signer digest differs."
        } else {
            "App intent & integrity summary for $pkg: exported VIEW handlers=$handlers; shared libraries=$sharedLibs; signer SHA-256=${digest.take(16)}…."
        }
    }

    /** ID 120: Roll back last captured modifiable system setting. */
    internal fun rollbackLastSystemSetting(): String = SystemBackendGateway.rollbackLastSetting(context)

    /** Read public radio state only. Active transport is not a mobile-data toggle reading. */
    internal fun getRadioStatus(): String = try {
        val wifi = context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, -1)
        val wifiState = when (wifi?.wifiState) {
            android.net.wifi.WifiManager.WIFI_STATE_ENABLED -> "on"
            android.net.wifi.WifiManager.WIFI_STATE_DISABLED -> "off"
            android.net.wifi.WifiManager.WIFI_STATE_ENABLING -> "enabling"
            android.net.wifi.WifiManager.WIFI_STATE_DISABLING -> "disabling"
            else -> "unknown"
        }
        val airplaneState = when (airplane) { 1 -> "on"; 0 -> "off"; else -> "unknown" }
        val transport = when {
            caps == null -> "no observed active network"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "other"
        }
        val validated = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ?.toString() ?: "unknown"
        if (wifiState == "unknown" && airplaneState == "unknown" && caps == null) "Radio status unavailable."
        else "Radio status observed: Wi-Fi $wifiState; airplane mode $airplaneState; active transport $transport; Android validated $validated. Mobile-data toggle and Bluetooth state not inspected. No settings changed."
    } catch (_: Exception) { "Radio status unavailable." }

    /** One explicit foreground-authorized sample; never register a persistent listener. */
    internal suspend fun getSensorSample(kind: String): String = withContext(Dispatchers.Main) {
        val type = when (kind) {
            "accelerometer" -> android.hardware.Sensor.TYPE_ACCELEROMETER
            "gyroscope" -> android.hardware.Sensor.TYPE_GYROSCOPE
            "proximity" -> android.hardware.Sensor.TYPE_PROXIMITY
            "light" -> android.hardware.Sensor.TYPE_LIGHT
            else -> return@withContext "Sensor sample unavailable."
        }
        val manager = context.getSystemService(android.hardware.SensorManager::class.java)
            ?: return@withContext "Sensor sample unavailable."
        val sensor = manager.getDefaultSensor(type) ?: return@withContext "Sensor sample unavailable."
        val samples = Channel<FloatArray>(1)
        val listener = object : android.hardware.SensorEventListener {
            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                if (event.sensor.type == type) samples.trySend(event.values.copyOf())
            }
        }
        try {
            if (!manager.registerListener(listener, sensor, android.hardware.SensorManager.SENSOR_DELAY_NORMAL))
                return@withContext "Sensor sample unavailable."
            val values = withTimeoutOrNull(1800L) { samples.receive() }
                ?: return@withContext "Sensor sample unavailable."
            val axes = if (kind == "accelerometer" || kind == "gyroscope") 3 else 1
            if (values.size < axes || values.take(axes).any { !it.isFinite() })
                return@withContext "Sensor sample unavailable."
            val units = when (kind) { "accelerometer" -> "m/s²"; "gyroscope" -> "rad/s"; "proximity" -> "cm"; else -> "lux" }
            val reading = values.take(axes).joinToString(", ") { String.format(Locale.ROOT, "%.2f", it) }
            "Sensor sample observed: $kind=$reading $units. One sample, no persistent monitoring."
        } finally {
            manager.unregisterListener(listener)
            samples.close()
        }
    }

    internal fun getUsbHostStatus(): String = try {
        val manager = context.getSystemService(android.hardware.usb.UsbManager::class.java)
        if (manager == null) "USB host status unavailable."
        else "USB host devices observed: ${manager.deviceList.size}. Host-mode devices only; USB data or charging connection to a PC not established."
    } catch (_: Exception) { "USB host status unavailable." }

    internal fun getOemRestrictionStatus(): String = try {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val activity = context.getSystemService(android.app.ActivityManager::class.java)
        val background = if (android.os.Build.VERSION.SDK_INT >= 28) {
            activity?.isBackgroundRestricted?.toString() ?: "unknown"
        } else "unavailable on this Android version"
        val exempt = power?.isIgnoringBatteryOptimizations(context.packageName)?.toString() ?: "unknown"
        val saver = power?.isPowerSaveMode?.toString() ?: "unknown"
        if (power == null && activity == null) "OEM restriction status unavailable."
        else "Android restriction signals observed: manufacturer ${android.os.Build.MANUFACTURER}; " +
            "background restricted $background; battery optimization exempt $exempt; battery saver $saver. " +
            "Vendor-specific auto-start and task-killing policies cannot be verified by these public APIs. No settings changed."
    } catch (_: Exception) { "OEM restriction status unavailable." }

    internal fun getSystemDiagnosticStatus(kind: String): String = try {
        val value: String? = when (kind) {
            "get_doze_status" -> context.getSystemService(android.os.PowerManager::class.java)
                ?.let { "device idle mode=${it.isDeviceIdleMode}; power save mode=${it.isPowerSaveMode}" }
            "get_app_standby_status" -> if (android.os.Build.VERSION.SDK_INT >= 28) {
                context.getSystemService(android.app.usage.UsageStatsManager::class.java)?.let { manager ->
                    val bucket = manager.appStandbyBucket
                    val label = when (bucket) {
                        5 -> "exempted"
                        10 -> "active"
                        20 -> "working set"
                        30 -> "frequent"
                        40 -> "rare"
                        45 -> "restricted"
                        else -> "other"
                    }
                    "own app standby bucket=$bucket ($label)"
                }
            } else null
            "get_thermal_status" -> if (android.os.Build.VERSION.SDK_INT >= 29) {
                context.getSystemService(android.os.PowerManager::class.java)?.let { manager ->
                    val status = manager.currentThermalStatus
                    val label = when (status) {
                        0 -> "none"
                        1 -> "light"
                        2 -> "moderate"
                        3 -> "severe"
                        4 -> "critical"
                        5 -> "emergency"
                        6 -> "shutdown"
                        else -> "unknown level"
                    }
                    "Android thermal severity=$status ($label); not a temperature reading"
                }
            } else null
            "get_network_metering_status" -> context.getSystemService(android.net.ConnectivityManager::class.java)
                ?.let { manager ->
                    if (manager.activeNetwork == null) null else "active network metered=${manager.isActiveNetworkMetered}"
                }
            "get_notification_readiness" -> context.getSystemService(android.app.NotificationManager::class.java)
                ?.let { manager ->
                    val enabled = manager.areNotificationsEnabled()
                    val channels = if (android.os.Build.VERSION.SDK_INT >= 26) {
                        val all = manager.notificationChannels
                        "; configured channels=${all.size}; blocked channels=${all.count { it.importance == android.app.NotificationManager.IMPORTANCE_NONE }}"
                    } else ""
                    "own app notifications enabled=$enabled$channels; delivery not tested"
                }
            else -> null
        }
        if (value == null) "System diagnostic unavailable."
        else "System diagnostic observed: $value. No settings changed."
    } catch (_: Exception) { "System diagnostic unavailable." }

    /** Observe public display and power state without writing protected settings. */
    internal fun getDisplayStatus(): String = try {
        val display = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val mode = display?.mode
        if (display == null || mode == null || power == null || !display.refreshRate.isFinite()) {
            "Display status unavailable."
        } else {
            val hz = String.format(Locale.ROOT, "%.1f", display.refreshRate)
            val density = context.resources.configuration.densityDpi
            "Display status observed: ${mode.physicalWidth} x ${mode.physicalHeight} px; $hz Hz; app density $density dpi; interactive ${power.isInteractive}; battery saver ${power.isPowerSaveMode}. No settings changed."
        }
    } catch (_: Exception) { "Display status unavailable." }

    internal fun setAutoRotation(enabled: Boolean): String =
        writeVerifiedDisplaySetting(Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0,
            if (enabled) "Auto rotation enabled; setting verified." else "Auto rotation disabled; setting verified.")

    internal fun setAdaptiveBrightness(enabled: Boolean): String =
        writeVerifiedDisplaySetting(Settings.System.SCREEN_BRIGHTNESS_MODE,
            if (enabled) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            if (enabled) "Adaptive brightness enabled; setting verified." else "Adaptive brightness disabled; setting verified.")

    internal fun setScreenTimeout(seconds: Int): String {
        if (seconds !in setOf(15, 30, 60, 120)) return "Invalid screen timeout."
        return writeVerifiedDisplaySetting(Settings.System.SCREEN_OFF_TIMEOUT, seconds * 1000,
            "Screen timeout set to $seconds seconds; setting verified.")
    }

    internal fun setFixedRotation(orientation: String): String {
        val rotation = when (orientation) {
            "portrait" -> android.view.Surface.ROTATION_0
            "landscape" -> android.view.Surface.ROTATION_90
            else -> return "Invalid fixed rotation."
        }
        return try {
            if (Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, -1) != 0)
                "Turn off auto rotation first; no setting changed."
            else writeVerifiedDisplaySetting(Settings.System.USER_ROTATION, rotation,
                "Fixed rotation preference verified: $orientation; actual screen orientation not verified.")
        } catch (_: Exception) {
            "Display setting error: unavailable."
        }
    }

    @Suppress("DEPRECATION")
    private fun defaultVibrator(): android.os.Vibrator? =
        if (android.os.Build.VERSION.SDK_INT >= 31)
            context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else context.getSystemService(android.os.Vibrator::class.java)

    internal fun vibratorStatus(): String = try {
        when (defaultVibrator()?.hasVibrator()) {
            true -> "Vibration hardware verified: available."
            false -> "Vibration hardware verified: absent."
            null -> "Vibration hardware status unavailable."
        }
    } catch (_: Exception) { "Vibration hardware status unavailable." }

    @Suppress("DEPRECATION")
    internal fun vibrateOnce(milliseconds: Int): String {
        if (milliseconds !in setOf(100, 200, 300, 500, 1000)) return "Invalid vibration duration."
        if (!AgentHudBus.isAppInForeground.value ||
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
            return "Open and unlock JARVIS for vibration."
        return try {
            val vibrator = defaultVibrator() ?: return "Vibration hardware unavailable."
            if (!vibrator.hasVibrator()) return "Vibration hardware unavailable."
            if (android.os.Build.VERSION.SDK_INT >= 26)
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(milliseconds.toLong(), android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            else vibrator.vibrate(milliseconds.toLong())
            "Vibration requested: $milliseconds ms; physical output not verified."
        } catch (_: Exception) { "Vibration error: unavailable." }
    }

    fun adjustBrightness(direction: String): String {
        if (direction !in setOf("up","down")) return "Invalid brightness direction."
        if (!Settings.System.canWrite(context)) {
            if (AgentHudBus.isAppInForeground.value) startNative(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,Uri.parse("package:"+context.packageName)))
            return "System Settings permission not granted. Allow modify system settings once for brightness."
        }
        val current = brightnessPercent() ?: return "Brightness status unavailable."
        return setBrightness((current + if (direction=="up") 20 else -20).coerceIn(0,100))
    }

    /** ELITE CAM set_brightness(action=increase|decrease|set, percentage). */
    fun setBrightnessAction(action: String, percentage: Int?): String = when (action.lowercase(Locale.ROOT)) {
        "set" -> if (percentage != null && percentage in 0..100) setBrightness(percentage)
            else "Invalid brightness percentage."
        "increase" -> adjustBrightness("up")
        "decrease" -> adjustBrightness("down")
        else -> "Brightness unchanged."
    }

    fun mediaCommand(action: String): String {
        val key = when(action) {
            "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> android.view.KeyEvent.KEYCODE_MEDIA_STOP
            else -> return "Invalid media command."
        }
        return try {
            val am = context.getSystemService(AudioManager::class.java) ?: return "Media error: audio service unavailable."
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,key))
            "Media $action requested; playback not verified."
        } catch (e: Exception) { "Media error: "+(e.message ?: "unavailable") }
    }

    // Read media sessions only when notification access was already granted.
    // No new permission prompt, no second dispatch and no guessed success.
    private fun readableMediaSessions(): List<android.media.session.MediaController> =
        runCatching {
            context.getSystemService(android.media.session.MediaSessionManager::class.java)
                ?.getActiveSessions(android.content.ComponentName(context, AssistantNotificationListener::class.java))
                .orEmpty().filter { it.packageName != context.packageName }
        }.getOrDefault(emptyList())

    suspend fun mediaCommandVerified(action: String): String {
        val before = readableMediaSessions().singleOrNull()
        val token = before?.sessionToken
        fun trackKey(controller: android.media.session.MediaController): String =
            runCatching {
                val metadata = controller.metadata
                val id = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
                val title = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).orEmpty()
                val artist = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                if (id.isNotBlank()) id else if (title.isNotBlank()) "$title|$artist" else ""
            }.getOrDefault("")
        val originalTrack = before?.let(::trackKey).orEmpty()
        val requested = mediaCommand(action)
        if (token == null || !requested.startsWith("Media $action requested;")) return requested
        if (action in setOf("next", "previous") && originalTrack.isBlank()) return requested
        val verified = withTimeoutOrNull(900L) {
            repeat(9) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val current = readableMediaSessions().singleOrNull()?.takeIf { it.sessionToken == token }
                if (current != null) {
                    val state = runCatching { current.playbackState?.state }.getOrNull()
                    val match = when (action) {
                        "play" -> state == android.media.session.PlaybackState.STATE_PLAYING
                        "pause" -> state == android.media.session.PlaybackState.STATE_PAUSED
                        "stop" -> state == android.media.session.PlaybackState.STATE_STOPPED
                        "next", "previous" -> trackKey(current).let { it.isNotBlank() && it != originalTrack }
                        else -> false
                    }
                    if (match) return@withTimeoutOrNull true
                }
                kotlinx.coroutines.delay(100L)
            }
            false
        } == true
        return if (verified) "Media $action verified." else requested
    }

    /** Native ring/alarm volume only; never disable alarms, change DND policy or ringer mode. */
    internal fun setSecondaryVolume(stream: String, percent: Int): String {
        if (stream !in setOf("ring", "alarm") || percent !in 1..100) return "Invalid audio level."
        return try {
            val am = context.getSystemService(AudioManager::class.java) ?: return "Volume error: audio service unavailable."
            val type = if (stream == "ring") AudioManager.STREAM_RING else AudioManager.STREAM_ALARM
            if (am.isVolumeFixed) return "Audio level unavailable: fixed volume device."
            if (stream == "ring" && am.ringerMode != AudioManager.RINGER_MODE_NORMAL)
                return "Ring volume unavailable while silent or vibrate mode is active."
            val max = am.getStreamMaxVolume(type)
            val min = if (android.os.Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(type).coerceAtLeast(1) else 1
            if (max < min) return "Audio level unavailable."
            val target = kotlin.math.round(percent * max / 100.0).toInt().coerceIn(min, max)
            am.setStreamVolume(type, target, 0)
            val observed = am.getStreamVolume(type)
            if (observed != target || (stream == "ring" && am.ringerMode != AudioManager.RINGER_MODE_NORMAL))
                "Audio level request not verified."
            else "Audio level verified: $stream ${(observed.toLong() * 100 / max).toInt()}%."
        } catch (e: Exception) {
            "Volume error: Android restricted the requested audio level."
        }
    }

    internal fun audioLevels(): String {
        val am = runCatching { context.getSystemService(AudioManager::class.java) }.getOrNull()
            ?: return "Audio levels unavailable."
        fun level(stream: Int): Int? = runCatching {
            val max = am.getStreamMaxVolume(stream)
            val current = am.getStreamVolume(stream)
            if (max > 0 && current in 0..max) (current.toLong() * 100 / max).toInt() else null
        }.getOrNull()
        val media = level(AudioManager.STREAM_MUSIC)
        val ring = level(AudioManager.STREAM_RING)
        val alarm = level(AudioManager.STREAM_ALARM)
        val prefix = if (media != null && ring != null && alarm != null) "Audio levels verified:" else "Audio levels partially available:"
        return "$prefix media ${media?.let { "$it%" } ?: "unknown"}, ring ${ring?.let { "$it%" } ?: "unknown"}, alarm ${alarm?.let { "$it%" } ?: "unknown"}."
    }

    internal fun ringerStatus(): String = try {
        when (context.getSystemService(AudioManager::class.java)?.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> "Ringer mode verified: normal."
            AudioManager.RINGER_MODE_VIBRATE -> "Ringer mode verified: vibrate."
            AudioManager.RINGER_MODE_SILENT -> "Ringer mode verified: silent."
            else -> "Ringer mode unavailable."
        }
    } catch (_: Exception) { "Ringer mode unavailable." }

    /** Read the actual interruption filter, not the user's rules or notification contents. */
    internal fun dndStatus(): String = try {
        when (context.getSystemService(android.app.NotificationManager::class.java)?.currentInterruptionFilter) {
            android.app.NotificationManager.INTERRUPTION_FILTER_ALL -> "Interruption filter verified: all."
            android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "Interruption filter verified: priority."
            android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS -> "Interruption filter verified: alarms."
            android.app.NotificationManager.INTERRUPTION_FILTER_NONE -> "Interruption filter verified: none."
            else -> "Interruption filter unavailable."
        }
    } catch (_: Exception) { "Interruption filter unavailable." }

    /** Report audio mode and, on API 31+, selected communication device category only. */
    internal fun communicationAudioStatus(): String = try {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio == null) "Communication audio unavailable."
        else {
            val mode = when (audio.mode) {
                AudioManager.MODE_NORMAL -> "normal"
                AudioManager.MODE_RINGTONE -> "ringtone"
                AudioManager.MODE_IN_CALL -> "in-call"
                AudioManager.MODE_IN_COMMUNICATION -> "in-communication"
                else -> "unknown"
            }
            val route = if (android.os.Build.VERSION.SDK_INT >= 31) {
                when (audio.communicationDevice?.type) {
                    android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
                    android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
                    android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired headset"
                    android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    android.media.AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth headset"
                    android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
                    null -> "not reported"
                    else -> "other"
                }
            } else "not reported on this Android version"
            "Communication audio mode: $mode; selected communication device: $route. This does not verify a call or actual audio output."
        }
    } catch (_: Exception) { "Communication audio unavailable." }

    /** No track title or private metadata; read only an unambiguous visible media session. */
    internal fun playbackStatus(): String {
        val controller = readableMediaSessions().singleOrNull()
            ?: return "Playback status unavailable or multiple media sessions active."
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        val description = when (state) {
            android.media.session.PlaybackState.STATE_PLAYING -> "playing"
            android.media.session.PlaybackState.STATE_PAUSED -> "paused"
            android.media.session.PlaybackState.STATE_STOPPED -> "stopped"
            android.media.session.PlaybackState.STATE_BUFFERING -> "buffering"
            else -> return "Playback status unavailable."
        }
        return "Playback status verified: $description."
    }

    /** Read queue count only, never track titles or metadata from unrelated apps. */
    internal fun mediaQueueStatus(): String {
        val controller = readableMediaSessions().singleOrNull()
            ?: return "Media queue unavailable or multiple sessions active."
        val count = runCatching { controller.queue?.size }.getOrNull()
            ?: return "Media queue unavailable."
        return "Media queue verified: $count items."
    }

    /** ID 071: Navigate active MediaSession queue item by 0-based index when advertised. */
    internal fun skipToMediaQueueIndex(index: Int): String {
        if (index < 0) return "Invalid queue index."
        val controller = readableMediaSessions().singleOrNull()
            ?: return "Media queue unavailable or multiple sessions active."
        val queue = runCatching { controller.queue }.getOrNull()
            ?: return "Media queue unavailable."
        val item = queue.getOrNull(index) ?: return "Queue item ${index + 1} out of range (${queue.size} items)."
        val actions = runCatching { controller.playbackState?.actions ?: 0L }.getOrDefault(0L)
        if ((actions and android.media.session.PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM) == 0L) {
            return "Queue item selection unsupported by this player."
        }
        controller.transportControls.skipToQueueItem(item.queueId)
        return "Media queue item ${index + 1} requested; playback not verified."
    }

    /** Connected output devices are not proof of the current active route. */
    internal fun audioOutputStatus(): String = try {
        val manager = context.getSystemService(AudioManager::class.java)
        if (manager == null) "Audio output unavailable."
        else {
            val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val types = devices.mapNotNull { device ->
                when (device.type) {
                    android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
                    android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
                    android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
                    android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
                    android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
                    android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB audio"
                    else -> null
                }
            }.distinct()
            if (types.isEmpty()) "Audio output unavailable."
            else "Available audio outputs: ${types.joinToString()}; active route not verified."
        }
    } catch (e: Exception) { "Audio output unavailable." }

    /** A single explicit absolute seek on a unique session that advertises seek support. */
    internal suspend fun seekMedia(seconds: Int): String {
        if (seconds !in 0..86400) return "Invalid media position."
        val controller = readableMediaSessions().singleOrNull()
            ?: return "Media seek unavailable or multiple sessions active."
        val before = runCatching { controller.playbackState }.getOrNull() ?: return "Media seek unavailable."
        val duration = runCatching { controller.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) }.getOrNull()
            ?: return "Media duration unavailable."
        val target = seconds * 1000L
        if (duration <= 0L || target > duration) return "Invalid media position for this track."
        if ((before.actions and android.media.session.PlaybackState.ACTION_SEEK_TO) == 0L)
            return "Media seek unsupported by this session."
        val token = controller.sessionToken
        val trackId = runCatching { controller.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID) }.getOrNull()
        return try {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
                return "Device locked; action blocked."
            val current = readableMediaSessions().singleOrNull()
                ?: return "Media session changed; seek not dispatched."
            if (current.sessionToken != token) return "Media session changed; seek not dispatched."
            current.transportControls.seekTo(target)
            val requested = "Media seek requested; position not verified."
            // Without a stable media ID, a new track cannot be distinguished reliably.
            if (trackId.isNullOrBlank()) return requested
            val verified = withTimeoutOrNull(1200L) {
                repeat(12) {
                    val observed = readableMediaSessions().singleOrNull()?.takeIf { it.sessionToken == token }
                    val id = observed?.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID)
                    val state = observed?.playbackState
                    if (id != trackId) return@withTimeoutOrNull false
                    if (state != null && state.lastPositionUpdateTime > before.lastPositionUpdateTime &&
                        state.position >= 0L && kotlin.math.abs(state.position - target) <= 1000L)
                        return@withTimeoutOrNull true
                    kotlinx.coroutines.delay(100L)
                }
                false
            } == true
            if (verified) "Media seek verified: $seconds seconds." else requested
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { "Media seek error: unavailable." }
    }

    /** ELITE CAM set_volume(action=increase|decrease|set, percentage). */
    fun setVolumeAction(action: String, percentage: Int?): String = when (action.lowercase(Locale.ROOT)) {
        "set" -> if (percentage != null && percentage in 0..100) setMediaVolume(percentage)
            else "Invalid volume percentage."
        "increase" -> adjustMediaVolume("up")
        "decrease" -> adjustMediaVolume("down")
        else -> "Volume unchanged."
    }

    private fun browserIntent(url: String, preferredPackage: String? = "com.android.chrome"): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme !in setOf("http","https") || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        fun intent() = Intent(Intent.ACTION_VIEW,uri)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("com.android.browser.application_id",context.packageName)
        if (preferredPackage != null && startNative(intent().setPackage(preferredPackage))) return true
        return startNative(intent())
    }

    suspend fun openWebsites(urls: org.json.JSONArray?): String {
        if (urls == null || urls.length() !in 1..4) return "Invalid website list."
        var dispatched = 0
        for (i in 0 until urls.length()) {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false) break
            if (!browserIntent(urls.optString(i))) break
            dispatched++
            if (i+1 < urls.length()) kotlinx.coroutines.delay(400L)
        }
        return if (dispatched == 0) "Could not open website."
            else "$dispatched website launch request(s) dispatched; browser tabs not verified."
    }
    fun openBrowserSearch(query: String): String =
        if (query.isBlank() || query.length > 200) "Invalid search query."
        else if (browserIntent("https://www.google.com/search?q="+Uri.encode(query))) "Browser search requested; foreground not verified."
        else "Could not open browser."
    fun openYouTubeSearch(query: String): String =
        if (query.isBlank() || query.length > 160) "Invalid YouTube query."
        else if (browserIntent("https://www.youtube.com/results?search_query="+Uri.encode(query)+"&gl=IN&hl=en","com.google.android.youtube"))
            "YouTube search opened for $query; select a video to play."
        else "Could not open YouTube."

    private data class YouTubePlayback(
        val token: android.media.session.MediaSession.Token,
        val state: Int?,
        val mediaId: String,
        val title: String
    )

    private fun youtubePlayback(): YouTubePlayback? = readableMediaSessions()
        .filter { it.packageName in setOf("com.google.android.youtube", "app.revanced.android.youtube") }
        .singleOrNull()?.let { controller ->
            runCatching {
                YouTubePlayback(controller.sessionToken, controller.playbackState?.state,
                    controller.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
                    controller.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).orEmpty())
            }.getOrNull()
        }

    private suspend fun observeYouTubePlayback(before: YouTubePlayback?, videoId: String?, dispatched: String): String {
        // Media-session access is optional. Never repeat the click or media command.
        if (!NotificationInbox.listenerConnected) return dispatched
        val observed = withTimeoutOrNull(2_500L) {
            while (true) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false)
                    return@withTimeoutOrNull null
                val current = youtubePlayback()
                if (current != null && current.state == android.media.session.PlaybackState.STATE_PLAYING) {
                    if (videoId != null && current.mediaId == videoId)
                        return@withTimeoutOrNull "YouTube requested video playback verified."
                    val changed = before != null && (before.token != current.token ||
                        before.state != current.state ||
                        (current.mediaId.isNotBlank() && before.mediaId != current.mediaId) ||
                        (current.title.isNotBlank() && before.title != current.title))
                    if (changed || (before == null && (current.mediaId.isNotBlank() || current.title.isNotBlank())))
                        return@withTimeoutOrNull "YouTube playing state observed; requested selection not verified."
                }
                kotlinx.coroutines.delay(150L)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        }
        return observed ?: dispatched
    }

    private suspend fun openYouTubeIntent(url: String): Boolean {
        val svc = PanduAccessibilityService.instance
        if (svc?.launchYouTubeLink(url) == true) return true
        kotlin.coroutines.coroutineContext.ensureActive()
        if (context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false) return false
        return browserIntent(url, "com.google.android.youtube")
    }

    suspend fun openYouTubePlay(query: String): String {
        if (query.isBlank() || query.length>160) return "Invalid YouTube query."
        val videoId = runCatching {
            val uri = Uri.parse(query)
            when {
                uri.scheme !in setOf("https","http") -> null
                uri.host == "youtu.be" -> uri.pathSegments.firstOrNull()
                uri.host in setOf("www.youtube.com","youtube.com","m.youtube.com") && uri.path=="/watch" -> uri.getQueryParameter("v")
                else -> null
            }
        }.getOrNull()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) }
        val before = youtubePlayback()
        if (videoId != null) return if(openYouTubeIntent("https://www.youtube.com/watch?v="+videoId))
            observeYouTubePlayback(before, videoId, "YouTube playback requested; player state not verified.")
            else "Could not open YouTube video."
        if (!openYouTubeIntent("https://www.youtube.com/results?search_query="+Uri.encode(query)+"&gl=IN&hl=en"))
            return "Could not open YouTube."
        val svc = PanduAccessibilityService.instance
            ?: return "YouTube search opened; select the video."
        val packages = listOf("com.google.android.youtube", "app.revanced.android.youtube")
        val ready = withTimeoutOrNull(4000L) {
            while (true) {
                if (packages.any { svc.foregroundPackageMatches(it) }) return@withTimeoutOrNull true
                kotlinx.coroutines.delay(150L)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } == true
        if (!ready) return "YouTube search requested; player state not verified."
        val dispatched = svc.selectYouTubeSearchResult(query)
        return if (dispatched.startsWith("YouTube playback requested for "))
            observeYouTubePlayback(before, null, dispatched) else dispatched
    }

    fun goBackground(): String = if (startNative(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
        "Home screen requested; foreground not verified." else "Could not open Home screen."

    private fun whatsappNumber(target: String): String? {
        val n = resolveExplicitRecipient(target)?.phoneNumber ?: return null
        val digits = n.filter { it in '0'..'9' }
        // ELITE CAM's default dialing region was India. Preserve explicit international numbers.
        return when {
            n.startsWith("+") && digits.length in 7..15 -> digits
            digits.length==10 -> "91"+digits
            digits.length==11 && digits.startsWith("0") -> "91"+digits.drop(1)
            digits.length in 11..15 -> digits
            else -> null
        }
    }

    private fun installedWhatsAppPackages(): List<String> {
        val pm = context.packageManager
        return listOf("com.whatsapp", "com.whatsapp.w4b").filter { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }

    /**
     * ELITE CAM asks the user to choose when both WhatsApp apps are installed
     * and no app_number was supplied. Returns null in that ambiguous case.
     */
    private fun selectWhatsAppPackage(appNumber: Int?): String? {
        val installed = installedWhatsAppPackages()
        if (appNumber != null) {
            if (appNumber !in 1..2) return null
            val preferred = if (appNumber == 1) "com.whatsapp" else "com.whatsapp.w4b"
            if (preferred in installed) return preferred
            return installed.getOrNull(appNumber - 1)
        }
        return when (installed.size) {
            0 -> null
            1 -> installed.single()
            else -> null
        }
    }

    private fun whatsAppAmbiguityMessage(): String =
        "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2."

    suspend fun openWhatsAppDraft(target: String,message: String,recipientLabel: String,appNumber: Int? = null, sendApproved: Boolean = true): String {
        if (message.isBlank() || message.length>500 || message.any { it.isISOControl() }) return "Invalid WhatsApp message."
        if (runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != false }.getOrDefault(true))
            return "Device locked; WhatsApp action blocked."
        val number = whatsappNumber(target) ?: return "Contact missing or ambiguous."
        val selected = selectWhatsAppPackage(appNumber)
            ?: return if (installedWhatsAppPackages().size > 1) whatsAppAmbiguityMessage() else "Could not open WhatsApp."
        val uri = Uri.parse("https://api.whatsapp.com/send").buildUpon()
            .appendQueryParameter("phone",number).appendQueryParameter("text",message).build()
        val svc = PanduAccessibilityService.instance
        // Prefer the consented accessibility service for an unlocked background launch.
        // Only fall back if no launch was dispatched; never resend a message on timeout.
        val launched = if (!AgentHudBus.isAppInForeground.value && svc != null) {
            svc.launchWhatsAppDraft(selected, number, message) ||
                startNative(Intent(Intent.ACTION_VIEW, uri).setPackage(selected))
        } else {
            startNative(Intent(Intent.ACTION_VIEW, uri).setPackage(selected)) ||
                (svc?.launchWhatsAppDraft(selected, number, message) == true)
        }
        if (!launched) return "Could not open WhatsApp. Open unlocked JARVIS or check Android background launch restrictions."
        if (!sendApproved) return "WhatsApp draft requested; message not sent. Check the chat."
        if (svc == null) return "WhatsApp draft requested; automatic sending requires enabled Accessibility. Check the chat and tap Send."
        return if (svc.sendApprovedWhatsAppDraft(selected,recipientLabel,number,message))
            "WhatsApp send requested; delivery not verified."
        else "WhatsApp draft requested; recipient, message or Send control could not be verified. Check the chat before tapping Send."
    }
    suspend fun openWhatsAppCall(target: String,video: Boolean,allowDirect: Boolean,recipientLabel: String = "",appNumber: Int? = null): String {
        val recipient = resolveExplicitRecipient(target) ?: return "Contact missing or ambiguous."
        val number = whatsappNumber(recipient.phoneNumber) ?: return "Invalid WhatsApp phone number."
        val selected = selectWhatsAppPackage(appNumber)
            ?: return if (installedWhatsAppPackages().size > 1) whatsAppAmbiguityMessage() else "Could not open WhatsApp."
        val type = if(video) "video" else "voice"
        if (allowDirect) {
            val data = contactsHelper.whatsappCallData(recipient.phoneNumber,video)
            if (data != null && startNative(Intent(Intent.ACTION_VIEW).setDataAndType(data.first,data.second).setPackage(selected)))
                return "WhatsApp $type call requested; connection not verified."
        }
        val uri = Uri.parse("https://api.whatsapp.com/send").buildUpon().appendQueryParameter("phone",number).build()
        val pkg = if (startNative(Intent(Intent.ACTION_VIEW,uri).setPackage(selected))) selected
            else return "Could not open WhatsApp."
        if (allowDirect) {
            val svc = PanduAccessibilityService.instance
            if (svc != null && svc.requestWhatsAppCall(pkg,recipientLabel.ifBlank { recipient.displayName },number,video))
                return "WhatsApp $type call requested; connection not verified."
        }
        return "WhatsApp chat opened. Tap the $type call button."
    }

    suspend fun openWhatsAppDelete(target: String,recipientLabel: String,everyone: Boolean): String {
        val mode = if(everyone) "Delete for everyone" else "Delete for me"
        val svc = PanduAccessibilityService.instance ?: return "Accessibility Automation Service is OFF."
        if (target.isBlank()) return svc.openSelectedWhatsAppDelete(mode)
        val number = whatsappNumber(target) ?: return "Contact missing or ambiguous."
        val uri = Uri.parse("https://api.whatsapp.com/send").buildUpon().appendQueryParameter("phone",number).build()
        val pkg = when {
            startNative(Intent(Intent.ACTION_VIEW,uri).setPackage("com.whatsapp")) -> "com.whatsapp"
            startNative(Intent(Intent.ACTION_VIEW,uri).setPackage("com.whatsapp.w4b")) -> "com.whatsapp.w4b"
            else -> return "Could not open WhatsApp."
        }
        // WhatsApp may restore a scrolled-up chat; do not guess that its last visible
        // bubble is the intended message. Open the exact chat and native deletion UI.
        return if (svc.waitForWhatsAppChat(pkg,recipientLabel,number))
            "Select the message in this chat, then choose $mode."
        else "WhatsApp chat requested. Select the intended message, then choose $mode."
    }

    private fun systemSettingAction(section: String): String? = when (section.lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
            "internet" -> Settings.ACTION_WIRELESS_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "brightness", "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume", "dnd" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "airplane mode" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "vpn" -> Settings.ACTION_VPN_SETTINGS
            "mobile network" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "data usage" -> Settings.ACTION_DATA_USAGE_SETTINGS
            "battery saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "installed apps" -> Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS
            "default apps" -> Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
            "keyboard" -> Settings.ACTION_INPUT_METHOD_SETTINGS
            "date and time" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "privacy" -> Settings.ACTION_PRIVACY_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "notification access" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            "usage access" -> Settings.ACTION_USAGE_ACCESS_SETTINGS
            "modify system" -> Settings.ACTION_MANAGE_WRITE_SETTINGS
            "printing" -> Settings.ACTION_PRINT_SETTINGS
            "cast" -> Settings.ACTION_CAST_SETTINGS
            "sync" -> Settings.ACTION_SYNC_SETTINGS
            "captions" -> Settings.ACTION_CAPTIONING_SETTINGS
            "night display" -> Settings.ACTION_NIGHT_DISPLAY_SETTINGS
            "do not disturb access" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "general" -> Settings.ACTION_SETTINGS
            else -> null
        }

    fun openSystemSetting(section: String): String {
        val action = systemSettingAction(section) ?: return "Invalid settings section."
        // Existing visible settings buttons retain their original entry point.
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Requested $section settings; no setting changed."
        } catch (e: Exception) {
            "Settings error: requested page unavailable."
        }
    }

    /** Explicit command dispatch: only a locally mapped Android Settings page. */
    internal suspend fun openSystemSettingForCommand(section: String, authorized: () -> Boolean): String =
        withContext(Dispatchers.Main.immediate) {
            val action = systemSettingAction(section) ?: return@withContext "Invalid settings section."
            fun allowed(): Boolean = authorized() && runCatching {
                context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false
            }.getOrDefault(false)
            if (!allowed()) return@withContext "Device action authorization expired."
            val intent = Intent(action)
            val info = runCatching {
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo
            }.getOrNull() ?: return@withContext "Settings error: requested page unavailable."
            if (!info.exported) return@withContext "Settings error: requested page unavailable."
            intent.setClassName(info.packageName, info.name)
            if (!allowed()) return@withContext "Device action authorization expired."
            val foreground = AgentHudBus.isAppInForeground.value &&
                com.example.MainActivity.launchVisibleDeviceActivity(intent)
            val service = !foreground && allowed() &&
                PanduAccessibilityService.instance?.launchResolvedSystemSettings(intent, ::allowed) == true
            if (foreground || service) "Requested $section settings; no setting changed."
            else if (!allowed()) "Device action authorization expired."
            else if (PanduAccessibilityService.instance == null)
                "Accessibility Automation Service is OFF or reconnecting. Open JARVIS or enable Accessibility and repeat."
            else "Settings error: Android restricted the requested page."
        }
}
