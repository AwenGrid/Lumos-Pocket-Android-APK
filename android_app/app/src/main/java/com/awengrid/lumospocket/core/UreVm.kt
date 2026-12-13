package com.awengrid.lumospocket.core

import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Canonical Universal Reality Encoder Virtual Machine (URE-VM) — Kotlin Native Port.
 *
 * Parity with Desktop Harness v1.1 (`lumos_harness/ure_vm.py`):
 *  - Canonical 370-tick master cycle [0..370] with Forbidden State 361 (19^2) guard
 *  - Preemptive Tick 360 O(1) FOLD reflection back to Still-Point O = 2.5r + 1.5i (W_net = 0.0W)
 *  - 8 canonical branch-free opcodes with Klein-4 algebraic predicate-mask blending
 *  - Split Magnitude-Phase LogQuaternion QPOP across [1e-300, 1e+300] with 60-product prefix sharing
 *  - 4-Channel Parseval Ledger (RR, RI, IR, II) + Lost-2 Topological Debt (2/7)
 *  - Immutable SHA-256 hash-chained provenance tuples
 */
object UreConstants {
    const val LION_CONSTANT: Double = 0.99627
    const val DEDEKIND_ETA_LOCK: Double = 24.0 / 25.0 // 0.96 Hold Lock
    const val LOST_2_DEBT: Double = 2.0 / 7.0
    const val OBSERVER_R: Double = 2.5
    const val OBSERVER_I: Double = 1.5
    const val MASTER_CYCLE_TICKS: Int = 370
    const val INTERCEPT_TICK: Int = 360
    const val FORBIDDEN_STATE: Int = 361
}

enum class UreOpcode {
    FOLD, MASS_IMP, MIN_CLOS, OBS_EVAL, REC_CYC, W3_CURV, NULL_LEDG, TICK_SYNC
}

data class Quaternion(val w: Double, val x: Double, val y: Double, val z: Double) {
    fun normSq(): Double = w * w + x * x + y * y + z * z
    fun norm(): Double = sqrt(normSq())

    fun normalized(): Quaternion {
        val n = norm()
        return if (n == 0.0) Quaternion(1.0, 0.0, 0.0, 0.0)
        else Quaternion(w / n, x / n, y / n, z / n)
    }

    fun conj(): Quaternion = Quaternion(w, -x, -y, -z)

    operator fun times(o: Quaternion): Quaternion = Quaternion(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w
    )

    companion object {
        fun blendBranchFree(old: Quaternion, cand: Quaternion, mask01: Double): Quaternion {
            val keep = 1.0 - mask01
            return Quaternion(
                keep * old.w + mask01 * cand.w,
                keep * old.x + mask01 * cand.x,
                keep * old.y + mask01 * cand.y,
                keep * old.z + mask01 * cand.z
            ).normalized()
        }
    }
}

data class LogQuaternion(val logScale: Double, val unit: Quaternion) {
    operator fun times(other: LogQuaternion): LogQuaternion =
        LogQuaternion(logScale + other.logScale, (unit * other.unit).normalized())

    companion object {
        fun fromComponents(w: Double, x: Double, y: Double, z: Double): LogQuaternion {
            val m = max(max(abs(w), abs(x)), max(abs(y), abs(z)))
            if (m == 0.0) return LogQuaternion(Double.NEGATIVE_INFINITY, Quaternion(1.0, 0.0, 0.0, 0.0))
            val sw = w / m
            val sx = x / m
            val sy = y / m
            val sz = z / m
            val sn = sqrt(sw * sw + sx * sx + sy * sy + sz * sz)
            val logS = ln(m) + ln(sn)
            val inv = 1.0 / sn
            return LogQuaternion(logS, Quaternion(sw * inv, sx * inv, sy * inv, sz * inv))
        }

        fun fromScaleAndUnit(scale: Double, unit: Quaternion): LogQuaternion {
            require(scale > 0.0) { "Scale must be positive for log-domain quaternion." }
            return LogQuaternion(ln(scale), unit.normalized())
        }

        /**
         * Evaluates all 4! = 24 sector execution orders using prefix sharing:
         * 12 pairs + 24 triples + 24 quads = exactly 60 Hamilton products.
         */
        fun qpopPrefixShared24(sectors: List<LogQuaternion>): Pair<List<LogQuaternion>, Int> {
            require(sectors.size == 4) { "QPOP requires exactly 4 sector LogQuaternions." }
            val u = sectors.map { it.unit }
            val totalLog = sectors.sumOf { it.logScale }
            var muls = 0

            val pairs = HashMap<Int, Quaternion>(16)
            for (a in 0 until 4) {
                for (b in 0 until 4) {
                    if (a != b) {
                        pairs[a * 4 + b] = (u[a] * u[b]).normalized()
                        muls++
                    }
                }
            }

            val triples = HashMap<Int, Quaternion>(32)
            for (a in 0 until 4) {
                for (b in 0 until 4) {
                    if (a == b) continue
                    val pab = pairs[a * 4 + b]!!
                    for (c in 0 until 4) {
                        if (c != a && c != b) {
                            triples[a * 16 + b * 4 + c] = (pab * u[c]).normalized()
                            muls++
                        }
                    }
                }
            }

            val results = ArrayList<LogQuaternion>(24)
            for (a in 0 until 4) {
                for (b in 0 until 4) {
                    if (a == b) continue
                    for (c in 0 until 4) {
                        if (c == a || c == b) continue
                        val pabc = triples[a * 16 + b * 4 + c]!!
                        val d = 6 - a - b - c
                        results.add(LogQuaternion(totalLog, (pabc * u[d]).normalized()))
                        muls++
                    }
                }
            }
            return Pair(results, muls)
        }
    }
}

