package com.awengrid.lumospocket

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.awengrid.lumospocket.core.C1ProbeEngine
import com.awengrid.lumospocket.core.DeviceGuard
import com.awengrid.lumospocket.core.ExecutionMode
import com.awengrid.lumospocket.core.Fts5KnowledgeStore
import com.awengrid.lumospocket.core.InferenceRouter
import com.awengrid.lumospocket.core.LegacyQuarantineFilter
import com.awengrid.lumospocket.core.LlamaNativeBridge
import com.awengrid.lumospocket.core.LlamaTokenCallback
import com.awengrid.lumospocket.core.NodeRegistry
import com.awengrid.lumospocket.core.PocketCrypto
import com.awengrid.lumospocket.core.PocketSyncClient
import com.awengrid.lumospocket.core.UreConstants
import com.awengrid.lumospocket.core.UreOpcode
import com.awengrid.lumospocket.core.UreVm
import com.awengrid.lumospocket.core.WitnessMobileGate
import com.awengrid.lumospocket.ui.ChatMessage
import com.awengrid.lumospocket.ui.LumosPocketScreen
import com.awengrid.lumospocket.ui.PocketUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class MainActivity : ComponentActivity() {

    private lateinit var store: Fts5KnowledgeStore
    private lateinit var nodes: NodeRegistry
    private val ureVm = UreVm()
    private val vaultKey: ByteArray by lazy { loadOrCreateVaultKey() }
    private var sentinelContext: String = ""
    private var activeGenJob: Job? = null

    private var uiState by mutableStateOf(PocketUiState())

    private val pickSqliteLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSqlitePack(uri)
    }

    private val pickGgufLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAndLoadGguf(uri)
    }

    private val pickPromptLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importCustomPrompt(uri)
    }

    private val pickSentinelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSentinelSnapshot(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val bootNotes = StringBuilder()
        store = Fts5KnowledgeStore(this)
        nodes = try {
            NodeRegistry.loadFromAssets(this)
        } catch (t: Throwable) {
            bootNotes.append("Node load warn: ${t.message}\n")
            NodeRegistry(emptyMap(), emptyMap(), 24, emptyMap())
        }

        // Auto-reopen previously imported SQLite pack safely
        val savedPack = File(filesDir, "active_pack.sqlite")
        if (savedPack.exists()) {
            try {
                store.openPack(savedPack)
            } catch (t: Throwable) {
                bootNotes.append("Saved pack warn: ${t.message}\n")
            }
        }

        // Initialize llama.cpp backend off the main UI thread so launch is instant and crash-proof
        if (LlamaNativeBridge.isNativeAvailable) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    LlamaNativeBridge.nativeInitBackend()
                } catch (_: Throwable) {
                }
            }
        }

        val health = try {
            DeviceGuard.inspect(this)
        } catch (_: Throwable) {
            uiState.deviceHealth
        }
        val cryptoOk = try {
            PocketCrypto.verifyRfc8439TestVector()
        } catch (_: Throwable) {
            false
        }
        val stats = store.getStats()
        val nativeLabel = try {
            if (LlamaNativeBridge.isNativeAvailable) LlamaNativeBridge.nativeBackendInfo() else "JNI unavailable"
        } catch (_: Throwable) {
            "JNI fallback"
        }
        val bootWitness = WitnessMobileGate.verify(ureVm, 0, cryptoOk)

        uiState = uiState.copy(
            activeLens = nodes.defaultLens(),
            availableLenses = nodes.listNodes(),
            packStats = stats,
            deviceHealth = health,
            witnessSummary = bootWitness.summary,
            statusBanner = "SQLite ${stats.sqliteVersion} | ${bootWitness.stagesPassed}/6 WITNESS | $nativeLabel",
            messages = listOf(
                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    role = "system",
                    header = "LUMOS POCKET v1.3 INITIALIZED",
                    body = "Zero-Torch Sovereign Mobile Core online (v1.3 Parity).\n" +
                        "• Embedded SQLite: ${stats.sqliteVersion} + Legacy Quarantine + c1 Probe Mode\n" +
                        "• Lenses loaded: ${nodes.listNodes().joinToString(", ")}\n" +
                        "• RAM Envelope: ${health.availRamMb}/${health.totalRamMb} MB (Rec ctx: ${health.recommendedMaxContext})\n" +
                        "• Crypto & WITNESS: RFC 8439=${if (cryptoOk) "PASS" else "ERR"} | 4-Circuit Syntonic Sync | ${bootWitness.summary}\n" +
                        (if (bootNotes.isNotEmpty()) "• Notes: $bootNotes" else "") +
                        "• Tap VAULT to import .sqlite pack, .gguf model, custom .md/.txt prompts, or sync with PC `--pocket-sync`."
                )
            )
        )

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LumosPocketScreen(
                    state = uiState,
                    onSendPrompt = { q, council -> handleUserPrompt(q, council) },
                    onStopGeneration = {
                        LlamaNativeBridge.nativeStopGeneration()
                        activeGenJob?.cancel()
                        uiState = uiState.copy(isGenerating = false, statusBanner = "Generation stopped.")
                    },
                    onSelectLens = { lens ->
                        uiState = uiState.copy(activeLens = lens, statusBanner = "Zero-VRAM lens switched -> ${lens.uppercase()}")
                    },
                    onToggleMode = { newMode ->
                        uiState = uiState.copy(
                            mode = newMode,
                            statusBanner = if (newMode == ExecutionMode.SOVEREIGN_LAN)
                                "Sovereign LAN Mode ON (${uiState.lanUrl}) — RFC 1918 Wi-Fi only"
                            else
                                "Offline Pocket Mode ON — Zero network traffic"
                        )
                    },
                    onUpdateLanConfig = { url, model ->
                        val (ok, reason) = InferenceRouter.validateLanUrl(url)
                        uiState = uiState.copy(
                            lanUrl = url,
                            lanModel = model,
                            statusBanner = if (ok) "LAN endpoint saved ($reason): $url" else "SSRF Guard warning: $reason"
                        )
                    },
                    onUpdatePocketSyncConfig = { syncUrl, token, specialist ->
                        val (ok, reason) = InferenceRouter.validateLanUrl(syncUrl)
                        uiState = uiState.copy(
                            pocketSyncUrl = syncUrl,
                            pocketSyncToken = token,
                            councilSpecialist = specialist,
                            statusBanner = if (ok) "PC Sync config saved ($reason)." else "Sync SSRF warning: $reason"
                        )
                    },
                    onPushNotesToPc = { pushNotesToPcSync() },
                    onPullSentinelFromPc = { pullSentinelFromPcSync() },
                    onRunWitnessCheck = { runWitnessSelfCheck() },
                    onTriggerDreamHop = { runOnDemandDreamHop() },
                    onSavePrivateNote = { note -> saveEncryptedPrivateNote(note) },
                    onCompactPrivate = {
                        val (compacted, rem) = store.compactPrivate(keepRecent = 50)
                        uiState = uiState.copy(
                            packStats = store.getStats(),
                            statusBanner = "Compacted $compacted old notes ($rem active)."
                        )
                    },
                    onPickSqlitePack = { pickSqliteLauncher.launch(arrayOf("*/*")) },
                    onPickGgufModel = { pickGgufLauncher.launch(arrayOf("*/*")) },
                    onPickPromptFile = { pickPromptLauncher.launch(arrayOf("text/*", "*/*")) },
                    onPickSentinelJson = { pickSentinelLauncher.launch(arrayOf("application/json", "*/*")) },
                    onToggleCouncil = { enabled ->
                        uiState = uiState.copy(councilEnabled = enabled)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (LlamaNativeBridge.isNativeAvailable) {
            LlamaNativeBridge.nativeUnloadModel()
        }
        store.closeAll()
    }

    private fun loadOrCreateVaultKey(): ByteArray {
        val kf = File(filesDir, ".vault_key.bin")
        if (kf.exists() && kf.length() == 32L) return kf.readBytes()
        val key = PocketCrypto.generateKey256()
        kf.writeBytes(key)
        return key
    }

    private fun queryDisplayName(uri: Uri): String {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx) ?: "file"
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun importSqlitePack(uri: Uri) {
        val name = queryDisplayName(uri)
        uiState = uiState.copy(statusBanner = "Importing FTS5 pack $name...")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val dst = File(filesDir, "active_pack.sqlite")
                contentResolver.openInputStream(uri)?.use { inp ->
                    dst.outputStream().use { out -> inp.copyTo(out) }
                }
                val stats = store.openPack(dst)
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(
                        packStats = stats,
                        statusBanner = "Imported $name (${stats.sizeMb} MB) | Sectors: ${stats.sectorCounts}"
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(statusBanner = "Pack import failed: ${e.message}")
                }
            }
        }
    }

    private fun importAndLoadGguf(uri: Uri) {
        val name = queryDisplayName(uri)
        uiState = uiState.copy(statusBanner = "Staging GGUF $name...")
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val dst = File(filesDir, "active_model.gguf")
                contentResolver.openInputStream(uri)?.use { inp ->
                    dst.outputStream().use { out -> inp.copyTo(out) }
                }
                val (allowed, guardMsg) = DeviceGuard.checkFile(this@MainActivity, dst)
                if (!allowed) {
                    dst.delete()
                    withContext(Dispatchers.Main) {
                        uiState = uiState.copy(statusBanner = "RAM GUARD BLOCKED: $guardMsg")
                    }
                    return@launch
                }
                val health = DeviceGuard.inspect(this@MainActivity)
                val threads = maxOf(2, Runtime.getRuntime().availableProcessors() / 2)
                val loaded = if (LlamaNativeBridge.isNativeAvailable) {
                    LlamaNativeBridge.nativeLoadModel(dst.absolutePath, health.recommendedMaxContext, threads)
                } else false

                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(
                        loadedGgufName = if (loaded) name else "Load failed",
                        isModelReady = loaded,
                        deviceHealth = DeviceGuard.inspect(this@MainActivity),
                        statusBanner = if (loaded) "Loaded $name (ctx=${health.recommendedMaxContext}, threads=$threads)" else "llama.cpp failed to load $name"
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(statusBanner = "GGUF load error: ${e.message}")
                }
            }
        }
    }

    private fun importCustomPrompt(uri: Uri) {
        val rawName = queryDisplayName(uri)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }?.trim() ?: ""
                if (text.isEmpty()) {
                    withContext(Dispatchers.Main) { uiState = uiState.copy(statusBanner = "Prompt file was empty.") }
                    return@launch
                }
                val safeSlug = rawName.substringBeforeLast(".")
                    .lowercase()
                    .replace(Regex("[^a-z0-9_\\-]+"), "_")
                    .trim('_')
                    .ifEmpty { "custom_lens" }
                val customDir = File(filesDir, "custom_lenses").apply { mkdirs() }
                File(customDir, "$safeSlug.md").writeText(text, Charsets.UTF_8)
                nodes = NodeRegistry.loadFromAssets(this@MainActivity)
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(
                        activeLens = safeSlug,
                        availableLenses = nodes.listNodes(),
                        statusBanner = "Imported custom prompt '$safeSlug' (${text.length} chars) — active."
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { uiState = uiState.copy(statusBanner = "Prompt import error: ${e.message}") }
            }
        }
    }

    private fun runWitnessSelfCheck() {
        val okCrypto = PocketCrypto.verifyRfc8439TestVector()
        val v = WitnessMobileGate.verify(ureVm, ureVm.tick + 1, okCrypto)
        uiState = uiState.copy(
            ureTick = ureVm.tick,
            witnessSummary = v.summary,
            statusBanner = v.summary,
            messages = uiState.messages + ChatMessage(
                id = UUID.randomUUID().toString(),
                role = "system",
                header = "WITNESS 6-STAGE GAMMA-GATE | ${if (v.allPassed) "PASS" else "WARN"}",
                body = "${v.summary}\n• G1 Scope | G2 ||Psi||_2=1 & Ledger | G3 Tick < 361 | G4 RFC8439 | G5 Octonion Moufang | G6 SHA-256 Seal"
            )
        )
    }

    private fun pushNotesToPcSync() {
        uiState = uiState.copy(statusBanner = "Pushing 4-Circuit Syntonic notes to PC...")
        lifecycleScope.launch(Dispatchers.IO) {
            val notes = store.listPrivateNotes(limit = 50)
            val res = PocketSyncClient.pushSyntonicNotesToPc(uiState.pocketSyncUrl, uiState.pocketSyncToken, notes)
            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    statusBanner = res.message,
                    messages = uiState.messages + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "system",
                        header = "4-CIRCUIT SYNTONIC UPLINK | ${if (res.ok) "OK" else "BLOCKED"}",
                        body = res.message
                    )
                )
            }
        }
    }

    private fun pullSentinelFromPcSync() {
        uiState = uiState.copy(statusBanner = "Pulling Sentinel snapshot from PC...")
        lifecycleScope.launch(Dispatchers.IO) {
            val res = PocketSyncClient.pullSentinelFromPc(uiState.pocketSyncUrl, uiState.pocketSyncToken)
            if (res.ok && res.payloadJson.isNotBlank()) {
                sentinelContext = res.payloadJson.take(2000)
            }
            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    sentinelLoaded = sentinelContext.isNotEmpty(),
                    statusBanner = if (res.ok) "Pulled live Sentinel from PC (${sentinelContext.length} chars)." else res.message
                )
            }
        }
    }

    private fun importSentinelSnapshot(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                sentinelContext = text.take(2000)
                val benchCheck = if (text.contains("\"c3_contrast\"") && text.contains("\"dop_tot\"")) {
                    PocketSyncClient.validateBenchTelemetryJson(text)
                } else null
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(
                        sentinelLoaded = sentinelContext.isNotEmpty(),
                        statusBanner = benchCheck?.message ?: "Loaded air-gapped Sentinel snapshot (${sentinelContext.length} chars)."
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(statusBanner = "Sentinel import error: ${e.message}")
                }
            }
        }
    }

    private fun saveEncryptedPrivateNote(note: String) {
        val env = PocketCrypto.sealPrivateBytes(vaultKey, note.toByteArray(Charsets.UTF_8))
        val id = store.addPrivateNote(note, uiState.activeLens, """{"sealed_cipher":"${env.cipher}","nonce":"${env.nonceB64}"}""")
        val receipt = ureVm.step(UreOpcode.NULL_LEDG, "note:$id")
        uiState = uiState.copy(
            ureTick = receipt.tick,
            packStats = store.getStats(),
            statusBanner = "Saved private note #$id (${env.cipher}) | URE ${receipt.provenanceHash}",
            messages = uiState.messages + ChatMessage(
                id = UUID.randomUUID().toString(),
                role = "system",
                header = "PRIVATE NOTE SEALED | ${env.cipher}",
                body = "Indexed note #$id into local private_mobile_fts (URE proof: ${receipt.provenanceHash})."
            )
        )
    }

    private fun runOnDemandDreamHop() {
        lifecycleScope.launch(Dispatchers.IO) {
            val frags = store.sampleRandomForDream(limit = 5)
            val combined = if (frags.isEmpty()) "No SQLite pack imported yet." else frags.joinToString(" | ") { it.text.take(200) }
            val urg = nodes.scoreUrgency(combined, uiState.activeLens)
            // v1.3 2-Sensor Differential Coherer Debounce:
            //   Sensor a: >= 2 distinct source sectors/indexes | Sensor a1: zero untagged retired legacy constants
            val distinctSources = frags.map { "${it.sector}:${it.metaJson.take(48)}" }.toSet().size
            val sensorA = distinctSources >= 2 || frags.size <= 1
            val legacyHits = frags.flatMap { LegacyQuarantineFilter.detectHits(it.text) }
            val sensorA1 = legacyHits.isEmpty()
            val cohererPassed = sensorA && sensorA1
            val receipt = ureVm.step(UreOpcode.REC_CYC, "dream:${urg.score}")
            val sigil = PocketCrypto.sha256Hex("${System.currentTimeMillis()}_${uiState.activeLens}_$combined".toByteArray()).take(10)
            if (urg.triggered && frags.isNotEmpty() && cohererPassed) {
                store.addPrivateNote("DREAM [$sigil | urg=${urg.score}]: ${combined.take(400)}", uiState.activeLens)
            }
            val cohererLabel = if (cohererPassed) "COHERED" else "DECOHERED_PING (a=$sensorA, a1=$sensorA1)"
            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    ureTick = receipt.tick,
                    packStats = store.getStats(),
                    messages = uiState.messages + ChatMessage(
                        id = UUID.randomUUID().toString(),
                        role = "dream",
                        header = "DREAM HOP [$cohererLabel] | Lens: ${uiState.activeLens.uppercase()} | Sigil: $sigil | Urgency: ${urg.score}/${urg.threshold}",
                        body = "Matched: ${urg.matched.joinToString(", ").ifEmpty { "none" }}\n" +
                            "URE-VM Proof: ${receipt.provenanceHash} (Tick ${receipt.tick}/370)\n" +
                            "Excerpt: ${combined.take(360)}...",
                        citations = frags
                    )
                )
            }
        }
    }

    private fun handleUserPrompt(query: String, runCouncil: Boolean) {
        val userMsg = ChatMessage(UUID.randomUUID().toString(), "user", "YOU", query)
        val assistantId = UUID.randomUUID().toString()
        uiState = uiState.copy(
            isGenerating = true,
            messages = uiState.messages + userMsg,
            deviceHealth = DeviceGuard.inspect(this)
        )

        activeGenJob = lifecycleScope.launch(Dispatchers.IO) {
            val isOffline = uiState.mode == ExecutionMode.OFFLINE_POCKET
            val hits = store.searchDualBank(query, nodeBiasTerms = nodes.getSymbolicBias(uiState.activeLens))
            // v1.3 Loose-Coupled c_1 Probe Mode on Offline Pocket:
            //   Stage 1 packs up to 12 [S1..S12] leads + exact anchors into <= 1,600 chars (~400 tokens)
            //   so 1B-3B phone models see full breadth with fast 2-4s prefill; Sovereign LAN gets full text.
            val probe = C1ProbeEngine.buildProbeManifest(hits, maxTotalChars = if (isOffline) 1400 else 3600, leadChars = if (isOffline) 110 else 320)
            val ragBlock = probe.manifestText
            val usedHitsCount = probe.probeCount
            val receipt = ureVm.step(UreOpcode.FOLD, query.take(48))

            val rawLensPrompt = nodes.getPrompt(uiState.activeLens)
            val lensPrompt = if (isOffline && rawLensPrompt.length > 1400) {
                rawLensPrompt.take(1400) + "\n[Mobile compact lens active — reply directly and concisely.]"
            } else {
                rawLensPrompt
            }

            val sysPrompt = buildString {
                append(lensPrompt)
                append("\n\nURE-VM Tick: ${receipt.tick}/370 (B15:${receipt.base15Tick}) | O=2.50r+1.50i | L=${UreConstants.LION_CONSTANT} | W_net=0.0W\n")
                if (sentinelContext.isNotEmpty()) {
                    append("SENTINEL:\n${sentinelContext.take(if (isOffline) 400 else 2000)}\n\n")
                }
                if (ragBlock.isNotEmpty()) {
                    append("RECALLED FTS5 c1 PROBE MANIFEST ([S1..S$usedHitsCount]):\n$ragBlock\nCite inline as [S1], [S2], etc.\n")
                }
                if (isOffline) {
                    append("Respond clearly and concisely.\n/no_think\n")
                }
            }

            withContext(Dispatchers.Main) {
                uiState = uiState.copy(
                    ureTick = receipt.tick,
                    messages = uiState.messages + ChatMessage(
                        id = assistantId,
                        role = "assistant",
                        header = "${uiState.activeLens.uppercase()} | Tick ${"%03d".format(receipt.tick)} | Proof ${receipt.provenanceHash}",
                        body = "...",
                        citations = hits
                    )
                )
            }

            val acc = StringBuilder()
            try {
                if (uiState.mode == ExecutionMode.SOVEREIGN_LAN) {
                    InferenceRouter.callSovereignLan(
                        baseUrl = uiState.lanUrl,
                        modelId = uiState.lanModel,
                        systemPrompt = sysPrompt,
                        userPrompt = query,
                        onToken = { piece ->
                            acc.append(piece)
                            updateMessageBody(assistantId, acc.toString())
                        }
                    )
                } else {
                    if (!LlamaNativeBridge.isNativeAvailable || !LlamaNativeBridge.nativeIsModelLoaded()) {
                        val offlineFallback = "No on-device .gguf model loaded yet.\n\n" +
                            "Retrieved ${hits.size} local FTS5 chunks offline (tap [${hits.size} FTS5 CITES] above to read them right now), " +
                            "or tap VAULT -> Load .gguf to run a 1B–3B model on-device, or toggle OFFLINE -> LAN to bridge your PC."
                        acc.append(offlineFallback)
                        updateMessageBody(assistantId, offlineFallback)
                    } else {
                        val prompt = InferenceRouter.buildChatPrompt(sysPrompt, query)
                        val rawOut = java.io.ByteArrayOutputStream()
                        val ret = LlamaNativeBridge.nativeGenerate(
                            prompt = prompt,
                            maxTokens = 512,
                            temperature = 0.4f,
                            callback = object : LlamaTokenCallback {
                                override fun onTokenBytes(utf8Bytes: ByteArray) {
                                    rawOut.write(utf8Bytes)
                                    val text = rawOut.toString(Charsets.UTF_8.name())
                                    acc.setLength(0)
                                    acc.append(text)
                                    updateMessageBody(assistantId, text)
                                }

                                override fun onStatus(status: String) {
                                    if (acc.isEmpty()) {
                                        updateMessageBody(assistantId, "[$status]")
                                    }
                                }
                            }
                        )
                        if (acc.isEmpty()) {
                            val finalMsg = ret.ifBlank { "[Model returned empty response — try another prompt or check model quantization.]" }
                            acc.append(finalMsg)
                            updateMessageBody(assistantId, finalMsg)
                        }
                    }
                }

                // Optional Pass 2 (+ optional 3-pass specialist): Zero-VRAM Council Audit
                if (runCouncil && acc.isNotEmpty() && (uiState.mode == ExecutionMode.SOVEREIGN_LAN || LlamaNativeBridge.nativeIsModelLoaded())) {
                    var councilContext = acc.toString()
                    val midNode = uiState.councilSpecialist.trim()
                    if (midNode.isNotEmpty() && !midNode.equals(uiState.activeLens, ignoreCase = true)) {
                        val specId = UUID.randomUUID().toString()
                        val sAcc = StringBuilder()
                        withContext(Dispatchers.Main) {
                            uiState = uiState.copy(
                                messages = uiState.messages + ChatMessage(
                                    id = specId,
                                    role = "assistant",
                                    header = "COUNCIL PASS 2 — ${midNode.uppercase()} SPECIALIST (Zero-VRAM)",
                                    body = "...",
                                    citations = hits
                                )
                            )
                        }
                        val specSys = "${nodes.getPrompt(midNode).take(if (isOffline) 1200 else 6000)}\n\nEVIDENCE:\n$ragBlock"
                        val specUser = "USER QUERY: $query\n\nPRIOR DRAFT:\n$councilContext\n\nRefine from your ${midNode.uppercase()} perspective."
                        if (uiState.mode == ExecutionMode.SOVEREIGN_LAN) {
                            InferenceRouter.callSovereignLan(uiState.lanUrl, uiState.lanModel, specSys, specUser, onToken = { p ->
                                sAcc.append(p); updateMessageBody(specId, sAcc.toString())
                            })
                        } else {
                            val sRaw = java.io.ByteArrayOutputStream()
                            LlamaNativeBridge.nativeGenerate(InferenceRouter.buildChatPrompt(specSys, specUser), 384, 0.3f, object : LlamaTokenCallback {
                                override fun onTokenBytes(utf8Bytes: ByteArray) {
                                    sRaw.write(utf8Bytes); val t = sRaw.toString(Charsets.UTF_8.name()); sAcc.setLength(0); sAcc.append(t); updateMessageBody(specId, t)
                                }
                                override fun onStatus(status: String) { if (sAcc.isEmpty()) updateMessageBody(specId, "[$status]") }
                            })
                        }
                        if (sAcc.isNotEmpty()) councilContext = "$councilContext\n\n[${midNode.uppercase()}]\n$sAcc"
                    }

                    val veritasId = UUID.randomUUID().toString()
                    val vAcc = StringBuilder()
                    withContext(Dispatchers.Main) {
                        uiState = uiState.copy(
                            messages = uiState.messages + ChatMessage(
                                id = veritasId,
                                role = "veritas",
                                header = "COUNCIL AUDIT — ADVERSARIAL CRITIQUE (Zero-VRAM)",
                                body = "Auditing draft against ${hits.size} FTS5 chunks...",
                                citations = hits
                            )
                        )
                    }
                    // v1.3 Stage 2 Deep Tap: expand only the 1-3 [S_i] chunks cited in the draft for Veritas audit
                    val expandedCites = C1ProbeEngine.expandCitedChunks(councilContext, hits, maxExpand = 3, chunkChars = 700)
                    val auditEvidence = if (expandedCites.isNotEmpty()) {
                        expandedCites.joinToString("\n") { (cid, txt) -> "[$cid FULL]: $txt" }
                    } else ragBlock
                    val auditSys = "${nodes.buildVeritasAuditDirective()}\n\nEVIDENCE:\n$auditEvidence"
                    val auditUser = "USER QUERY: $query\n\nDRAFT RESPONSE:\n$councilContext"
                    if (uiState.mode == ExecutionMode.SOVEREIGN_LAN) {
                        InferenceRouter.callSovereignLan(
                            baseUrl = uiState.lanUrl,
                            modelId = uiState.lanModel,
                            systemPrompt = auditSys,
                            userPrompt = auditUser,
                            onToken = { piece ->
                                vAcc.append(piece)
                                updateMessageBody(veritasId, vAcc.toString())
                            }
                        )
                    } else {
                        val vRaw = java.io.ByteArrayOutputStream()
                        val vRet = LlamaNativeBridge.nativeGenerate(
                            prompt = InferenceRouter.buildChatPrompt(auditSys, auditUser),
                            maxTokens = 384,
                            temperature = 0.2f,
                            callback = object : LlamaTokenCallback {
                                override fun onTokenBytes(utf8Bytes: ByteArray) {
                                    vRaw.write(utf8Bytes)
                                    val text = vRaw.toString(Charsets.UTF_8.name())
                                    vAcc.setLength(0)
                                    vAcc.append(text)
                                    updateMessageBody(veritasId, text)
                                }

                                override fun onStatus(status: String) {
                                    if (vAcc.isEmpty()) updateMessageBody(veritasId, "[$status]")
                                }
                            }
                        )
                        if (vAcc.isEmpty() && vRet.isNotBlank()) {
                            vAcc.append(vRet)
                            updateMessageBody(veritasId, vRet)
                        }
                    }
                    if (uiState.saveCouncilToNotes && vAcc.isNotEmpty()) {
                        store.addPrivateNote("COUNCIL VERDICT [Q=${query.take(80)}]: ${vAcc.toString().take(600)}", uiState.activeLens)
                    }
                }
            } catch (e: Exception) {
                updateMessageBody(assistantId, "[Inference Error] ${e.message}\n\n(${hits.size} FTS5 evidence chunks still available via CITES.)")
            } finally {
                withContext(Dispatchers.Main) {
                    uiState = uiState.copy(
                        isGenerating = false,
                        deviceHealth = DeviceGuard.inspect(this@MainActivity)
                    )
                }
            }
        }
    }

    private fun updateMessageBody(id: String, newBody: String) {
        lifecycleScope.launch(Dispatchers.Main) {
            uiState = uiState.copy(
                messages = uiState.messages.map { if (it.id == id) it.copy(body = newBody) else it }
            )
        }
    }
}
