package com.paxtv.hospitality.dishtv.helpers

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.paxtv.hospitality.dishtv.MainActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File

class HdmiInputHelper(private val activity: MainActivity) {

    private val TV_CONTROL_CHANNEL = "com.paxtv.hospitality/tv_control"
    private var tvInputCallback: TvInputManager.TvInputCallback? = null
    private var lastLaunchHdmiTime: Long = 0

    fun setupTvInputCallback(flutterEngine: FlutterEngine) {
        try {
            val tvInputManager = activity.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return
            tvInputCallback = object : TvInputManager.TvInputCallback() {
                override fun onInputStateChanged(inputId: String, state: Int) {
                    Log.i("HotelTV", "TvInput state changed: $inputId -> state: $state")
                    activity.runOnUiThread {
                        try {
                            MethodChannel(flutterEngine.dartExecutor.binaryMessenger, TV_CONTROL_CHANNEL)
                                .invokeMethod("onTvInputStateChanged", mapOf(
                                    "inputId" to inputId,
                                    "state" to state,
                                    "inputs" to getHdmiModels()
                                ))
                        } catch (_: Exception) {}
                    }
                }
                override fun onInputAdded(inputId: String) {
                    Log.i("HotelTV", "TvInput added: $inputId")
                    activity.runOnUiThread {
                        try {
                            MethodChannel(flutterEngine.dartExecutor.binaryMessenger, TV_CONTROL_CHANNEL)
                                .invokeMethod("onTvInputStateChanged", mapOf(
                                    "inputId" to inputId,
                                    "state" to 0,
                                    "inputs" to getHdmiModels()
                                ))
                        } catch (_: Exception) {}
                    }
                }
                override fun onInputRemoved(inputId: String) {
                    Log.i("HotelTV", "TvInput removed: $inputId")
                    activity.runOnUiThread {
                        try {
                            MethodChannel(flutterEngine.dartExecutor.binaryMessenger, TV_CONTROL_CHANNEL)
                                .invokeMethod("onTvInputStateChanged", mapOf(
                                    "inputId" to inputId,
                                    "state" to 2,
                                    "inputs" to getHdmiModels()
                                ))
                        } catch (_: Exception) {}
                    }
                }
            }
            tvInputManager.registerCallback(tvInputCallback!!, Handler(Looper.getMainLooper()))
            Log.i("HotelTV", "TvInputCallback successfully registered")
        } catch (e: Exception) {
            Log.w("HotelTV", "Could not register TvInputCallback: ${e.message}")
        }
    }

    fun unregisterTvInputCallback() {
        try {
            tvInputCallback?.let {
                (activity.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager)?.unregisterCallback(it)
            }
        } catch (_: Exception) {}
    }

    fun isHardwareHdmiInput(input: TvInputInfo): Boolean {
        val idLower = input.id.lowercase()
        if (idLower.contains("tuner") ||
            idLower.contains("composite") ||
            idLower.contains("component") ||
            idLower.contains("vga") ||
            idLower.contains("dvi") ||
            idLower.contains("google.android.videos") ||
            idLower.contains("livetv") ||
            idLower.contains("zee5") ||
            idLower.contains("play.movies") ||
            idLower.contains("netflix") ||
            idLower.contains("preview")) {
            return false
        }
        return input.type == TvInputInfo.TYPE_HDMI ||
               input.isPassthroughInput ||
               idLower.contains("hdmi")
    }

