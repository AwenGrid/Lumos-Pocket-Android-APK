package com.awengrid.lumospocket.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class RegulusSiteRecord(
    val site: String,
    val epochs: String,
    val tightestTo90Az: Double,
    val devFrom90: Double,
    val best90Event: String,
    val best90Year: Int,
    val eastAlignedCount: Int,
    val siteTargetAzLabel: String
)

data class CodexTheoremRecord(
    val id: String,
    val title: String,
    val summary: String,
    val domain: String
)

data class SabineResult(
    val ok: Boolean,
    val t60SabineS: Double,
    val t60EyringS: Double,
    val volumeM3: Double,
    val surfaceAreaM2: Double,
    val alpha: Double,
    val note: String
)

data class RoomModeRecord(
    val label: String,
    val freqHz: Double
)

data class KerrUnzipResult(
    val ok: Boolean,
    val kerrAM: Double,
    val depth: Int,
    val leafCount: Int,
    val foldNormRatio: Double,
    val normConservationErr: Double,
    val kerrDeltaAsymmetry: Double
)

/**
 * Lumos Pocket v1.4 — Offline Pure-Kotlin Scientific Reference & Math Workbench.
 * Zero extra dependencies:
 *  - Verified 11-Site Regulus Eastern Horizon Archaeoastronomy Catalog
 *  - 48-Theorem Awen Grid Mathematical Codex loader & search
 *  - Forward/Inverse Sabine T60 + 3D Rectangular Chamber Eigenmodes
 *  - Quaternionic Kerr Binary-Fracture Cosmology (F = i/2)
 *  - Terminal-Native Schlieren Logic Lattice ASCII/UTF-8 cross-section
 */
object PocketScienceLab {

    val REGULUS_11_SITES: List<RegulusSiteRecord> = listOf(
        RegulusSiteRecord("Giza", "9000-8900 BCE", 90.0, 0.0, "Summer Solstice", -8987, 404, "equinox sunrise (90.0 deg)"),
        RegulusSiteRecord("Gobekli Tepe", "9000-8900 BCE, 9500-9000 BCE", 90.0, 0.0, "Autumn Equinox", -8989, 2411, "site E-W extent (93.0 deg)"),
        RegulusSiteRecord("Waun Mawn", "4000-3200 BCE", 90.0, 0.0, "Autumn Equinox", -3677, 5020, "Stellarium screenshot finding (90.0 deg)"),
        RegulusSiteRecord("Pentre Ifan", "4000-3200 BCE", 90.0, 0.0, "Summer Solstice", -3452, 3069, "western stone window (260.0 deg)"),
        RegulusSiteRecord("Newgrange", "3300-3200 BCE, 9999-9899 BCE", 90.0, 0.0, "Winter Solstice", -3299, 804, "equinox sunrise / 137.0 deg"),
        RegulusSiteRecord("Chinese Pyramids", "5000-4000 BCE, 8100-7900 BCE", 90.0, 0.0, "Autumn Equinox", -7909, 7256, "processional axis north (1.0 deg)"),
        RegulusSiteRecord("Chichen Itza", "1000-500 BCE", 90.0, 0.0, "Winter Solstice", -996, 3732, "west face sunset (292.0 deg)"),
        RegulusSiteRecord("Nabta Playa", "7600-7400 BCE", 89.9994, 0.0006, "Autumn Equinox", -7414, 561, "stone rows east (90.0 deg)"),
        RegulusSiteRecord("Stonehenge", "2600-2400 BCE, 9500 BCE-present", 89.956, 0.044, "Other", 2000, 926, "equinox sunrise / 51.0 deg"),
        RegulusSiteRecord("Serpent Mound", "300-100 BCE, 3400-3300 BCE, 9600-9400 BCE", 92.3668, 2.3668, "Autumn Equinox", -9401, 835, "head SS sunset (300.0 deg)"),
        RegulusSiteRecord("Nazca", "500-400 BCE", 112.5729, 22.5729, "Spring Equinox", -498, 0, "geoglyph horizon control")
    )

