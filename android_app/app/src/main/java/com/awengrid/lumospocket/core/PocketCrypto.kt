package com.awengrid.lumospocket.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sovereign Post-RSA Mobile Cryptography Module (Parity with Desktop `phase5_crypto.py` & `phase5_proofs.py`):
 *  1. Exact IETF RFC 8439 256-bit, 20-round ARX ChaCha20 block function + Section 2.3.2 self-test vector
 *  2. Authenticated encryption for private mobile notes (ChaCha20-Poly1305 AEAD on Android API 28+ with
 *     pure RFC 8439 ARX-20 + Encrypt-then-MAC HMAC-SHA256 fallback on API 26-27)
 *  3. Extended Binary Golay G_24 [24, 12, 8] forward error correction (corrects up to 3 bit flips)
 *  4. SPCS SHA-256 Merkle Accumulator (bit-for-bit identical to PC Harness `export_mobile_pack.py`)
 */
object PocketCrypto {

    private val rng = SecureRandom()

    // --- 1. IETF RFC 8439 256-bit, 20-round ARX ChaCha20 ---

    private fun rotl32(v: Int, c: Int): Int = (v shl c) or (v ushr (32 - c))

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] = s[a] + s[b]; s[d] = rotl32(s[d] xor s[a], 16)
        s[c] = s[c] + s[d]; s[b] = rotl32(s[b] xor s[c], 12)
        s[a] = s[a] + s[b]; s[d] = rotl32(s[d] xor s[a], 8)
        s[c] = s[c] + s[d]; s[b] = rotl32(s[b] xor s[c], 7)
    }

    fun chacha20BlockArx(key32: ByteArray, counter: Int, nonce12: ByteArray): ByteArray {
        require(key32.size == 32) { "ChaCha20 requires 32-byte key." }
        require(nonce12.size == 12) { "ChaCha20 requires 12-byte nonce." }

        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574

        val kb = ByteBuffer.wrap(key32).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 8) state[4 + i] = kb.int
        state[12] = counter
        val nb = ByteBuffer.wrap(nonce12).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 3) state[13 + i] = nb.int

        val w = state.copyOf()
        repeat(10) {
            // Column rounds
            quarterRound(w, 0, 4, 8, 12)
            quarterRound(w, 1, 5, 9, 13)
            quarterRound(w, 2, 6, 10, 14)
            quarterRound(w, 3, 7, 11, 15)
            // Diagonal rounds
            quarterRound(w, 0, 5, 10, 15)
            quarterRound(w, 1, 6, 11, 12)
            quarterRound(w, 2, 7, 8, 13)
            quarterRound(w, 3, 4, 9, 14)
        }

        val out = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 16) out.putInt(w[i] + state[i])
        return out.array()
    }

    fun verifyRfc8439TestVector(): Boolean {
        val key = ByteArray(32) { it.toByte() }
        val nonce = hexToBytes("000000090000004a00000000")
        val block = chacha20BlockArx(key, 1, nonce)
        val expected = hexToBytes(
            "10f1e7e4d13b5915500fdd1fa32071c4" +
                "c7d1f4c733c068030422aa9ac3d46c4e" +
                "d2826446079faa0914c2d705d98b02a2" +
                "b5129cd1de164eb9cbd083e8a2503c4e"
        )
        return MessageDigest.isEqual(block, expected)
    }

    fun generateKey256(): ByteArray = ByteArray(32).also { rng.nextBytes(it) }

    data class SealedEnvelope(
        val cipher: String,
        val nonceB64: String,
        val aadB64: String,
        val ciphertextB64: String
    )

    fun sealPrivateBytes(key32: ByteArray, plaintext: ByteArray, aad: ByteArray = "lumos_pocket".toByteArray()): SealedEnvelope {
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val b64 = Base64.getEncoder()

        // Prefer JCE ChaCha20-Poly1305 AEAD when available (Android 9+ / JDK 11+)
        try {
            val cipher = Cipher.getInstance("ChaCha20-Poly1305")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key32, "ChaCha20"), IvParameterSpec(nonce))
            if (aad.isNotEmpty()) cipher.updateAAD(aad)
            val ct = cipher.doFinal(plaintext)
            return SealedEnvelope(
                cipher = "chacha20_poly1305_aead",
                nonceB64 = b64.encodeToString(nonce),
                aadB64 = b64.encodeToString(aad),
                ciphertextB64 = b64.encodeToString(ct)
            )
        } catch (_: Exception) {
            // Pure RFC 8439 ARX-20 stream + Encrypt-then-MAC HMAC-SHA256 fallback
            val body = chacha20XorStream(key32, nonce, plaintext)
            val tag = hmacSha256(key32, nonce + aad + body)
            return SealedEnvelope(
                cipher = "rfc8439_arx20_etm_sha256",
                nonceB64 = b64.encodeToString(nonce),
                aadB64 = b64.encodeToString(aad),
                ciphertextB64 = b64.encodeToString(body + tag)
            )
        }
    }

    fun openPrivateBytes(key32: ByteArray, env: SealedEnvelope, expectedAad: ByteArray = "lumos_pocket".toByteArray()): ByteArray {
        val dec = Base64.getDecoder()
        val nonce = dec.decode(env.nonceB64)
        val aad = dec.decode(env.aadB64)
        val ct = dec.decode(env.ciphertextB64)
        require(MessageDigest.isEqual(aad, expectedAad)) { "AAD mismatch." }

        if (env.cipher == "chacha20_poly1305_aead") {
            val cipher = Cipher.getInstance("ChaCha20-Poly1305")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key32, "ChaCha20"), IvParameterSpec(nonce))
            if (aad.isNotEmpty()) cipher.updateAAD(aad)
            return cipher.doFinal(ct)
        }
        if (env.cipher == "rfc8439_arx20_etm_sha256") {
            require(ct.size >= 32) { "Truncated ciphertext." }
            val body = ct.copyOfRange(0, ct.size - 32)
            val tag = ct.copyOfRange(ct.size - 32, ct.size)
            val exp = hmacSha256(key32, nonce + aad + body)
            require(MessageDigest.isEqual(tag, exp)) { "MAC verification failed." }
            return chacha20XorStream(key32, nonce, body)
        }
        error("Unsupported cipher: ${env.cipher}")
    }

    private fun chacha20XorStream(key32: ByteArray, nonce12: ByteArray, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var offset = 0
        var counter = 1
        while (offset < input.size) {
            val block = chacha20BlockArx(key32, counter++, nonce12)
            val n = minOf(64, input.size - offset)
            for (i in 0 until n) out[offset + i] = (input[offset + i].toInt() xor block[i].toInt()).toByte()
            offset += n
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, msg: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(msg)
    }

    // --- 2. Extended Binary Golay G_24 [24, 12, 8] FEC ---

    private val golayBRows = intArrayOf(
        0b110111000101, 0b101110001011, 0b011100010111, 0b111000101101,
        0b110001011011, 0b100010110111, 0b000101101111, 0b001011011101,
        0b010110111001, 0b101101110001, 0b011011100011, 0b111111111110
    )

    private fun golayMul12(val12: Int): Int {
        var out = 0
        for (i in 0 until 12) {
            if (((val12 ushr (11 - i)) and 1) == 1) out = out xor golayBRows[i]
        }
        return out
    }

    private val golaySyndromeTable: IntArray by lazy {
        val tbl = IntArray(4096) { -1 }
        tbl[0] = 0
        fun syn(w: Int): Int = golayMul12((w ushr 12) and 0xFFF) xor (w and 0xFFF)
        for (i in 0 until 24) {
            val e = 1 shl i
            tbl[syn(e)] = e
        }
        for (i in 0 until 24) {
            for (j in i + 1 until 24) {
                val e = (1 shl i) or (1 shl j)
                val s = syn(e)
                if (tbl[s] == -1) tbl[s] = e
            }
        }
        for (i in 0 until 24) {
            for (j in i + 1 until 24) {
                for (k in j + 1 until 24) {
                    val e = (1 shl i) or (1 shl j) or (1 shl k)
                    val s = syn(e)
                    if (tbl[s] == -1) tbl[s] = e
                }
            }
        }
        tbl
    }

    fun golay24Encode12(data12: Int): Int {
        val d = data12 and 0xFFF
        return (d shl 12) or golayMul12(d)
    }

    data class GolayDecodeResult(val data12: Int, val correctedBits: Int, val ok: Boolean)

    fun golay24Decode24(word24: Int): GolayDecodeResult {
        val w = word24 and 0xFFFFFF
        val hi = (w ushr 12) and 0xFFF
        val lo = w and 0xFFF
        val syn = golayMul12(hi) xor lo
        if (syn == 0) return GolayDecodeResult(hi, 0, true)
        val err = golaySyndromeTable[syn]
        if (err == -1) return GolayDecodeResult(hi, -1, false)
        val fixed = w xor err
        return GolayDecodeResult((fixed ushr 12) and 0xFFF, Integer.bitCount(err), true)
    }

    /**
     * Byte-level Extended Binary Golay G_24 FEC framing (bit-for-bit identical to PC `phase5_crypto.golay24_encode_bytes`).
     * Prepends 4-byte big-endian length header, pads to multiple of 3 bytes, encodes each 24-bit triple into two 24-bit codewords (6 bytes).
     */
    fun golay24EncodeBytes(payload: ByteArray): ByteArray {
        val len = payload.size
        val rawLen = 4 + len
        val pad = (3 - (rawLen % 3)) % 3
        val padded = ByteArray(rawLen + pad)
        padded[0] = ((len ushr 24) and 0xFF).toByte()
        padded[1] = ((len ushr 16) and 0xFF).toByte()
        padded[2] = ((len ushr 8) and 0xFF).toByte()
        padded[3] = (len and 0xFF).toByte()
        System.arraycopy(payload, 0, padded, 4, len)

        val out = ByteArray((padded.size / 3) * 6)
        var oi = 0
        var i = 0
        while (i < padded.size) {
            val chunk24 = ((padded[i].toInt() and 0xFF) shl 16) or
                ((padded[i + 1].toInt() and 0xFF) shl 8) or
                (padded[i + 2].toInt() and 0xFF)
            val c1 = golay24Encode12((chunk24 ushr 12) and 0xFFF)
            val c2 = golay24Encode12(chunk24 and 0xFFF)
            out[oi++] = ((c1 ushr 16) and 0xFF).toByte()
            out[oi++] = ((c1 ushr 8) and 0xFF).toByte()
            out[oi++] = (c1 and 0xFF).toByte()
            out[oi++] = ((c2 ushr 16) and 0xFF).toByte()
            out[oi++] = ((c2 ushr 8) and 0xFF).toByte()
            out[oi++] = (c2 and 0xFF).toByte()
            i += 3
        }
        return out
    }

    data class GolayBytesResult(val payload: ByteArray, val correctedBits: Int, val ok: Boolean)

    fun golay24DecodeBytes(encoded: ByteArray): GolayBytesResult {
        if (encoded.size < 6 || encoded.size % 6 != 0) return GolayBytesResult(ByteArray(0), -1, false)
        val raw = ByteArray((encoded.size / 6) * 3)
        var ri = 0
        var totalFixed = 0
        var i = 0
        while (i < encoded.size) {
            val w1 = ((encoded[i].toInt() and 0xFF) shl 16) or
                ((encoded[i + 1].toInt() and 0xFF) shl 8) or
                (encoded[i + 2].toInt() and 0xFF)
            val w2 = ((encoded[i + 3].toInt() and 0xFF) shl 16) or
                ((encoded[i + 4].toInt() and 0xFF) shl 8) or
                (encoded[i + 5].toInt() and 0xFF)
            val r1 = golay24Decode24(w1)
            val r2 = golay24Decode24(w2)
            if (!r1.ok || !r2.ok) return GolayBytesResult(ByteArray(0), -1, false)
            totalFixed += r1.correctedBits + r2.correctedBits
            val pair = (r1.data12 shl 12) or r2.data12
            raw[ri++] = ((pair ushr 16) and 0xFF).toByte()
            raw[ri++] = ((pair ushr 8) and 0xFF).toByte()
            raw[ri++] = (pair and 0xFF).toByte()
            i += 6
        }
        if (raw.size < 4) return GolayBytesResult(ByteArray(0), -1, false)
        val origLen = ((raw[0].toInt() and 0xFF) shl 24) or
            ((raw[1].toInt() and 0xFF) shl 16) or
            ((raw[2].toInt() and 0xFF) shl 8) or
            (raw[3].toInt() and 0xFF)
        if (origLen < 0 || origLen > raw.size - 4) return GolayBytesResult(ByteArray(0), -1, false)
        return GolayBytesResult(raw.copyOfRange(4, 4 + origLen), totalFixed, true)
    }

    /** v1.3 Syntonic 256-bit AEAD key derivation matching PC `pocket_sync._derive_syntonic_key()`. */
    fun deriveSyntonicKey(pskToken: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest("LUMOS_SYNTONIC_V13:${pskToken.trim()}".toByteArray(Charsets.UTF_8))
    }

    // --- 3. SPCS SHA-256 Merkle Accumulator (exact match with PC Harness `phase5_proofs.py`) ---

    fun spcsMerkleRoot(leafPayloads: List<ByteArray>): String {
        var cur = if (leafPayloads.isEmpty()) {
            listOf(sha256Hex(byteArrayOf(0x00) + "EMPTY".toByteArray(Charsets.UTF_8)))
        } else {
            leafPayloads.map { sha256Hex(byteArrayOf(0x00) + it) }
        }
        while (cur.size > 1) {
            val padded = if (cur.size % 2 == 1) cur + cur.last() else cur
            val next = ArrayList<String>(padded.size / 2)
            var i = 0
            while (i < padded.size) {
                val combined = byteArrayOf(0x01) + hexToBytes(padded[i]) + hexToBytes(padded[i + 1])
                next.add(sha256Hex(combined))
                i += 2
            }
            cur = next
        }
        return cur.first()
    }

    fun sha256Hex(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(data).joinToString("") { "%02x".format(it) }
    }

    fun hexToBytes(hex: String): ByteArray {
        val len = hex.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
