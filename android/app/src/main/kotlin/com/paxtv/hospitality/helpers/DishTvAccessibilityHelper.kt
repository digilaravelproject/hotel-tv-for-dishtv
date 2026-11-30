package com.paxtv.hospitality.helpers

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.util.concurrent.Executors

/**
 * DishTvAccessibilityHelper
 *
 * Dedicated helper managing Auto-OK, Localhost ADB (127.0.0.1:5555) integration,
 * window-state change detection (~80ms debounce), and automated Live TV tab navigation
 * for Dish TV (`com.nes.hometv.dish`).
 */
object DishTvAccessibilityHelper {

    private const val TAG = "DishTvAutoOk"

    const val DISH_PACKAGE_NAME = "com.nes.hometv.dish"
    const val DISH_MAIN_ACTION = "com.nes.hometv.MAIN_ACTION"
    const val ADB_HOST = "127.0.0.1"
    const val ADB_PORT = 5555
    const val WINDOW_STATE_DELAY_MS = 80L

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var persistentDadb: Dadb? = null

    @Volatile
    var armedFromPax: Boolean = false
        private set

    @Volatile
    var hasSentOkForCurrentSession: Boolean = false
        private set

    /**
     * Arms the Auto-OK service so the very next window-state change to Dish TV
     * triggers the automated OK click.
     */
    fun arm() {
        Log.i(TAG, "Auto-OK armed for next Dish TV session.")
        armedFromPax = true
        hasSentOkForCurrentSession = false
    }

    /**
     * Disarms the Auto-OK service.
     */
    fun disarm() {
        Log.d(TAG, "Auto-OK disarmed.")
        armedFromPax = false
    }

    /**
     * Resets session flags when returning to the PAX launcher.
     */
    fun onReturnedToLauncher() {
        arm()
    }

    /**
     * Pre-warms the localhost ADB connection on a background thread so that
     * when Dish TV window becomes active, connection latency is 0ms.
     */
    fun preWarmAdb(context: Context) {
        executor.execute {
            ensureAdbConnected(context.applicationContext)
        }
    }

    /**
     * Connects or returns an existing persistent Dadb connection to 127.0.0.1:5555
     * using the generated keypair at `context.filesDir/adbkey`.
     */
    @Synchronized
    fun ensureAdbConnected(context: Context): Dadb? {
        try {
            persistentDadb?.let { return it }

            val filesDir = context.filesDir
            val privateKey = File(filesDir, "adbkey")
            val publicKey = File(filesDir, "adbkey.pub")

            if (!privateKey.exists() || !publicKey.exists()) {
                Log.i(TAG, "Generating new ADB keypair under ${filesDir.absolutePath}...")
                AdbKeyPair.generate(privateKey, publicKey)
            }

            val keyPair = AdbKeyPair.read(privateKey, publicKey)
            Log.d(TAG, "Connecting to localhost ADB at $ADB_HOST:$ADB_PORT...")
            val connection = Dadb.create(ADB_HOST, ADB_PORT, keyPair)
            persistentDadb = connection
            Log.i(TAG, "Persistent localhost ADB connected successfully to $ADB_HOST:$ADB_PORT")
            return connection
        } catch (e: Exception) {
            persistentDadb = null
            Log.w(TAG, "ADB connect error (will use shell fallback if needed): ${e.message}")
            return null
        }
    }

