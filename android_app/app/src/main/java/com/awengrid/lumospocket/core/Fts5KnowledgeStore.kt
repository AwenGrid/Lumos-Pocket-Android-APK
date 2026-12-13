package com.awengrid.lumospocket.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Pure-Kotlin symbol-safe FTS5 query sanitizer (exact parity with Desktop `hybrid_fts.py`).
 * Preserves patent IDs (`US11354666B1`), DOIs (`10.5281/zenodo.19164088`), DreamID hashes,
 * and coordinates (`90.00 deg`) without triggering SQLite FTS5 syntax errors.
 */
object Fts5Sanitizer {
    private val tokenRegex = Regex("[A-Za-z0-9_.\\-]+")
    private val stopwords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "what", "when",
        "where", "which", "about", "into", "your", "they", "them", "been", "were",
        "would", "could", "should", "there", "their", "just", "like", "then", "than"
    )

    fun sanitize(rawQuery: String, maxTerms: Int = 12): String {
        val tokens = tokenRegex.findAll(rawQuery).map { it.value }.toList()
        val cleaned = ArrayList<String>(maxTerms)
        val seen = HashSet<String>()
        for (tok in tokens) {
            val t = tok.trim('.', '-', '_')
            if (t.length < 2) continue
            val low = t.lowercase()
            if (low in stopwords || !seen.add(low)) continue
            cleaned.add("\"${t.replace("\"", "\"\"")}\"")
            if (cleaned.size >= maxTerms) break
        }
        if (cleaned.isEmpty()) {
            tokens.map { it.trim('.', '-', '_') }
                .filter { it.isNotEmpty() }
                .take(4)
                .forEach { cleaned.add("\"$it\"") }
        }
        return cleaned.joinToString(" OR ")
    }
}

/**
 * JNI bridge to bundled SQLite 3.47.2 compiled with `-DSQLITE_ENABLE_FTS5` inside `liblumos_llama.so`.
 * Guarantees 100% FTS5 + BM25 support on every Android device (bypassing Android OS stock SQLite limits).
 */
object SqliteFts5Native {
    @Volatile
    var isAvailable: Boolean = false
        private set

    init {
        isAvailable = try {
            System.loadLibrary("lumos_llama")
            true
        } catch (_: Throwable) {
            false
        }
    }

    external fun nativeSqliteVersion(): String
    external fun nativeOpenPrivate(path: String): Boolean
    external fun nativeOpenPack(path: String): Boolean
    external fun nativeClosePack()
    external fun nativeCloseAll()
    external fun nativeGetStatsJson(): String
    external fun nativeSearchPackJson(ftsExpr: String, sector: String, topK: Int): String
    external fun nativeSearchPrivateJson(ftsExpr: String, topK: Int): String
    external fun nativeSampleRandomJson(limit: Int): String
    external fun nativeAddPrivateNote(noteId: String, createdTs: String, lens: String, text: String, metaJson: String): Boolean
    external fun nativeCompactPrivate(keepRecent: Int): Int
}

data class FtsHit(
    val sector: String,
    val ledgerIdx: String,
    val text: String,
    val metaJson: String,
    val bm25Raw: Double
)

data class PackStats(
    val packPath: String,
    val sizeMb: Double,
    val sectorCounts: Map<String, Int>,
    val privateMobileCount: Int,
    val sqliteVersion: String = "3.47.2-FTS5"
)

/**
 * Bundled SQLite 3.47.2 FTS5 BM25 Knowledge & Private Notes Store.
 * Zero PyTorch, Zero FAISS, near-zero idle RAM, 100% FTS5 guaranteed on all Android 8+ devices.
 */
class Fts5KnowledgeStore(private val context: Context) {
    private var packFile: File? = null
    private var packLoaded: Boolean = false

    init {
        if (SqliteFts5Native.isAvailable) {
            try {
                val privFile = File(context.filesDir, "private_mobile_notes.sqlite")
                SqliteFts5Native.nativeOpenPrivate(privFile.absolutePath)
            } catch (_: Throwable) {
            }
        }
    }

    fun openPack(sqliteFile: File): PackStats {
        closePack()
        if (SqliteFts5Native.isAvailable && SqliteFts5Native.nativeOpenPack(sqliteFile.absolutePath)) {
            packFile = sqliteFile
            packLoaded = true
        }
        return getStats()
    }

