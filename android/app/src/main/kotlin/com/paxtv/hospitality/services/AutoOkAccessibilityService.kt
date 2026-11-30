package com.paxtv.hospitality.services

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.paxtv.hospitality.helpers.DishTvAccessibilityHelper

/**
 * AutoOkAccessibilityService
 *
 * Standalone Android Accessibility Service integrated directly into PAX TV Hospitality.
 * Listens for window-state transitions to Dish TV (`com.nes.hometv.dish`), automatically
 * switches to the Live TV tab if needed, and dispatches OK (keycode 23) via localhost ADB
 * or direct shell fallback after 80ms delay.
 */
class AutoOkAccessibilityService : AccessibilityService() {

    private val TAG = "AutoOkAccessibilityService"

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "✅ AutoOkAccessibilityService connected. Pre-warming localhost ADB (127.0.0.1:5555)...")
        DishTvAccessibilityHelper.preWarmAdb(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = try { rootInActiveWindow } catch (_: Exception) { null }
        DishTvAccessibilityHelper.handleWindowStateChange(applicationContext, event, root)
    }

    override fun onInterrupt() {
        Log.d(TAG, "AutoOkAccessibilityService interrupted.")
        DishTvAccessibilityHelper.cleanup()
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "AutoOkAccessibilityService destroyed.")
        DishTvAccessibilityHelper.cleanup()
    }
}
