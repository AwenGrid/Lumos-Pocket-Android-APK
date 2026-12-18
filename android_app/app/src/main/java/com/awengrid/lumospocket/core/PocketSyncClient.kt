package com.awengrid.lumospocket.core

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.security.SecureRandom
import java.util.Base64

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

    /**
     * v1.3 Four-Tuned Syntonic Combination Lock Frame (Tesla U.S. Patents 645,576 & 649,621):
     *   Circuit 1: Pendinium prime p == 1 (mod 12) + CSPRNG single-use nonce
     *   Circuit 2: Shared UTC-derived Base-15 Time-Slot Window (0..359, rejects 361)
     *   Circuit 3: SPCS SHA-256 Merkle Root + Extended Binary Golay G_24 FEC header
     *   Circuit 4: Constant-time RFC 8439 ChaCha20-Poly1305 / ARX-20 AEAD bound via AAD
     */
    fun buildSyntonicUplinkFrame(
        notes: List<MobilePrivateNote>,
        pskToken: String,
        gatePrime: Int = 73,
        nowUtcSec: Long = System.currentTimeMillis() / 1000L
    ): Pair<String, String> {
        val (slot, slotB15) = UreVm.currentBase15TimeSlot(nowUtcSec)
        val nonceBytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val nonceHex = nonceBytes.joinToString("") { "%02x".format(it) }

        val leafStrings = notes.map { canonicalNoteLeaf(it) }
        val spcsRoot = PocketCrypto.spcsMerkleRoot(leafStrings.map { it.toByteArray(Charsets.UTF_8) })
        val golayB64 = Base64.getEncoder().encodeToString(PocketCrypto.golay24EncodeBytes(PocketCrypto.hexToBytes(spcsRoot)))

        val key32 = PocketCrypto.deriveSyntonicKey(pskToken)
        val aad = "SYNTONIC_V13|p=$gatePrime|slot=$slot|nonce=$nonceHex|root=$spcsRoot".toByteArray(Charsets.UTF_8)
        val plaintext = """{"notes":[${leafStrings.joinToString(",")}]}""".toByteArray(Charsets.UTF_8)
        val aead = PocketCrypto.sealPrivateBytes(key32, plaintext, aad)

        val aeadJson = """{"cipher":"${aead.cipher}","key_bits":256,"arx_rounds":20,"nonce_b64":"${aead.nonceB64}","aad_b64":"${aead.aadB64}","ciphertext_b64":"${aead.ciphertextB64}"}"""
        val frameJson = """{"protocol":"syntonic_4circuit_v1.3","circuit1_pendinium_prime":$gatePrime,"circuit1_nonce":"$nonceHex","circuit2_utc_slot":$slot,"circuit2_base15_slot":"$slotB15","circuit3_spcs_root":"$spcsRoot","circuit3_golay_g24_b64":"$golayB64","circuit4_aead":$aeadJson}"""
        return Pair(frameJson, spcsRoot)
    }

    /**
     * v1.3 Paper X / Protocol B Optical Bench Telemetry Validator (`bench_telemetry.json`).
     * Validates pre-registered Project Anchor 2027 Gates B1, B2, and B3 offline on mobile.
     */
    fun validateBenchTelemetryJson(rawJson: String): SyncResult {
        return try {
            val o = JSONObject(rawJson)
            val required = listOf("lambda_nm", "slm_angle_deg", "c3_contrast", "phi3_deg", "dop_tot", "delta_phi_rad", "pressure_torr", "coupler_swapped", "temp_c")
            val missing = required.filter { !o.has(it) }
            if (missing.isNotEmpty()) return SyncResult(false, "INVALID_SCHEMA: missing ${missing.joinToString(",")}")
            val tier = o.optInt("tier", 1)
            val b1 = o.getDouble("c3_contrast") > 0.00027 && kotlin.math.abs(o.getDouble("phi3_deg")) < 15.0
            val b2Thresh = if (tier >= 3) 1.01e-4 else 5.05e-3
            val b2 = (1.0 - o.getDouble("dop_tot")) > b2Thresh
            val b3Thresh = if (tier >= 3) 1.58e-7 else 1.47e-4
            val b3 = kotlin.math.abs(o.getDouble("delta_phi_rad")) > b3Thresh && o.getBoolean("coupler_swapped") && o.getDouble("pressure_torr") < 1e-5
            val verdict = if (b1 && b2 && b3) "PASS" else "NULL_HELD"
            SyncResult(true, "Paper X Bench Telemetry [$verdict] | Tier $tier | B1=$b1 B2=$b2 B3=$b3", rawJson)
        } catch (e: Exception) {
            SyncResult(false, "Bench telemetry parse error: ${e.message}")
        }
    }

    fun pushSyntonicNotesToPc(syncBaseUrl: String, pskToken: String, notes: List<MobilePrivateNote>): SyncResult {
        if (notes.isEmpty()) return SyncResult(false, "No local private notes to push.")
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")

        val (body, spcsRoot) = buildSyntonicUplinkFrame(notes, pskToken)
        val url = "${syncBaseUrl.trim().trimEnd('/')}/uplink/syntonic"
        val conn = (URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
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
                SyncResult(true, "4-Circuit Syntonic pushed $ingested note(s) (SPCS ${spcsRoot.take(12)}...)", respText)
            } else {
                SyncResult(false, "Syntonic Sync rejected ($code): ${respText.take(180)}", respText)
            }
        } catch (e: Exception) {
            SyncResult(false, "Syntonic Sync error: ${e.message}")
        } finally {
            conn.disconnect()
        }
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

    /**
     * v1.5 Phone <-> PC LAN Grimoire Sync (`GET /grimoire/latest`, RFC 1918 locked).
     * Pulls PC's cached NOAA/USGS/NASA/Schumann/Weather/RHC snapshot over local Wi-Fi while phone stays off-internet.
     */
    fun pullGrimoireFromPc(syncBaseUrl: String, pskToken: String): SyncResult {
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")
        val url = "${syncBaseUrl.trim().trimEnd('/')}/grimoire/latest"
        return executeGet(url, pskToken)
    }

    /**
     * v1.4 Phone <-> PC Node Mailbox Sync (`GET /mailbox` & `POST /mailbox`, RFC 1918 locked).
     */
    fun pullMailboxFromPc(syncBaseUrl: String, pskToken: String, recipient: String = ""): SyncResult {
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")
        val base = syncBaseUrl.trim().trimEnd('/')
        val cleanTo = recipient.trim().lowercase()
        val url = if (cleanTo.isNotEmpty()) "$base/mailbox?to=$cleanTo" else "$base/mailbox"
        return executeGet(url, pskToken)
    }

    fun sendMailboxToPc(
        syncBaseUrl: String,
        pskToken: String,
        sender: String,
        recipient: String,
        bodyText: String
    ): SyncResult {
        if (bodyText.isBlank()) return SyncResult(false, "Mailbox message cannot be empty.")
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")
        val url = "${syncBaseUrl.trim().trimEnd('/')}/mailbox"
        val payload = """{"from":"${escapeJson(sender.trim().ifEmpty { "pocket" })}","to":"${escapeJson(recipient.trim().ifEmpty { "lumos" })}","body":"${escapeJson(bodyText.trim())}"}"""
        val conn = (URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 6000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Lumos-Sync-Token", pskToken.trim())
        }
        return try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) SyncResult(true, "Sent mail to @${recipient.trim().lowercase()} on PC.", respText)
            else SyncResult(false, "PC Mailbox rejected ($code): ${respText.take(160)}", respText)
        } catch (e: Exception) {
            SyncResult(false, "PC Mailbox error: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    fun pushNotesToPc(syncBaseUrl: String, pskToken: String, notes: List<MobilePrivateNote>): SyncResult {
        if (notes.isEmpty()) return SyncResult(false, "No local private notes to push.")
        val (okUrl, reason) = InferenceRouter.validateLanUrl(syncBaseUrl)
        if (!okUrl) return SyncResult(false, "AIR-GAP SSRF BLOCK: $reason")

        val (body, spcsRoot) = buildSignedUplinkPayload(notes)
        val url = "${syncBaseUrl.trim().trimEnd('/')}/uplink/notes"
        val conn = (URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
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
        val conn = (URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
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
