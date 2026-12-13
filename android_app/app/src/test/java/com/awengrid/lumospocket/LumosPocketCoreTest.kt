package com.awengrid.lumospocket

import com.awengrid.lumospocket.core.AssociatorReranker
import com.awengrid.lumospocket.core.DeviceGuard
import com.awengrid.lumospocket.core.Fts5Sanitizer
import com.awengrid.lumospocket.core.FtsHit
import com.awengrid.lumospocket.core.InferenceRouter
import com.awengrid.lumospocket.core.LogQuaternion
import com.awengrid.lumospocket.core.MobilePrivateNote
import com.awengrid.lumospocket.core.NodeRegistry
import com.awengrid.lumospocket.core.Octonion
import com.awengrid.lumospocket.core.PocketCrypto
import com.awengrid.lumospocket.core.PocketSyncClient
import com.awengrid.lumospocket.core.Quaternion
import com.awengrid.lumospocket.core.UreOpcode
import com.awengrid.lumospocket.core.UreVm
import com.awengrid.lumospocket.core.WitnessMobileGate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumosPocketCoreTest {

    @Test
    fun testUreVmTick360InterceptAndQpop60Products() {
        val vm = UreVm()
        vm.setTickForTest(359)
        val receipt = vm.step(UreOpcode.FOLD, "tick360_guard")
        assertTrue(receipt.intercepted360)
        assertEquals(0, receipt.tick)
        assertEquals(1, vm.reflections)
        assertEquals(2.5, receipt.observerR, 1e-9)
        assertEquals(1.5, receipt.observerI, 1e-9)
        assertEquals(0.0, receipt.wNetWatts, 1e-9)

        val sectors = listOf(
            LogQuaternion.fromScaleAndUnit(1e-200, Quaternion(1.0, 0.0, 0.0, 0.0)),
            LogQuaternion.fromScaleAndUnit(1e+200, Quaternion(0.0, 1.0, 0.0, 0.0)),
            LogQuaternion.fromScaleAndUnit(1e-150, Quaternion(0.0, 0.0, 1.0, 0.0)),
            LogQuaternion.fromScaleAndUnit(1e+150, Quaternion(0.0, 0.0, 0.0, 1.0))
        )
        val (perms, muls) = LogQuaternion.qpopPrefixShared24(sectors)
        assertEquals(24, perms.size)
        assertEquals(60, muls)
    }

    @Test
    fun testRfc8439ArxChaCha20AndGolay24AndSpcsMerkle() {
        assertTrue("IETF RFC 8439 Section 2.3.2 vector must pass bit-for-bit", PocketCrypto.verifyRfc8439TestVector())

        val key = PocketCrypto.generateKey256()
        val msg = "Lumos Pocket sovereign note 465Hz L=0.99627".toByteArray(Charsets.UTF_8)
        val sealed = PocketCrypto.sealPrivateBytes(key, msg)
        val opened = PocketCrypto.openPrivateBytes(key, sealed)
        assertArrayEquals(msg, opened)

        // Golay G_24 corrects 3 simultaneous bit flips
        val cw = PocketCrypto.golay24Encode12(0xA5C)
        val corrupted = cw xor (1 shl 0) xor (1 shl 9) xor (1 shl 22)
        val decoded = PocketCrypto.golay24Decode24(corrupted)
        assertTrue(decoded.ok)
        assertEquals(3, decoded.correctedBits)
        assertEquals(0xA5C, decoded.data12)

        // SPCS Merkle root sensitivity
        val r1 = PocketCrypto.spcsMerkleRoot(listOf("a".toByteArray(), "b".toByteArray(), "c".toByteArray()))
        val r2 = PocketCrypto.spcsMerkleRoot(listOf("a".toByteArray(), "b".toByteArray(), "d".toByteArray()))
        assertNotEquals(r1, r2)
    }

    @Test
    fun testFts5SymbolSafeSanitizer() {
        val expr = Fts5Sanitizer.sanitize("Check patent US11354666B1 & Regulus 90.00° doi:10.5281/zenodo.19164088!")
        assertTrue(expr.contains("\"US11354666B1\""))
        assertTrue(expr.contains("\"90.00\""))
        assertTrue(expr.contains("\"10.5281\""))
        assertFalse(expr.contains("°"))
    }

    @Test
    fun testDeviceRamGuardBlocks7bOn8GbPhone() {
        val gb = 1024L * 1024L * 1024L
        // 2B int4 (~1.6 GB) allowed on 8 GB phone with 4.2 GB free
        assertTrue(DeviceGuard.canLoadGgufOnDevice((1.6 * gb).toLong(), 8192L, 4200L).first)
        // 7B Q4 (~4.8 GB) blocked on 8 GB phone
        assertFalse(DeviceGuard.canLoadGgufOnDevice((4.8 * gb).toLong(), 8192L, 5000L).first)
    }

    @Test
    fun testSovereignLanSsrfGuard() {
        assertTrue(InferenceRouter.validateLanUrl("http://127.0.0.1:11434/v1").first)
        assertTrue(InferenceRouter.validateLanUrl("http://192.168.1.42:1234/v1").first)
        assertTrue(InferenceRouter.validateLanUrl("http://10.0.0.5:1234/v1").first)
        assertFalse(InferenceRouter.validateLanUrl("https://api.openai.com/v1").first)
        assertFalse(InferenceRouter.validateLanUrl("http://8.8.8.8:1234/v1").first)
        assertFalse(InferenceRouter.validateLanUrl("file:///etc/passwd").first)
    }

    @Test
    fun testNodeRegistryUrgencyScoring() {
        val sampleJson = """
            {
              "rhf_nodes": {
                "lumos": { "symbolic_bias": ["regulus", "hopfion", "quaternionic"] }
              },
              "urgency_filter": {
                "threshold": 24,
                "critical_keywords": { "regulus": 15, "hopfion": 12 }
              }
            }
        """.trimIndent()
        val reg = NodeRegistry.fromRegistryJson(sampleJson)
        val res = reg.scoreUrgency("Regulus alignment confirms hopfion quaternionic lock", "lumos")
        assertTrue(res.triggered)
        assertTrue(res.score >= 27)
    }

    @Test
    fun testAssociatorRerankerProtectsExactAnchors() {
        val cands = listOf(
            FtsHit("knowledge", "0", "Unrelated grocery shopping list apples bananas.", "{}", -1.0),
            FtsHit("knowledge", "1", "Regulus quaternionic hopfion harmonic alignment Paper VII.", "{}", -0.9),
            FtsHit("knowledge", "2", "Patent US11354666B1 exact archival entry.", "{}", -1.1)
        )
        val ranked = AssociatorReranker.rerank(
            candidates = cands,
            query = "Regulus hopfion US11354666B1",
            nodeBiasTerms = listOf("quaternionic", "harmonic", "alignment"),
            crossSectorTerms = listOf("regulus", "hopfion", "paper"),
            topK = 3
        )
        assertEquals(3, ranked.size)
        // Triadic aligned chunk outranks unrelated noise
        val idxAligned = ranked.indexOfFirst { it.ledgerIdx == "1" }
        val idxNoise = ranked.indexOfFirst { it.ledgerIdx == "0" }
        assertTrue(idxAligned < idxNoise)
    }

    @Test
    fun testOctonionMoufangAlternativityAndWitnessMobileGate() {
        val x = Octonion(Quaternion(0.5, 0.2, -0.3, 0.4), Quaternion(-0.1, 0.4, 0.2, -0.3)).normalized()
        val y = Octonion(Quaternion(-0.3, 0.4, 0.1, -0.2), Quaternion(0.5, -0.2, 0.3, 0.1)).normalized()
        val z = Octonion(Quaternion(0.2, -0.1, 0.6, 0.2), Quaternion(0.3, 0.1, -0.4, 0.2)).normalized()
        // Moufang alternativity: [x,x,y] == 0 and [x,y,y] == 0
        assertTrue(Octonion.associator(x, x, y).norm() < 1e-12)
        assertTrue(Octonion.associator(x, y, y).norm() < 1e-12)
        // Genuine non-associativity on distinct octonions: [x,y,z] != 0
        assertTrue(Octonion.associator(x, y, z).norm() > 1e-4)

        val vm = UreVm()
        val verdict = WitnessMobileGate.verify(vm, stepIndex = 1, cryptoSelfTestOk = PocketCrypto.verifyRfc8439TestVector())
        assertTrue(verdict.allPassed)
        assertEquals(6, verdict.stagesPassed)
    }

    @Test
    fun testPocketSyncSignedUplinkSpcsAndSsrfBlock() {
        val notes = listOf(MobilePrivateNote("n1", "1700000000", "lumos", "Field note from Pixel 8a"))
        val (payload, root) = PocketSyncClient.buildSignedUplinkPayload(notes)
        assertEquals(64, root.length)
        assertTrue(payload.contains("\"spcs_merkle_root\":\"$root\""))
        assertTrue(payload.contains("""{"lens":"lumos","note_id":"n1","text":"Field note from Pixel 8a"}"""))

        // Public IP must be blocked before any socket opens
        val blocked = PocketSyncClient.pushNotesToPc("http://8.8.8.8:8765", "tok", notes)
        assertFalse(blocked.ok)
        assertTrue(blocked.message.contains("SSRF BLOCK"))
    }
}