    /**
     * Handles window-state change accessibility events to detect when Dish TV is focused,
     * arms/disarms, executes tab navigation if needed, and fires keycode 23 after 80ms.
     */
    fun handleWindowStateChange(
        context: Context,
        event: AccessibilityEvent?,
        rootNode: AccessibilityNodeInfo?
    ) {
        val currentPackage = event?.packageName?.toString() ?: return

        // 1. If currently in our launcher or PAX TV app, ensure armed
        if (isLauncherPackage(context, currentPackage)) {
            onReturnedToLauncher()
            return
        }

        // 2. Dish TV window-state change detection
        if (currentPackage == DISH_PACKAGE_NAME &&
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            // Check if Live TV tab navigation is needed (e.g. user pressed another tab or on launch)
            autoNavigateToLiveTab(rootNode)

            if (armedFromPax && !hasSentOkForCurrentSession) {
                hasSentOkForCurrentSession = true
                armedFromPax = false

                Log.i(TAG, "Dish TV window state changed. Scheduling fast OK (keycode 23) in ${WINDOW_STATE_DELAY_MS}ms...")
                handler.postDelayed({
                    sendKeycode23Fast(context.applicationContext)
                }, WINDOW_STATE_DELAY_MS)
            }
        }
    }

    /**
     * Automatically navigates to the 'Live' tab if the user is on 'Home', 'Search', 'Guide', or 'Apps',
     * or clicks the 'Live' / 'Watch live' tab button.
     * Matches Dish TV Smart+ top navigation header: [Search, Home, Live, Guide, Apps]
     */
    fun autoNavigateToLiveTab(rootNode: AccessibilityNodeInfo?): Boolean {
        if (rootNode == null) return false
        val pkg = rootNode.packageName?.toString() ?: ""
        if (pkg != DISH_PACKAGE_NAME) return false

        try {
            // Priority 1: Direct click on exact "Live" tab in the top navigation bar
            val liveNodes = rootNode.findAccessibilityNodeInfosByText("Live")
            for (node in liveNodes) {
                val text = node.text?.toString()?.trim() ?: ""
                val contentDesc = node.contentDescription?.toString()?.trim() ?: ""
                val matchesLive = text.equals("Live", ignoreCase = true) ||
                                  contentDesc.equals("Live", ignoreCase = true) ||
                                  text.equals("Live TV", ignoreCase = true)

                if (matchesLive) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    // Check top header region where Search, Home, Live, Guide, Apps reside (Y: 0..380)
                    if (rect.top in 0..380) {
                        if (!node.isSelected && !node.isFocused) {
                            Log.i(TAG, "Found 'Live' tab (bounds: $rect). Navigating/selecting 'Live'...")
                            var clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            if (!clicked) {
                                clicked = node.performAction(AccessibilityNodeInfo.ACTION_SELECT)
                            }
                            if (!clicked && node.parent != null) {
                                clicked = node.parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            }
                            if (clicked) return true
                        } else {
                            Log.d(TAG, "'Live' tab is already selected/focused.")
                            return true
                        }
                    }
                }
            }

            // Priority 2: If currently on "Home" (as seen in Dish TV Smart+ header),
            // move right to "Live" tab
            val homeNodes = rootNode.findAccessibilityNodeInfosByText("Home")
            for (node in homeNodes) {
                val text = node.text?.toString()?.trim() ?: ""
                if (text.equals("Home", ignoreCase = true)) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (rect.top in 0..380 && (node.isSelected || node.isFocused)) {
                        Log.i(TAG, "Currently on 'Home' tab. Moving right to 'Live' tab via DPAD_RIGHT...")
                        sendKeycodeFast("cmd input keyevent 22") // 22 = DPAD_RIGHT (from Home -> Live)
                        return true
                    }
                }
            }

            // Priority 3: Fallback check for "Watch live" button or banner if present
            val watchLiveNodes = rootNode.findAccessibilityNodeInfosByText("Watch live")
            for (node in watchLiveNodes) {
                if (node.isClickable) {
                    Log.i(TAG, "Clicking 'Watch live' action button...")
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error in autoNavigateToLiveTab: ${e.message}")
        }
        return false
    }

