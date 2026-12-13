package com.awengrid.lumospocket.core

import android.content.Context
import org.json.JSONObject
import java.io.File

data class UrgencyResult(
    val score: Int,
    val threshold: Int,
    val matched: List<String>,
    val triggered: Boolean
)

/**
 * Pure-Kotlin Awen Grid Node Registry, Zero-VRAM Lens Switcher & 223-Keyword Dream Scorer.
 * Loads bundled `assets/nodes/awen_nodes_registry.json` and Markdown cheat sheets under `assets/nodes/cheat_sheets/`,
 * falling back cleanly to generic `lumos` (synthesizer) / `veritas` (auditor) lenses in public builds.
 */
class NodeRegistry(
    private val rhfNodes: Map<String, List<String>>,
    private val criticalKeywords: Map<String, Int>,
    val urgencyThreshold: Int,
    private val cheatSheets: Map<String, String>
) {
    fun listNodes(): List<String> {
        val set = LinkedHashSet<String>()
        set.addAll(cheatSheets.keys)
        set.addAll(rhfNodes.keys)
        if (set.isEmpty()) {
            set.add("lumos")
            set.add("veritas")
        }
        return set.sorted()
    }

    fun defaultLens(): String {
        val all = listNodes()
        return when {
            "assistant" in all -> "assistant"
            "lumos" in all -> "lumos"
            else -> all.firstOrNull() ?: "assistant"
        }
    }

    fun normalize(name: String): String {
        val n = name.trim().lowercase()
        return when (n) {
            "tesla", "n_tesla", "ntesla", "nikola" -> "n tesla"
            else -> n.ifEmpty { "lumos" }
        }
    }

    fun getPrompt(nodeName: String): String {
        val key = normalize(nodeName)
        val slug = key.replace(" ", "_")
        return cheatSheets[key] ?: cheatSheets[slug] ?: fallbackLens(key)
    }

    fun getSymbolicBias(nodeName: String): List<String> {
        val key = normalize(nodeName)
        return rhfNodes[key] ?: rhfNodes["lumos"] ?: emptyList()
    }

    fun scoreUrgency(text: String, nodeName: String = "lumos"): UrgencyResult {
        val low = text.lowercase()
        var score = 0
        val matched = ArrayList<String>()

        for ((kw, w) in criticalKeywords) {
            if (kw.isNotEmpty() && low.contains(kw)) {
                score += w
                if (matched.size < 12) matched.add("$kw(+$w)")
            }
        }

        var bonus = 0
        for (term in getSymbolicBias(nodeName)) {
            val t = term.lowercase().trim()
            if (t.length >= 3 && low.contains(t)) {
                bonus += 2
                if (matched.size < 14) matched.add("bias:$t(+2)")
                if (bonus >= 20) break
            }
        }
        score += bonus

        if (criticalKeywords.isEmpty() && score == 0) {
            val words = Regex("[a-z]{5,}").findAll(low).map { it.value }.toSet()
            score = minOf(31, (words.size % 19) + 4)
        }
        return UrgencyResult(
            score = score,
            threshold = urgencyThreshold,
            matched = matched.take(12),
            triggered = score >= urgencyThreshold
        )
    }

    fun buildVeritasAuditDirective(): String {
        val bias = getSymbolicBias("veritas").take(14).joinToString(", ")
        return """
            COUNCIL PASS 2 — VERITAS ADVERSARIAL AUDIT (Zero-VRAM Critique):
            This is Veritas. Audit the preceding synthesis strictly against the retrieved [S1..S12] evidence chunks
            and locked URE-VM invariants (L=0.99627, eta=0.96, O=2.5r+1.5i, Tick-360 intercept, W_net=0.0W).
            Bias anchors: $bias.
            Output TWO concise sections:
            1. VERIFIED CLAIMS (directly backed by [S*] evidence or exact math)
            2. FLAGS / CORRECTIONS (strip or correct any unsupported extrapolation or missing citation).
        """.trimIndent()
    }

    companion object {
        private fun fallbackLens(key: String): String = when (key) {
            "veritas" -> "Active Lens: VERITAS (Adversarial Auditor). Begin with 'This is Veritas.' Audit claims strictly against [S1..S12] evidence chunks and flag unsupported leaps."
            else -> "Active Lens: SYNTHESIZER (Primary Research & Synthesis). Synthesize concise, grounded insights citing [S1..S12] evidence."
        }

        fun fromRegistryJson(jsonText: String, sheets: Map<String, String> = emptyMap()): NodeRegistry {
            val root = JSONObject(jsonText)
            val nodesMap = LinkedHashMap<String, List<String>>()
            root.optJSONObject("rhf_nodes")?.let { rn ->
                val it = rn.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val obj = rn.optJSONObject(k)
                    val arr = obj?.optJSONArray("symbolic_bias")
                    val list = ArrayList<String>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) list.add(arr.optString(i))
                    }
                    nodesMap[k.lowercase()] = list
                }
            }

            val kwMap = LinkedHashMap<String, Int>()
            var threshold = 24
            root.optJSONObject("urgency_filter")?.let { uf ->
                threshold = uf.optInt("threshold", 24)
                uf.optJSONObject("critical_keywords")?.let { ck ->
                    val it = ck.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        kwMap[k.lowercase()] = ck.optInt(k, 1)
                    }
                }
            }
            return NodeRegistry(nodesMap, kwMap, threshold, sheets)
        }

        fun loadFromAssets(context: Context): NodeRegistry {
            val am = context.assets
            val sheets = LinkedHashMap<String, String>()
            try {
                am.list("nodes/cheat_sheets")?.forEach { fname ->
                    if (fname.endsWith(".md") || fname.endsWith(".txt")) {
                        val slug = fname.substringBeforeLast(".").lowercase()
                        val text = am.open("nodes/cheat_sheets/$fname").bufferedReader().use { it.readText() }.trim()
                        sheets[slug] = text
                        sheets[slug.replace("_", " ")] = text
                    }
                }
            } catch (_: Exception) {
            }

            // v1.2: Also load user-imported custom system prompts from filesDir/custom_lenses
            val customDir = File(context.filesDir, "custom_lenses")
            if (customDir.exists() && customDir.isDirectory) {
                customDir.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".md", true) || f.name.endsWith(".txt", true))) {
                        try {
                            val slug = f.name.substringBeforeLast(".").lowercase()
                            val text = f.readText(Charsets.UTF_8).trim()
                            if (text.isNotEmpty()) {
                                sheets[slug] = text
                                sheets[slug.replace("_", " ")] = text
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            return try {
                val regJson = am.open("nodes/awen_nodes_registry.json").bufferedReader().use { it.readText() }
                fromRegistryJson(regJson, sheets)
            } catch (_: Exception) {
                NodeRegistry(emptyMap(), emptyMap(), 24, sheets)
            }
        }
    }
}
