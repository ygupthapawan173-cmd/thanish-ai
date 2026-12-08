package com.example.ai

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceContextSnapshot(
    val dateLabel: String,
    val timeLabel: String,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val networkLabel: String
) {
    fun toPromptLine(): String {
        val chargeTag = if (isCharging) "Charging" else "Discharging"
        return "Date=$dateLabel | Time=$timeLabel | Battery=$batteryPercent% ($chargeTag) | Network=$networkLabel"
    }
}

/**
 * Provides live device date, time, battery, and network context (minSdk 24 compatible).
 */
object DeviceContextProvider {


    /** On-demand read, no timer, persistence, network request, or new permissions. */
    internal fun healthAnswer(context: Context, raw: String, configuredLanguage: String, privateReadAllowed: Boolean): String? {
        val query = PhoneHealthQuery.parse(raw) ?: return null
        val te = MasterAiBrain.detectResponseLanguage(raw, configuredLanguage) == "te-IN"
        if (query == PhoneHealthQuery.EMERGENCY_INFO) return PhoneHealthAdvice.emergencyInfo(te)
        if (query == PhoneHealthQuery.WORKFLOW) {
            if (!privateReadAllowed || !maintenanceReadAllowed(context))
                return if (te) "వర్క్‌ఫ్లో రిపోర్ట్ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి."
                else "Unlock and open JARVIS for the workflow report."
            val report = LocalCommandRouter.workflowReport(LocalCommandRouter.recentWorkflowReceipts(), te)
            return if (maintenanceReadAllowed(context)) report
                else if (te) "వర్క్‌ఫ్లో రిపోర్ట్ అందుబాటులో లేదు." else "Workflow report unavailable."
        }
        if (query == PhoneHealthQuery.NETWORK_ADMIN) {
            if (!privateReadAllowed || !maintenanceReadAllowed(context))
                return if (te) "నెట్‌వర్క్ రిపోర్ట్ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి."
                else "Unlock and open JARVIS for the network administration report."
            val reading = captureNetworkAdmin(context)
            if (!maintenanceReadAllowed(context))
                return if (te) "నెట్‌వర్క్ రిపోర్ట్ అందుబాటులో లేదు." else "Network administration report unavailable."
            return PhoneHealthAdvice.networkAdminReport(reading, te)
        }
        if (query == PhoneHealthQuery.WORKSPACE) {
            if (!privateReadAllowed || !maintenanceReadAllowed(context))
                return if (te) "వర్క్‌స్పేస్ రిపోర్ట్ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి."
                else "Unlock and open JARVIS for the workspace report."
            val reading = captureWorkspace(context)
            if (!maintenanceReadAllowed(context))
                return if (te) "వర్క్‌స్పేస్ రిపోర్ట్ అందుబాటులో లేదు." else "Workspace report unavailable."
            return PhoneHealthAdvice.workspaceReport(reading, te)
        }
        if (query == PhoneHealthQuery.MAINTENANCE) {
            if (!privateReadAllowed || !maintenanceReadAllowed(context))
                return if (te) "మెయింటెనెన్స్ రిపోర్ట్ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి."
                else "Unlock and open JARVIS for the maintenance report."
            val snapshot = captureMaintenance(context)
            if (!maintenanceReadAllowed(context))
                return if (te) "మెయింటెనెన్స్ రిపోర్ట్ అందుబాటులో లేదు." else "Maintenance report unavailable."
            return PhoneHealthAdvice.maintenanceReport(snapshot, te)
        }
        if (query == PhoneHealthQuery.PRIORITY_NOTIFICATIONS) {
            if (!privateReadAllowed) return if (te) "నోటిఫికేషన్ సమరీ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరవండి." else "Unlock and open JARVIS for the notification summary."
            return com.example.control.NotificationInbox.prioritySummary(te)
        }
        if (query == PhoneHealthQuery.USAGE) {
            if (!privateReadAllowed || !usageReadAllowed(context))
                return if (te) "యాప్ యూసేజ్ కోసం ఫోన్ అన్‌లాక్ చేసి JARVIS తెరిచి Usage Access అనుమతించండి."
                else "Unlock and open JARVIS and enable Usage Access for the local app-usage report."
            return readUsageReport(context, te)
        }
        return PhoneHealthAdvice.render(query, captureHealth(context, includeHardware = query == PhoneHealthQuery.HARDWARE,
            includeDiagnostics = query == PhoneHealthQuery.DIAGNOSTICS || query == PhoneHealthQuery.STORAGE), te)
    }

    private fun maintenanceReadAllowed(context: Context): Boolean =
        com.example.control.AgentHudBus.isAppInForeground.value && runCatching {
            context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false &&
                context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
        }.getOrDefault(false)

