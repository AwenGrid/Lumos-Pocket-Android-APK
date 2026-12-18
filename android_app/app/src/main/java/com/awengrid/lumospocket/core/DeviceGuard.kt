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
     * Enforces realistic mmap-aware Android RAM ceiling:
     *  - Blocks oversized 7B+ GGUF files (> 4,500 MB) on <= 8.5 GB phones
     *  - Accounts for llama.cpp zero-copy mmap() + Android lmkd background-cache reclamation
     *    so 3B Q4 (~2-3 GB), Gemma 4 E4B (~3.4 GB), and Bonsai 27B (~3.9 GB) load cleanly
     *    even when ActivityManager.availMem reports 2.5-3.5 GB free.
     */
    fun canLoadGgufOnDevice(ggufSizeBytes: Long, totalRamMb: Long, availRamMb: Long): Pair<Boolean, String> {
        val sizeMb = ggufSizeBytes / (1024L * 1024L)
        // Rule 1: On <= 8.5 GB phones, block GGUF files larger than 4,500 MB (~7B+ models)
        if (totalRamMb <= 8700L && sizeMb > 4500L) {
            return Pair(
                false,
                "Blocked ${sizeMb}MB GGUF on ${totalRamMb}MB device (7B+ models cause Android OOM). Use a <=4.5GB GGUF (3B Q4, Gemma 4 E4B, Bonsai 27B) or toggle Sovereign LAN Mode."
            )
        }
        // Rule 2: Never exceed ~62% of total physical RAM on any device
        val maxSafeForTotalMb = (totalRamMb * 62L) / 100L
        if (totalRamMb > 0L && sizeMb > maxSafeForTotalMb) {
            return Pair(
                false,
                "Blocked ${sizeMb}MB GGUF (exceeds 62% of ${totalRamMb}MB total RAM). Pick a smaller quant or use Sovereign LAN Mode."
            )
        }
        // Rule 3: mmap() only requires immediate free RAM for KV cache + compute scratch + OS (~1,100 MB floor)
        val minImmediateFreeMb = if (sizeMb >= 2500L) 1100L else 700L
        if (availRamMb < minImmediateFreeMb) {
            return Pair(
                false,
                "Critically low free RAM (${availRamMb}MB free; need >=${minImmediateFreeMb}MB for KV cache & OS). Close heavy apps and retry."
            )
        }
        return Pair(true, "OK (${sizeMb}MB mmap GGUF fits ${totalRamMb}MB RAM envelope | ${availRamMb}MB immediate free)")
    }

    fun checkFile(context: Context, ggufFile: File): Pair<Boolean, String> {
        val health = inspect(context)
        return canLoadGgufOnDevice(ggufFile.length(), health.totalRamMb, health.availRamMb)
    }
}
