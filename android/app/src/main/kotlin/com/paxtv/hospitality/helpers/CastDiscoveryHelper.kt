package com.paxtv.hospitality.helpers

import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.paxtv.hospitality.MainActivity

class CastDiscoveryHelper(private val activity: MainActivity) {

    private var nsdManager: NsdManager? = null
    private var castNsdListener: NsdManager.RegistrationListener? = null
    private var airplayNsdListener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    /**
     * Publishes mDNS / NSD network services over the local hotel Wi-Fi so that
     * Android, iOS, Windows and Mac devices scanning for Cast / AirPlay discovery
     * automatically see this TV by its room name without requiring root/ADB or system permissions.
     */
    fun registerNsdCastService(displayName: String, androidId: String, macAddress: String) {
        if (displayName.isBlank()) return
        try {
            // 1. Acquire MulticastLock so WiFi chip processes mDNS broadcast
            if (multicastLock == null) {
                val wifi = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wifi?.createMulticastLock("HotelTvMulticastLock")?.apply {
                    setReferenceCounted(true)
                    acquire()
                }
            }

            if (nsdManager == null) {
                nsdManager = activity.getSystemService(Context.NSD_SERVICE) as? NsdManager
            }
            val mgr = nsdManager ?: return

            // Unregister old Google Cast listener if any
            castNsdListener?.let {
                try { mgr.unregisterService(it) } catch (_: Exception) {}
                castNsdListener = null
            }

            // A. Register Google Cast mDNS service (_googlecast._tcp)
            val castInfo = NsdServiceInfo().apply {
                serviceName = displayName
                serviceType = "_googlecast._tcp"
                port = 8008
                setAttribute("fn", displayName)
                setAttribute("md", Build.MODEL ?: "Smart TV")
                setAttribute("id", androidId)
                setAttribute("st", "1")
            }

            castNsdListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(service: NsdServiceInfo) {
                    Log.i("HotelTV", "✅ NSD mDNS Google Cast registered as: ${service.serviceName}")
                }
                override fun onRegistrationFailed(service: NsdServiceInfo, errorCode: Int) {
                    Log.w("HotelTV", "⚠️ NSD Cast registration failed: $errorCode")
                }
                override fun onServiceUnregistered(service: NsdServiceInfo) {
                    Log.i("HotelTV", "ℹ️ NSD Cast service unregistered")
                }
                override fun onUnregistrationFailed(service: NsdServiceInfo, errorCode: Int) {
                    Log.w("HotelTV", "⚠️ NSD Cast unregistration failed: $errorCode")
                }
            }
            mgr.registerService(castInfo, NsdManager.PROTOCOL_DNS_SD, castNsdListener)

            // Unregister old AirPlay listener if any
            airplayNsdListener?.let {
                try { mgr.unregisterService(it) } catch (_: Exception) {}
                airplayNsdListener = null
            }

            // B. Register AirPlay / Apple Screen Mirroring mDNS service (_airplay._tcp)
            val airplayInfo = NsdServiceInfo().apply {
                serviceName = displayName
                serviceType = "_airplay._tcp"
                port = 7000
                setAttribute("model", "AppleTV3,2")
                val mac = macAddress
                setAttribute("deviceid", if (mac.isNotEmpty()) mac else "00:11:22:33:44:55")
            }
            airplayNsdListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(service: NsdServiceInfo) {
                    Log.i("HotelTV", "✅ NSD mDNS AirPlay registered as: ${service.serviceName}")
                }
                override fun onRegistrationFailed(service: NsdServiceInfo, errorCode: Int) {
                    Log.w("HotelTV", "⚠️ NSD AirPlay registration failed: $errorCode")
                }
                override fun onServiceUnregistered(service: NsdServiceInfo) {}
                override fun onUnregistrationFailed(service: NsdServiceInfo, errorCode: Int) {}
            }
            mgr.registerService(airplayInfo, NsdManager.PROTOCOL_DNS_SD, airplayNsdListener)

        } catch (e: Exception) {
            Log.w("HotelTV", "⚠️ registerNsdCastService error: ${e.message}")
        }
    }

    fun unregisterNsdServices() {
        try {
            castNsdListener?.let { nsdManager?.unregisterService(it) }
            airplayNsdListener?.let { nsdManager?.unregisterService(it) }
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {}
    }

    /**
     * Wi-Fi Direct (P2P) name — PRIORITY for Miracast / Screen Mirroring discovery
     */
    fun setWifiDirectDeviceName(name: String): Boolean {
        var success = false
        try {
            val wifiMgr = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val wifiP2pManager = activity.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE)
                    as? WifiP2pManager
            if (wifiP2pManager != null && (wifiMgr?.isWifiEnabled == true)) {
                val channel = wifiP2pManager.initialize(activity.applicationContext, activity.mainLooper, null)
                val method = wifiP2pManager.javaClass.getMethod(
                    "setDeviceName",
                    WifiP2pManager.Channel::class.java,
                    String::class.java,
                    WifiP2pManager.ActionListener::class.java
                )
                fun attemptSetP2pName(retriesLeft: Int) {
                    try {
                        method.invoke(
                            wifiP2pManager,
                            channel,
                            name,
                            object : WifiP2pManager.ActionListener {
                                override fun onSuccess() {
                                    Log.i("HotelTV", "✅ Wi-Fi Direct (Miracast) name set to: $name")
                                }
                                override fun onFailure(reason: Int) {
                                    if (reason == 2 && retriesLeft > 0) { // 2 = BUSY: Channel binder connecting
                                        Handler(Looper.getMainLooper()).postDelayed({
                                            attemptSetP2pName(retriesLeft - 1)
                                        }, 1000)
                                    }
                                }
                            }
                        )
                    } catch (e: Exception) {
                        Log.w("HotelTV", "⚠️ Wi-Fi Direct invoke error: ${e.message}")
                    }
                }
                // Delay 800ms before first invocation so channel initialization finishes
                Handler(Looper.getMainLooper()).postDelayed({
                    attemptSetP2pName(3)
                }, 800)
                success = true
            }
        } catch (e: Exception) {
            Log.w("HotelTV", "⚠️ Wi-Fi Direct setDeviceName error: ${e.message}")
        }
        return success
    }

    fun launchCast(): Boolean {
        activity.prepareForExternalLaunch()
        return try {
            val intent = Intent("android.settings.CAST_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            try {
                val intent = Intent("android.settings.WIFI_DISPLAY_SETTINGS").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
                true
            } catch (e2: Exception) {
                false
            }
        }
    }
}