    /** Local Android connectivity evidence, no packets intercepted or active probes. */
    private fun captureNetworkAdmin(context: Context): NetworkAdminReading {
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        val active = runCatching { cm?.activeNetwork }.getOrNull()
        val caps = runCatching { active?.let { cm?.getNetworkCapabilities(it) } }.getOrNull()
        val properties = runCatching { active?.let { cm?.getLinkProperties(it) } }.getOrNull()
        val uid = android.os.Process.myUid()
        return NetworkAdminReading(
            transport = runCatching { readNetwork(context) }.getOrDefault("Unknown"),
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
            metered = runCatching { if (active != null) cm?.isActiveNetworkMetered else null }.getOrNull(),
            dataSaver = runCatching {
                when (cm?.restrictBackgroundStatus) {
                    ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "Restricted"
                    ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "Exempt"
                    ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED -> "Disabled"
                    else -> null
                }
            }.getOrNull(),
            privateDns = if (android.os.Build.VERSION.SDK_INT >= 28)
                runCatching { properties?.isPrivateDnsActive }.getOrNull() else null,
            downlinkKbps = caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 },
            uplinkKbps = caps?.linkUpstreamBandwidthKbps?.takeIf { it > 0 },
            receivedBytes = runCatching { android.net.TrafficStats.getUidRxBytes(uid) }.getOrNull()?.takeIf { it >= 0L },
            transmittedBytes = runCatching { android.net.TrafficStats.getUidTxBytes(uid) }.getOrNull()?.takeIf { it >= 0L },
            internetCapability = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            captivePortal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            notSuspended = if (android.os.Build.VERSION.SDK_INT >= 28)
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED) else null,
            dnsServerCount = runCatching { properties?.dnsServers?.size }.getOrNull(),
            ipv4DefaultRoute = runCatching { properties?.routes?.any {
                it.isDefaultRoute && it.destination.address is java.net.Inet4Address
            } }.getOrNull(),
            ipv6DefaultRoute = runCatching { properties?.routes?.any {
                it.isDefaultRoute && it.destination.address is java.net.Inet6Address
            } }.getOrNull()
        )
    }

    /** Report only displays and input devices exposed by Android to this process. */
    private fun captureWorkspace(context: Context): WorkspaceReading {
        val displays = runCatching {
            context.getSystemService(android.hardware.display.DisplayManager::class.java)?.displays?.toList()
        }.getOrNull()
        val inputs: List<android.view.InputDevice>? = runCatching {
            android.view.InputDevice.getDeviceIds().asSequence()
                .mapNotNull { id: Int -> android.view.InputDevice.getDevice(id) }
                .filterNot { device -> device.isVirtual }
                .toList()
        }.getOrNull()
        val service = com.example.control.PanduAccessibilityService.instance
        return WorkspaceReading(
            visibleDisplays = displays?.size,
            secondaryDisplays = displays?.count { it.displayId != android.view.Display.DEFAULT_DISPLAY },
            keyboards = inputs?.count { it.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC },
            gameControllers = inputs?.count {
                it.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) ||
                    it.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)
            },
            keyFilterConfigured = runCatching {
                service?.serviceInfo?.let { info ->
                    (info.flags and android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0 &&
                        (info.capabilities and android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS) != 0
                }
            }.getOrNull(),
            deliveredAbortPresses = com.example.control.AgentHudBus.hardwareAbortCount.value,
            enabledInputMethods = runCatching {
                context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.enabledInputMethodList?.size
            }.getOrNull(),
            assistantAssociations = if (android.os.Build.VERSION.SDK_INT >= 26 &&
                context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) runCatching {
                val manager = context.getSystemService(android.companion.CompanionDeviceManager::class.java)
                @Suppress("DEPRECATION")
                val count = if (android.os.Build.VERSION.SDK_INT >= 33) manager?.myAssociations?.size
                    else manager?.associations?.size
                count
            }.getOrNull() else null
        )
    }

    /** Aggregate local evidence only; never return exception text, file contents or credentials. */
    private fun captureMaintenance(context: Context): MaintenanceReading {
        val recovery = com.example.security.CrashRecoveryHandler
        val attempts = recovery.attempts.value
        return MaintenanceReading(
            recordedFailures = attempts.size,
            recentHttpFailures = attempts.count { (it.httpStatus ?: 0) in 400..599 },
            lastDiagnosticPresent = recovery.lastException.value != null,
            writeSettingsGranted = runCatching { android.provider.Settings.System.canWrite(context) }.getOrNull(),
            usageAccessGranted = usageAccessGranted(context),
            accessibilityConnected = com.example.control.PanduAccessibilityService.instance != null,
            batteryExempt = runCatching {
                context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
            }.getOrNull()
        )
    }

    /** Special Android access; the owner must grant it in system settings. No polling. */
    internal fun usageAccessGranted(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(android.app.AppOpsManager::class.java) ?: return@runCatching false
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(), context.packageName)
        mode == android.app.AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun usageReadAllowed(context: Context): Boolean =
        usageAccessGranted(context) && com.example.control.AgentHudBus.isAppInForeground.value &&
            runCatching { context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false &&
                context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true }.getOrDefault(false)

    /** Query on explicit request only. Do not persist or upload package names or usage records. */
    private fun readUsageReport(context: Context, te: Boolean): String {
        val unavailable = if (te) "Android యాప్ యూసేజ్ వివరాలు అందుబాటులో లేవు." else "Android app-usage data unavailable."
        if (!usageReadAllowed(context)) return unavailable
        val now = System.currentTimeMillis()
        val start = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
            .toLocalDate().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (now <= start) return unavailable
        val rows = runCatching {
            val service = context.getSystemService(android.app.usage.UsageStatsManager::class.java)
                ?: return@runCatching emptyList<android.app.usage.UsageStats>()
            service.queryUsageStats(android.app.usage.UsageStatsManager.INTERVAL_DAILY, start, now).orEmpty()
        }.getOrDefault(emptyList())
        if (!usageReadAllowed(context)) return unavailable
        // Daily buckets may extend beyond the requested time range. Do not describe as exact screen time.
        val eligible = rows.asSequence().filter { it.packageName.isNotBlank() &&
            it.firstTimeStamp >= start && it.firstTimeStamp <= now &&
            it.lastTimeStamp in it.firstTimeStamp..now &&
            it.totalTimeInForeground in 1L..(now - start) }
            .groupBy { it.packageName }.values.mapNotNull { group -> group.maxByOrNull { it.lastTimeStamp } }
        val top = eligible.sortedByDescending { it.totalTimeInForeground }.take(5).mapNotNull { row ->
            if (!usageReadAllowed(context)) return unavailable
            val pm = context.packageManager
            val name = runCatching {
                if (pm.getLaunchIntentForPackage(row.packageName) == null) null
                else pm.getApplicationLabel(pm.getApplicationInfo(row.packageName, 0)).toString()
                    .filterNot { it.isISOControl() }.take(60).takeIf { it.isNotBlank() }
            }.getOrNull() ?: return@mapNotNull null
            name to row.totalTimeInForeground
        }
        if (!usageReadAllowed(context) || top.isEmpty()) return unavailable
        return PhoneHealthAdvice.usageReport(top, te)
    }

    /** Explicit hardware report only: no sensor sampling, listeners, or new permissions. */
    private fun captureHardware(context: Context, battery: Intent?): HardwareStatusReading {
        val sensors = runCatching { context.getSystemService(android.hardware.SensorManager::class.java) }.getOrNull()
        fun available(type: Int): Boolean? = runCatching { sensors?.let { it.getDefaultSensor(type) != null } }.getOrNull()
        val mode = runCatching {
            context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.mode
        }.getOrNull()
        val source = when (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)) {
            0 -> "Unplugged"
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB power"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> null
        }
        val resolver = context.contentResolver
        return HardwareStatusReading(
            accelerometer = available(android.hardware.Sensor.TYPE_ACCELEROMETER),
            gyroscope = available(android.hardware.Sensor.TYPE_GYROSCOPE),
            proximity = available(android.hardware.Sensor.TYPE_PROXIMITY),
            ambientLight = available(android.hardware.Sensor.TYPE_LIGHT),
            displayWidth = mode?.physicalWidth?.takeIf { it > 0 },
            displayHeight = mode?.physicalHeight?.takeIf { it > 0 },
            refreshRate = mode?.refreshRate?.takeIf { it.isFinite() && it > 0f },
            rotationEnabled = runCatching {
                android.provider.Settings.System.getInt(resolver, android.provider.Settings.System.ACCELEROMETER_ROTATION)
            }.getOrNull()?.let { when (it) { 0 -> false; 1 -> true; else -> null } },
            adaptiveBrightness = runCatching {
                android.provider.Settings.System.getInt(resolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE)
            }.getOrNull()?.let { when (it) {
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL -> false
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC -> true
                else -> null
            } },
            screenTimeoutMs = runCatching {
                android.provider.Settings.System.getInt(resolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT)
            }.getOrNull()?.takeIf { it > 0 },
            powerSource = source
        )
    }

    /** On-demand aggregate readings only. No private file enumeration, deletion or permission escalation. */
    private fun captureDiagnostics(context: Context): DiagnosticReading {
        val power = runCatching { context.getSystemService(android.os.PowerManager::class.java) }.getOrNull()
        val processCpu = runCatching { android.os.Process.getElapsedCpuTime() }.getOrNull()?.takeIf { it >= 0L }
        val memory = runCatching { android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) } }.getOrNull()
        return DiagnosticReading(
            elapsedCpuMs = processCpu,
            processPssKb = memory?.totalPss?.takeIf { it > 0 },
            uptimeMs = android.os.SystemClock.elapsedRealtime().takeIf { it >= 0L },
            batteryExempt = runCatching { power?.isIgnoringBatteryOptimizations(context.packageName) }.getOrNull(),
            backgroundRestricted = if (android.os.Build.VERSION.SDK_INT >= 28) runCatching {
                context.getSystemService(android.app.ActivityManager::class.java)?.isBackgroundRestricted
            }.getOrNull() else null,
            micPermission = runCatching {
                context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrNull(),
            cameraPermission = runCatching {
                context.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrNull()
        )
    }

    internal fun captureHealth(context: Context, includeHardware: Boolean = false, includeDiagnostics: Boolean = false): PhoneHealthReading {
        val battery = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } }.getOrNull()
            ?: battery?.let {
                val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (scale > 0 && level in 0..scale) (level.toLong() * 100 / scale).toInt() else null
            }
        val charging = when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
            else -> null
        }
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it in -400..1000 }?.div(10.0)
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { power?.currentThermalStatus }.getOrNull()?.takeIf { it in 0..6 } else null
        val memory = runCatching {
            context.getSystemService(android.app.ActivityManager::class.java)?.let { manager ->
                android.app.ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
            }
        }.getOrNull()
        val storage = runCatching { android.os.StatFs(context.filesDir.absolutePath) }.getOrNull()
        val network = runCatching { readNetwork(context) }.getOrDefault("Unknown")
        val metered = runCatching {
            context.getSystemService(ConnectivityManager::class.java)?.let { if (it.activeNetwork != null) it.isActiveNetworkMetered else null }
        }.getOrNull()
        val processMinutes = (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()).takeIf { it >= 0L }?.div(60_000L)
        val mb = 1024L * 1024L
        return PhoneHealthReading(
            batteryPercent = pct, charging = charging, batteryTemperatureC = temp, thermalStatus = thermal,
            powerSave = runCatching { power?.isPowerSaveMode }.getOrNull(),
            ramAvailableMb = memory?.availMem?.takeIf { it >= 0L }?.div(mb),
            ramTotalMb = memory?.totalMem?.takeIf { it > 0L }?.div(mb),
            lowMemory = memory?.lowMemory,
            storageAvailableMb = storage?.availableBytes?.takeIf { it >= 0L }?.div(mb),
            storageTotalMb = storage?.totalBytes?.takeIf { it > 0L }?.div(mb),
            network = network, metered = metered, jarvisProcessMinutes = processMinutes,
            hardware = if (includeHardware) captureHardware(context, battery) else null,
            diagnostics = if (includeDiagnostics) captureDiagnostics(context) else null
        )
    }

    fun capture(context: Context): DeviceContextSnapshot {
        val (batteryPct, charging) = readBattery(context)
        val network = readNetwork(context)
        return formatSnapshot(
            timestampMs = System.currentTimeMillis(),
            batteryPercent = batteryPct,
            isCharging = charging,
            networkLabel = network
        )
    }

    fun formatSnapshot(
        timestampMs: Long,
        batteryPercent: Int,
        isCharging: Boolean,
        networkLabel: String,
        locale: Locale = Locale.getDefault()
    ): DeviceContextSnapshot {
        val date = Date(timestampMs)
        val dateLabel = SimpleDateFormat("yyyy-MM-dd (EEEE)", locale).format(date)
        val timeLabel = SimpleDateFormat("hh:mm a z", locale).format(date)
        return DeviceContextSnapshot(
            dateLabel = dateLabel,
            timeLabel = timeLabel,
            batteryPercent = batteryPercent.coerceIn(0, 100),
            isCharging = isCharging,
            networkLabel = networkLabel.ifBlank { "Unknown" }
        )
    }

    private fun readBattery(context: Context): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val fallbackPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return (pct ?: fallbackPct) to charging
    }

    private fun readNetwork(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "Unknown"
        val network = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(network) ?: return "Offline"
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Online"
        }
        return if (validated) transport else "$transport (Unvalidated)"
    }
}


