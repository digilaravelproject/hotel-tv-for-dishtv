package com.paxtv.hospitality.dishtv

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import com.paxtv.hospitality.dishtv.helpers.CastDiscoveryHelper
import com.paxtv.hospitality.dishtv.helpers.DishTvAccessibilityHelper
import com.paxtv.hospitality.dishtv.helpers.HdmiInputHelper
import com.paxtv.hospitality.dishtv.helpers.KioskPolicyHelper
import com.paxtv.hospitality.dishtv.helpers.SystemSettingsHelper
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FlutterActivity() {
    private val DEVICE_INFO_CHANNEL = "com.paxtv.hospitality/device_info"
    private var pendingPromoResult: MethodChannel.Result? = null

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9051) {
            pendingPromoResult?.success(resultCode == RESULT_OK)
            pendingPromoResult = null
        }
    }

    private val TV_CONTROL_CHANNEL = "com.paxtv.hospitality/tv_control"
    private val EMM_CONFIG_CHANNEL = "com.paxtv.hospitality/emm_config"
    private val ACCESSIBILITY_CHANNEL = "com.paxtv.hospitality/accessibility"

    val hdmiHelper by lazy { HdmiInputHelper(this) }
    val castHelper by lazy { CastDiscoveryHelper(this) }
    val kioskHelper by lazy { KioskPolicyHelper(this) }
    val settingsHelper by lazy { SystemSettingsHelper(this) }

    private var isDemoModeInMemory: Boolean? = null

    companion object {
        const val REQUEST_CODE_SET_DEFAULT_HOME = 1001
        @Volatile
        var instance: MainActivity? = null
        @Volatile
        var pendingShortcut: String? = null

        fun dispatchRemoteShortcut(type: String) {
            val act = instance
            if (act != null) {
                act.runOnUiThread {
                    try {
                        act.flutterEngine?.dartExecutor?.let { executor ->
                            MethodChannel(executor.binaryMessenger, "com.paxtv.hospitality/back_navigation")
                                .invokeMethod("onRemoteShortcut", type)
                        }
                    } catch (e: Exception) {
                        Log.w("MainActivity", "Failed to dispatch remote shortcut \$type: \${e.message}")
                    }
                }
            } else {
                pendingShortcut = type
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        kioskHelper.setupDeviceOwnerLock()
        ensureStoragePermissionViaDadb()
    }

    private fun ensureStoragePermissionViaDadb() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            !android.os.Environment.isExternalStorageManager()
        ) {
            Thread {
                try {
                    val adb = DishTvAccessibilityHelper.ensureAdbConnected(applicationContext)
                    adb?.shell("appops set $packageName MANAGE_EXTERNAL_STORAGE allow")
                } catch (_: Throwable) {}
            }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        ExternalLaunchTracker.onReturnedToApp()
        val shortcut = pendingShortcut
        if (shortcut != null) {
            pendingShortcut = null
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                dispatchRemoteShortcut(shortcut)
            }, 300L)
        }
        try {
            if (!isDemoMode() && !ExternalLaunchTracker.isRecentlyLaunchedExternal()) {
                val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? android.app.admin.DevicePolicyManager
                if (dpm?.isDeviceOwnerApp(packageName) == true) {
                    startLockTask()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Mute & pause background audio from YouTube or external cast apps
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .build()
                audioManager?.requestAudioFocus(focusRequest)
            } else {
                @Suppress("DEPRECATION")
                audioManager?.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        } catch (_: Exception) {}

        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.killBackgroundProcesses("com.google.android.youtube.tv")
            am?.killBackgroundProcesses("com.google.android.apps.youtube.tv")
            am?.killBackgroundProcesses("com.google.android.apps.mediashell")
            am?.killBackgroundProcesses("com.google.android.youtube")
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
        hdmiHelper.unregisterTvInputCallback()
        castHelper.unregisterNsdServices()
    }

    fun prepareForExternalLaunch(timeoutMs: Long = 8000L) {
        ExternalLaunchTracker.notifyExternalLaunch(timeoutMs)
        try {
            stopLockTask()
        } catch (_: Exception) {}
    }

    private fun isDemoMode(): Boolean {
        if (isDemoModeInMemory != null) return isDemoModeInMemory == true
        return try {
            val prefs = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
            prefs.getBoolean("flutter.is_demo_mode", false)
        } catch (e: Exception) {
            false
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        hdmiHelper.setupTvInputCallback(flutterEngine)

        // EMM Config Channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, EMM_CONFIG_CHANNEL).setMethodCallHandler { call, result ->
            if (call.method == "getEmmConfig") {
                result.success(settingsHelper.getEmmConfig())
            } else {
                result.notImplemented()
            }
        }

        // Accessibility Channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, ACCESSIBILITY_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "isAccessibilityEnabled" -> {
                    result.success(settingsHelper.isAccessibilityServiceEnabled())
                }
                "openAccessibilitySettings" -> {
                    result.success(settingsHelper.openAccessibilitySettings())
                }
                "requestDefaultLauncher" -> {
                    kioskHelper.requestDefaultLauncherRole()
                    result.success(kioskHelper.isAlreadyDefaultLauncher())
                }
                "isDefaultLauncher" -> {
                    result.success(kioskHelper.isAlreadyDefaultLauncher())
                }
                else -> {
                    result.notImplemented()
                }
            }
        }

        // Device Info Channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, DEVICE_INFO_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getMacAddress" -> result.success(settingsHelper.getMacAddress())
                "getAndroidId" -> result.success(settingsHelper.getAndroidId())
                "getSerialNumber" -> result.success(settingsHelper.getSerialNumber())
                "getNetworkDetails" -> result.success(settingsHelper.getNetworkDetails())
                "getTvInputs" -> result.success(hdmiHelper.getTvInputs())
                "setDeviceName" -> {
                    val name = call.argument<String>("name") ?: ""
                    result.success(settingsHelper.setDeviceDisplayName(name, castHelper, kioskHelper))
                }
                "getActualDeviceName" -> result.success(settingsHelper.getActualDeviceName())
                "launchPromoChannels" -> {
                    val rawChannels = call.argument<List<Any>>("channels") ?: emptyList()
                    val jsonArray = org.json.JSONArray()
                    rawChannels.forEachIndexed { idx, item ->
                        when (item) {
                            is Map<*, *> -> {
                                val obj = org.json.JSONObject()
                                obj.put("channelNo", item["channelNo"]?.toString() ?: "${idx + 1}")
                                obj.put("title", item["title"]?.toString() ?: "")
                                obj.put("description", item["description"]?.toString() ?: "")
                                obj.put("url", item["url"]?.toString() ?: "")
                                obj.put("localFallback", item["localFallback"]?.toString() ?: "")
                                jsonArray.put(obj)
                            }
                            is String -> {
                                val obj = org.json.JSONObject()
                                obj.put("channelNo", "${idx + 1}")
                                obj.put("title", "")
                                obj.put("description", "")
                                obj.put("url", item)
                                obj.put("localFallback", "")
                                jsonArray.put(obj)
                            }
                        }
                    }
                    val propertyName = call.argument<String>("propertyName") ?: ""
                    val logoUrl = call.argument<String>("logoUrl") ?: ""
                    val bannerDisplaySeconds = call.argument<Number>("bannerDisplaySeconds")?.toInt() ?: 5
                    pendingPromoResult = result
                    val intent = Intent(this, PromoExoPlayerActivity::class.java)
                    intent.putExtra("channelsJson", jsonArray.toString())
                    intent.putExtra("propertyName", propertyName)
                    intent.putExtra("logoUrl", logoUrl)
                    intent.putExtra("bannerDisplaySeconds", if (bannerDisplaySeconds > 0) bannerDisplaySeconds else 5)
                    startActivityForResult(intent, 9051)
                }
                "isDeviceOwner" -> {
                    val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? android.app.admin.DevicePolicyManager
                    result.success(dpm?.isDeviceOwnerApp(packageName) == true)
                }
                else -> result.notImplemented()
            }
        }

        // TV Control Channel
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, TV_CONTROL_CHANNEL).setMethodCallHandler { call, result ->
            when (call.method) {
                "getInstalledApps" -> {
                    CoroutineScope(Dispatchers.IO).launch {
                        val apps = settingsHelper.getInstalledApps()
                        withContext(Dispatchers.Main) {
                            result.success(apps)
                        }
                    }
                }
                "launchApp" -> {
                    val packageName = call.argument<String>("package") ?: call.argument<String>("packageName")
                    if (packageName != null) {
                        result.success(settingsHelper.launchApp(packageName))
                    } else {
                        result.error("ERROR", "Package name is null", null)
                    }
                }
                "openSettings" -> result.success(settingsHelper.openSettings())
                "openAppDetailsSettings" -> result.success(settingsHelper.openAppDetailsSettings())
                "openHomeSettings" -> result.success(settingsHelper.openHomeSettings())
                "openWifiSettings" -> result.success(settingsHelper.openWifiSettings())
                "openDeveloperOptions" -> result.success(settingsHelper.openDeveloperOptions())
                "isUsbDebuggingEnabled" -> result.success(settingsHelper.isUsbDebuggingEnabled())
                "autoConfigureSystemViaAdb" -> {
                    CoroutineScope(Dispatchers.IO).launch {
                        val res = settingsHelper.autoConfigureSystemViaAdb()
                        withContext(Dispatchers.Main) {
                            result.success(res)
                        }
                    }
                }
                "getWifiSignalStrength" -> result.success(settingsHelper.getWifiSignalStrength())
                "launchCast" -> result.success(castHelper.launchCast())
                "launchHdmi" -> {
                    val model = call.argument<String>("model")
                    if (model != null) {
                        result.success(hdmiHelper.launchHdmi(model))
                    } else {
                        result.error("ERROR", "Model is null", null)
                    }
                }
                "getHdmiModels" -> result.success(hdmiHelper.getHdmiModels())
                "getLiveTvInputs" -> result.success(hdmiHelper.getHdmiModels())
                "launchIptv" -> {
                    prepareForExternalLaunch(30000L)
                    if (DishTvAccessibilityHelper.isDishTvInstalled(this)) {
                        result.success(DishTvAccessibilityHelper.launchDishTv(this))
                    } else {
                        result.success(true)
                    }
                }
                "clearConfig" -> result.success(true)
                "exitToTvHome" -> {
                    prepareForExternalLaunch()
                    try {
                        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        startActivity(homeIntent)
                    } catch (_: Exception) {
                        moveTaskToBack(true)
                    }
                    result.success(true)
                }
                "setDemoMode" -> {
                    val enabled = call.argument<Boolean>("enabled") ?: false
                    isDemoModeInMemory = enabled
                    result.success(true)
                }
                "isMediaOrCastActive" -> {
                    result.success(isMediaOrCastActive())
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun isMediaOrCastActive(): Boolean {
        var isActive = false
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager?.isMusicActive == true) {
                isActive = true
            }
        } catch (_: Exception) {}
        try {
            val fgPkg = TvButtonAccessibilityService.currentForegroundPackage?.lowercase() ?: ""
            if (fgPkg.contains("cast") || fgPkg.contains("mediashell") || 
                fgPkg.contains("miracast") || fgPkg.contains("youtube") || 
                fgPkg.contains("airscreen") || fgPkg.contains("screencast") || 
                fgPkg.contains("airplay")) {
                isActive = true
            }
        } catch (_: Exception) {}
        return isActive
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode

        // 1. Settings button (176, 312, KEYCODE_SETTINGS) -> open in-app Hotel TV settings (password prompt)
        if (keyCode == KeyEvent.KEYCODE_SETTINGS || keyCode == 176 || keyCode == 312) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                dispatchRemoteShortcut("settings")
            }
            return true
        }

        // 2. TV Guide / Channels button -> launch Live TV / Dish TV directly
        if (keyCode == KeyEvent.KEYCODE_GUIDE || keyCode == 172) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                DishTvAccessibilityHelper.launchDishTv(this)
            }
            return true
        }

        // 3. All Apps / App Switcher button -> open in-app Applications screen
        if (keyCode == KeyEvent.KEYCODE_ALL_APPS || keyCode == 284 ||
            keyCode == KeyEvent.KEYCODE_APP_SWITCH || keyCode == 187 ||
            keyCode == 5103) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                dispatchRemoteShortcut("apps")
            }
            return true
        }

        // 4. HOME / TV button -> return to Hotel TV Home screen from anywhere
        if (keyCode == KeyEvent.KEYCODE_HOME || keyCode == KeyEvent.KEYCODE_TV) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                dispatchRemoteShortcut("home")
            }
            return true
        }

        // 5. Consume unwanted system/launcher keys immediately
        val isBlockedKey = when (keyCode) {
            KeyEvent.KEYCODE_TV_INPUT, 178,   // Source / Input
            183, 184, 185, 186,               // Colored keys (Red, Green, Yellow, Blue)
            5104, 5113, 5115, 5116, 5117, 5118, 5119, 5120, 5121, 5122, 5123, 5124, 5125, 5126, 5128, 5129, 5130, 5131 -> true
            else -> false
        }
        if (isBlockedKey) {
            return true
        }

        // BACK button: send to JS WebView bridge
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                flutterEngine?.dartExecutor?.let { executor ->
                    MethodChannel(executor.binaryMessenger, "com.paxtv.hospitality/back_navigation")
                        .invokeMethod("onBackPressed", null)
                }
            }
            return true
        }

        // MENU button: forward to JS for custom menu handling
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                flutterEngine?.dartExecutor?.let { executor ->
                    MethodChannel(executor.binaryMessenger, "com.paxtv.hospitality/back_navigation")
                        .invokeMethod("onMenuPressed", null)
                }
            }
            return true
        }

        // DPAD, ENTER, NUMBER keys: pass to Flutter/WebView
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)
        ) {
            return window.superDispatchKeyEvent(event)
        }

        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Do nothing - back is handled via JS bridge in dispatchKeyEvent
    }
}
