package com.paxtv.hospitality.dishtv.helpers

import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.paxtv.hospitality.dishtv.ExternalLaunchTracker
import com.paxtv.hospitality.dishtv.MainActivity
import com.paxtv.hospitality.dishtv.MyDeviceAdminReceiver

class KioskPolicyHelper(private val activity: MainActivity) {

    companion object {
        const val REQUEST_CODE_SET_DEFAULT_HOME = 1001
    }

    /**
     * Requests this app to become the default Home Launcher on Android TV.
     * Triggers standard Home Chooser / Launcher Picker dialog reliably across TV versions.
     */
    fun requestDefaultLauncherRole() {
        try {
            val isDefault = isAlreadyDefaultLauncher()
            println("====================================================")
            println("[HOME LAUNCHER CHECK]: isAlreadyDefaultLauncher = $isDefault")
            println("====================================================")

            if (isDefault) {
                println("[HOME LAUNCHER STATUS]: App is ALREADY Default Home Launcher. Skipping prompt.")
                return
            }

            println("[HOME LAUNCHER STATUS]: App is NOT Default Launcher. Triggering Home Launcher Selector...")

            // 1. Android 10+ (API 29+) RoleManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = activity.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    if (!roleManager.isRoleHeld(RoleManager.ROLE_HOME)) {
                        try {
                            val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
                            activity.startActivityForResult(intent, REQUEST_CODE_SET_DEFAULT_HOME)
                            return
                        } catch (_: Exception) {}
                    }
                }
            }

            // 2. Fallback: Action Home Settings
            try {
                val homeSettingsIntent = Intent(Settings.ACTION_HOME_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                if (homeSettingsIntent.resolveActivity(activity.packageManager) != null) {
                    activity.startActivity(homeSettingsIntent)
                    return
                }
            } catch (_: Exception) {}

            // 3. Fallback: Android TV Launcher / Main Settings Activity
            val tvSettingIntents = arrayOf(
                Intent("com.android.tv.settings.MainSettings"),
                Intent(Settings.ACTION_SETTINGS),
                Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
            )
            for (intent in tvSettingIntents) {
                try {
                    intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    if (intent.resolveActivity(activity.packageManager) != null) {
                        activity.startActivity(intent)
                        return
                    }
                } catch (_: Exception) {}
            }

            // 4. Fallback: Intent Chooser
            val selectorIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            activity.startActivity(Intent.createChooser(selectorIntent, "Select Home Launcher").apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            })
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun isAlreadyDefaultLauncher(): Boolean {
        try {
            val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            val resolveInfo = activity.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            val currentDefault = resolveInfo?.activityInfo?.packageName
            println("[LauncherCheck] currentDefaultPackage = $currentDefault, myPackage = ${activity.packageName}")
            
            if (currentDefault != null && currentDefault == activity.packageName) {
                return true
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = activity.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    if (roleManager.isRoleHeld(RoleManager.ROLE_HOME)) {
                        return true
                    }
                }
            }
            return false
        } catch (e: Exception) {
            return false
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_CODE_SET_DEFAULT_HOME) {
            try {
                val bringToFrontIntent = Intent(activity, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                activity.startActivity(bringToFrontIntent)
            } catch (_: Exception) {}
        }
    }

    fun isDeviceOwner(): Boolean {
        val dpm = activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        return dpm?.isDeviceOwnerApp(activity.packageName) == true
    }

    fun setupDeviceOwnerLock() {
        try {
            val dpm = activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val adminName = MyDeviceAdminReceiver.getComponentName(activity)

            if (dpm.isDeviceOwnerApp(activity.packageName)) {
                Log.i("HotelTV", "Device Owner detected — applying Kiosk lock policies...")
                val intentFilter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                val activityName = ComponentName(activity, MainActivity::class.java)
                dpm.addPersistentPreferredActivity(adminName, intentFilter, activityName)

                dpm.setLockTaskPackages(adminName, arrayOf(activity.packageName))
                activity.startLockTask()

                enableAdbDebugging()
            } else {
                trySetDeviceOwnerSmartly()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun trySetDeviceOwnerSmartly() {
        val prefs = activity.getSharedPreferences("hotel_tv_device_owner_prefs", Context.MODE_PRIVATE)
        val attempted = prefs.getBoolean("has_attempted_provisioning", false)
        if (attempted) return

        Thread {
            try {
                prefs.edit().putBoolean("has_attempted_provisioning", true).apply()
                val adminComponent = "${activity.packageName}/.MyDeviceAdminReceiver"

                val result1 = runShellCommand("dpm set-device-owner $adminComponent")
                if (result1.contains("Success", ignoreCase = true)) {
                    Log.i("HotelTV", "Device Owner auto-provisioned successfully!")
                    activity.runOnUiThread { setupDeviceOwnerLock() }
                    return@Thread
                }

                val result2 = runShellCommand("su -c dpm set-device-owner $adminComponent")
                if (result2.contains("Success", ignoreCase = true)) {
                    Log.i("HotelTV", "Device Owner set via su!")
                    activity.runOnUiThread { setupDeviceOwnerLock() }
                    return@Thread
                }

                runShellCommand("pm grant ${activity.packageName} android.permission.WRITE_SECURE_SETTINGS")
                val result3 = runShellCommand("dpm set-device-owner $adminComponent")
                if (result3.contains("Success", ignoreCase = true)) {
                    Log.i("HotelTV", "Device Owner set after permission grant!")
                    activity.runOnUiThread { setupDeviceOwnerLock() }
                    return@Thread
                }
            } catch (_: Exception) {}
        }.start()
    }

    /**
     * Runs a shell command and returns the output + error as a single string.
     */
    fun runShellCommand(command: String): String {
        return try {
            val process = ProcessBuilder("/system/bin/sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            Log.d("HotelTV", "CMD [$command] → $output")
            output
        } catch (e: Exception) {
            Log.e("HotelTV", "runShellCommand error: ${e.message}")
            ""
        }
    }

    /**
     * Programmatically enables ADB debugging and Developer Options.
     * Only works when this app is the Device Owner.
     * After this runs, you can connect via:
     *   adb connect [TV_IP]:5555
     * without manually enabling Developer Options on the TV.
     */
    fun enableAdbDebugging() {
        try {
            val cr = activity.contentResolver

            // Enable Developer Options
            Settings.Global.putInt(
                cr,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1
            )

            // Enable ADB over USB
            Settings.Global.putInt(
                cr,
                Settings.Global.ADB_ENABLED, 1
            )

            // Enable ADB over Network/WiFi (port 5555)
            Settings.Global.putInt(
                cr,
                "adb_wifi_enabled", 1
            )

            Log.i("HotelTV", "ADB debugging enabled silently via Device Owner")
        } catch (e: Exception) {
            Log.w("HotelTV", "Failed to enable ADB: ${e.message}")
        }
    }

    fun setGlobalSetting(key: String, value: String): Boolean {
        return try {
            val dpm = activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admin = MyDeviceAdminReceiver.getComponentName(activity)
            if (dpm != null && dpm.isDeviceOwnerApp(activity.packageName)) {
                dpm.setGlobalSetting(admin, key, value)
                Log.i("HotelTV", "DPM setGlobalSetting $key to: $value")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w("HotelTV", "DPM setGlobalSetting error: ${e.message}")
            false
        }
    }

    /**
     * Re-engage Kiosk (Lock Task) mode on resume (only in Kiosk/Paid mode, NOT Demo mode).
     * Prevents users from escaping back to the TV launcher even if the app was temporarily suspended.
     */
    fun recheckKioskLock(isDemoMode: Boolean) {
        try {
            if (!isDemoMode && !ExternalLaunchTracker.isRecentlyLaunchedExternal()) {
                val dpm = activity.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                if (dpm != null && dpm.isDeviceOwnerApp(activity.packageName)) {
                    activity.startLockTask()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