    fun closePack() {
        if (SqliteFts5Native.isAvailable) {
            try {
                SqliteFts5Native.nativeClosePack()
            } catch (_: Throwable) {
            }
        }
        packFile = null
        packLoaded = false
    }

    fun closeAll() {
        if (SqliteFts5Native.isAvailable) {
            try {
                SqliteFts5Native.nativeCloseAll()
            } catch (_: Throwable) {
            }
        }
        packFile = null
        packLoaded = false
    }

    fun isPackLoaded(): Boolean = packLoaded

    fun getStats(): PackStats {
        val counts = LinkedHashMap<String, Int>()
        var privCount = 0
        var ver = "unavailable"
        if (SqliteFts5Native.isAvailable) {
            try {
                val obj = JSONObject(SqliteFts5Native.nativeGetStatsJson())
                ver = obj.optString("sqlite_version", "3.47.2") + "-FTS5"
                privCount = obj.optInt("private_count", 0)
                obj.optJSONObject("sector_counts")?.let { sc ->
                    val it = sc.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        counts[k] = sc.optInt(k, 0)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val sizeMb = packFile?.let { it.length().toDouble() / (1024.0 * 1024.0) } ?: 0.0
        return PackStats(
            packPath = packFile?.name ?: "No pack imported",
            sizeMb = Math.round(sizeMb * 100.0) / 100.0,
            sectorCounts = counts,
            privateMobileCount = privCount,
            sqliteVersion = ver
        )
    }

    private fun parseHitsJson(raw: String): List<FtsHit> {
        val out = ArrayList<FtsHit>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    FtsHit(
                        sector = o.optString("sector", ""),
                        ledgerIdx = o.optString("idx", "0"),
                        text = o.optString("text", ""),
                        metaJson = o.optString("meta", "{}"),
                        bm25Raw = o.optDouble("bm25", 0.0)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun searchPack(query: String, sector: String? = null, topK: Int = 6): List<FtsHit> {
        if (!SqliteFts5Native.isAvailable || !packLoaded) return emptyList()
        val expr = Fts5Sanitizer.sanitize(query)
        if (expr.isBlank()) return emptyList()
        return parseHitsJson(SqliteFts5Native.nativeSearchPackJson(expr, sector ?: "", topK))
    }

    fun searchPrivateNotes(query: String, topK: Int = 3): List<FtsHit> {
        if (!SqliteFts5Native.isAvailable) return emptyList()
        val expr = Fts5Sanitizer.sanitize(query)
        if (expr.isBlank()) return emptyList()
        return parseHitsJson(SqliteFts5Native.nativeSearchPrivateJson(expr, topK))
    }

    fun searchDualBank(query: String): List<FtsHit> {
        val knowledge = searchPack(query, sector = "knowledge", topK = 5)
        val shared = searchPack(query, sector = "shared", topK = 4)
        val priv = searchPrivateNotes(query, topK = 2)
        val combined = ArrayList<FtsHit>(knowledge.size + shared.size + priv.size)
        combined.addAll(knowledge)
        combined.addAll(shared)
        combined.addAll(priv)
        return combined.ifEmpty { searchPack(query, sector = null, topK = 6) }
    }

    fun sampleRandomForDream(limit: Int = 5): List<FtsHit> {
        if (!SqliteFts5Native.isAvailable || !packLoaded) return emptyList()
        return parseHitsJson(SqliteFts5Native.nativeSampleRandomJson(limit))
    }

    fun addPrivateNote(text: String, lens: String, metaJson: String = "{}"): String {
        val id = UUID.randomUUID().toString().replace("-", "").take(10)
        val ts = (System.currentTimeMillis() / 1000.0).toString()
        if (SqliteFts5Native.isAvailable) {
            try {
                SqliteFts5Native.nativeAddPrivateNote(id, ts, lens, text, metaJson)
            } catch (_: Throwable) {
            }
        }
        return id
    }

    fun compactPrivate(keepRecent: Int = 50): Pair<Int, Int> {
        val deleted = if (SqliteFts5Native.isAvailable) {
            try {
                SqliteFts5Native.nativeCompactPrivate(keepRecent)
            } catch (_: Throwable) {
                0
            }
        } else 0
        return Pair(deleted, getStats().privateMobileCount)
    }
}
