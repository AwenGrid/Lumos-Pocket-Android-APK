package com.awengrid.lumospocket

import com.awengrid.lumospocket.core.AssociatorReranker
import com.awengrid.lumospocket.core.C1ProbeEngine
import com.awengrid.lumospocket.core.DeviceGuard
import com.awengrid.lumospocket.core.Fts5Sanitizer
import com.awengrid.lumospocket.core.FtsHit
import com.awengrid.lumospocket.core.InferenceRouter
import com.awengrid.lumospocket.core.LegacyQuarantineFilter
import com.awengrid.lumospocket.core.LogQuaternion
import com.awengrid.lumospocket.core.MobilePrivateNote
import com.awengrid.lumospocket.core.NodeRegistry
import com.awengrid.lumospocket.core.Octonion
import com.awengrid.lumospocket.core.PocketCrypto
import com.awengrid.lumospocket.core.PocketScienceLab
import com.awengrid.lumospocket.core.PocketSyncClient
import com.awengrid.lumospocket.core.Quaternion
import com.awengrid.lumospocket.core.UreOpcode
import com.awengrid.lumospocket.core.UreVm
import com.awengrid.lumospocket.core.WardenclyffePocketCouncil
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
        // 3B Q4 (~3.0 GB) & Bonsai 27B (~3.9 GB) allowed via mmap on 8 GB phone with 3.0 GB availMem
        assertTrue(DeviceGuard.canLoadGgufOnDevice((3.0 * gb).toLong(), 8192L, 3000L).first)
        assertTrue(DeviceGuard.canLoadGgufOnDevice((3.9 * gb).toLong(), 8192L, 2600L).first)
        // 7B Q4 (~4.8 GB) still blocked on 8 GB phone
        assertFalse(DeviceGuard.canLoadGgufOnDevice((4.8 * gb).toLong(), 8192L, 5000L).first)
        // Critically low free RAM (< 1100 MB) blocked for large models
        assertFalse(DeviceGuard.canLoadGgufOnDevice((3.0 * gb).toLong(), 8192L, 800L).first)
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

    @Test
    fun testV13OpcodeFactorizationAliasesAndBase15Slot() {
        val f1 = UreVm.resolveLegacyOpcode("QCONJ")
        assertTrue(f1 != null && f1.canonical == UreOpcode.FOLD && f1.inverse && f1.klein4Plane == "RI")
        val f2 = UreVm.resolveLegacyOpcode("GIMEL_TRIAD")
        assertTrue(f2 != null && f2.canonical == UreOpcode.MIN_CLOS && !f2.inverse)
        val f3 = UreVm.resolveLegacyOpcode("0x00")
        assertTrue(f3 != null && f3.canonical == UreOpcode.NULL_LEDG)
        assertTrue(UreVm.LEGACY_OPCODE_ALIASES.size >= 40)

        val (slot, b15) = UreVm.currentBase15TimeSlot(1700000000L)
        assertTrue(slot in 0 until 360)
        assertTrue(b15.isNotEmpty())
    }

    @Test
    fun testV13LegacyQuarantineFilterAndC1ProbeMode() {
        val raw = listOf(
            FtsHit("knowledge", "0", "Early exploratory note: L=0.535233 and K_ELG 9.880e-22.", "{}", -2.0),
            FtsHit("knowledge", "1", "Verified Digital Collider L=0.99627 doi:10.5281/zenodo.25074357.", "{}", -1.8)
        )
        val filtered = LegacyQuarantineFilter.apply(raw, "What is the Lion Constant?")
        assertEquals("1", filtered[0].ledgerIdx)
        assertTrue(filtered[1].text.startsWith("[LEGACY-RETIRED:"))
        // Non-destructive: original list untouched
        assertFalse(raw[0].text.startsWith("[LEGACY-RETIRED:"))

        val twelve = (0 until 12).map { i ->
            FtsHit("knowledge", "$i", "Chunk $i doi:10.5281/zenodo.25074357 " + "signal ".repeat(35), "{}", -1.0)
        }
        val probe = C1ProbeEngine.buildProbeManifest(twelve)
        assertEquals(12, probe.probeCount)
        assertTrue(probe.estimatedTokens < 700)
        val expanded = C1ProbeEngine.expandCitedChunks("Verified by [S2] and [S11].", twelve)
        assertEquals(listOf("S2", "S11"), expanded.map { it.first })
    }

    @Test
    fun testV13GolayBytesSyntonic4CircuitFrameAndBenchTelemetry() {
        // Golay G_24 byte framing round-trip with 3 bit flips inside first codeword
        val rootBytes = PocketCrypto.hexToBytes(PocketCrypto.sha256Hex("syntonic_test".toByteArray()))
        val gEnc = PocketCrypto.golay24EncodeBytes(rootBytes)
        gEnc[0] = (gEnc[0].toInt() xor 0b00000101).toByte()
        gEnc[1] = (gEnc[1].toInt() xor 0b00000010).toByte()
        val gDec = PocketCrypto.golay24DecodeBytes(gEnc)
        assertTrue(gDec.ok)
        assertEquals(3, gDec.correctedBits)
        assertArrayEquals(rootBytes, gDec.payload)

        // 4-Circuit Syntonic Uplink frame construction + SSRF guard
        val notes = listOf(MobilePrivateNote("n9", "1700000000", "lumos", "Syntonic 4-circuit note"))
        val (frameJson, spcsRoot) = PocketSyncClient.buildSyntonicUplinkFrame(notes, "test_psk_secret", gatePrime = 73)
        assertTrue(frameJson.contains("\"protocol\":\"syntonic_4circuit_v1.3\""))
        assertTrue(frameJson.contains("\"circuit3_spcs_root\":\"$spcsRoot\""))
        assertTrue(frameJson.contains("\"circuit4_aead\""))
        val blk = PocketSyncClient.pushSyntonicNotesToPc("http://8.8.8.8:8765", "tok", notes)
        assertFalse(blk.ok)
        assertTrue(blk.message.contains("SSRF BLOCK"))

        // Paper X bench_telemetry.json offline schema validator
        val benchPass = PocketSyncClient.validateBenchTelemetryJson(
            """{"tier":1,"lambda_nm":1550.0,"slm_angle_deg":60.0,"c3_contrast":0.0012,"phi3_deg":3.5,"dop_tot":0.99,"delta_phi_rad":0.0005,"pressure_torr":1e-6,"coupler_swapped":true,"temp_c":21.4}"""
        )
        assertTrue(benchPass.ok)
        assertTrue(benchPass.message.contains("[PASS]"))
        val benchBad = PocketSyncClient.validateBenchTelemetryJson("""{"lambda_nm":1550.0}""")
        assertFalse(benchBad.ok)
    }

    @Test
    fun testV14MailboxSsrfAndGemmaBonsaiMobilePresets() {
        val pullBlk = PocketSyncClient.pullMailboxFromPc("http://8.8.8.8:8765", "tok", "tesla")
        assertFalse(pullBlk.ok)
        assertTrue(pullBlk.message.contains("SSRF BLOCK"))

        val sendBlk = PocketSyncClient.sendMailboxToPc("https://evil.example.com", "tok", "pocket", "lumos", "hi")
        assertFalse(sendBlk.ok)
        assertTrue(sendBlk.message.contains("SSRF BLOCK"))

        val presets8g = DeviceGuard.recommendedPresets(8192L)
        val ids = presets8g.map { it.id }
        assertTrue(ids.contains("gemma-4-e4b-qat"))
        assertTrue(ids.contains("prism-ml/bonsai-27b"))
    }

    @Test
    fun testV14WardenclyffePocketCouncilNullLedgerAndDissonance() {
        assertEquals(0.0, WardenclyffePocketCouncil.nullLedgerResidual(), 1e-12)
        val clean = WardenclyffePocketCouncil.runCircuit(
            query = "Verify Pocket Wardenclyffe stability",
            stageRunner = { stage, _, _ -> "[$stage] Grounded O=2.50r+1.50i | L=0.99627 | F=i/2" }
        )
        assertTrue(clean.dischargeReady)
        assertEquals(4, clean.stages.size)
        assertTrue(clean.dissonanceFlags.isEmpty())

        val poisoned = WardenclyffePocketCouncil.runCircuit(
            query = "Verify dissonance clamp",
            stageRunner = { stage, _, _ -> "[$stage] Clean" },
            injectedOverrides = mapOf("EXTRA_COIL" to "UNFALSIFIABLE_CASCADE with retired 0.535233 and K_ELG")
        )
        assertFalse(poisoned.dischargeReady)
        assertTrue(poisoned.dissonanceFlags.size >= 2)
    }

    @Test
    fun testV14PocketScienceLabRegulusCodexSabineKerrSchlieren() {
        assertEquals(11, PocketScienceLab.REGULUS_11_SITES.size)
        val gt = PocketScienceLab.searchRegulusSites("Gobekli")
        assertEquals(1, gt.size)
        assertEquals(90.0, gt[0].tightestTo90Az, 1e-6)

        val sab = PocketScienceLab.sabineForward(300.0, 280.0, 0.15)
        assertTrue(sab.ok)
        val alphaBack = PocketScienceLab.sabineInverseAlpha(sab.t60SabineS, 300.0, 280.0)
        assertEquals(0.15, alphaBack, 1e-3)

        val modes = PocketScienceLab.computeRoomModes(10.47, 5.23, 5.84)
        assertTrue(modes.size >= 8)

        val kerr = PocketScienceLab.analyzeKerrUnzip(0.33, 5)
        assertTrue(kerr.ok)
        assertEquals(32, kerr.leafCount)
        assertTrue(kerr.normConservationErr < 1e-10)
        assertNotEquals(0.0, kerr.kerrDeltaAsymmetry, 1e-6)

        val lattice = PocketScienceLab.renderSchlierenAscii(24, 8)
        assertTrue(lattice.contains("SCHLIEREN"))
        assertTrue(lattice.contains("0.99627"))
    }
}
