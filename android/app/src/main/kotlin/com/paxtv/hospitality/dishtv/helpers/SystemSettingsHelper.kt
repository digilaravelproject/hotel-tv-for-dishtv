package com.paxtv.hospitality.dishtv.helpers

import android.app.role.RoleManager
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.RestrictionsManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.paxtv.hospitality.dishtv.ExternalLaunchTracker
import com.paxtv.hospitality.dishtv.MainActivity
import com.paxtv.hospitality.dishtv.TvButtonAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.Locale

class SystemSettingsHelper(private val activity: MainActivity) {

    fun getMacAddress(): String {
        try {
            val all = Collections.list(NetworkInterface.getNetworkInterfaces())
            for (nif in all) {
                val macBytes = nif.hardwareAddress ?: continue
                val res1 = StringBuilder()
                for (b in macBytes) {
                    res1.append(String.format("%02X:", b))
                }
                if (res1.isNotEmpty()) {
                    res1.deleteCharAt(res1.length - 1)
                }
                val mac = res1.toString()
                if (mac.isNotEmpty() && mac != "00:00:00:00:00:00" && mac != "02:00:00:00:00:00") {
                    return mac
                }
            }
        } catch (_: Exception) {}
        return ""
    }

    fun getAndroidId(): String {
        return try {
            Settings.Secure.getString(
                activity.contentResolver,
                Settings.Secure.ANDROID_ID
            ) ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    fun getSerialNumber(): String {
        // Primary: Secure Android ID (Present on 100% of Android devices across all versions 4.4 to 16+)
        val androidId = getAndroidId()
        if (androidId.isNotEmpty() && androidId != "unknown") {
            return androidId
        }

        // Fallback: Factory Hardware Serial Number
        try {
            val c = Class.forName("android.os.SystemProperties")
            val get = c.getMethod("get", String::class.java)

            val propSerial = get.invoke(c, "ro.serialno") as? String
            if (!propSerial.isNullOrEmpty() && propSerial != "unknown") {
                return propSerial
            }

            val bootSerial = get.invoke(c, "ro.boot.serialno") as? String
            if (!bootSerial.isNullOrEmpty() && bootSerial != "unknown") {
                return bootSerial
            }
        } catch (_: Exception) {}

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    val serial = Build.getSerial()
                    if (!serial.isNullOrEmpty() && serial != "unknown") {
                        return serial
                    }
                } catch (_: SecurityException) {}
            }
        } catch (_: Exception) {}

        try {
            @Suppress("DEPRECATION")
            val serial = Build.SERIAL
            if (!serial.isNullOrEmpty() && serial != "unknown") {
                return serial
            }
        } catch (_: Exception) {}