/** Exact read-only commands, never a trigger for phone actions or persistent tracking. */
internal enum class PhoneHealthQuery {
    HEALTH, HEAT, NETWORK, BATTERY_SAVING, USAGE, PROCESS_USAGE, PRIORITY_NOTIFICATIONS, CHARGING, EMERGENCY_INFO, HARDWARE, STORAGE, DIAGNOSTICS, MAINTENANCE, WORKSPACE, NETWORK_ADMIN, WORKFLOW;

    companion object {
        private val phrases = mapOf(
            WORKFLOW to setOf("workflow report", "execution receipts", "workflow execution history", "వర్క్‌ఫ్లో రిపోర్ట్"),
            NETWORK_ADMIN to setOf("network administration report", "network diagnostics", "jarvis network usage", "private dns status", "vpn status", "captive portal status", "network route status", "dns server count", "నెట్‌వర్క్ డయాగ్నస్టిక్స్", "జార్విస్ డేటా యూసేజ్"),
            WORKSPACE to setOf("workspace status", "display workspace status", "hardware shortcut status", "keyboard readiness", "companion association status", "వర్క్‌స్పేస్ స్టేటస్", "హార్డ్‌వేర్ షార్ట్‌కట్ స్టేటస్"),
            MAINTENANCE to setOf("maintenance report", "jarvis maintenance report", "jarvis error summary", "మెయింటెనెన్స్ రిపోర్ట్", "జార్విస్ ఎర్రర్ సమరీ"),
            STORAGE to setOf("storage status", "storage report", "internal storage status", "స్టోరేజ్ స్టేటస్", "స్టోరేజ్ ఎంత ఉంది"),
            DIAGNOSTICS to setOf("jarvis diagnostics", "device diagnostics", "system diagnostics", "జార్విస్ డయాగ్నస్టిక్స్", "సిస్టమ్ డయాగ్నస్టిక్స్"),
            HARDWARE to setOf("hardware status", "phone hardware status", "sensor status", "display status", "ఫోన్ హార్డ్‌వేర్ స్టేటస్", "సెన్సార్ స్టేటస్", "డిస్ప్లే స్టేటస్"),
            HEALTH to setOf("phone health", "device health", "check phone health", "check device health", "phone health report", "battery health monitor", "ఫోన్ హెల్త్", "ఫోన్ హెల్త్ చెక్ చేయి", "ఫోన్ పరిస్థితి చెప్పు", "ram and storage"),
            HEAT to setOf("phone temperature", "phone overheating", "is my phone overheating", "check phone temperature", "ఫోన్ వేడిగా ఉందా", "ఫోన్ టెంపరేచర్ చెప్పు"),
            NETWORK to setOf("network health", "network advisory", "check internet connection", "network status", "నెట్‌వర్క్ స్టేటస్", "ఇంటర్నెట్ కనెక్షన్ చెక్ చేయి"),
            BATTERY_SAVING to setOf("battery optimization", "battery saving advice", "how to save battery", "battery optimization advice", "బ్యాటరీ ఎలా ఆదా చేయాలి", "బ్యాటరీ సేవింగ్ టిప్స్"),
            USAGE to setOf("app usage", "app usage report", "today app usage", "యాప్ యూసేజ్", "యాప్ యూసేజ్ చెప్పు"),
            PROCESS_USAGE to setOf("jarvis usage", "jarvis process usage", "process usage", "జార్విస్ యూసేజ్"),
            PRIORITY_NOTIFICATIONS to setOf("notification priority", "priority notifications", "important notifications count", "ముఖ్యమైన నోటిఫికేషన్లు", "నోటిఫికేషన్ ప్రాధాన్యత"),
            CHARGING to setOf("charging advice", "charging assistant", "check charging health", "charging status", "ఛార్జింగ్ స్టేటస్", "ఛార్జింగ్ సలహా"),
            EMERGENCY_INFO to setOf("offline emergency info", "emergency numbers india", "india emergency number", "emergency information india", "అత్యవసర సమాచారం", "భారతదేశ అత్యవసర నంబర్")
        )
        fun parse(raw: String): PhoneHealthQuery? {
            if (raw.length !in 1..160 || raw.any { it.isISOControl() }) return null
            fun normalize(text: String): String = text.lowercase(Locale.ROOT)
                .trim().trimEnd('.', '?', '!').trim().removePrefix("please ").trim()
                .replace(Regex("""\s+"""), " ")
            val command = com.example.voice.HandsFreeWakePolicy.commandAfterWake(raw)
            val exact = normalize(command)
            // JARVIS can be the subject of a usage query, not just a spoken prefix.
            phrases.entries.firstOrNull { exact in it.value }?.let { return it.key }
            val withoutPersona = normalize(command.lowercase(Locale.ROOT)
                .replace(Regex("""^(?:jarvis|friday|జార్విస్|ఫ్రైడే)[,:\s]+"""), ""))
            return phrases.entries.firstOrNull { withoutPersona in it.value }?.key
        }
    }
}