    val FALLBACK_CODEX_THEOREMS: List<CodexTheoremRecord> = listOf(
        CodexTheoremRecord("T01", "Null Ledger Identity", "0 = (1+i)/2 + (1-i)/2 - 1 enforces zero net creation work.", "URE-VM"),
        CodexTheoremRecord("T02", "Clifford Fold Rotor", "F = i/2 induces 45 deg phase rotation preserving unit S^3 norm.", "RHC-QTE"),
        CodexTheoremRecord("T03", "Lion Constant Invariant", "L = 0.99627 scale-invariant Perceived Mass Index across 200x beam range.", "RHC-QTE"),
        CodexTheoremRecord("T04", "Tick-360 Intercept", "Preemptive O(1) FOLD reflection before Forbidden State 361 (19^2).", "URE-VM"),
        CodexTheoremRecord("T05", "Associator Locking", "kappa_oct = 10,000 seals pi_3(S^7)=0 Hopfion unwinding.", "Octonions")
    )

    fun searchRegulusSites(query: String = ""): List<RegulusSiteRecord> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return REGULUS_11_SITES
        return REGULUS_11_SITES.filter {
            it.site.lowercase().contains(q) ||
                it.epochs.lowercase().contains(q) ||
                it.siteTargetAzLabel.lowercase().contains(q) ||
                it.best90Event.lowercase().contains(q)
        }
    }

    fun loadCodexFromAssets(context: Context): List<CodexTheoremRecord> {
        return try {
            val raw = context.assets.open("codex_theorems.json").bufferedReader().use { it.readText() }
            parseCodexJson(raw)
        } catch (_: Exception) {
            FALLBACK_CODEX_THEOREMS
        }
    }

    fun parseCodexJson(rawJson: String): List<CodexTheoremRecord> {
        val out = mutableListOf<CodexTheoremRecord>()
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return FALLBACK_CODEX_THEOREMS
        try {
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("theorems") ?: obj.optJSONArray("items") ?: JSONArray()
            }
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id", item.optString("number", "T${i + 1}"))
                val title = item.optString("title", item.optString("name", "Theorem ${i + 1}"))
                val summary = item.optString("statement", item.optString("summary", item.optString("description", "")))
                val domain = item.optString("domain", item.optString("category", "RHC-QTE"))
                out.add(CodexTheoremRecord(id, title, summary, domain))
            }
        } catch (_: Exception) {
            return FALLBACK_CODEX_THEOREMS
        }
        return if (out.isEmpty()) FALLBACK_CODEX_THEOREMS else out
    }

    fun searchCodex(theorems: List<CodexTheoremRecord>, query: String = "", limit: Int = 10): List<CodexTheoremRecord> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return theorems.take(limit)
        return theorems.filter {
            it.id.lowercase().contains(q) ||
                it.title.lowercase().contains(q) ||
                it.summary.lowercase().contains(q) ||
                it.domain.lowercase().contains(q)
        }.take(limit)
    }

    /** Forward Sabine & Eyring reverberation time T60 (seconds). */
    fun sabineForward(volumeM3: Double, surfaceAreaM2: Double, alpha: Double): SabineResult {
        if (volumeM3 <= 0.0 || surfaceAreaM2 <= 0.0 || alpha <= 0.0 || alpha >= 1.0) {
            return SabineResult(false, 0.0, 0.0, volumeM3, surfaceAreaM2, alpha, "Invalid parameters: require V>0, S>0, 0<alpha<1.")
        }
        val t60Sabine = 0.161 * volumeM3 / (surfaceAreaM2 * alpha)
        val t60Eyring = 0.161 * volumeM3 / (-surfaceAreaM2 * kotlin.math.ln(1.0 - alpha))
        return SabineResult(
            ok = true,
            t60SabineS = (t60Sabine * 10000.0).roundToInt() / 10000.0,
            t60EyringS = (t60Eyring * 10000.0).roundToInt() / 10000.0,
            volumeM3 = volumeM3,
            surfaceAreaM2 = surfaceAreaM2,
            alpha = alpha,
            note = "OK (c = 343 m/s)"
        )
    }

    /** Inverse Sabine solver: recovers average absorption alpha from measured T60, V, and S. */
    fun sabineInverseAlpha(t60S: Double, volumeM3: Double, surfaceAreaM2: Double): Double {
        if (t60S <= 0.0 || volumeM3 <= 0.0 || surfaceAreaM2 <= 0.0) return -1.0
        return (0.161 * volumeM3) / (t60S * surfaceAreaM2)
    }

    /** Computes lowest rectangular chamber acoustic eigenmodes f(nx,ny,nz) = (c/2)*sqrt((nx/Lx)^2 + ...). */
    fun computeRoomModes(lx: Double, ly: Double, lz: Double, speedOfSound: Double = 343.0, maxOrder: Int = 2): List<RoomModeRecord> {
        if (lx <= 0.0 || ly <= 0.0 || lz <= 0.0) return emptyList()
        val modes = mutableListOf<RoomModeRecord>()
        for (nx in 0..maxOrder) {
            for (ny in 0..maxOrder) {
                for (nz in 0..maxOrder) {
                    if (nx == 0 && ny == 0 && nz == 0) continue
                    val f = (speedOfSound / 2.0) * sqrt(
                        (nx / lx) * (nx / lx) + (ny / ly) * (ny / ly) + (nz / lz) * (nz / lz)
                    )
                    modes.add(RoomModeRecord("($nx,$ny,$nz)", (f * 100.0).roundToInt() / 100.0))
                }
            }
        }
        return modes.sortedBy { it.freqHz }.take(12)
    }

    /** Quaternionic Kerr binary-fracture cosmology (F = i/2 fold symmetry & spin-induced asymmetry). */
    fun analyzeKerrUnzip(kerrAM: Double = 0.33, depth: Int = 5): KerrUnzipResult {
        val d = max(1, min(10, depth))
        val spin = max(-0.998, min(0.998, kerrAM))
        var weights = listOf(1.0)
        val pPro = 0.5 + 0.14 * spin
        val pRetro = 1.0 - pPro
        repeat(d) {
            val next = ArrayList<Double>(weights.size * 2)
            for (w in weights) {
                next.add(w * pPro)
                next.add(w * pRetro)
            }
            weights = next
        }
        val totalNorm = weights.sum()
        val half = weights.size / 2
        val leftSum = weights.take(half).sum()
        val rightSum = weights.drop(half).sum()
        return KerrUnzipResult(
            ok = true,
            kerrAM = spin,
            depth = d,
            leafCount = weights.size,
            foldNormRatio = 0.5,
            normConservationErr = abs(totalNorm - 1.0),
            kerrDeltaAsymmetry = ((leftSum - rightSum) * 1e6).roundToInt() / 1e6
        )
    }

    /** Pure-text UTF-8 Schlieren Logic Lattice preview (0 GUI/OpenGL dependencies). */
    fun renderSchlierenAscii(width: Int = 28, height: Int = 10, phaseOffset: Double = 0.0): String {
        val ramp = " ░▒▓█"
        val w = max(16, min(48, width))
        val h = max(6, min(16, height))
        val grid = Array(h) { DoubleArray(w) }
        var fMin = Double.POSITIVE_INFINITY
        var fMax = Double.NEGATIVE_INFINITY
        for (r in 0 until h) {
            val y = -2.2 + 4.4 * r / (h - 1).toDouble()
            for (c in 0 until w) {
                val x = -2.2 + 4.4 * c / (w - 1).toDouble()
                val r2 = x * x + y * y + 0.16 * sin(phaseOffset) * sin(phaseOffset)
                val grad = (4.0 * (x * x + y * y) + 1.0) / ((r2 + 1.0) * (r2 + 1.0))
                val assoc = 0.25 * (cos(x + phaseOffset) * sin(y - phaseOffset))
                val v = grad / (1.0 + assoc * assoc)
                grid[r][c] = v
                if (v < fMin) fMin = v
                if (v > fMax) fMax = v
            }
        }
        val span = max(fMax - fMin, 1e-12)
        val sb = StringBuilder()
        sb.append("┌─[SCHLIEREN S^3xS^7 | O=2.50r+1.50i | L=${UreConstants.LION_CONSTANT}]─┐\n")
        for (r in 0 until h) {
            sb.append("│")
            for (c in 0 until w) {
                val idx = (((grid[r][c] - fMin) / span) * (ramp.length - 1)).roundToInt().coerceIn(0, ramp.length - 1)
                sb.append(ramp[idx])
            }
            sb.append("│\n")
        }
        sb.append("└${"─".repeat(w)}┘")
        return sb.toString()
    }
}
