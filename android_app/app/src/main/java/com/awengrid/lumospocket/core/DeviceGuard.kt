package com.awengrid.lumospocket.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

data class DeviceHealth(
    val totalRamMb: Long,
    val availRamMb: Long,
    val lowMemory: Boolean,
    val thermalStatus: String,
    val thermalThrottleWarning: Boolean,
    val recommendedMaxContext: Int
)

data class MobileModelPreset(
    val id: String,
    val label: String,
    val approxSizeMb: Long,
    val minRamMb: Long,
    val role: String
)

/**
 * Android Mobile RAM & Thermal Guard (Mobile analogue of desktop `QTESafetyGuard`).
 *
 * Enforces the 8 GB Android hardware envelope:
 *  - Blocks 7B+ GGUF files (> 4.5 GB) from loading on devices with <= 8.5 GB total RAM
 *  - Recommends 4,096-8,192 token context cap depending on available LPDDR headroom
 *  - Monitors Android `PowerManager.currentThermalStatus` (API 29+) to warn before thermal throttling
 *  - v1.4 Curated Mobile GGUF Presets incl. Gemma 4 E4B QAT (~3.4 GB) & PrismML Bonsai 27B (~3.9 GB)
 */
object DeviceGuard {

    val RECOMMENDED_MOBILE_PRESETS: List<MobileModelPreset> = listOf(
        MobileModelPreset("gemma-4-e4b-qat", "Gemma 4 E4B QAT", 3400L, 7500L, "Flagship compact reasoning + tool use (~3.4 GB)"),
        MobileModelPreset("prism-ml/bonsai-27b", "PrismML Bonsai 27B (1-bit)", 3900L, 8000L, "27B reasoning in phone-class 3.9 GB footprint"),
        MobileModelPreset("qwen3-1.7b-q4", "Qwen3 1.7B Q4_K_M", 1250L, 4096L, "Ultra-fast battery-friendly daily driver"),
        MobileModelPreset("gemma-3-1b-it-q4", "Gemma 3 1B IT Q4", 850L, 3500L, "Instant prefill on any 6-8 GB phone"),
        MobileModelPreset("tinyllama-1.1b-q4", "TinyLlama 1.1B Q4", 680L, 3000L, "Minimum-RAM fallback")
    )

    fun recommendedPresets(totalRamMb: Long): List<MobileModelPreset> =
        RECOMMENDED_MOBILE_PRESETS.filter { totalRamMb >= it.minRamMb }

    fun inspect(context: Context): DeviceHealth {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalMb = mi.totalMem / (1024L * 1024L)
        val availMb = mi.availMem / (1024L * 1024L)

        var thermalStr = "NOMINAL"
        var throttleWarn = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> thermalStr = "NOMINAL"
                PowerManager.THERMAL_STATUS_LIGHT -> thermalStr = "WARM"
                PowerManager.THERMAL_STATUS_MODERATE -> {
                    thermalStr = "MODERATE"
                    throttleWarn = true
                }
                PowerManager.THERMAL_STATUS_SEVERE,
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> {
                    thermalStr = "HOT_THROTTLE"
                    throttleWarn = true
                }
            }
        }

        val recCtx = when {
            totalMb >= 11000L -> 8192
            totalMb >= 7000L -> 4096
            else -> 2048
        }

        return DeviceHealth(
            totalRamMb = totalMb,
            availRamMb = availMb,
            lowMemory = mi.lowMemory || availMb < 1400L,
            thermalStatus = thermalStr,
            thermalThrottleWarning = throttleWarn,
            recommendedMaxContext = recCtx
        )
    }

    /**
     * Pure validation helper (also unit-testable on JVM):
     * Enforces hard 8 GB Android RAM ceiling against oversized 7B+ GGUF models.
     */
    fun canLoadGgufOnDevice(ggufSizeBytes: Long, totalRamMb: Long, availRamMb: Long): Pair<Boolean, String> {
        val sizeMb = ggufSizeBytes / (1024L * 1024L)
        // Rule 1: On <= 8.5 GB phones, block GGUF files larger than 4,500 MB (~7B+ models)
        if (totalRamMb <= 8700L && sizeMb > 4500L) {
            return Pair(
                false,
                "Blocked ${sizeMb}MB GGUF on ${totalRamMb}MB device (7B+ models cause Android OOM). Use a 1B-3B Q4 model (gemma-2b, tinyllama-1b, qwen3-1.7b) or toggle Sovereign LAN Mode."
            )
        }
        // Rule 2: Require at least ~600 MB headroom above model weight size for KV cache + OS
        if (availRamMb < (sizeMb + 600L) && sizeMb > 1800L) {
            return Pair(
                false,
                "Low free RAM (${availRamMb}MB free for ${sizeMb}MB model). Close background apps or pick a smaller 1B-2B Q4 GGUF."
            )
        }
        return Pair(true, "OK (${sizeMb}MB GGUF fits ${totalRamMb}MB RAM envelope)")
    }

    fun checkFile(context: Context, ggufFile: File): Pair<Boolean, String> {
        val health = inspect(context)
        return canLoadGgufOnDevice(ggufFile.length(), health.totalRamMb, health.availRamMb)
    }
}