data class PhoneHealthReading(
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val batteryTemperatureC: Double? = null,
    val thermalStatus: Int? = null,
    val powerSave: Boolean? = null,
    val ramAvailableMb: Long? = null,
    val ramTotalMb: Long? = null,
    val lowMemory: Boolean? = null,
    val storageAvailableMb: Long? = null,
    val storageTotalMb: Long? = null,
    val network: String = "Unknown",
    val metered: Boolean? = null,
    val jarvisProcessMinutes: Long? = null,
    val hardware: HardwareStatusReading? = null,
    val diagnostics: DiagnosticReading? = null
)

data class NetworkAdminReading(
    val transport: String = "Unknown",
    val validated: Boolean? = null,
    val vpn: Boolean? = null,
    val metered: Boolean? = null,
    val dataSaver: String? = null,
    val privateDns: Boolean? = null,
    val downlinkKbps: Int? = null,
    val uplinkKbps: Int? = null,
    val receivedBytes: Long? = null,
    val transmittedBytes: Long? = null,
    val internetCapability: Boolean? = null,
    val captivePortal: Boolean? = null,
    val notSuspended: Boolean? = null,
    val dnsServerCount: Int? = null,
    val ipv4DefaultRoute: Boolean? = null,
    val ipv6DefaultRoute: Boolean? = null
)