        return ""
    }

    /**
     * Reads the REAL system device name that is currently broadcasted over the network
     * and visible to mobile phones scanning via Google Cast / AirPlay / Bluetooth.
     */
    fun getActualDeviceName(): String {
        // 1. Settings.Global device_name (Standard on Android TV / Chromecast)
        try {
            val name = Settings.Global.getString(activity.contentResolver, "device_name")
            if (!name.isNullOrBlank()) return name
        } catch (_: Exception) {}

        // 2. Settings.Secure bluetooth_name
        try {
            val name = Settings.Secure.getString(activity.contentResolver, "bluetooth_name")
            if (!name.isNullOrBlank()) return name
        } catch (_: Exception) {}

        // 3. Bluetooth Adapter name
        try {
            @Suppress("DEPRECATION")
            val bt = BluetoothAdapter.getDefaultAdapter()
            if (bt != null && !bt.name.isNullOrBlank()) return bt.name
        } catch (_: Exception) {}

        // 4. Fallback: Build.MODEL
        return Build.MODEL ?: ""
    }

    /**
     * Sets the Android device's display name — this is the name that appears on
     * mobile phones when they scan for cast/screen mirroring targets (Miracast, AirPlay, Chromecast).
     * Format: "TV Name (Room No)" — e.g. "Taj TV (Room 106)"
     */
    fun setDeviceDisplayName(
        name: String,
        castDiscoveryHelper: CastDiscoveryHelper,
        kioskPolicyHelper: KioskPolicyHelper
    ): Boolean {
        if (name.isBlank()) return false
        var success = false

        // 1. Network Service Discovery (mDNS Cast & AirPlay broadcast over local Wi-Fi)
        castDiscoveryHelper.registerNsdCastService(name, getAndroidId(), getMacAddress())

        // 2. DevicePolicyManager (If app is Device Owner, this can set Global settings directly!)
        if (kioskPolicyHelper.setGlobalSetting("device_name", name)) {
            success = true
        }

        // 3. Settings.Global device_name (Requires WRITE_SECURE_SETTINGS or system privilege)
        var globalSet = false
        try {
            val res = Settings.Global.putString(activity.contentResolver, "device_name", name)
            if (res) {
                Log.i("HotelTV", "Settings.Global device_name set to: $name")
                globalSet = true
                success = true
            }
        } catch (_: Exception) {}

        // Check if device is already effectively named or contains target name
        val currentActual = getActualDeviceName()
        val isAlreadyNamed = currentActual.equals(name, ignoreCase = true) ||
                             currentActual.contains(name, ignoreCase = true)

        val prefs = activity.getSharedPreferences("hotel_tv_device_prefs", Context.MODE_PRIVATE)
        prefs.edit().putString("last_attempted_rename_target", name).apply()

        // Local ADB Silent Background Rename (100% silent, zero settings UI popup)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val adb = DishTvAccessibilityHelper.ensureAdbConnected(activity)
                if (adb != null) {
                    val safeName = name.replace("\"", "\\\"")
                    adb.shell("settings put global device_name \"$safeName\"")
                    adb.shell("settings put secure bluetooth_name \"$safeName\"")
                    adb.shell("settings put system device_name \"$safeName\"")
                    adb.shell("setprop net.hostname \"$safeName\"")
                    try {
                        val pkg = activity.packageName
                        adb.shell("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
                    } catch (_: Exception) {}
                    Log.i("HotelTV", "[ADB Rename] Silently updated TV device name to: $name")
                }
            } catch (e: Exception) {
                Log.w("HotelTV", "[ADB Rename] Local ADB rename failed: ${e.message}")
            }
        }

        // 4. Settings.Secure bluetooth_name
        try {
            Settings.Secure.putString(activity.contentResolver, "bluetooth_name", name)
            Log.i("HotelTV", "Settings.Secure bluetooth_name set to: $name")
            success = true
        } catch (_: Exception) {}

        // 5. Settings.System device_name
        try {
            Settings.System.putString(activity.contentResolver, "device_name", name)
            Log.i("HotelTV", "Settings.System device_name set to: $name")
            success = true
        } catch (_: Exception) {}

        // 6. Shell Commands (Only if rooted / su available, avoiding SecurityException on standard TV OS)
        Thread {
            try {
                val suCheck = kioskPolicyHelper.runShellCommand("which su")
                if (suCheck.contains("su")) {
                    val safeName = name.replace("'", "'\\''")
                    kioskPolicyHelper.runShellCommand("su -c \"settings put global device_name '$safeName'\"")
                    kioskPolicyHelper.runShellCommand("su -c \"settings put secure bluetooth_name '$safeName'\"")
                    kioskPolicyHelper.runShellCommand("su -c \"setprop net.hostname '$safeName'\"")
                }
            } catch (_: Exception) {}
        }.start()

        // 7. Bluetooth device name
        try {
            val bluetoothManager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = bluetoothManager?.adapter
            if (adapter != null) {
                adapter.name = name
                Log.i("HotelTV", "Bluetooth name set to: $name")
                success = true
            }
        } catch (e: Exception) {
            Log.w("HotelTV", "Could not set Bluetooth name: ${e.message}")
        }

        // 8. Wi-Fi Direct (P2P) name — PRIORITY for Miracast / Screen Mirroring discovery
        if (castDiscoveryHelper.setWifiDirectDeviceName(name)) {
            success = true
        }

        return success
    }

    fun getNetworkDetails(): Map<String, String> {
        val resultMap = mutableMapOf<String, String>()
        
        // 1. Primary Method: ConnectivityManager (Works for Wi-Fi AND Ethernet/Emulator)
        try {
            val cm = activity.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val activeNetwork = cm.activeNetwork
                if (activeNetwork != null) {
                    val linkProps = cm.getLinkProperties(activeNetwork)
                    if (linkProps != null) {
                        // Gateway
                        for (route in linkProps.routes) {
                            if (route.isDefaultRoute && route.gateway != null) {
                                resultMap["gateway"] = route.gateway!!.hostAddress ?: ""
                            }
                        }
                        // DNS
                        if (linkProps.dnsServers.isNotEmpty()) {
                            resultMap["dns"] = linkProps.dnsServers.first().hostAddress ?: ""
                        }
                        // Subnet Mask
                        for (linkAddress in linkProps.linkAddresses) {
                            val addr = linkAddress.address
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                val prefix = linkAddress.prefixLength
                                val mask = -1 shl (32 - prefix)
                                val sn = String.format("%d.%d.%d.%d", 
                                    mask ushr 24 and 0xff, 
                                    mask ushr 16 and 0xff, 
                                    mask ushr 8 and 0xff, 
                                    mask and 0xff)
                                resultMap["subnet"] = sn
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 2. Fallback Method: WifiManager (If ConnectivityManager fails)
        if (!resultMap.containsKey("gateway") || resultMap["gateway"].isNullOrBlank()) {
            try {
                val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val dhcpInfo = wifiManager?.dhcpInfo
                if (dhcpInfo != null) {
                    val gw = formatIpAddress(dhcpInfo.gateway)
                    val sn = formatIpAddress(dhcpInfo.netmask)
                    val dn = formatIpAddress(dhcpInfo.dns1)
                    
                    if (gw != "0.0.0.0") resultMap["gateway"] = gw
                    if (sn != "0.0.0.0") resultMap["subnet"] = sn
                    if (dn != "0.0.0.0") resultMap["dns"] = dn
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // 3. Fallback Method: NetworkInterface (Best for Subnet Mask on Ethernet/Emulator)
        if (!resultMap.containsKey("subnet") || resultMap["subnet"].isNullOrBlank()) {
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                for (intf in interfaces) {
                    for (addr in intf.interfaceAddresses) {
                        val ip = addr.address
                        if (!ip.isLoopbackAddress && ip is Inet4Address) {
                            val prefix = addr.networkPrefixLength
                            val mask = -1 shl (32 - prefix)
                            val sn = String.format("%d.%d.%d.%d", 
                                mask ushr 24 and 0xff, 
                                mask ushr 16 and 0xff, 
                                mask ushr 8 and 0xff, 
                                mask and 0xff)
                            resultMap["subnet"] = sn
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        
        return resultMap
    }

    fun formatIpAddress(ip: Int): String {
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            ip and 0xff,
            ip shr 8 and 0xff,
            ip shr 16 and 0xff,
            ip shr 24 and 0xff
        )
    }

    fun prefixLengthToSubnetMask(prefixLength: Int): String {
        if (prefixLength <= 0 || prefixLength > 32) return "255.255.255.0"
        val mask = -0x1 shl (32 - prefixLength)
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            (mask shr 24) and 0xff,
            (mask shr 16) and 0xff,
            (mask shr 8) and 0xff,
            mask and 0xff
        )
    }

    fun intToIp(ipAddress: Int): String {
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            ipAddress and 0xff,
            ipAddress shr 8 and 0xff,
            ipAddress shr 16 and 0xff,
            ipAddress shr 24 and 0xff
        )
    }

    fun getWifiSignalStrength(): Map<String, Any> {
        val resultMap = mutableMapOf<String, Any>()
        try {
            val cm = activity.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val activeNetwork = cm.activeNetwork
                val capabilities = cm.getNetworkCapabilities(activeNetwork)
                if (capabilities != null) {
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        resultMap["connected"] = true
                        resultMap["type"] = "ethernet"
                        resultMap["level"] = 4
                        return resultMap
                    }
                    if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                        var level = 3
                        if (wifiManager != null) {
                            val wifiInfo = wifiManager.connectionInfo
                            if (wifiInfo != null) {
                                val rssi = wifiInfo.rssi
                                level = WifiManager.calculateSignalLevel(rssi, 5)
                            }
                        }
                        resultMap["connected"] = true
                        resultMap["type"] = "wifi"
                        resultMap["level"] = level
                        return resultMap
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        resultMap["connected"] = false
        resultMap["type"] = "none"
        resultMap["level"] = 0
        return resultMap
    }

    fun getInstalledApps(): List<Map<String, Any>> {
        val appsList = mutableListOf<Map<String, Any>>()
        val pm = activity.packageManager
        val addedPackages = mutableSetOf<String>()

        val leanbackIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PackageManager.MATCH_ALL
        } else {
            0
        }
        val leanbackInfos = pm.queryIntentActivities(leanbackIntent, flags)

        val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val launcherInfos = pm.queryIntentActivities(launcherIntent, flags)

        val combinedInfos = (leanbackInfos + launcherInfos)

        for (resolveInfo in combinedInfos) {
            try {
                val packageName = resolveInfo.activityInfo.packageName
                if (packageName == activity.packageName) continue
                if (addedPackages.contains(packageName)) continue
                addedPackages.add(packageName)

                val appName = resolveInfo.loadLabel(pm).toString()
                val iconDrawable = resolveInfo.loadIcon(pm)
                val base64Icon = drawableToBase64(iconDrawable)

                val appInfo = mapOf(
                    "name" to appName,
                    "packageName" to packageName,
                    "icon" to base64Icon
                )
                appsList.add(appInfo)
            } catch (_: Exception) {}
        }
        return appsList
    }

    fun drawableToBase64(drawable: Drawable): String {
        return try {
            val targetSize = 72
            val bmp = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)

            val outputStream = ByteArrayOutputStream()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 75, outputStream)
            } else {
                @Suppress("DEPRECATION")
                bmp.compress(Bitmap.CompressFormat.WEBP, 75, outputStream)
            }
            val byteArray = outputStream.toByteArray()
            bmp.recycle()
            "data:image/webp;base64," + Base64.encodeToString(byteArray, Base64.NO_WRAP)
        } catch (e: Exception) {
            ""
        }
    }

    fun launchApp(packageName: String): Boolean {
        activity.prepareForExternalLaunch()
        val intent = activity.packageManager.getLaunchIntentForPackage(packageName)
        return if (intent != null) {
            // Remove FLAG_ACTIVITY_NEW_TASK so the app launches in OUR task stack.
            // This ensures pressing the BACK button returns to our app, not the TV Home Screen.
            intent.flags = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
            activity.startActivity(intent)
            true
        } else {
            try {
                val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(storeIntent)
                true
            } catch (_: Exception) {
                try {
                    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(webIntent)
                    true
                } catch (_: Exception) {
                    Toast.makeText(activity.applicationContext, "App is not installed on this TV", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
    }

    fun openSettings(): Boolean {
        ExternalLaunchTracker.notifyAuthorizedSettingsLaunch()
        activity.prepareForExternalLaunch()
        val tvSettingIntents = listOf(
            Intent(Settings.ACTION_SETTINGS),
            Intent("com.android.tv.settings.MainSettings"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.MainSettings"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.SettingsActivity"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.SettingsActivity")
        )
        for (intent in tvSettingIntents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.startActivity(intent)
                return true
            } catch (_: Exception) {}
        }
        return false
    }

    fun openAppDetailsSettings(): Boolean {
        activity.prepareForExternalLaunch()
        return try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", activity.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun openHomeSettings(): Boolean {
        activity.prepareForExternalLaunch()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = activity.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
                    activity.startActivityForResult(intent, KioskPolicyHelper.REQUEST_CODE_SET_DEFAULT_HOME)
                    return true
                }
            }

            try {
                val homeSettingsIntent = Intent(Settings.ACTION_HOME_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                if (homeSettingsIntent.resolveActivity(activity.packageManager) != null) {
                    activity.startActivity(homeSettingsIntent)
                    return true
                }
            } catch (_: Exception) {}

            val selectorIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            activity.startActivity(Intent.createChooser(selectorIntent, "Select Home Launcher").apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            })
            true
        } catch (_: Exception) {
            openSettings()
        }
    }

    fun launchIptv(): Boolean {
        try {
            // Placeholder: When user selects IPTV, this is triggered.
            // Currently returns true safely. Can be extended to launch an explicit IPTV player app intent.
            println("IPTV Launched from Native Android")
            return true
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun openWifiSettings(): Boolean {
        ExternalLaunchTracker.notifyAuthorizedSettingsLaunch()
        activity.prepareForExternalLaunch()
        val pm = activity.packageManager
        val intentsToTry = listOf(
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent("android.settings.WIFI_SETTINGS"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.connectivity.NetworkActivity"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.MainSettings"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intentsToTry) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    activity.startActivity(intent)
                    return true
                }
            } catch (_: Exception) {}
        }
        return false
    }

    fun openDeveloperOptions(): Boolean {
        ExternalLaunchTracker.notifyAuthorizedSettingsLaunch()
        activity.prepareForExternalLaunch()
        val pm = activity.packageManager
        val intentsToTry = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent("android.settings.APPLICATION_DEVELOPMENT_SETTINGS"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.development.DevelopmentSettingsActivity"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.development.DevelopmentSettingsActivity"),
            Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings"),
            Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.MainSettings"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intentsToTry) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    activity.startActivity(intent)
                    return true
                }
            } catch (_: Exception) {}
        }
        return try {
            val fallback = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(fallback)
            true
        } catch (_: Exception) {
            openSettings()
        }
    }

    fun isUsbDebuggingEnabled(): Boolean {
        return try {
            Settings.Global.getInt(activity.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    fun autoConfigureSystemViaAdb(): Boolean {
        return try {
            val adb = DishTvAccessibilityHelper.ensureAdbConnected(activity)
            if (adb != null) {
                val pkg = activity.packageName
                // 1. Enable accessibility service for PAX TV
                adb.shell("settings put secure enabled_accessibility_services $pkg/com.paxtv.hospitality.dishtv.TvButtonAccessibilityService")
                adb.shell("settings put secure accessibility_enabled 1")
                // 2. Set default launcher if possible
                try {
                    adb.shell("cmd package set-home-activity $pkg/.MainActivity")
                } catch (_: Exception) {}
                Log.i("SystemSettingsHelper", "Auto-configured accessibility and launcher via local ADB.")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w("SystemSettingsHelper", "autoConfigureSystemViaAdb failed: \${e.message}")
            false
        }
    }

    fun getEmmConfig(): Map<String, String> {
        val configMap = mutableMapOf<String, String>()
        try {
            val myRestrictionsMgr = activity.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager
            val appRestrictions = myRestrictionsMgr.applicationRestrictions
            if (appRestrictions != null) {
                if (appRestrictions.containsKey("license_key")) {
                    configMap["license_key"] = appRestrictions.getString("license_key") ?: ""
                }
                if (appRestrictions.containsKey("room_no")) {
                    configMap["room_no"] = appRestrictions.getString("room_no") ?: ""
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return configMap
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        try {
            val accessibilityEnabled = Settings.Secure.getInt(
                activity.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED, 0
            )
            if (accessibilityEnabled == 1) {
                val services = Settings.Secure.getString(
                    activity.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
                if (services != null) {
                    val myService1 = "${activity.packageName}/com.paxtv.hospitality.dishtv.TvButtonAccessibilityService"
                    val myService2 = "${activity.packageName}/.TvButtonAccessibilityService"
                    val myService3 = "${activity.packageName}/"
                    return services.contains(myService1, ignoreCase = true) ||
                           services.contains(myService2, ignoreCase = true) ||
                           services.contains(myService3, ignoreCase = true)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return false
    }

    fun isTvDevice(): Boolean {
        return try {
            val uiModeManager = activity.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
                return true
            }
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        } catch (_: Exception) {
            false
        }
    }

    fun openAccessibilitySettings(): Boolean {
        activity.prepareForExternalLaunch()
        val pm = activity.packageManager
        val sdkVersion = Build.VERSION.SDK_INT
        val isTv = isTvDevice()

        val intentsToTry = mutableListOf<Intent>()

        // 1. Android TV Main Settings (Proven stable across TV OS 9 to 16+ without OEM trampoline crash)
        if (isTv) {
            intentsToTry.add(Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.MainSettings"))
            intentsToTry.add(Intent().setClassName("com.google.android.tv.settings", "com.google.android.tv.settings.MainSettings"))
            intentsToTry.add(Intent("android.settings.SETTINGS"))
            intentsToTry.add(Intent(Settings.ACTION_SETTINGS))
        }

        // 2. Mobile / Framework Accessibility Intents (Mobile / Tablet devices)
        if (!isTv) {
            intentsToTry.add(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            intentsToTry.add(Intent("android.settings.ACCESSIBILITY_SETTINGS"))
        }

        // 3. Fallback TV OEM Activities
        if (isTv && sdkVersion >= Build.VERSION_CODES.R) {
            intentsToTry.add(Intent("android.settings.ACCESSIBILITY_TV_OEM_LINK").setPackage("com.android.tv.settings"))
            intentsToTry.add(Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.oemlink.AccessibilitySettingsActivity"))
            intentsToTry.add(Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.oemlink.AccessibilityServiceActivity"))
        }

        // 4. General Settings Fallbacks (All SDK versions)
        intentsToTry.add(Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))
        intentsToTry.add(Intent().setClassName("com.android.settings", "com.android.settings.AccessibilitySettings"))
        intentsToTry.add(Intent().setClassName("com.android.settings", "com.android.settings.Settings\$AccessibilitySettingsActivity"))
        intentsToTry.add(Intent().setClassName("com.android.settings", "com.android.settings.Settings"))

        // 5. Package Manager Launch Intent Fallbacks
        val settingsPackages = listOf(
            "com.android.tv.settings",
            "com.google.android.tv.settings",
            "com.android.settings",
            "com.tcl.tv.settings",
            "com.xiaomi.mitv.settings",
            "com.sony.dtv.settings"
        )
        for (pkg in settingsPackages) {
            try {
                val launchIntent = pm.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) {
                    intentsToTry.add(launchIntent)
                }
            } catch (_: Exception) {}
        }

        // Safe execution loop: Try each intent in order of priority
        for (intent in intentsToTry) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    activity.startActivity(intent)
                    Log.i("HotelTV", "Successfully launched settings intent [SDK $sdkVersion, isTv=$isTv]: $intent")
                    return true
                }
            } catch (e: Exception) {
                Log.w("HotelTV", "Failed to launch settings intent: $intent - ${e.message}")
            }
        }

        Log.e("HotelTV", "No valid settings activity could be resolved on this device [SDK $sdkVersion, isTv=$isTv].")
        return false
    }
}
