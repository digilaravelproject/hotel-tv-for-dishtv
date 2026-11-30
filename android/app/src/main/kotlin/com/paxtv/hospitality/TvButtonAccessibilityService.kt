package com.paxtv.hospitality

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.paxtv.hospitality.helpers.DishTvAccessibilityHelper

class TvButtonAccessibilityService : AccessibilityService() {

    private var lastRelaunchTime: Long = 0
    private val TAG = "TvAccessibilityService"

    companion object {
        @Volatile
        var currentForegroundPackage: String? = null
        @Volatile
        var serviceInstance: TvButtonAccessibilityService? = null
    }

    // Common Android TV system launcher package names
    private val knownLauncherPackages = setOf(
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.android.tv.launcher",
        "com.android.launcher",
        "com.android.launcher3",
        "com.google.android.katniss",
        "com.google.android.apps.mediashell",
        "com.google.android.backdrop",
        "com.smartdevice.livetv",
        "com.amazon.tv.launcher",
        "com.cyanogenmod.trebuchet",
        "com.mstar.tv.tvplayer.ui",
        "com.mediatek.wwtv.tvcenter"
    )

    // Settings packages that must NEVER be misidentified as a Launcher
    private val ignoredSettingsPackages = setOf(
        "com.android.tv.settings",
        "com.google.android.tv.settings",
        "com.android.settings",
        "com.tcl.tv.settings",
        "com.xiaomi.mitv.settings",
        "com.sony.dtv.settings"
    )

    private fun isSettingsPackage(pkgName: String?): Boolean {
        if (pkgName.isNullOrBlank()) return false
        val p = pkgName.lowercase()
        return ignoredSettingsPackages.contains(p) ||
               p.endsWith(".settings") ||
               p.contains(".settings.")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInstance = this
        Log.i(TAG, "TvButtonAccessibilityService connected and ready")
        DishTvAccessibilityHelper.preWarmAdb(applicationContext)
    }

    override fun onDestroy() {
        serviceInstance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            currentForegroundPackage = pkg
        }