data class WorkspaceReading(
    val visibleDisplays: Int? = null,
    val secondaryDisplays: Int? = null,
    val keyboards: Int? = null,
    val gameControllers: Int? = null,
    val keyFilterConfigured: Boolean? = null,
    val deliveredAbortPresses: Long? = null,
    val enabledInputMethods: Int? = null,
    val assistantAssociations: Int? = null
)

data class MaintenanceReading(
    val recordedFailures: Int? = null,
    val recentHttpFailures: Int? = null,
    val lastDiagnosticPresent: Boolean? = null,
    val writeSettingsGranted: Boolean? = null,
    val usageAccessGranted: Boolean? = null,
    val accessibilityConnected: Boolean? = null,
    val batteryExempt: Boolean? = null
)

data class DiagnosticReading(
    val elapsedCpuMs: Long? = null,
    val processPssKb: Int? = null,
    val uptimeMs: Long? = null,
    val batteryExempt: Boolean? = null,
    val backgroundRestricted: Boolean? = null,
    val micPermission: Boolean? = null,
    val cameraPermission: Boolean? = null
)

data class HardwareStatusReading(
    val accelerometer: Boolean? = null,
    val gyroscope: Boolean? = null,
    val proximity: Boolean? = null,
    val ambientLight: Boolean? = null,
    val displayWidth: Int? = null,
    val displayHeight: Int? = null,
    val refreshRate: Float? = null,
    val rotationEnabled: Boolean? = null,
    val adaptiveBrightness: Boolean? = null,
    val screenTimeoutMs: Int? = null,
    val powerSource: String? = null
)

/** Pure formatter; unknown readings are not zero, 100%, or fabricated health scores. */
internal object PhoneHealthAdvice {
    internal fun networkAdminReport(n: NetworkAdminReading, te: Boolean): String {
        fun label(en: String, telugu: String) = if (te) telugu else en
        val unknown = label("Unknown", "తెలియదు")
        fun flag(value: Boolean?) = when (value) {
            true -> label("Yes", "అవును")
            false -> label("No", "కాదు")
            null -> unknown
        }
        fun bandwidth(value: Int?) = value?.takeIf { it > 0 }?.let { "$it kbps" } ?: unknown
        fun bytes(value: Long?) = value?.takeIf { it >= 0L }?.let {
            String.format(Locale.ROOT, "%.2f MiB", it / 1048576.0)
        } ?: unknown
        return label("Active network", "యాక్టివ్ నెట్‌వర్క్") + ": " + n.transport + ". " +
            label("Internet validated by Android", "Android ఇంటర్నెట్ నిర్ధారణ") + ": " + flag(n.validated) + ". " +
            label("Active network VPN transport", "యాక్టివ్ నెట్‌వర్క్ VPN") + ": " + flag(n.vpn) + ". " +
            label("Metered network", "మీటర్డ్ నెట్‌వర్క్") + ": " + flag(n.metered) + ". " +
            label("Internet capability", "ఇంటర్నెట్ సామర్థ్యం") + ": " + flag(n.internetCapability) + ". " +
            label("Captive portal reported", "క్యాప్టివ్ పోర్టల్") + ": " + flag(n.captivePortal) + ". " +
            label("Network not suspended", "నెట్‌వర్క్ నిలిపివేయలేదు") + ": " + flag(n.notSuspended) + ". " +
            label("Visible DNS server count", "DNS సర్వర్ల సంఖ్య") + ": " +
            (n.dnsServerCount?.takeIf { it >= 0 }?.toString() ?: unknown) + ". " +
            label("IPv4 default route", "IPv4 డిఫాల్ట్ రూట్") + ": " + flag(n.ipv4DefaultRoute) + ". " +
            label("IPv6 default route", "IPv6 డిఫాల్ట్ రూట్") + ": " + flag(n.ipv6DefaultRoute) + ". " +
            label("JARVIS background data restriction", "జార్విస్ బ్యాక్‌గ్రౌండ్ డేటా పరిమితి") + ": " + (n.dataSaver ?: unknown) + ". " +
            label("Private DNS active", "ప్రైవేట్ DNS యాక్టివ్") + ": " + flag(n.privateDns) + ". " +
            label("Android link estimates (not measured speed)", "Android లింక్ అంచనాలు (స్పీడ్ టెస్ట్ కాదు)") + ": " +
            bandwidth(n.downlinkKbps) + " down, " + bandwidth(n.uplinkKbps) + " up. " +
            label("JARVIS UID traffic since boot", "బూట్ నుంచి జార్విస్ UID ట్రాఫిక్") + ": " +
            bytes(n.receivedBytes) + " received, " + bytes(n.transmittedBytes) + " sent. " +
            label("No firewall, DNS or VPN settings changed; other apps' traffic not inspected.",
                "ఫైర్‌వాల్, DNS లేదా VPN సెట్టింగ్స్ మార్చలేదు. ఇతర యాప్స్ ట్రాఫిక్ చూడలేదు.")
    }

