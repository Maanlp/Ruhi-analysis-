package com.example.enhancement

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import com.example.domain.EnhancementDeviceProfile
import com.example.domain.PerformanceMode
import com.example.media.VideoEditingEngine
import java.io.File

/**
 * Inspects actual device CPU, RAM, storage, GPU/GLES, Vulkan, NNAPI, thermal headroom,
 * and hardware video encoder capabilities to guide adaptive Phase 4 processing.
 */
object DeviceCapabilityProfiler {

    fun profile(context: Context): EnhancementDeviceProfile {
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }
        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(512L)
        val availRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val isLowRam = am?.isLowRamDevice ?: (totalRamMb < 3072L)

        val freeStorageMb = runCatching {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            StatFs(dir.absolutePath).availableBytes / (1024L * 1024L)
        }.getOrDefault(0L)

        val glEsVersion = runCatching {
            am?.deviceConfigurationInfo?.glEsVersion ?: "2.0"
        }.getOrDefault("2.0")

        val vulkanSupported = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        }.getOrDefault(false)

        val nnapiAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1

        val (thermalLabel, throttled) = readThermalStatus(context)

        val recommendedMode = when {
            throttled || isLowRam || totalRamMb < 4096L -> PerformanceMode.FAST
            totalRamMb >= 8192L && cpuCores >= 8 && availRamMb >= 2500L -> PerformanceMode.PROFESSIONAL
            else -> PerformanceMode.BALANCED
        }

        val encoderSummary = runCatching {
            VideoEditingEngine(context).getDeviceEncoderCapabilities().summary
        }.getOrDefault("Encoder probe unavailable")

        return EnhancementDeviceProfile(
            cpuCores = cpuCores,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            isLowRamDevice = isLowRam,
            freeStorageMb = freeStorageMb,
            glEsVersion = glEsVersion,
            vulkanSupported = vulkanSupported,
            nnapiAvailable = nnapiAvailable,
            thermalStatus = thermalLabel,
            thermalThrottled = throttled,
            recommendedMode = recommendedMode,
            encoderSummary = encoderSummary
        )
    }

    fun readThermalStatus(context: Context): Pair<String, Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return "Unsupported (API < 29)" to false
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return "Unknown" to false
        val status = runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        return when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "Nominal" to false
            PowerManager.THERMAL_STATUS_LIGHT -> "Light Warmth" to false
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Heat" to true
            PowerManager.THERMAL_STATUS_SEVERE -> "Severe Throttling" to true
            PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Heat" to true
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Emergency / Pause" to true
            else -> "Nominal" to false
        }
    }
}