        // 0. Auto-OK & Live TV tab navigation for Dish TV (Never treat as launcher or settings)
        if (pkg == DishTvAccessibilityHelper.DISH_PACKAGE_NAME || pkg == "com.nes.hometv.dish") {
            DishTvAccessibilityHelper.handleWindowStateChange(applicationContext, event, rootInActiveWindow)
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val packageName = pkg ?: return

            // 0. Block Google Assistant Voice Search (Katniss) popup immediately!
            if (packageName.contains("katniss") || packageName.contains("assistant")) {
                Log.w(TAG, "[Voice Block] Google Assistant/Katniss opened ($packageName). Dismissing immediately!")
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }

            // If the package is our own app, track return
            if (packageName == applicationContext.packageName) {
                ExternalLaunchTracker.onReturnedToApp()
                return
            }

            // 1. Authorized external activity check:
            // If user or app intentionally opened an external activity (Settings, Wi-Fi, Cast, HDMI), do NOT auto-relaunch
            if (ExternalLaunchTracker.isAuthorizedSettingsOpen || ExternalLaunchTracker.isRecentlyLaunchedExternal()) {
                Log.d(TAG, "Ignoring window change ($packageName) because external activity was authorized by Hotel TV app.")
                return
            }

            // 2. Unauthorized Settings backdoor check (e.g. Google Assistant voice command "Open Settings"):
            // If a settings window opens but ExternalLaunchTracker is NOT active, dismiss it immediately!
            if (isSettingsPackage(packageName)) {
                Log.w(TAG, "[Backdoor Block] Unauthorized Settings opened ($packageName) via Google Assistant/voice. Dismissing and returning to Hotel TV!")
                bringAppToFront()
                return
            }

            // 3. Check if the foreground window belongs to a system Home Launcher
            if (isSystemLauncherPackage(packageName)) {
                val currentTime = SystemClock.elapsedRealtime()
                // Debounce re-launch to avoid loops (minimum 800ms between auto-relaunches)
                if (currentTime - lastRelaunchTime > 800) {
                    lastRelaunchTime = currentTime
                    Log.i(TAG, "Detected System Default Launcher ($packageName) in foreground. Relaunching Hotel TV App...")
                    bringAppToFront()
                }
            }
        }
    }

    private fun isSystemLauncherPackage(pkgName: String): Boolean {
        // Never treat Dish TV as a launcher to replace
        if (pkgName == DishTvAccessibilityHelper.DISH_PACKAGE_NAME || pkgName == "com.nes.hometv.dish") {
            return false
        }

        // Never treat settings as launcher
        if (ignoredSettingsPackages.contains(pkgName)) {
            return false
        }

        if (knownLauncherPackages.contains(pkgName)) {
            return true
        }
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
            }
            val resolveInfos = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            for (info in resolveInfos) {
                val launcherPkg = info.activityInfo.packageName
                if (launcherPkg != applicationContext.packageName && !ignoredSettingsPackages.contains(launcherPkg) && launcherPkg == pkgName) {
                    return true
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking launcher package: ${e.message}")
        }
        return false
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun getActivePackage(): String? {
        try {
            val rootPkg = rootInActiveWindow?.packageName?.toString()
            if (!rootPkg.isNullOrBlank()) return rootPkg
        } catch (_: Exception) {}

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            try {
                for (window in windows) {
                    if (window.isFocused || window.isActive) {
                        val p = window.root?.packageName?.toString()
                        if (!p.isNullOrBlank()) return p
                    }
                }
            } catch (_: Exception) {}
        }

        val current = currentForegroundPackage
        if (!current.isNullOrBlank()) return current

        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val running = am?.runningAppProcesses
            val top = running?.firstOrNull { it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND }
            if (top != null && !top.processName.isNullOrBlank()) {
                return top.processName
            }
        } catch (_: Exception) {}

        return null
    }

    private fun isYouTubeOrCastPackage(pkgName: String?): Boolean {
        if (pkgName.isNullOrBlank()) return false
        val pkg = pkgName.lowercase()
        return pkg.contains("youtube") ||
               pkg.contains("mediashell") ||
               pkg.contains("chromecast") ||
               pkg.contains("smarttube") ||
               pkg.contains("airscreen") ||
               pkg.contains("airplay") ||
               pkg.contains("miracast") ||
               pkg.contains("screencast") ||
               pkg.contains("wfd")
    }

    private fun closeYouTubeAndBringAppToFront(pkg: String?) {
        try {
            // 1. Dispatch media pause & stop keys so audio immediately halts
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
            audioManager?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP))
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping media playback: ${e.message}")
        }

        // 2. Perform system GLOBAL_ACTION_HOME so Android OS closes YouTube and takes it off the screen!
        try {
            performGlobalAction(GLOBAL_ACTION_HOME)
        } catch (e: Exception) {
            Log.w(TAG, "Error performing global action home: ${e.message}")
        }

        // 3. Immediately bring Hotel TV App to front
        bringAppToFront()

        // 4. Reset foreground tracking
        currentForegroundPackage = null

        // 5. Multi-stage delayed cleanup:
        // Once OS moves YouTube to background, kill its background processes and re-assert Hotel TV app in front
        mainHandler.postDelayed({
            try {
                val actMan = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                if (!pkg.isNullOrBlank()) {
                    actMan?.killBackgroundProcesses(pkg)
                }
                actMan?.killBackgroundProcesses("com.google.android.youtube.tv")
                actMan?.killBackgroundProcesses("com.google.android.apps.youtube.tv")
                actMan?.killBackgroundProcesses("com.google.android.apps.mediashell")
                actMan?.killBackgroundProcesses("com.google.android.youtube")
            } catch (e: Exception) {
                Log.w(TAG, "Error in delayed killBackgroundProcesses: ${e.message}")
            }
            bringAppToFront()
        }, 150)

        mainHandler.postDelayed({
            bringAppToFront()
        }, 350)
    }

    private fun bringAppToFront() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to bring MainActivity to front: ${e.message}")
        }
    }

    override fun onInterrupt() {
        // Handle interrupt
    }

    private fun isDemoMode(): Boolean {
        return try {
            val prefs = getSharedPreferences("FlutterSharedPreferences", Context.MODE_PRIVATE)
            prefs.getBoolean("flutter.is_demo_mode", false)
        } catch (e: Exception) {
            false
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false

        val keyCode = event.keyCode
        val activePkg = getActivePackage()

        // Allow full normal TV remote functionality (Guide, Channels, Colors, Numbers, etc.) inside Dish TV.
        // Intercept only HOME or TV button to return guest back to Hotel TV App.
        if (activePkg == DishTvAccessibilityHelper.DISH_PACKAGE_NAME || activePkg == "com.nes.hometv.dish") {
            if (keyCode == KeyEvent.KEYCODE_HOME || keyCode == KeyEvent.KEYCODE_TV) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    bringAppToFront()
                }
                return true
            }
            return super.onKeyEvent(event)
        }

        // 1. Settings button -> open in-app Hotel TV settings (password prompt)
        if (keyCode == KeyEvent.KEYCODE_SETTINGS || keyCode == 176) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (activePkg != applicationContext.packageName) {
                    bringAppToFront()
                }
                MainActivity.dispatchRemoteShortcut("settings")
            }
            return true
        }

        // 2. TV Guide / Channels button -> launch Live TV / Dish TV
        if (keyCode == KeyEvent.KEYCODE_GUIDE || keyCode == 172) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (activePkg != applicationContext.packageName) {
                    bringAppToFront()
                }
                MainActivity.dispatchRemoteShortcut("guide")
            }
            return true
        }

        // 3. All Apps / App Switcher button -> open in-app Applications screen
        if (keyCode == KeyEvent.KEYCODE_ALL_APPS || keyCode == 284 ||
            keyCode == KeyEvent.KEYCODE_APP_SWITCH || keyCode == 187) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (activePkg != applicationContext.packageName) {
                    bringAppToFront()
                }
                MainActivity.dispatchRemoteShortcut("apps")
            }
            return true
        }

        // 4. BACK button handling when in YouTube or Cast receiver
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (isYouTubeOrCastPackage(activePkg)) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    Log.i(TAG, "Back pressed while in YouTube/Cast ($activePkg). Closing YouTube and returning to Hotel TV...")
                    closeYouTubeAndBringAppToFront(activePkg)
                }
                return true
            }
        }

        // 5. HOME or TV button handling
        if (keyCode == KeyEvent.KEYCODE_HOME || keyCode == KeyEvent.KEYCODE_TV) {
            if (isYouTubeOrCastPackage(activePkg)) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    Log.i(TAG, "Home pressed while in YouTube/Cast ($activePkg). Closing YouTube and returning to Hotel TV...")
                    closeYouTubeAndBringAppToFront(activePkg)
                    MainActivity.dispatchRemoteShortcut("home")
                }
                return true
            }

            if (event.action == KeyEvent.ACTION_DOWN) {
                if (activePkg != applicationContext.packageName) {
                    bringAppToFront()
                }
                MainActivity.dispatchRemoteShortcut("home")
            }
            return true
        }

        // 6. Block unwanted system/launcher keys immediately
        val isBlockedKey = when (keyCode) {
            KeyEvent.KEYCODE_TV_INPUT, 178,   // Source / Input
            KeyEvent.KEYCODE_VOICE_ASSIST, 231, // Google Assistant / Mic Key
            KeyEvent.KEYCODE_ASSIST, 219,       // Assistant Key
            KeyEvent.KEYCODE_SEARCH, 84,        // Search Key
            130, 286, 650,                      // Microphone / Search / Voice triggers
            183, 184, 185, 186,               // Colored keys (Red, Green, Yellow, Blue)
            5103, 5104, 5113, 5115, 5116, 5117, 5118, 5119, 5120, 5121, 5122, 5123, 5124, 5125, 5126, 5128, 5129, 5130, 5131 -> true
            else -> false
        }
        if (isBlockedKey) {
            Log.d(TAG, "[0ms Drop] Blocked key consumed at OS level: keyCode=$keyCode")
            return true
        }

        return super.onKeyEvent(event)
    }
}