    internal fun workspaceReport(w: WorkspaceReading, te: Boolean): String {
        fun label(en: String, telugu: String) = if (te) telugu else en
        val unknown = label("Unknown", "తెలియదు")
        fun count(value: Int?) = value?.takeIf { it >= 0 }?.toString() ?: unknown
        val key = when (w.keyFilterConfigured) {
            true -> label("Configured; delivery not verified", "కాన్ఫిగర్ అయింది; కీ ఈవెంట్స్ నిర్ధారించలేదు")
            false -> label("Not configured", "కాన్ఫిగర్ కాలేదు")
            null -> unknown
        }
        return label("Android-visible displays", "Android చూపించే డిస్ప్లేలు") + ": " + count(w.visibleDisplays) + ". " +
            label("Secondary displays", "అదనపు డిస్ప్లేలు") + ": " + count(w.secondaryDisplays) + ". " +
            label("Non-virtual alphabetic keyboards", "ఫిజికల్ కీబోర్డులు") + ": " + count(w.keyboards) + ". " +
            label("Non-virtual game controllers", "గేమ్ కంట్రోలర్లు") + ": " + count(w.gameControllers) + ". " +
            label("Enabled system input methods", "యాక్టివ్ సిస్టమ్ కీబోర్డులు") + ": " + count(w.enabledInputMethods) + ". " +
            label("JARVIS companion associations", "జార్విస్ కంపానియన్ కనెక్షన్లు") + ": " + count(w.assistantAssociations) + ". " +
            label("Association count does not verify connectivity. No JARVIS input method is registered.", "కంపానియన్ సంఖ్య కనెక్షన్ నిర్ధారణ కాదు. జార్విస్ కీబోర్డ్ రిజిస్టర్ కాలేదు.") + " " +
            label("Accessibility key filter", "యాక్సెసిబిలిటీ కీ ఫిల్టర్") + ": $key. " +
            label("Delivered volume-down abort presses in this process", "ఈ ప్రాసెస్‌లో అందిన వాల్యూమ్ డౌన్ అబార్ట్ ప్రెస్‌లు") + ": " +
            (w.deliveredAbortPresses?.takeIf { it >= 0L }?.toString() ?: unknown) + ". " +
            label("Volume-down abort requires actual key delivery. No independent virtual workspace was created.",
                "వాల్యూమ్ డౌన్ ఆపడానికి కీ ఈవెంట్ రావాలి. స్వతంత్ర వర్చువల్ వర్క్‌స్పేస్ సృష్టించలేదు.")
    }

    internal fun maintenanceReport(m: MaintenanceReading, te: Boolean): String {
        fun label(en: String, telugu: String) = if (te) telugu else en
        val unknown = label("Unknown", "తెలియదు")
        fun flag(value: Boolean?) = when (value) {
            true -> label("Yes", "అవును")
            false -> label("No", "కాదు")
            null -> unknown
        }
        fun count(value: Int?) = value?.takeIf { it in 0..64 }?.toString() ?: unknown
        return label("Retained in-memory failure records", "మెమరీలో ఉన్న ఎర్రర్ రికార్డులు") + ": " + count(m.recordedFailures) + ". " +
            label("HTTP 4xx/5xx records in that window", "ఆ రికార్డుల్లో HTTP ఎర్రర్లు") + ": " + count(m.recentHttpFailures) + ". " +
            label("Latest diagnostic record present", "చివరి డయాగ్నస్టిక్ రికార్డు ఉంది") + ": " + flag(m.lastDiagnosticPresent) + ". " +
            label("Modify system settings access", "సిస్టమ్ సెట్టింగ్స్ మార్చే అనుమతి") + ": " + flag(m.writeSettingsGranted) + ". " +
            label("Usage Access", "యూసేజ్ అనుమతి") + ": " + flag(m.usageAccessGranted) + ". " +
            label("Accessibility service instance present", "యాక్సెసిబిలిటీ సర్వీస్ ఇన్‌స్టాన్స్ ఉంది") + ": " + flag(m.accessibilityConnected) + ". " +
            label("Battery optimization exemption", "బ్యాటరీ ఆప్టిమైజేషన్ మినహాయింపు") + ": " + flag(m.batteryExempt) + ". " +
            label("These are bounded local records, not a lifetime crash count or proof of service health. No settings changed.",
                "ఇవి పరిమిత స్థానిక రికార్డులు మాత్రమే. మొత్తం క్రాష్ లెక్క లేదా సర్వీస్ హెల్త్ నిర్ధారణ కాదు. సెట్టింగ్స్ మార్చలేదు.")
    }

