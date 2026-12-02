package com.paxtv.hospitality.dishtv.helpers

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.paxtv.hospitality.dishtv.ExternalLaunchTracker
import com.paxtv.hospitality.dishtv.TvButtonAccessibilityService
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.util.concurrent.Executors

/**
 * DishTvAccessibilityHelper
 *
 * Dedicated helper managing Auto-OK, Localhost ADB (127.0.0.1:5555) integration,
 * dynamic navbar inspection, and smart Live TV navigation for Dish TV (`com.nes.hometv.dish`).
 */
object DishTvAccessibilityHelper {

    private const val TAG = "DishTvAutoOk"

    const val DISH_PACKAGE_NAME = "com.nes.hometv.dish"
    const val DISH_MAIN_ACTION = "com.nes.hometv.MAIN_ACTION"
    const val ADB_HOST = "127.0.0.1"
    const val ADB_PORT = 5555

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

    @Volatile
    private var isInspecting: Boolean = false

    /**
     * Checks if Dish TV package is installed on this device.
     */
    fun isDishTvInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(DISH_PACKAGE_NAME, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Arms the Auto-OK service so the very next window-state change to Dish TV
     * triggers the automated OK click.
     */
    fun arm() {
        Log.i(TAG, "Auto-OK armed for next Dish TV session.")
        armedFromPax = true
        hasSentOkForCurrentSession = false
        isInspecting = false
    }

    /**
     * Disarms the Auto-OK service.
     */
    fun disarm() {
        Log.d(TAG, "Auto-OK disarmed.")
        armedFromPax = false
        isInspecting = false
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
     * Handles accessibility window state and content changes to inspect Dish TV
     * and trigger smart hybrid Live tab navigation.
     */
    fun handleWindowStateChange(
        context: Context,
        event: AccessibilityEvent?,
        rootNode: AccessibilityNodeInfo?
    ) {
        val currentPackage = event?.packageName?.toString() ?: return

        // 1. If currently in our launcher or PAX TV app, re-arm
        if (isLauncherPackage(context, currentPackage)) {
            onReturnedToLauncher()
            return
        }

        // 2. Dish TV window active
        if (currentPackage == DISH_PACKAGE_NAME) {
            if (armedFromPax && !hasSentOkForCurrentSession && !isInspecting) {
                startSmartInspectionLoop(context.applicationContext, rootNode)
            }
        }
    }

    /**
     * Smart inspection loop that retries across UI inflate phases (100ms, 300ms, 600ms, 950ms, 1400ms, 2000ms).
     */
    private fun startSmartInspectionLoop(context: Context, initialNode: AccessibilityNodeInfo?) {
        if (isInspecting) return
        isInspecting = true

        val retryDelays = longArrayOf(100L, 300L, 600L, 950L, 1400L, 2000L)

        fun scheduleAttempt(index: Int) {
            if (!armedFromPax || hasSentOkForCurrentSession) {
                isInspecting = false
                return
            }
            if (index >= retryDelays.size) {
                Log.w(TAG, "Smart inspection reached timeout without action. Executing fallback tap to Live...")
                // Final safety fallback: Tap standard Live tab location and send OK
                sendKeycodeFast("cmd input tap 775 102")
                handler.postDelayed({
                    sendKeycode23Fast(context)
                }, 150L)
                hasSentOkForCurrentSession = true
                armedFromPax = false
                isInspecting = false
                return
            }

            handler.postDelayed({
                if (!armedFromPax || hasSentOkForCurrentSession) {
                    isInspecting = false
                    return@postDelayed
                }

                val currentService = TvButtonAccessibilityService.serviceInstance
                val activeNode = currentService?.rootInActiveWindow ?: initialNode
                val pkg = activeNode?.packageName?.toString() ?: ""
                if (pkg.isNotEmpty() && pkg != DISH_PACKAGE_NAME) {
                    isInspecting = false
                    return@postDelayed
                }

                val handled = evaluateAndAct(context, activeNode, index)
                if (handled) {
                    Log.i(TAG, "Smart Live TV navigation completed at attempt $index.")
                    hasSentOkForCurrentSession = true
                    armedFromPax = false
                    isInspecting = false
                } else {
                    scheduleAttempt(index + 1)
                }
            }, retryDelays[index])
        }

        scheduleAttempt(0)
    }

    /**
     * Evaluates current window hierarchy and performs appropriate action:
     * - Case C: Full screen TV already playing -> Do nothing, keep playback uninterrupted.
     * - Case A: "Live" tab already focused/selected -> Send OK keycode 23.
     * - Case B: "Live" tab visible but another tab focused -> Focus/Tap Live tab, then send OK.
     */
    private fun evaluateAndAct(context: Context, rootNode: AccessibilityNodeInfo?, attemptIndex: Int): Boolean {
        if (rootNode == null) return false

        try {
            // Check 1: Detect Navbar presence
            val tabListNodes = rootNode.findAccessibilityNodeInfosByViewId("com.nes.hometv.dish:id/vg_tab_list")
            val liveNodesByText = rootNode.findAccessibilityNodeInfosByText("Live")
            val homeNodesByText = rootNode.findAccessibilityNodeInfosByText("Home")
            val guideNodesByText = rootNode.findAccessibilityNodeInfosByText("Guide")
            val hasNavbar = tabListNodes.isNotEmpty() || liveNodesByText.isNotEmpty() ||
                            homeNodesByText.isNotEmpty() || guideNodesByText.isNotEmpty()

            // Check 2 (Case C): Video playing full screen with no navbar overlay
            val videoFragmentNodes = rootNode.findAccessibilityNodeInfosByViewId("com.nes.hometv.dish:id/fragment_video")
            val tvViewNodes = rootNode.findAccessibilityNodeInfosByViewId("com.nes.hometv.dish:id/tv_view")
            val hasVideoSurface = videoFragmentNodes.isNotEmpty() || tvViewNodes.isNotEmpty()

            if (hasVideoSurface && !hasNavbar) {
                Log.i(TAG, "Case C: Live TV is already playing full-screen (no navbar visible). Keeping TV uninterrupted.")
                return true
            }

            // Check 3: Locate "Live" tab in Navbar
            var liveNode: AccessibilityNodeInfo? = null

            // Priority 3a: Search by tab View ID
            val tabNodes = rootNode.findAccessibilityNodeInfosByViewId("com.nes.hometv.dish:id/tv_tab")
            for (node in tabNodes) {
                val text = node.text?.toString()?.trim() ?: ""
                val desc = node.contentDescription?.toString()?.trim() ?: ""
                if (text.equals("Live", ignoreCase = true) || desc.equals("Live", ignoreCase = true) ||
                    text.equals("Live TV", ignoreCase = true)) {
                    liveNode = node
                    break
                }
            }

            // Priority 3b: Fallback search by text in top header region (Y: 0..380)
            if (liveNode == null) {
                for (node in liveNodesByText) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (rect.top in 0..380) {
                        liveNode = node
                        break
                    }
                }
            }

            if (liveNode != null) {
                val rect = Rect()
                liveNode.getBoundsInScreen(rect)
                val isAlreadyFocused = liveNode.isFocused || liveNode.isSelected

                if (isAlreadyFocused) {
                    Log.i(TAG, "Case A: 'Live' tab is ALREADY focused/selected (bounds: $rect). Sending Keycode 23 (OK)...")
                    sendKeycode23Fast(context)
                    handler.postDelayed({
                        Log.i(TAG, "Case A: Sending confirmation Keycode 23 (OK)...")
                        sendKeycode23Fast(context)
                    }, 200L)
                    return true
                } else {
                    Log.i(TAG, "Case B: 'Live' tab found (bounds: $rect) but NOT focused. Moving focus to Live...")
                    // 1. Move focus and selection via Accessibility Node actions
                    liveNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    liveNode.performAction(AccessibilityNodeInfo.ACTION_SELECT)

                    // 2. Direct precise ADB tap at the dynamic center of the Live tab
                    val tapX = if (rect.width() > 0) rect.centerX() else 775
                    val tapY = if (rect.height() > 0) rect.centerY() else 102
                    sendKeycodeFast("cmd input tap $tapX $tapY")

                    // 3. Two-phase OK execution: Wait 350ms for focus animation to settle,
                    // send primary keyevent 23, followed by confirmation keyevent 23 at +200ms
                    handler.postDelayed({
                        Log.i(TAG, "Phase 2: Sending primary Keycode 23 (OK) after focus settle...")
                        sendKeycode23Fast(context)
                        handler.postDelayed({
                            Log.i(TAG, "Phase 2: Sending confirmation Keycode 23 (OK)...")
                            sendKeycode23Fast(context)
                        }, 200L)
                    }, 350L)
                    return true
                }
            }

            // If we have navbar but Live tab text isn't indexed yet, and attempt >= 3 (~950ms)
            if (hasNavbar && attemptIndex >= 3) {
                Log.i(TAG, "Navbar visible but Live text node unindexed. Tapping known Live coordinates (775, 102)...")
                sendKeycodeFast("cmd input tap 775 102")
                handler.postDelayed({
                    Log.i(TAG, "Phase 2 Fallback: Sending primary Keycode 23 (OK)...")
                    sendKeycode23Fast(context)
                    handler.postDelayed({
                        Log.i(TAG, "Phase 2 Fallback: Sending confirmation Keycode 23 (OK)...")
                        sendKeycode23Fast(context)
                    }, 200L)
                }, 350L)
                return true
            }

        } catch (e: Exception) {
            Log.w(TAG, "Error in evaluateAndAct: ${e.message}")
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
        ExternalLaunchTracker.notifyExternalLaunch(30000L)
        return try {
            val intent = Intent(DISH_MAIN_ACTION).apply {
                setPackage(DISH_PACKAGE_NAME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
                Log.i(TAG, "Launched Dish TV via $DISH_MAIN_ACTION")
                true
            } else {
                val fallbackIntent = context.packageManager.getLaunchIntentForPackage(DISH_PACKAGE_NAME)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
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
