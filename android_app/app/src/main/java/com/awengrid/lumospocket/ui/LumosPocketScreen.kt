package com.awengrid.lumospocket.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.awengrid.lumospocket.core.CodexTheoremRecord
import com.awengrid.lumospocket.core.DeviceGuard
import com.awengrid.lumospocket.core.DeviceHealth
import com.awengrid.lumospocket.core.ExecutionMode
import com.awengrid.lumospocket.core.FtsHit
import com.awengrid.lumospocket.core.PackStats
import com.awengrid.lumospocket.core.PocketGrimoireEngine
import com.awengrid.lumospocket.core.PocketScienceLab
import com.awengrid.lumospocket.core.UreConstants

private val BgDeep = Color(0xFF0A0F1E)
private val CardDark = Color(0xFF131B2E)
private val CardAccent = Color(0xFF1A2540)
private val GoldAccent = Color(0xFFF5B841)
private val CyanAccent = Color(0xFF38BDF8)
private val GreenOk = Color(0xFF34D399)
private val RedWarn = Color(0xFFF87171)
private val TextMain = Color(0xFFE2E8F0)
private val TextMuted = Color(0xFF94A3B8)

data class ChatMessage(
    val id: String,
    val role: String,       // "user", "assistant", "veritas", "system", "dream"
    val header: String,
    val body: String,
    val citations: List<FtsHit> = emptyList()
)

data class PocketUiState(
    val mode: ExecutionMode = ExecutionMode.OFFLINE_POCKET,
    val activeLens: String = "lumos",
    val availableLenses: List<String> = listOf("lumos", "veritas"),
    val ureTick: Int = 0,
    val loadedGgufName: String = "No GGUF loaded",
    val hasSavedGguf: Boolean = false,
    val isModelReady: Boolean = false,
    val isGenerating: Boolean = false,
    val councilEnabled: Boolean = false,
    val wardenclyffeEnabled: Boolean = false,
    val councilSpecialist: String = "",
    val saveCouncilToNotes: Boolean = true,
    val encryptNotes: Boolean = true,
    val lanUrl: String = "http://192.168.1.100:1234/v1",
    val lanModel: String = "prism-ml/bonsai-27b",
    val pocketSyncUrl: String = "http://192.168.1.100:8765",
    val pocketSyncToken: String = "",
    val mailboxPreview: String = "No PC mail synced yet. Tap Pull Inbox.",
    val grimoirePcSummary: String = "Offline mode (0 network). Tap Sync PC Live Feeds (LAN) when on home Wi-Fi.",
    val codexTheorems: List<CodexTheoremRecord> = emptyList(),
    val witnessSummary: String = "WITNESS 6/6",
    val sentinelLoaded: Boolean = false,
    val packStats: PackStats = PackStats("No pack imported", 0.0, emptyMap(), 0),
    val deviceHealth: DeviceHealth = DeviceHealth(8192, 4096, false, "NOMINAL", false, 4096),
    val messages: List<ChatMessage> = emptyList(),
    val statusBanner: String = "Ready — import a .sqlite pack & .gguf model, or toggle Sovereign LAN."
)