    internal fun usageReport(rows: List<Pair<String, Long>>, te: Boolean): String {
        val valid = rows.filter { it.first.isNotBlank() && it.second in 1L..86_400_000L }
            .sortedByDescending { it.second }.take(5)
        if (valid.isEmpty()) return if (te) "యూసేజ్ వివరాలు అందుబాటులో లేవు." else "Usage data unavailable."
        val title = if (te) "నేటి Android foreground app usage అంచనా (screen time కాదు):" else "Today's Android foreground app usage estimates (not exact screen time):"
        return title + "\n" + valid.joinToString("\n") { (name, ms) ->
            val clean = name.filterNot { it.isISOControl() }.take(60)
            val duration = if (ms < 60_000) (if (te) "ఒక నిమిషం కంటే తక్కువ" else "under 1 minute")
                else (ms / 60_000L).toString() + if (te) " నిమిషాలు" else " min"
            "$clean: $duration"
        }
    }
    fun emergencyInfo(te: Boolean): String = if (te)
        "భారతదేశంలో అత్యవసర సహాయం కోసం 112కు ఫోన్ చేయండి. ప్రమాదం ఉంటే సురక్షిత ప్రదేశానికి వెళ్లి మీ స్థానం సహాయకులకు చెప్పండి. ఇది offline సమాచారం మాత్రమే; కాల్ ప్రారంభించలేదు."
    else "In India, call 112 for emergency assistance. Move to safety if possible and tell responders your location. This is offline information only; no call was placed."