    /**
     * Executes arbitrary ADB command or fallback shell asynchronously.
     */
    fun sendKeycodeFast(command: String) {
        executor.execute {
            try {
                val adb = persistentDadb
                if (adb != null) {
                    adb.shell(command)
                } else {
                    val cleanCmd = command.removePrefix("cmd ")
                    Runtime.getRuntime().exec(cleanCmd.split(" ").toTypedArray())
                }
            } catch (e: Exception) {
                Log.w(TAG, "sendKeycodeFast failed for '$command': ${e.message}")
            }
        }
    }

    /**
     * Executes `cmd input keyevent 23` (DPAD_CENTER / OK) with fallback `input keyevent 23`
     * over localhost ADB socket. If ADB socket is unavailable, falls back to direct process execution.
     */
    fun sendKeycode23Fast(context: Context) {
        executor.execute {
            var success = false
            // 1. Attempt via Local ADB connection (UID 2000 shell privileges)
            try {
                val adb = ensureAdbConnected(context)
                if (adb != null) {
                    val res = adb.shell("cmd input keyevent 23")
                    if (res.allOutput.contains("Unknown command", ignoreCase = true) ||
                        res.allOutput.contains("Can't find service", ignoreCase = true)
                    ) {
                        adb.shell("input keyevent 23")
                    }
                    Log.i(TAG, "OK (keycode 23) sent successfully via local ADB socket.")
                    success = true
                }
            } catch (e: Exception) {
                persistentDadb = null
                Log.w(TAG, "Local ADB send error, retrying: ${e.message}")
                try {
                    val retryAdb = ensureAdbConnected(context)
                    retryAdb?.shell("input keyevent 23")
                    Log.i(TAG, "OK (keycode 23) sent on ADB retry.")
                    success = true
                } catch (retryEx: Exception) {
                    Log.e(TAG, "ADB retry failed: ${retryEx.message}")
                }
            }

            // 2. Fallback: Direct Runtime process execution
            if (!success) {
                try {
                    Log.d(TAG, "Executing fallback shell process for keyevent 23...")
                    val p1 = Runtime.getRuntime().exec(arrayOf("cmd", "input", "keyevent", "23"))
                    p1.waitFor()
                    if (p1.exitValue() != 0) {
                        val p2 = Runtime.getRuntime().exec(arrayOf("input", "keyevent", "23"))
                        p2.waitFor()
                    }
                    Log.i(TAG, "OK (keycode 23) sent via Runtime process execution.")
                } catch (e: Exception) {
                    Log.e(TAG, "Runtime exec fallback failed: ${e.message}")
                }
            }
        }
    }

    /**
     * Launches the Dish TV application using the preferred native MAIN_ACTION intent,
     * falling back to standard launch intent if needed, while auto-arming the Auto-OK service.
     */
    fun launchDishTv(context: Context): Boolean {
        arm()
        return try {
            val intent = Intent(DISH_MAIN_ACTION).apply {
                setPackage(DISH_PACKAGE_NAME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                Log.i(TAG, "Launched Dish TV via $DISH_MAIN_ACTION")
                true
            } else {
                val fallbackIntent = context.packageManager.getLaunchIntentForPackage(DISH_PACKAGE_NAME)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
                if (fallbackIntent != null) {
                    context.startActivity(fallbackIntent)
                    Log.i(TAG, "Launched Dish TV via fallback launch intent")
                    true
                } else {
                    Log.w(TAG, "Dish TV package $DISH_PACKAGE_NAME not installed on this device.")
                    false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch Dish TV: ${e.message}")
            false
        }
    }

    /**
     * Cleans up background threads and open socket connections.
     */
    fun cleanup() {
        handler.removeCallbacksAndMessages(null)
        try {
            persistentDadb?.close()
        } catch (_: Exception) {}
        persistentDadb = null
    }

    private fun isLauncherPackage(context: Context, pkgName: String?): Boolean {
        if (pkgName.isNullOrBlank()) return false
        val myPkg = context.packageName
        return pkgName == myPkg ||
               pkgName == "com.paxtv.hospitality" ||
               pkgName == "com.paxtv.hospitality.dishtv"
    }
}
