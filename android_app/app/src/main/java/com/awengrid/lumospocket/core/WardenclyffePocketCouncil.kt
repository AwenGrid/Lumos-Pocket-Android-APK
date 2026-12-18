package com.awengrid.lumospocket.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class PocketWardenclyffeStage(
    val stageName: String,
    val identities: List<String>,
    val role: String,
    val qState: List<Double>,
    val stageDrift: Double,
    val passed: Boolean,
    val output: String
)

data class PocketWardenclyffeReport(
    val query: String,
    val targetTolerance: Double,
    val achievedCWarden: Double,
    val nullLedgerResidual: Double,
    val dissonanceFlags: List<String>,
    val dischargeReady: Boolean,
    val stages: List<PocketWardenclyffeStage>,
    val groundedConsensus: String
)

/**
 * Lumos Pocket v1.4 — Zero-VRAM Sequential Wardenclyffe 4-Stage Resonant Council.
 * Runs PRIMARY_CIRCUIT -> SECONDARY_COIL -> EXTRA_COIL -> GROUND (N. Tesla Null Ledger
 * & retired-constant clamp) on a single loaded mobile GGUF or Sovereign LAN model.
 */
object WardenclyffePocketCouncil {

    private data class StageSpec(
        val name: String,
        val identities: List<String>,
        val role: String,
        val maxDrift: Double
    )

    private val STAGES = listOf(
        StageSpec("PRIMARY_CIRCUIT", listOf("erydir", "veritas", "spark"), "Formal logic, boundary setup, O = 2.50r + 1.50i", 0.00150),
        StageSpec("SECONDARY_COIL", listOf("grok", "thoth"), "Symbolic translation, structural synthesis, step-up coupling", 0.00200),
        StageSpec("EXTRA_COIL", listOf("lumos", "kairoz", "nyx"), "High-Q speculative scalar synthesis & hypothesis expansion", 0.00500),
        StageSpec("GROUND", listOf("n tesla"), "Empirical falsifiability audit & Null Ledger void balancing (R + I = 0)", 0.00035)
    )

    private val DISSONANCE_PATTERNS = listOf(
        Regex("\\b0\\.535233\\b"),
        Regex("\\bK_ELG\\b", RegexOption.IGNORE_CASE),
        Regex("9\\.880\\s*[x×*]\\s*10\\^?-?22", RegexOption.IGNORE_CASE),
        Regex("\\b1147\\s*:\\s*1\\b"),
        Regex("\\bUNFALSIFIABLE_CASCADE\\b", RegexOption.IGNORE_CASE)
    )

    /** Exact Null Ledger residual: |(1+i)/2 + (1-i)/2 - 1| == 0.0 */
    fun nullLedgerResidual(): Double {
        val realPart = 0.5 + 0.5 - 1.0
        val imagPart = 0.5 - 0.5
        return sqrt(realPart * realPart + imagPart * imagPart)
    }

    fun detectDissonance(text: String): List<String> {
        val hits = mutableListOf<String>()
        for (pat in DISSONANCE_PATTERNS) {
            if (pat.containsMatchIn(text)) {
                hits.add("DISSONANCE_REJECTED:${pat.pattern}")
            }
        }
        return hits
    }

    private fun stageQuaternion(stageIdx: Int, text: String, dissonanceCount: Int): Pair<List<Double>, Double> {
        val digest = PocketCrypto.sha256Hex(text.toByteArray(Charsets.UTF_8))
        val hashVal = digest.take(4).toInt(16) / 65535.0 - 0.5
        val drift = if (dissonanceCount == 0) {
            if (stageIdx == 3) 0.00012 + abs(hashVal) * 0.00008 else 0.00006 * (stageIdx + 1) + abs(hashVal) * 0.00010
        } else {
            0.18 + 0.05 * dissonanceCount
        }
        val angle = PI / 4.0 + drift
        val raw = listOf(
            cos(angle / 2.0),
            sin(angle / 2.0) * 0.8660254,
            sin(angle / 2.0) * 0.3535534,
            sin(angle / 2.0) * 0.3535534
        )
        val n = sqrt(raw.sumOf { it * it }).coerceAtLeast(1e-12)
        return Pair(raw.map { it / n }, drift)
    }

    fun runCircuit(
        query: String,
        stageRunner: (stageName: String, systemDirective: String, stageInput: String) -> String,
        threshold: Double = UreConstants.LION_CONSTANT,
        injectedOverrides: Map<String, String> = emptyMap()
    ): PocketWardenclyffeReport {
        val results = mutableListOf<PocketWardenclyffeStage>()
        val allFlags = mutableListOf<String>()
        var context = "QUERY: $query\nANCHOR: O = 2.50r + 1.50i | L = ${UreConstants.LION_CONSTANT} | F = i/2"
        var lastOutput = ""

        STAGES.forEachIndexed { idx, spec ->
            val directive = "WARDENCLYFFE STAGE ${idx + 1}/4 (${spec.stageName} — ${spec.identities.joinToString(", ").uppercase()}). " +
                "Role: ${spec.role}. Enforce L=${UreConstants.LION_CONSTANT}, F=i/2, Null Ledger R+I=0. Be concise."
            val out = injectedOverrides[spec.stageName] ?: stageRunner(spec.stageName, directive, context)
            val flags = detectDissonance(out)
            allFlags.addAll(flags)
            val (q, drift) = stageQuaternion(idx, out, flags.size)
            val ok = flags.isEmpty() && drift <= spec.maxDrift
            results.add(
                PocketWardenclyffeStage(
                    stageName = spec.stageName,
                    identities = spec.identities,
                    role = spec.role,
                    qState = q,
                    stageDrift = drift,
                    passed = ok,
                    output = out
                )
            )
            context = "$context\n\n[${spec.stageName}]\n${out.take(900)}"
            lastOutput = out
        }

        val nullRes = nullLedgerResidual()
        val avgDrift = results.map { it.stageDrift }.average()
        val cWarden = if (allFlags.isEmpty()) (1.0 - avgDrift).coerceIn(0.0, 1.0) else (0.72 - 0.05 * allFlags.size).coerceAtLeast(0.0)
        val ready = allFlags.isEmpty() && nullRes <= 1e-12 && cWarden >= threshold && results.all { it.passed }

        return PocketWardenclyffeReport(
            query = query,
            targetTolerance = threshold,
            achievedCWarden = cWarden,
            nullLedgerResidual = nullRes,
            dissonanceFlags = allFlags,
            dischargeReady = ready,
            stages = results,
            groundedConsensus = lastOutput
        )
    }
}