    fun render(query: PhoneHealthQuery, h: PhoneHealthReading, te: Boolean): String {
        fun label(en: String, telugu: String) = if (te) telugu else en
        val unknown = label("Unknown", "తెలియదు")
        fun yesNo(value: Boolean?) = when (value) { true -> label("Yes", "అవును"); false -> label("No", "కాదు"); null -> unknown }
        val pct = h.batteryPercent?.let { "$it%" } ?: unknown
        val charge = when (h.charging) { true -> label("Charging / full", "ఛార్జింగ్ / పూర్తి"); false -> label("Not charging", "ఛార్జింగ్ లేదు"); null -> unknown }
        val temp = h.batteryTemperatureC?.let { String.format(Locale.ROOT, "%.1f°C", it) } ?: unknown
        val severe = h.thermalStatus?.let { it >= 3 } == true
        val heatWarning = severe || h.batteryTemperatureC?.let { it >= 45.0 } == true
        val heat = when {
            heatWarning -> label("High heat reported. Stop heavy workloads, unplug if safe, and allow the phone to cool naturally. Do not use ice or water.", "వేడి ఎక్కువగా ఉంది. భారీ పనులు ఆపి, సురక్షితమైతే ఛార్జర్ తీసి, ఫోన్ సహజంగా చల్లబడనివ్వండి. ఐస్ లేదా నీరు వాడవద్దు.")
            h.thermalStatus == null && h.batteryTemperatureC == null -> label("Heat readings unavailable.", "వేడి రీడింగ్స్ అందుబాటులో లేవు.")
            else -> label("No high-heat warning in available readings.", "అందుబాటులో ఉన్న రీడింగ్స్‌లో అధిక వేడి హెచ్చరిక లేదు.")
        }
        val network = h.network.ifBlank { "Unknown" }
        val networkAdvice = when {
            network == "Offline" -> label("Check Wi-Fi or mobile data; online services may be unavailable.", "Wi-Fi లేదా mobile data చెక్ చేయండి; online సేవలు అందుబాటులో ఉండకపోవచ్చు.")
            network.contains("Unvalidated") -> label("Android has not validated internet access. Check the connection or captive portal.", "Android internet access నిర్ధారించలేదు. కనెక్షన్ లేదా login portal చెక్ చేయండి.")
            network == "Unknown" -> label("Internet validation unavailable.", "Internet validation సమాచారం లేదు.")
            else -> label("Android reports a validated network; speed is not measured.", "Android validated network చూపిస్తోంది; speed కొలవలేదు.")
        }
        return when (query) {
            PhoneHealthQuery.WORKFLOW -> if (te) "వర్క్‌ఫ్లో రిపోర్ట్ అందుబాటులో లేదు." else "Workflow report unavailable."
            PhoneHealthQuery.NETWORK_ADMIN -> networkAdminReport(NetworkAdminReading(), te)
            PhoneHealthQuery.WORKSPACE -> workspaceReport(WorkspaceReading(), te)
            PhoneHealthQuery.MAINTENANCE -> maintenanceReport(MaintenanceReading(), te)
            PhoneHealthQuery.STORAGE -> {
                val total = h.storageTotalMb?.takeIf { it > 0L }
                val free = h.storageAvailableMb?.takeIf { it >= 0L && (total == null || it <= total) }
                val used = if (total != null && free != null) total - free else null
                fun size(value: Long?) = value?.let { String.format(Locale.ROOT, "%.2f GiB", it / 1024.0) } ?: unknown
                label("Internal storage volume", "ఇంటర్నల్ స్టోరేజ్") + ": " +
                    label("Available", "అందుబాటులో") + " " + size(free) + ", " +
                    label("Used or reserved", "వాడినది లేదా రిజర్వ్") + " " + size(used) + ", " +
                    label("Total", "మొత్తం") + " " + size(total) + ". " +
                    label("Volume totals, not individual file sizes. No files scanned or deleted.", "ఇవి స్టోరేజ్ మొత్తం లెక్కలు; వ్యక్తిగత ఫైల్స్ కాదు. ఫైల్స్ స్కాన్ లేదా తొలగించలేదు.")
            }
            PhoneHealthQuery.DIAGNOSTICS -> {
                val d = h.diagnostics ?: DiagnosticReading()
                label("Device elapsed time since boot", "ఫోన్ బూట్ నుంచి సమయం") + ": " +
                    (d.uptimeMs?.let { "${it / 60000L} min" } ?: unknown) + ". " +
                    label("JARVIS cumulative CPU time", "జార్విస్ మొత్తం CPU సమయం") + ": " +
                    (d.elapsedCpuMs?.let { "${it / 1000L} s" } ?: unknown) + ". " +
                    label("JARVIS process PSS", "జార్విస్ ప్రాసెస్ PSS") + ": " +
                    (d.processPssKb?.let { String.format(Locale.ROOT, "%.1f MiB", it / 1024.0) } ?: unknown) + ". " +
                    label("Battery optimization exemption", "బ్యాటరీ ఆప్టిమైజేషన్ మినహాయింపు") + ": " + yesNo(d.batteryExempt) + ". " +
                    label("Background restricted", "బ్యాక్‌గ్రౌండ్ పరిమితి") + ": " + yesNo(d.backgroundRestricted) + ". " +
                    label("Microphone permission", "మైక్ అనుమతి") + ": " + yesNo(d.micPermission) + ". " +
                    label("Camera permission", "కెమెరా అనుమతి") + ": " + yesNo(d.cameraPermission) + ". " +
                    label("Permissions do not prove active capture or service health.", "అనుమతులు ఉన్నంత మాత్రాన మైక్ లేదా సర్వీస్ పనిచేస్తున్నట్లు నిర్ధారణ కాదు.")
            }
            PhoneHealthQuery.HARDWARE -> {
                val hw = h.hardware ?: HardwareStatusReading()
                val resolution = if (hw.displayWidth != null && hw.displayHeight != null)
                    "${hw.displayWidth} x ${hw.displayHeight}" else unknown
                val refresh = hw.refreshRate?.let { String.format(Locale.ROOT, "%.1f Hz", it) } ?: unknown
                val timeout = hw.screenTimeoutMs?.let { "${it / 1000.0} s" } ?: unknown
                fun sensor(value: Boolean?) = when (value) {
                    true -> label("Available", "ఉంది")
                    false -> label("Not available", "లేదు")
                    null -> unknown
                }
                label("Display mode", "డిస్ప్లే మోడ్") + ": $resolution, $refresh. " +
                    label("Auto rotation", "ఆటో రొటేషన్") + ": " + yesNo(hw.rotationEnabled) + ". " +
                    label("Adaptive brightness", "ఆటో బ్రైట్నెస్") + ": " + yesNo(hw.adaptiveBrightness) + ". " +
                    label("Configured screen timeout", "స్క్రీన్ టైమౌట్ సెట్టింగ్") + ": $timeout. " +
                    label("Power source", "పవర్ సోర్స్") + ": " + (hw.powerSource ?: unknown) + ". " +
                    "Accelerometer: " + sensor(hw.accelerometer) + ". Gyroscope: " + sensor(hw.gyroscope) +
                    ". Proximity: " + sensor(hw.proximity) + ". Ambient light: " + sensor(hw.ambientLight) + ". " +
                    label("Sensor availability only; live sensor values not sampled.", "సెన్సార్లు ఉన్నాయో లేదో మాత్రమే; లైవ్ రీడింగ్స్ తీసుకోలేదు.")
            }
            PhoneHealthQuery.HEALTH -> label("Battery", "బ్యాటరీ") + ": $pct ($charge). " +
                label("Battery temperature", "బ్యాటరీ ఉష్ణోగ్రత") + ": $temp. " +
                label("Available RAM", "అందుబాటులో RAM") + ": " + (h.ramAvailableMb?.let { "$it MB" } ?: unknown) +
                " / " + (h.ramTotalMb?.let { "$it MB" } ?: unknown) + ". " +
                label("Available internal storage", "అందుబాటులో internal storage") + ": " + (h.storageAvailableMb?.let { "$it MB" } ?: unknown) +
                " / " + (h.storageTotalMb?.let { "$it MB" } ?: unknown) + ". " +
                label("Low memory", "తక్కువ memory") + ": " + yesNo(h.lowMemory) + ". " + label("Network", "నెట్‌వర్క్") + ": $network. $heat"
            PhoneHealthQuery.HEAT -> label("Battery temperature", "బ్యాటరీ ఉష్ణోగ్రత") + ": $temp. " +
                label("Android thermal status", "Android thermal status") + ": " + (h.thermalStatus?.toString() ?: unknown) + ". $heat"
            PhoneHealthQuery.NETWORK -> "$network. $networkAdvice " + label("Metered connection", "Metered connection") + ": " + yesNo(h.metered)
            PhoneHealthQuery.BATTERY_SAVING -> label("Battery", "బ్యాటరీ") + ": $pct. " + label("Battery Saver", "Battery Saver") + ": " + yesNo(h.powerSave) + ". " +
                label("Reduce screen brightness and unnecessary background activity; review Android Battery settings. Keep JARVIS microphone service enabled if you need wake commands. No settings changed.", "Screen brightness, అనవసర background activity తగ్గించండి; Android Battery settings చూడండి. Wake commands కావాలంటే JARVIS microphone service కొనసాగించండి. సెట్టింగ్స్ మార్చలేదు.")
            PhoneHealthQuery.CHARGING -> "$pct ($charge). " + label("Battery temperature", "బ్యాటరీ ఉష్ణోగ్రత") + ": $temp. $heat " +
                label("Use a compatible charger and avoid covering the phone. Battery capacity health and time to full are not measured.", "సరిపోయే charger వాడండి; ఫోన్‌ను కప్పవద్దు. Battery capacity health, పూర్తి ఛార్జింగ్ సమయం కొలవలేదు.")
            PhoneHealthQuery.USAGE, PhoneHealthQuery.PROCESS_USAGE -> label("JARVIS process uptime", "JARVIS process uptime") + ": " +
                (h.jarvisProcessMinutes?.let { "$it " + label("minutes", "నిమిషాలు") } ?: unknown) + ". " +
                label("This is process lifetime, not screen time. Other apps' usage is unavailable without Android Usage Access.", "ఇది process నడిచిన సమయం; screen time కాదు. ఇతర apps usage కోసం Android Usage Access అవసరం.")
            PhoneHealthQuery.EMERGENCY_INFO -> emergencyInfo(te)
            PhoneHealthQuery.PRIORITY_NOTIFICATIONS -> label("Notification summary unavailable.", "నోటిఫికేషన్ సమరీ అందుబాటులో లేదు.")
        }
    }
}