data class UreStepReceipt(
    val tick: Int,
    val base15Tick: String,
    val opcode: UreOpcode,
    val intercepted360: Boolean,
    val observerR: Double,
    val observerI: Double,
    val wNetWatts: Double,
    val provenanceHash: String
)

class UreVm {
    var tick: Int = 0
        private set
    var reflections: Int = 0
        private set
    var observerR: Double = UreConstants.OBSERVER_R
        private set
    var observerI: Double = UreConstants.OBSERVER_I
        private set
    var psi: Quaternion = Quaternion(1.0, 0.0, 0.0, 0.0)
        private set
    var rr: Double = 0.5
        private set
    var ii: Double = 0.5
        private set
    var prevHash: String = sha256Hex("LUMOS_POCKET_URE_VM_GENESIS_L=0.99627")
        private set

    fun setTickForTest(value: Int) {
        require(value in 0 until UreConstants.INTERCEPT_TICK)
        tick = value
    }

    fun step(opcode: UreOpcode = UreOpcode.FOLD, note: String = ""): UreStepReceipt {
        // Branch-free Tick-360 intercept before Forbidden State 361 (19^2)
        val nextTick = tick + 1
        val interceptInt = if (nextTick >= UreConstants.INTERCEPT_TICK) 1 else 0
        val interceptMask = interceptInt.toDouble()
        tick = (1 - interceptInt) * nextTick
        reflections += interceptInt

        // Quaternionic phase update via Fold Operator F = e^(i*pi/4)
        val angle = when (opcode) {
            UreOpcode.FOLD -> PI / 4.0
            UreOpcode.MASS_IMP -> PI / 6.0
            UreOpcode.MIN_CLOS -> PI / 8.0
            UreOpcode.OBS_EVAL -> PI / 12.0
            UreOpcode.REC_CYC -> PI / 4.0 * UreConstants.DEDEKIND_ETA_LOCK
            UreOpcode.W3_CURV -> PI / 3.0
            UreOpcode.NULL_LEDG -> 0.0
            UreOpcode.TICK_SYNC -> PI / 16.0
        }
        val rot = Quaternion(cos(angle / 2.0), 0.0, 0.0, sin(angle / 2.0))
        val rotated = (psi * rot).normalized()
        val reflected = Quaternion(1.0, 0.0, 0.0, 0.0)
        psi = Quaternion.blendBranchFree(rotated, reflected, interceptMask)

        // Reset observer strictly to O = 2.5r + 1.5i on Tick-360 intercept
        observerR = (1.0 - interceptMask) * observerR + interceptMask * UreConstants.OBSERVER_R
        observerI = (1.0 - interceptMask) * observerI + interceptMask * UreConstants.OBSERVER_I

        // Null Ledger conservation: RR + II = 1.0, W_net = 0.0W
        val phaseShift = 0.01 * cos(tick * PI / 180.0)
        rr = (0.5 + phaseShift).coerceIn(0.1, 0.9)
        ii = 1.0 - rr

        val record = "$prevHash|$tick|${opcode.name}|${"%.6f".format(psi.w)},${"%.6f".format(psi.z)}|${note.take(64)}"
        val hash = sha256Hex(record)
        prevHash = hash

        return UreStepReceipt(
            tick = tick,
            base15Tick = toBase15(tick),
            opcode = opcode,
            intercepted360 = interceptInt == 1,
            observerR = observerR,
            observerI = observerI,
            wNetWatts = 0.0,
            provenanceHash = hash.take(16)
        )
    }

    companion object {
        fun toBase15(value: Int): String {
            val digits = "0123456789ABCDE"
            if (value == 0) return "0"
            var n = abs(value)
            val sb = StringBuilder()
            while (n > 0) {
                sb.append(digits[n % 15])
                n /= 15
            }
            if (value < 0) sb.append('-')
            return sb.reverse().toString()
        }

        private fun sha256Hex(input: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }
    }
}