@Composable
fun LumosPocketScreen(
    state: PocketUiState,
    onSendPrompt: (String, Boolean) -> Unit,
    onStopGeneration: () -> Unit,
    onSelectLens: (String) -> Unit,
    onToggleMode: (ExecutionMode) -> Unit,
    onUpdateLanConfig: (String, String) -> Unit,
    onUpdatePocketSyncConfig: (String, String, String) -> Unit,
    onPushNotesToPc: () -> Unit,
    onPullSentinelFromPc: () -> Unit,
    onRunWitnessCheck: () -> Unit,
    onTriggerDreamHop: () -> Unit,
    onSavePrivateNote: (String) -> Unit,
    onCompactPrivate: () -> Unit,
    onPickSqlitePack: () -> Unit,
    onPickGgufModel: () -> Unit,
    onReloadSavedGguf: () -> Unit,
    onPickPromptFile: () -> Unit,
    onPickSentinelJson: () -> Unit,
    onToggleCouncil: (Boolean) -> Unit,
    onToggleWardenclyffe: (Boolean) -> Unit,
    onPullMailboxFromPc: (String) -> Unit,
    onSendMailboxToPc: (String, String) -> Unit,
    onPullGrimoireFromPc: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showScienceLab by remember { mutableStateOf(false) }
    var showGrimoire by remember { mutableStateOf(false) }
    var showMailbox by remember { mutableStateOf(false) }
    var showCitationsFor by remember { mutableStateOf<List<FtsHit>?>(null) }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LUMOS POCKET v1.5",
                        color = GoldAccent,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val isLan = state.mode == ExecutionMode.SOVEREIGN_LAN
                        Box(
                            modifier = Modifier
                                .border(1.dp, if (isLan) CyanAccent else GreenOk, RoundedCornerShape(8.dp))
                                .clickable {
                                    onToggleMode(if (isLan) ExecutionMode.OFFLINE_POCKET else ExecutionMode.SOVEREIGN_LAN)
                                }
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isLan) "LAN" else "OFFLINE",
                                color = if (isLan) CyanAccent else GreenOk,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = { showSettings = true },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 2.dp)
                        ) {
                            Text("VAULT", color = GoldAccent, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }

                Spacer(Modifier.height(3.dp))
                Text(
                    text = "VM ${"%03d".format(state.ureTick)}/370 | L=${UreConstants.LION_CONSTANT} | ${state.deviceHealth.availRamMb}/${state.deviceHealth.totalRamMb}MB | ${state.deviceHealth.thermalStatus}",
                    color = if (state.deviceHealth.thermalThrottleWarning || state.deviceHealth.lowMemory) RedWarn else TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    maxLines = 1
                )

                Spacer(Modifier.height(6.dp))

                // Zero-VRAM Lens Selector Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.availableLenses.forEach { lens ->
                        val active = lens.equals(state.activeLens, ignoreCase = true)
                        Surface(
                            color = if (active) GoldAccent else CardAccent,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.clickable { onSelectLens(lens) }
                        ) {
                            Text(
                                text = lens.uppercase(),
                                color = if (active) BgDeep else TextMain,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.statusBanner,
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2
                )
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark)
                    .navigationBarsPadding()
                    .padding(10.dp)
            ) {
                // Quick Action Pills: Council Audit, Dream Hop, Save Note
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (state.councilEnabled) CyanAccent else CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onToggleCouncil(!state.councilEnabled) }
                    ) {
                        Text(
                            text = if (state.councilEnabled) "COUNCIL AUDIT: ON" else "COUNCIL AUDIT: OFF",
                            color = if (state.councilEnabled) BgDeep else CyanAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onTriggerDreamHop() }
                    ) {
                        Text(
                            text = "DREAM HOP",
                            color = GoldAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable {
                            if (inputText.isNotBlank()) {
                                onSavePrivateNote(inputText.trim())
                                inputText = ""
                            }
                        }
                    ) {
                        Text(
                            text = "SAVE NOTE",
                            color = GreenOk,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = if (state.wardenclyffeEnabled) GoldAccent else CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onToggleWardenclyffe(!state.wardenclyffeEnabled) }
                    ) {
                        Text(
                            text = if (state.wardenclyffeEnabled) "WARDENCLYFFE: ON" else "WARDENCLYFFE",
                            color = if (state.wardenclyffeEnabled) BgDeep else GoldAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { showMailbox = true }
                    ) {
                        Text(
                            text = "MAIL",
                            color = GreenOk,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { showGrimoire = true }
                    ) {
                        Text(
                            text = "GRIMOIRE",
                            color = GoldAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { showScienceLab = true }
                    ) {
                        Text(
                            text = "SCIENCE",
                            color = CyanAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Surface(
                        color = CardAccent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { onRunWitnessCheck() }
                    ) {
                        Text(
                            text = "WITNESS",
                            color = CyanAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Ask Lumos Pocket (FTS5 grounded)...", color = TextMuted, fontSize = 13.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedBorderColor = GoldAccent,
                            unfocusedBorderColor = Color(0xFF334155)
                        ),
                        maxLines = 4
                    )
                    Spacer(Modifier.width(8.dp))
                    if (state.isGenerating) {
                        Button(
                            onClick = onStopGeneration,
                            colors = ButtonDefaults.buttonColors(containerColor = RedWarn)
                        ) {
                            Text("STOP", color = BgDeep, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }
                    } else {
                        Button(
                            onClick = {
                                val q = inputText.trim()
                                if (q.isNotEmpty()) {
                                    inputText = ""
                                    onSendPrompt(q, state.councilEnabled)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GoldAccent)
                        ) {
                            Text("SEND", color = BgDeep, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(state.messages, key = { it.id }) { msg ->
                val bg = when (msg.role) {
                    "user" -> Color(0xFF1E293B)
                    "veritas" -> Color(0xFF11263A)
                    "dream" -> Color(0xFF231936)
                    "system" -> Color(0xFF111827)
                    else -> CardDark
                }
                val accent = when (msg.role) {
                    "user" -> TextMuted
                    "veritas" -> CyanAccent
                    "dream" -> GoldAccent
                    "system" -> GreenOk
                    else -> GoldAccent
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bg, RoundedCornerShape(10.dp))
                        .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg.header,
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        if (msg.citations.isNotEmpty()) {
                            Text(
                                text = "[${msg.citations.size} FTS5 CITES]",
                                color = CyanAccent,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.clickable { showCitationsFor = msg.citations }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = msg.body,
                        color = TextMain,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            }
        }
    }

    // Vault, Model, Sovereign LAN & v1.2 PC Pocket Sync Dialog
    if (showSettings) {
        var lanUrlEdit by remember { mutableStateOf(state.lanUrl) }
        var lanModelEdit by remember { mutableStateOf(state.lanModel) }
        var syncUrlEdit by remember { mutableStateOf(state.pocketSyncUrl) }
        var syncTokEdit by remember { mutableStateOf(state.pocketSyncToken) }
        var specialistEdit by remember { mutableStateOf(state.councilSpecialist) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = CardDark,
            titleContentColor = GoldAccent,
            textContentColor = TextMain,
            title = { Text("Sovereign Vault & Runtime v1.4", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "FTS5 Pack: ${state.packStats.packPath} (${state.packStats.sizeMb} MB)\n" +
                            "Sectors: ${state.packStats.sectorCounts} | Notes: ${state.packStats.privateMobileCount}\n" +
                            "Status: ${state.witnessSummary}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { showSettings = false; onPickSqlitePack() }) {
                            Text("Import .sqlite", fontSize = 11.sp)
                        }
                        Button(onClick = { showSettings = false; onPickGgufModel() }) {
                            Text("Load .gguf", fontSize = 11.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { showSettings = false; onPickPromptFile() }) {
                            Text("Import Prompt (.md/.txt)", fontSize = 11.sp)
                        }
                        if (state.hasSavedGguf && !state.isModelReady) {
                            OutlinedButton(onClick = { showSettings = false; onReloadSavedGguf() }) {
                                Text("Reload GGUF", fontSize = 11.sp, color = GoldAccent)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showSettings = false; onPickSentinelJson() }) {
                            Text(if (state.sentinelLoaded) "Sentinel: ON" else "Import Sentinel", fontSize = 11.sp, color = CyanAccent)
                        }
                        OutlinedButton(onClick = { onCompactPrivate() }) {
                            Text("Compact Notes", fontSize = 11.sp, color = GreenOk)
                        }
                    }
                    Text("Local Model: ${state.loadedGgufName}", fontSize = 11.sp, color = TextMuted)
                    val fitPresets = DeviceGuard.recommendedPresets(state.deviceHealth.totalRamMb)
                    Text(
                        "Recommended Mobile GGUFs (${state.deviceHealth.totalRamMb}MB RAM):\n" +
                            fitPresets.joinToString("\n") { "• ${it.label} (~${it.approxSizeMb}MB) — ${it.role}" },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CyanAccent
                    )
                    OutlinedTextField(
                        value = specialistEdit,
                        onValueChange = { specialistEdit = it },
                        label = { Text("Optional 3-Pass Council Middle Node (e.g. tesla)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    HorizontalDivider(color = Color(0xFF334155))
                    Text("Sovereign LAN Bridge (RFC 1918 Wi-Fi Only)", fontSize = 12.sp, color = CyanAccent, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("prism-ml/bonsai-27b", "openai/gpt-oss-20b", "google/gemma-4-12b", "gemma4:e4b").forEach { presetId ->
                            Surface(
                                color = if (lanModelEdit == presetId) GoldAccent else CardAccent,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { lanModelEdit = presetId }
                            ) {
                                Text(
                                    text = presetId,
                                    color = if (lanModelEdit == presetId) BgDeep else TextMain,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = lanUrlEdit,
                        onValueChange = { lanUrlEdit = it },
                        label = { Text("PC LLM Endpoint (http://192.168.1.X:1234/v1)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = lanModelEdit,
                        onValueChange = { lanModelEdit = it },
                        label = { Text("PC Model ID", fontSize = 10.sp) },
                        singleLine = true
                    )
                    HorizontalDivider(color = Color(0xFF334155))
                    Text("PC Pocket Sync (--pocket-sync, RFC 1918)", fontSize = 12.sp, color = GoldAccent, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = syncUrlEdit,
                        onValueChange = { syncUrlEdit = it },
                        label = { Text("PC Sync URL (http://192.168.1.X:8765)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = syncTokEdit,
                        onValueChange = { syncTokEdit = it },
                        label = { Text("Pairing Token (X-Lumos-Sync-Token)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            onUpdatePocketSyncConfig(syncUrlEdit.trim(), syncTokEdit.trim(), specialistEdit.trim())
                            showSettings = false
                            onPushNotesToPc()
                        }) {
                            Text("Push Notes -> PC", fontSize = 11.sp, color = GoldAccent)
                        }
                        OutlinedButton(onClick = {
                            onUpdatePocketSyncConfig(syncUrlEdit.trim(), syncTokEdit.trim(), specialistEdit.trim())
                            showSettings = false
                            onPullSentinelFromPc()
                        }) {
                            Text("Pull Sentinel", fontSize = 11.sp, color = CyanAccent)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateLanConfig(lanUrlEdit.trim(), lanModelEdit.trim())
                    onUpdatePocketSyncConfig(syncUrlEdit.trim(), syncTokEdit.trim(), specialistEdit.trim())
                    showSettings = false
                }) {
                    Text("SAVE", color = GoldAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) {
                    Text("CLOSE", color = TextMuted)
                }
            }
        )
    }

    // Citations Inspector Dialog
    showCitationsFor?.let { cites ->
        AlertDialog(
            onDismissRequest = { showCitationsFor = null },
            containerColor = CardDark,
            titleContentColor = CyanAccent,
            textContentColor = TextMain,
            title = { Text("FTS5 Grounding Evidence (${cites.size})", fontFamily = FontFamily.Monospace) },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(cites.indices.toList()) { idx ->
                        val h = cites[idx]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CardAccent, RoundedCornerShape(8.dp))
                                .padding(8.dp)
                        ) {
                            Text(
                                "[S${idx + 1}] ${h.sector} #${h.ledgerIdx}",
                                color = GoldAccent,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                            Text(h.text.take(450), color = TextMain, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCitationsFor = null }) {
                    Text("DONE", color = GoldAccent)
                }
            }
        )
    }

    // v1.4 Phone <-> PC Node Mailbox Sync Dialog
    if (showMailbox) {
        var mailTo by remember { mutableStateOf("tesla") }
        var mailBody by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMailbox = false },
            containerColor = CardDark,
            titleContentColor = GreenOk,
            textContentColor = TextMain,
            title = { Text("Phone <-> PC Node Mailbox (v1.4)", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Syncs via PC `--pocket-sync` (RFC 1918 only): ${state.pocketSyncUrl}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextMuted
                    )
                    OutlinedTextField(
                        value = mailTo,
                        onValueChange = { mailTo = it },
                        label = { Text("Recipient Node (e.g. lumos, tesla, veritas)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = mailBody,
                        onValueChange = { mailBody = it },
                        label = { Text("Message to leave on PC Mailbox", fontSize = 10.sp) },
                        maxLines = 3
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (mailBody.isNotBlank()) {
                                onSendMailboxToPc(mailTo.trim(), mailBody.trim())
                                mailBody = ""
                            }
                        }) {
                            Text("Send Mail -> PC", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onPullMailboxFromPc(mailTo.trim()) }) {
                            Text("Pull Inbox", fontSize = 11.sp, color = CyanAccent)
                        }
                    }
                    HorizontalDivider(color = Color(0xFF334155))
                    Text(
                        state.mailboxPreview,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextMain
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showMailbox = false }) {
                    Text("CLOSE", color = GoldAccent)
                }
            }
        )
    }

    // v1.4 Offline Scientific Reference Workbench Dialog
    if (showScienceLab) {
        var sciTab by remember { mutableStateOf("regulus") }
        var searchQ by remember { mutableStateOf("") }
        var volStr by remember { mutableStateOf("319.0") }
        var areaStr by remember { mutableStateOf("292.0") }
        var alphaStr by remember { mutableStateOf("0.05") }
        var lxStr by remember { mutableStateOf("10.47") }
        var lyStr by remember { mutableStateOf("5.23") }
        var lzStr by remember { mutableStateOf("5.84") }
        AlertDialog(
            onDismissRequest = { showScienceLab = false },
            containerColor = CardDark,
            titleContentColor = CyanAccent,
            textContentColor = TextMain,
            title = { Text("Pocket Science Reference (Offline v1.4)", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("regulus" to "11 Regulus", "codex" to "48 Codex", "acoustics" to "Sabine/RIR", "kerr" to "Kerr/Lattice").forEach { (k, lbl) ->
                            Surface(
                                color = if (sciTab == k) CyanAccent else CardAccent,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { sciTab = k }
                            ) {
                                Text(
                                    lbl,
                                    color = if (sciTab == k) BgDeep else TextMain,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    when (sciTab) {
                        "regulus" -> {
                            OutlinedTextField(value = searchQ, onValueChange = { searchQ = it }, label = { Text("Filter 11 sites", fontSize = 10.sp) }, singleLine = true)
                            val sites = PocketScienceLab.searchRegulusSites(searchQ)
                            sites.forEach { s ->
                                Text(
                                    "• ${s.site} (${s.epochs})\n  Az=${s.tightestTo90Az}° (dev ${s.devFrom90}°) | ${s.best90Event} ${s.best90Year} | East hits=${s.eastAlignedCount}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMain
                                )
                            }
                        }
                        "codex" -> {
                            OutlinedTextField(value = searchQ, onValueChange = { searchQ = it }, label = { Text("Search 48 theorems", fontSize = 10.sp) }, singleLine = true)
                            val thms = PocketScienceLab.searchCodex(
                                state.codexTheorems.ifEmpty { PocketScienceLab.FALLBACK_CODEX_THEOREMS },
                                searchQ,
                                limit = 12
                            )
                            thms.forEach { t ->
                                Text(
                                    "• [${t.id}] ${t.title} (${t.domain})\n  ${t.summary.take(180)}",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMain
                                )
                            }
                        }
                        "acoustics" -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedTextField(value = volStr, onValueChange = { volStr = it }, label = { Text("V m3", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                                OutlinedTextField(value = areaStr, onValueChange = { areaStr = it }, label = { Text("S m2", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                                OutlinedTextField(value = alphaStr, onValueChange = { alphaStr = it }, label = { Text("alpha", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                            }
                            val sab = PocketScienceLab.sabineForward(
                                volStr.toDoubleOrNull() ?: 0.0,
                                areaStr.toDoubleOrNull() ?: 0.0,
                                alphaStr.toDoubleOrNull() ?: 0.0
                            )
                            Text(
                                if (sab.ok) "Sabine T60 = ${sab.t60SabineS}s | Eyring T60 = ${sab.t60EyringS}s" else sab.note,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = GoldAccent
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedTextField(value = lxStr, onValueChange = { lxStr = it }, label = { Text("Lx m", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                                OutlinedTextField(value = lyStr, onValueChange = { lyStr = it }, label = { Text("Ly m", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                                OutlinedTextField(value = lzStr, onValueChange = { lzStr = it }, label = { Text("Lz m", fontSize = 9.sp) }, modifier = Modifier.weight(1f), singleLine = true)
                            }
                            val modes = PocketScienceLab.computeRoomModes(
                                lxStr.toDoubleOrNull() ?: 10.47,
                                lyStr.toDoubleOrNull() ?: 5.23,
                                lzStr.toDoubleOrNull() ?: 5.84
                            )
                            Text(
                                "Lowest Room Modes:\n" + modes.take(8).joinToString(" | ") { "${it.label}=${it.freqHz}Hz" },
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextMain
                            )
                        }
                        else -> {
                            val kerr = PocketScienceLab.analyzeKerrUnzip(0.33, 5)
                            Text(
                                "Kerr Spin a/M=${kerr.kerrAM} | Leaves=${kerr.leafCount} | Fold Ratio=${kerr.foldNormRatio}\n" +
                                    "Norm Err=${"%.2e".format(kerr.normConservationErr)} | Delta Asym=${kerr.kerrDeltaAsymmetry}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = GoldAccent
                            )
                            Text(
                                PocketScienceLab.renderSchlierenAscii(width = 24, height = 8),
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = CyanAccent
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScienceLab = false }) {
                    Text("DONE", color = GoldAccent)
                }
            }
        )
    }

    if (showGrimoire) {
        var grimTab by remember { mutableStateOf("sky") }
        var showAll24 by remember { mutableStateOf(false) }
        val reading = remember(showGrimoire) { PocketGrimoireEngine.computeOfflineReading() }
        AlertDialog(
            onDismissRequest = { showGrimoire = false },
            containerColor = CardDark,
            titleContentColor = GoldAccent,
            textContentColor = TextMain,
            title = { Text("Gnostic Grimoire v1.5 (Offline)", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("sky" to "Sky & Hours", "rhc" to "RHC Seismic", "preds" to "Predictions").forEach { (k, lbl) ->
                            Surface(
                                color = if (grimTab == k) GoldAccent else CardAccent,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { grimTab = k }
                            ) {
                                Text(
                                    lbl,
                                    color = if (grimTab == k) BgDeep else TextMain,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    when (grimTab) {
                        "sky" -> {
                            val h = reading.currentHour
                            val m = reading.moon
                            Text(
                                "${reading.timestampLocal}\n${reading.locationLabel}\n" +
                                    "Hour: ${h.glyph} ${h.ruler} #${h.num} (${h.phase}) · ${h.toneHz} Hz · until ${h.endLocal}\n" +
                                    "Sun: ${reading.sunSign} ${reading.sunDeg}° · SR ${reading.sunriseLocal} / SS ${reading.sunsetLocal}\n" +
                                    "Moon: ${m.name} (${m.phasePct}%, ${m.ageDays}d) · ${m.signGlyph} ${m.sign} ${m.signDeg}° · ${m.distKm} km · syz ${m.daysToSyzygy}d\n" +
                                    "Sun->Regulus: ${reading.cazimiSepDeg}° (cazimi ${reading.cazimiDays}d) · Solstice ${reading.solsticeDays}d",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = GoldAccent
                            )
                            HorizontalDivider(color = CardAccent)
                            Text("5 Fixed Stars (Real-Time Alt/Az):", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = CyanAccent, fontFamily = FontFamily.Monospace)
                            reading.stars.forEach { st ->
                                val tag = if (st.anchorWindow) " [ANCHOR]" else ""
                                Text(
                                    "• ${st.name.padEnd(10)} alt ${st.altDeg}°  az ${st.azDeg}° (${if (st.aboveHorizon) "UP" else "down"})$tag",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (st.anchorWindow) GoldAccent else TextMain
                                )
                            }
                            TextButton(onClick = { showAll24 = !showAll24 }) {
                                Text(if (showAll24) "Hide 24 Planetary Hours" else "Show All 24 Planetary Hours", color = CyanAccent, fontSize = 10.sp)
                            }
                            if (showAll24) {
                                reading.allHours.forEach { ph ->
                                    val mark = if (ph.isCurrent) " ◀ NOW" else ""
                                    Text(
                                        "${ph.phase.padEnd(5)} #${ph.num.toString().padStart(2)} ${ph.glyph} ${ph.ruler.padEnd(8)} ${ph.startLocal}-${ph.endLocal} (${ph.toneHz}Hz)$mark",
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (ph.isCurrent) GoldAccent else TextMuted
                                    )
                                }
                            }
                        }
                        "rhc" -> {
                            val r = reading.rhc
                            Text(
                                "OFFLINE BASELINE (${r.sourceLabel}):\n" +
                                    "GRID LOAD: ${r.gridload}/100 — ${r.band}\n" +
                                    "CME_I=${r.cmeI} | Atm_P=${r.atmP} | Crustal_S=${r.crustalS}\n" +
                                    "Lunar Tidal: syzygy=${reading.moon.syzygyN} | perigee=${reading.moon.perigeeN}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = GoldAccent
                            )
                            HorizontalDivider(color = CardAccent)
                            Button(
                                onClick = { onPullGrimoireFromPc() },
                                colors = ButtonDefaults.buttonColors(containerColor = CyanAccent),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sync PC Live Feeds (RFC 1918 LAN)", color = BgDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                state.grimoirePcSummary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = TextMain
                            )
                        }
                        else -> {
                            Text("Awen Grid Open Falsifiable Predictions:", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = CyanAccent, fontFamily = FontFamily.Monospace)
                            reading.predictions.forEach { pr ->
                                val cd = if (pr.countdownNote.isNotBlank()) " (${pr.countdownNote})" else ""
                                Text(
                                    "• [${pr.status}] ${pr.title}\n  ${pr.value}$cd",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = TextMain
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGrimoire = false }) {
                    Text("DONE", color = GoldAccent)
                }
            }
        )
    }
}