    fun isValidDeviceName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val trimmed = name.trim()
        val lower = trimmed.lowercase()
        if (lower.startsWith("hdmi") || 
            lower == "tv" || 
            lower.startsWith("com.") || 
            lower.contains("hw") || 
            lower.contains("/") ||
            lower.contains("google play") ||
            lower.contains("shop")) {
            return false
        }
        return trimmed.length >= 2
    }

    /**
     * Auto-detects connected HDMI CEC device names (e.g., Tata Play, Dish TV, PlayStation, Fire TV)
     * using reflection to support all TV OEM ROMs and Android TV versions safely without crashing.
     */
    fun getCecDeviceNameForInput(input: TvInputInfo, portNumber: Int): String? {
        // 1. Check TvInputInfo.getHdmiDeviceInfo() reflection
        try {
            val getHdmiDeviceInfoMethod = input.javaClass.getMethod("getHdmiDeviceInfo")
            val hdmiDeviceInfo = getHdmiDeviceInfoMethod.invoke(input)
            if (hdmiDeviceInfo != null) {
                val getDisplayNameMethod = hdmiDeviceInfo.javaClass.getMethod("getDisplayName")
                val name = getDisplayNameMethod.invoke(hdmiDeviceInfo)?.toString()?.trim()
                if (isValidDeviceName(name)) {
                    return name
                }
            }
        } catch (_: Exception) {}

        // 2. Check HdmiControlManager connected devices reflection
        try {
            val hdmiControlManager = activity.getSystemService("hdmi_control")
            if (hdmiControlManager != null) {
                val listMethods = listOf("getConnectedDevicesList", "getAllDeviceInfo", "getDeviceList")
                for (methodName in listMethods) {
                    try {
                        val method = hdmiControlManager.javaClass.getMethod(methodName)
                        val list = method.invoke(hdmiControlManager) as? List<*>
                        if (list != null) {
                            for (item in list) {
                                if (item == null) continue
                                val portId = try {
                                    item.javaClass.getMethod("getPortId").invoke(item) as? Int ?: -1
                                } catch (_: Exception) { -1 }

                                if (portId == portNumber || portNumber <= 0) {
                                    val name = try {
                                        item.javaClass.getMethod("getDisplayName").invoke(item)?.toString()?.trim()
                                    } catch (_: Exception) { null }
                                    if (isValidDeviceName(name)) {
                                        return name
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }

                // Check TV client device list
                try {
                    val getTvClientMethod = hdmiControlManager.javaClass.getMethod("getTvClient")
                    val tvClient = getTvClientMethod.invoke(hdmiControlManager)
                    if (tvClient != null) {
                        val devListMethod = tvClient.javaClass.getMethod("getDeviceList")
                        val list = devListMethod.invoke(tvClient) as? List<*>
                        if (list != null) {
                            for (item in list) {
                                if (item == null) continue
                                val portId = try {
                                    item.javaClass.getMethod("getPortId").invoke(item) as? Int ?: -1
                                } catch (_: Exception) { -1 }

                                if (portId == portNumber || portNumber <= 0) {
                                    val name = try {
                                        item.javaClass.getMethod("getDisplayName").invoke(item)?.toString()?.trim()
                                    } catch (_: Exception) { null }
                                    if (isValidDeviceName(name)) {
                                        return name
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}

        return null
    }

    fun isHdmiPortPhysicallyConnected(portNumber: Int): Boolean {
        // 1. Check if an active CEC device is connected to this port
        try {
            val hdmiControlManager = activity.getSystemService("hdmi_control")
            if (hdmiControlManager != null) {
                val listMethods = listOf("getConnectedDevicesList", "getAllDeviceInfo", "getDeviceList")
                for (methodName in listMethods) {
                    try {
                        val method = hdmiControlManager.javaClass.getMethod(methodName)
                        val list = method.invoke(hdmiControlManager) as? List<*>
                        if (list != null) {
                            for (item in list) {
                                if (item == null) continue
                                val portId = try {
                                    item.javaClass.getMethod("getPortId").invoke(item) as? Int ?: -1
                                } catch (_: Exception) { -1 }

                                val physAddr = try {
                                    item.javaClass.getMethod("getPhysicalAddress").invoke(item) as? Int ?: -1
                                } catch (_: Exception) { -1 }

                                val calcPort = if (physAddr > 0) (physAddr ushr 12) and 0x0F else -1

                                if (portId == portNumber || calcPort == portNumber) {
                                    return true
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}

        // 2. Check HdmiControlManager.getPortInfo() / getHdmiPortList() via reflection
        try {
            val hdmiControlManager = activity.getSystemService("hdmi_control")
            if (hdmiControlManager != null) {
                val listMethods = listOf("getPortInfo", "getHdmiPortList")
                for (methodName in listMethods) {
                    try {
                        val method = hdmiControlManager.javaClass.getMethod(methodName)
                        val list = method.invoke(hdmiControlManager) as? List<*>
                        if (list != null) {
                            for (portInfo in list) {
                                if (portInfo == null) continue
                                val pId = try {
                                    portInfo.javaClass.getMethod("getId").invoke(portInfo) as? Int ?: -1
                                } catch (_: Exception) { -1 }
                                if (pId == portNumber) {
                                    val isConn = try {
                                        portInfo.javaClass.getMethod("isConnected").invoke(portInfo) as? Boolean ?: false
                                    } catch (_: Exception) { false }
                                    if (isConn) return true
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}

        // 3. Check Linux kernel port-specific DRM sysfs status (NEVER check generic switch/hdmi/state)
        try {
            val specificPaths = listOf(
                "/sys/class/drm/card0-HDMI-A-$portNumber/status",
                "/sys/class/drm/card0-HDMI-A-${portNumber - 1}/status",
                "/sys/devices/platform/display/hdmi/hdmi_$portNumber/status"
            )
            for (path in specificPaths) {
                val file = File(path)
                if (file.exists() && file.canRead()) {
                    val content = file.readText().trim()
                    if (content.equals("connected", ignoreCase = true) || content == "1") {
                        return true
                    }
                }
            }
        } catch (_: Exception) {}

        return false
    }

    fun getDeviceTypeName(type: Int?): String? {
        return when (type) {
            1 -> "Set-top Box / DTH"
            4 -> "Playback Device / Console"
            5 -> "Audio System"
            else -> null
        }
    }

    fun getConnectedDeviceAndPortName(input: TvInputInfo, hdmiSequentialIndex: Int): Pair<String, String> {
        val portName = "HDMI $hdmiSequentialIndex"
        val portNum = hdmiSequentialIndex

        // 1. Check CEC Broadcasted Display Name (Tata Play, Dish TV, Apple TV, etc.)
        var deviceName = getCecDeviceNameForInput(input, portNum)

        // 2. Check TvInputInfo.loadCustomLabel (User or OS renamed label)
        if (deviceName.isNullOrBlank()) {
            val customLabel = try { input.loadCustomLabel(activity)?.toString()?.trim() } catch (_: Exception) { null }
            if (isValidDeviceName(customLabel)) {
                deviceName = customLabel
            }
        }

        // 3. Check TvInputInfo.loadLabel
        if (deviceName.isNullOrBlank()) {
            val rawLabel = try { input.loadLabel(activity)?.toString()?.trim() } catch (_: Exception) { null }
            if (isValidDeviceName(rawLabel)) {
                deviceName = rawLabel
            }
        }

        return Pair(deviceName ?: "", portName)
    }

    fun getTvInputs(): List<String> {
        val inputs = mutableListOf<String>()
        try {
            val tvInputManager = activity.applicationContext.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
            if (tvInputManager != null) {
                val inputList = tvInputManager.tvInputList.filter { isHardwareHdmiInput(it) }
                val sortedList = inputList.sortedBy { it.id }
                var hdmiIndex = 1
                for (input in sortedList) {
                    inputs.add("HDMI $hdmiIndex")
                    hdmiIndex++
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        return inputs.distinct().toList()
    }

    fun getHdmiModels(): List<Map<String, String>> {
        val inputsList = mutableListOf<Map<String, String>>()
        try {
            val tvInputManager = activity.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
            if (tvInputManager != null) {
                val inputList = tvInputManager.tvInputList.filter { isHardwareHdmiInput(it) }
                // Sort ascending by ID (e.g. HW6, HW7, HW8 -> HDMI 1, HDMI 2, HDMI 3)
                val sortedList = inputList.sortedBy { it.id }
                var hdmiIndex = 1

                for (input in sortedList) {
                    val id = input.id
                    val portNum = hdmiIndex
                    val portName = "HDMI $portNum"
                    hdmiIndex++

                    // 1. Hardware Input State from TvInputManager (Universal Android TV API)
                    val inputState = try {
                        tvInputManager.getInputState(id)
                    } catch (_: Exception) {
                        TvInputManager.INPUT_STATE_DISCONNECTED
                    }

                    // 2. Check CEC broadcasted device name (e.g., Tata Play, Apple TV, Fire TV, PS5)
                    val cecName = getCecDeviceNameForInput(input, portNum)
                    
                    // 3. Fallback physical connection check
                    val isPhysicallyConnectedFallback = isHdmiPortPhysicallyConnected(portNum)

                    // inputState == 0 (CONNECTED): Cable plugged in & active signal present
                    // inputState == 1 (CONNECTED_STANDBY): Cable plugged in, device in standby
                    // inputState == 2 (DISCONNECTED): No cable connected
                    val hasSignal = (inputState == TvInputManager.INPUT_STATE_CONNECTED) || (!cecName.isNullOrBlank())
                    val isConnected = hasSignal || (inputState == TvInputManager.INPUT_STATE_CONNECTED_STANDBY) || isPhysicallyConnectedFallback

                    val statusString = when {
                        hasSignal -> "ACTIVE"
                        isConnected -> "STANDBY"
                        else -> "DISCONNECTED"
                    }

                    val deviceName = if (!cecName.isNullOrBlank()) {
                        cecName
                    } else if (hasSignal) {
                        "Active HDMI ($portName)"
                    } else if (isConnected) {
                        "Standby Device"
                    } else {
                        ""
                    }

                    inputsList.add(mapOf(
                        "id" to id,
                        "label" to portName,
                        "name" to deviceName,
                        "deviceName" to deviceName,
                        "portName" to portName,
                        "model" to id,
                        "value" to id,
                        "type" to "HDMI",
                        "isConnected" to isConnected.toString(),
                        "hasSignal" to hasSignal.toString(),
                        "status" to statusString,
                        "state" to inputState.toString()
                    ))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return inputsList
    }

    fun launchHdmi(port: String): Boolean {
        activity.prepareForExternalLaunch(30000L)
        val now = System.currentTimeMillis()
        if (now - lastLaunchHdmiTime < 2000) {
            return true
        }
        lastLaunchHdmiTime = now

        if (DishTvAccessibilityHelper.isDishTvInstalled(activity)) {
            Log.i("HotelTV", "Dish TV package detected. Delegating launchHdmi('$port') to DishTvAccessibilityHelper.launchDishTv")
            return DishTvAccessibilityHelper.launchDishTv(activity)
        }

        return try {
            val tvInputManager = activity.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
            val allInputs = tvInputManager?.tvInputList ?: emptyList()
            val hdmiInputs = allInputs.filter { isHardwareHdmiInput(it) }.sortedBy { it.id }
            var resolvedId: String? = null
            var displayName = port.trim()

            // 1. Exact match with any registered input ID
            val exactMatch = allInputs.firstOrNull { it.id.equals(port.trim(), ignoreCase = true) }
            if (exactMatch != null) {
                resolvedId = exactMatch.id
            }

            // 2. Hardware pin matching (e.g. HW8, HW7, HW6)
            if (resolvedId == null) {
                val hwMatch = Regex("HW([0-9]+)", RegexOption.IGNORE_CASE).find(port)
                if (hwMatch != null) {
                    val hwNum = hwMatch.groupValues[1]
                    val match = allInputs.firstOrNull { it.id.contains("HW$hwNum", ignoreCase = true) }
                    if (match != null) {
                        resolvedId = match.id
                    }
                }
            }

            // 3. Sequential HDMI port index matching (e.g. "HDMI 1", "HDMI 2", "HDMI 3")
            if (resolvedId == null) {
                val hdmiNumMatch = Regex("HDMI\\s*([1-9])", RegexOption.IGNORE_CASE).find(port)
                val seqIndex = hdmiNumMatch?.groupValues?.get(1)?.toIntOrNull()
                if (seqIndex != null && seqIndex in 1..hdmiInputs.size) {
                    resolvedId = hdmiInputs[seqIndex - 1].id
                    displayName = "HDMI $seqIndex"
                } else if (seqIndex != null) {
                    // Match input ID containing this digit (e.g. HW8 for HDMI 8)
                    val match = hdmiInputs.firstOrNull { it.id.contains("$seqIndex") }
                    if (match != null) {
                        resolvedId = match.id
                    }
                }
            }

            // 4. Substring or normalized label matching
            if (resolvedId == null) {
                val normalizedPort = port.lowercase().replace(" ", "").replace("-", "").replace("_", "")
                val match = allInputs.firstOrNull { info ->
                    val normId = info.id.lowercase().replace(" ", "").replace("-", "").replace("_", "")
                    val normLabel = (info.loadLabel(activity)?.toString() ?: "").lowercase().replace(" ", "").replace("-", "").replace("_", "")
                    val normCustom = (try { info.loadCustomLabel(activity)?.toString() } catch (_: Exception) { "" } ?: "").lowercase().replace(" ", "").replace("-", "").replace("_", "")
                    normId == normalizedPort || normLabel == normalizedPort || normCustom == normalizedPort ||
                    normId.contains(normalizedPort) || normLabel.contains(normalizedPort) || normalizedPort.contains(normId)
                }
                if (match != null) {
                    resolvedId = match.id
                }
            }

            // 5. Safe Fallback: NEVER pass an unresolved arbitrary string into the TV input framework!
            // If resolvedId is not a valid registered input, fallback to the first active hardware HDMI input.
            if (resolvedId == null || allInputs.none { it.id == resolvedId }) {
                resolvedId = hdmiInputs.firstOrNull()?.id ?: allInputs.firstOrNull()?.id
            }

            val finalTargetId = resolvedId
            if (finalTargetId.isNullOrBlank()) {
                Toast.makeText(activity.applicationContext, "No TV inputs available", Toast.LENGTH_SHORT).show()
                return false
            }

            // Resolve friendly display name
            val targetInput = allInputs.firstOrNull { it.id == finalTargetId }
            if (targetInput != null) {
                val hdmiIdx = hdmiInputs.indexOf(targetInput)
                if (hdmiIdx >= 0) {
                    val portNum = hdmiIdx + 1
                    val cecName = getCecDeviceNameForInput(targetInput, portNum)
                    displayName = if (!cecName.isNullOrBlank()) cecName else "HDMI $portNum"
                } else {
                    val custom = try { targetInput.loadCustomLabel(activity)?.toString() } catch (_: Exception) { null }
                    val label = targetInput.loadLabel(activity)?.toString()
                    displayName = if (!custom.isNullOrBlank()) custom else (if (!label.isNullOrBlank()) label else "TV Input")
                }
            }

            Toast.makeText(activity.applicationContext, "Opening $displayName...", Toast.LENGTH_SHORT).show()

            val targetUri: Uri = try {
                TvContract.buildChannelUriForPassthroughInput(finalTargetId)
            } catch (_: Exception) {
                Uri.parse("content://android.media.tv/passthrough/${Uri.encode(finalTargetId)}")
            }

            val intent = Intent(Intent.ACTION_VIEW).apply {
                data = targetUri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                activity.startActivity(intent)
                true
            } catch (e: Exception) {
                try {
                    val fallbackIntent = Intent("android.intent.action.VIEW_TV_INPUT").apply {
                        data = targetUri
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(fallbackIntent)
                    true
                } catch (_: Exception) {
                    // Try launching standard TV app
                    val tvAppPackages = listOf("com.android.tv", "com.google.android.tv", "com.mediatek.tvinput", "com.mediatek.tv")
                    for (pkg in tvAppPackages) {
                        val launchIntent = activity.packageManager.getLaunchIntentForPackage(pkg)
                        if (launchIntent != null) {
                            activity.startActivity(launchIntent)
                            return true
                        }
                    }
                    Toast.makeText(activity.applicationContext, "$displayName is not connected", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(activity.applicationContext, "Cannot open TV input", Toast.LENGTH_SHORT).show()
            false
        }
    }
}
