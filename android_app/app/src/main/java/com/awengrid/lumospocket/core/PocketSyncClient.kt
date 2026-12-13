package com.awengrid.lumospocket.core

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

data class SyncResult(
    val ok: Boolean,
    val message: String,
    val payloadJson: String = ""
)

/**
 * v1.2 Wireless Workstation-to-Pocket Sync Client (`--pocket-sync` companion).
 *
 * Security Invariants:
 *  - Reuses `InferenceRouter.validateLanUrl()` so ONLY loopback & RFC 1918 private Wi-Fi IPs
 *    (10/8, 172.16/12, 192.168/16) are ever contacted. Public IPs & domains are rejected.
 *  - Authenticates with PC's `X-Lumos-Sync-Token` pairing PSK.
 *  - Computes canonical sorted-key JSON leaves & SPCS SHA-256 Merkle Root bit-for-bit identical
 *    to PC Harness v1.2 `pocket_sync.py`.
 */
object PocketSyncClient {

    private fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Exact match with Python `json.dumps(n, sort_keys=True, separators=(",", ":"))`
     * for keys ("lens", "note_id", "text") in alphabetical order.
     */
    fun canonicalNoteLeaf(note: MobilePrivateNote): String =
        """{"lens":"${escapeJson(note.lens)}","note_id":"${escapeJson(note.noteId)}","text":"${escapeJson(note.text)}"}"""

    fun buildSignedUplinkPayload(notes: List<MobilePrivateNote>): Pair<String, String> {
        val leafStrings = notes.map { canonicalNoteLeaf(it) }
        val spcsRoot = PocketCrypto.spcsMerkleRoot(leafStrings.map { it.toByteArray(Charsets.UTF_8) })
        val payload = """{"notes":[${leafStrings.joinToString(",")}],"spcs_merkle_root":"$spcsRoot"}"""
        return Pair(payload, spcsRoot)
    }

    fun checkPcStatus(syncBaseUrl: String, pskToken: String): SyncResult {
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")
        val url = "${syncBaseUrl.trim().trimEnd('/')}/status"
        return executeGet(url, pskToken)
    }

    fun pullSentinelFromPc(syncBaseUrl: String, pskToken: String): SyncResult {
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")
        val url = "${syncBaseUrl.trim().trimEnd('/')}/sentinel"
        return executeGet(url, pskToken)
    }

    fun pushNotesToPc(syncBaseUrl: String, pskToken: String, notes: List<MobilePrivateNote>): SyncResult {
        if (notes.isEmpty()) return SyncResult(false, "No local private notes to push.")
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")

        val (body, spcsRoot) = buildSignedUplinkPayload(notes)
        val url = "${syncBaseUrl.trim().trimEnd('/')}/uplink/notes"
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Lumos-Sync-Token", pskToken.trim())
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) {
                val obj = JSONObject(respText)
                val ingested = obj.optInt("ingested", notes.size)
                SyncResult(true, "Pushed $ingested note(s) to PC (SPCS ${spcsRoot.take(12)}...)", respText)
            } else {
                SyncResult(false, "PC Sync rejected ($code): ${respText.take(180)}", respText)
            }
        } catch (e: Exception) {
            SyncResult(false, "PC Sync error: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun executeGet(url: String, pskToken: String): SyncResult {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 15000
            setRequestProperty("X-Lumos-Sync-Token", pskToken.trim())
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) SyncResult(true, "OK ($code)", respText)
            else SyncResult(false, "PC Sync HTTP $code: ${respText.take(160)}", respText)
        } catch (e: Exception) {
            SyncResult(false, "PC Sync unreachable: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }
}
