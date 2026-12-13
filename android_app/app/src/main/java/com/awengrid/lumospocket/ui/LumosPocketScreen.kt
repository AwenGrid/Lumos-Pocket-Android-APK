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
import androidx.compose.foundation.layout.padding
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
import com.awengrid.lumospocket.core.DeviceHealth
import com.awengrid.lumospocket.core.ExecutionMode
import com.awengrid.lumospocket.core.FtsHit
import com.awengrid.lumospocket.core.PackStats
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
    val isModelReady: Boolean = false,
    val isGenerating: Boolean = false,
    val councilEnabled: Boolean = false,
    val councilSpecialist: String = "",
    val saveCouncilToNotes: Boolean = true,
    val encryptNotes: Boolean = true,
    val lanUrl: String = "http://192.168.1.100:1234/v1",
    val lanModel: String = "openai/gpt-oss-20b",
    val pocketSyncUrl: String = "http://192.168.1.100:8765",
    val pocketSyncToken: String = "",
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
    onPickPromptFile: () -> Unit,
    onPickSentinelJson: () -> Unit,
    onToggleCouncil: (Boolean) -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showCitationsFor by remember { mutableStateOf<List<FtsHit>?>(null) }

    Scaffold(
        containerColor = BgDeep,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CardDark)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "LUMOS POCKET v1.2",
                            color = GoldAccent,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp
                        )
                        Text(
                            text = "URE-VM ${"%03d".format(state.ureTick)}/370 | L=${UreConstants.LION_CONSTANT} | ${state.deviceHealth.availRamMb}/${state.deviceHealth.totalRamMb}MB | ${state.deviceHealth.thermalStatus}",
                            color = if (state.deviceHealth.thermalThrottleWarning || state.deviceHealth.lowMemory) RedWarn else TextMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val isLan = state.mode == ExecutionMode.SOVEREIGN_LAN
                        Box(
                            modifier = Modifier
                                .border(1.dp, if (isLan) CyanAccent else GreenOk, RoundedCornerShape(8.dp))
                                .clickable {
                                    onToggleMode(if (isLan) ExecutionMode.OFFLINE_POCKET else ExecutionMode.SOVEREIGN_LAN)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isLan) "LAN" else "OFFLINE",
                                color = if (isLan) CyanAccent else GreenOk,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = { showSettings = true },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text("VAULT", color = GoldAccent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }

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
            title = { Text("Sovereign Vault & Runtime v1.2", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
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
                    OutlinedTextField(
                        value = specialistEdit,
                        onValueChange = { specialistEdit = it },
                        label = { Text("Optional 3-Pass Council Middle Node (e.g. tesla)", fontSize = 10.sp) },
                        singleLine = true
                    )
                    HorizontalDivider(color = Color(0xFF334155))
                    Text("Sovereign LAN Bridge (RFC 1918 Wi-Fi Only)", fontSize = 12.sp, color = CyanAccent, fontWeight = FontWeight.Bold)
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
}
