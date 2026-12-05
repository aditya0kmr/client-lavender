package com.lavender.client.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.lavender.client.device.DeviceHealthSnapshot
import com.lavender.client.mesh.AadyaEmbodimentState
import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.BackupEntry
import com.lavender.client.mesh.CallHistoryEntry
import com.lavender.client.mesh.AgentEntry
import com.lavender.client.mesh.ConversationLine
import com.lavender.client.mesh.MemoryEntry
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.mesh.MissionEntry
import com.lavender.client.mesh.PersonalityState
import com.lavender.client.mesh.RoutineEntry
import com.lavender.client.mesh.ScheduledCommEntry
import com.lavender.client.mesh.SentinelApprovalItem
import com.lavender.client.mesh.SpectraChannel
import com.lavender.client.media.SpectraMediaPanel
import com.lavender.client.spatial.HabitatProfiles
import com.lavender.client.spatial.HabitatRepository
import com.lavender.client.spatial.SpecialistPanelData

enum class LavenderTab(val label: String) {
    AADYA("AADYA"),
    AGENTS("Agents (111)"),
    MEDIA("SPECTRA"),
    SENTINEL("SENTINEL"),
    PAIRING("Pairing"),
}

@Composable
fun LavenderShellScreen(
    runtimeState: MeshRuntimeState,
    anhmsState: ANHMSCharacterState,
    lastSeq: Long,
    lastVerifiedAt: String,
    connectionError: String?,
    is3dModeEnabled: Boolean,
    onToggle3dMode: () -> Unit,
    reducedMotion: Boolean = false,
    onToggleReducedMotion: () -> Unit = {},
    missions: List<MissionEntry> = emptyList(),
    onRefreshMissions: () -> Unit = {},
    embodimentState: AadyaEmbodimentState = AadyaEmbodimentState(),
    personalityState: PersonalityState = PersonalityState(),
    scheduledComms: List<ScheduledCommEntry> = emptyList(),
    routines: List<RoutineEntry> = emptyList(),
    backups: List<BackupEntry> = emptyList(),
    memories: List<MemoryEntry> = emptyList(),
    callHistory: List<CallHistoryEntry> = emptyList(),
    deviceHealth: DeviceHealthSnapshot = DeviceHealthSnapshot(-1, false, 0f, false, null),
    onCallAction: (String) -> Unit = {},
    isHandsFreeCall: Boolean = false,
    onToggleHandsFreeCall: () -> Unit = {},
    onUpdateEmbodiment: (org.json.JSONObject) -> Unit = {},
    onUpdatePersonality: (org.json.JSONObject) -> Unit = {},
    onRefreshSchedule: () -> Unit = {},
    onScheduleComm: (String, String, Int) -> Unit = { _, _, _ -> },
    onRoutineAction: (org.json.JSONObject) -> Unit = {},
    onCreateBackup: () -> Unit = {},
    onRestoreBackup: (String, String) -> Unit = { _, _ -> },
    onAddMemory: (String) -> Unit = {},
    onDeleteMemory: (Long) -> Unit = {},
    onRefreshCallHistory: () -> Unit = {},
    onClearCallHistory: () -> Unit = {},
    onOpenSystemDialer: (String) -> Boolean = { false },
    onRefreshDeviceHealth: () -> Unit = {},
    conversation: List<ConversationLine>,
    agents: List<AgentEntry>,
    sentinelItems: List<SentinelApprovalItem>,
    pocoHost: String,
    onPairWithPin: (host: String, pin: String) -> Unit,
    onSendCommand: (String) -> Unit,
    onSearchAgents: (String) -> Unit,
    onDenySentinel: (String) -> Unit,
    onEmergencyPause: () -> Unit,
    activeHabitatTitle: String = "Central Intelligence Residence",
    activeAgentId: String = "AZ-001",
    specialistPanel: SpecialistPanelData? = null,
    onSelectHabitatAgent: (String) -> Unit = {},
    voiceCaption: String? = null,
    isTtsEnabled: Boolean = false,
    isMicActive: Boolean = false,
    usePocoOfflinePtt: Boolean = true,
    onToggleTts: () -> Unit = {},
    onTogglePttMode: () -> Unit = {},
    onStartPushToTalk: () -> Unit = {},
    onBargeInStop: () -> Unit = {},
    spectraChannels: List<SpectraChannel> = emptyList(),
    onSearchSpectra: (String) -> Unit = {},
    onMediaPlayingChanged: (Boolean) -> Unit = {},
    spatialViewportSlot: @Composable () -> Unit = {
        Default2DStageCard(runtimeState = runtimeState, anhmsState = anhmsState)
    },
) {
    var activeTab by remember { mutableStateOf(LavenderTab.AADYA) }
    var previousTab by remember { mutableStateOf(LavenderTab.AADYA) }
    var allow3dMountAfterMedia by remember { mutableStateOf(true) }
    var commandText by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showMissionsDialog by remember { mutableStateOf(false) }
    var showEmbodimentDialog by remember { mutableStateOf(false) }
    var newMissionText by remember { mutableStateOf("") }
    var dialerNumber by remember { mutableStateOf("") }
    var selectedAgentProfile by remember { mutableStateOf<AgentEntry?>(null) }
    var callDurationSec by remember { mutableStateOf(0) }

    LaunchedEffect(embodimentState.callStatus) {
        if (embodimentState.callStatus == "IN_CALL" || embodimentState.callStatus == "MUTED") {
            callDurationSec = 0
            while (true) {
                kotlinx.coroutines.delay(1000)
                callDurationSec += 1
            }
        } else {
            callDurationSec = 0
        }
    }

    LaunchedEffect(activeTab) {
        if (previousTab == LavenderTab.MEDIA && activeTab == LavenderTab.AADYA) {
            allow3dMountAfterMedia = false
            kotlinx.coroutines.delay(80)
            allow3dMountAfterMedia = true
        } else {
            allow3dMountAfterMedia = true
        }
        previousTab = activeTab
    }

    Scaffold(
        containerColor = LavenderPalette.Stage,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LavenderPalette.Surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LAVENDER // AADYA",
                        color = LavenderPalette.AadyaChampagne,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                    Text(
                        text = "${runtimeState.name} · seq#$lastSeq",
                        color = if (runtimeState == MeshRuntimeState.DISCONNECTED || runtimeState == MeshRuntimeState.STALE)
                            LavenderPalette.SentinelCrimson else LavenderPalette.VerifiedEmerald,
                        fontSize = 11.sp,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            onRefreshCallHistory()
                            showEmbodimentDialog = true
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("Style", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            onRefreshMissions()
                            showMissionsDialog = true
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("Missions", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            onRefreshDeviceHealth()
                            showSettingsDialog = true
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("Settings", color = LavenderPalette.TextSecondary, fontSize = 12.sp)
                    }
                }
                if (runtimeState == MeshRuntimeState.DISCONNECTED || runtimeState == MeshRuntimeState.STALE || connectionError != null) {
                    Text(
                        text = "Stale/Offline (${connectionError ?: "Not connected"}) · Last verified: $lastVerifiedAt",
                        color = LavenderPalette.SentinelCrimson,
                        fontSize = 11.sp,
                    )
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(LavenderPalette.Surface)) {
                if (activeTab == LavenderTab.AADYA) {
                    if (!voiceCaption.isNullOrBlank()) {
                        Text(
                            text = voiceCaption,
                            color = LavenderPalette.AadyaChampagne,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item {
                            if (embodimentState.callStatus == "IDLE") {
                                Button(
                                    onClick = { onCallAction("start") },
                                    colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.VerifiedEmerald),
                                ) {
                                    Text("Call AADYA", color = LavenderPalette.Stage, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val mins = callDurationSec / 60
                                    val secs = callDurationSec % 60
                                    Text(
                                        text = if (embodimentState.callStatus == "RINGING") "RINGING"
                                        else "%02d:%02d".format(mins, secs),
                                        color = LavenderPalette.VerifiedEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    if (embodimentState.callStatus == "RINGING") {
                                        Button(
                                            onClick = { onCallAction("start") },
                                            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.VerifiedEmerald),
                                        ) {
                                            Text("Answer", color = LavenderPalette.Stage, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(onClick = { onCallAction("reject") }) {
                                            Text("Decline", color = LavenderPalette.SentinelCrimson, fontSize = 11.sp)
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                onCallAction(if (embodimentState.callStatus == "MUTED") "unmute" else "mute")
                                            },
                                        ) {
                                            Text(
                                                if (embodimentState.callStatus == "MUTED") "Resume" else "Mute",
                                                color = LavenderPalette.AadyaChampagne,
                                                fontSize = 11.sp,
                                            )
                                        }
                                        OutlinedButton(onClick = { onCallAction("end") }) {
                                            Text("End Call", color = LavenderPalette.SentinelCrimson, fontSize = 11.sp)
                                        }
                                        FilterChip(
                                            selected = isHandsFreeCall,
                                            onClick = onToggleHandsFreeCall,
                                            label = { Text(if (isHandsFreeCall) "VAD ON" else "Hands-Free", fontSize = 10.sp) },
                                        )
                                    }
                                }
                            }
                        }
                        item {
                            OutlinedButton(onClick = onStartPushToTalk) {
                                Text(
                                    if (isMicActive) "REC" else "PTT",
                                    color = if (isMicActive) LavenderPalette.SentinelCrimson else LavenderPalette.AadyaChampagne,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        item {
                            OutlinedButton(onClick = onBargeInStop) {
                                Text("Stop", color = LavenderPalette.SentinelCrimson, fontSize = 11.sp)
                            }
                        }
                        item {
                            OutlinedButton(onClick = onTogglePttMode) {
                                Text(
                                    if (usePocoOfflinePtt) "POCO" else "ROM",
                                    color = LavenderPalette.TextSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        item {
                            OutlinedButton(onClick = onToggleTts) {
                                Text(
                                    if (isTtsEnabled) "TTS:ON" else "TTS:OFF",
                                    color = if (isTtsEnabled) LavenderPalette.VerifiedEmerald else LavenderPalette.TextSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val quickCommands = listOf(
                            "Briefing" to "crown briefing",
                            "Missions" to "missions",
                            "Repos" to "github status",
                            "FORGE" to "forge status",
                        )
                        items(quickCommands) { (label, cmd) ->
                            FilterChip(
                                selected = false,
                                onClick = { onSendCommand(cmd) },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = false,
                                onClick = { onUpdateEmbodiment(org.json.JSONObject().put("auto_adapt", true)) },
                                label = { Text("Adapt Look", fontSize = 11.sp) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = commandText,
                            onValueChange = { commandText = it },
                            placeholder = { Text("Command AADYA…", fontSize = 13.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                if (commandText.isNotBlank()) {
                                    onSendCommand(commandText.trim())
                                    commandText = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.AadyaChampagne),
                        ) {
                            Text("Send", color = LavenderPalette.Stage, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                NavigationBar(containerColor = LavenderPalette.SurfaceElevated) {
                    LavenderTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            icon = {},
                            label = {
                                Text(
                                    text = tab.label,
                                    fontSize = 12.sp,
                                    color = if (activeTab == tab) LavenderPalette.AadyaChampagne else LavenderPalette.TextSecondary,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(12.dp)
        ) {
            when (activeTab) {
                LavenderTab.AADYA -> AadyaHomePane(
                    runtimeState = runtimeState,
                    anhmsState = anhmsState,
                    is3dModeEnabled = is3dModeEnabled && allow3dMountAfterMedia,
                    onToggle3dMode = onToggle3dMode,
                    activeHabitatTitle = activeHabitatTitle,
                    activeAgentId = activeAgentId,
                    specialistPanel = specialistPanel,
                    onReturnToAadya = { onSelectHabitatAgent("AZ-001") },
                    conversation = conversation,
                    spatialViewportSlot = spatialViewportSlot,
                )
                LavenderTab.AGENTS -> AgentDirectoryPane(
                    agents = agents,
                    onSearchAgents = onSearchAgents,
                    onInspectAgent = { entry -> selectedAgentProfile = entry },
                )
                LavenderTab.MEDIA -> SpectraMediaPanel(
                    channels = spectraChannels,
                    onSearchChannels = onSearchSpectra,
                    onPlayingStateChanged = onMediaPlayingChanged,
                )
                LavenderTab.SENTINEL -> SentinelViewerPane(
                    items = sentinelItems,
                    onDeny = onDenySentinel,
                    onEmergencyPause = onEmergencyPause,
                )
                LavenderTab.PAIRING -> PairingPane(
                    initialHost = pocoHost.ifBlank { "http://127.0.0.1:8443" },
                    onPairWithPin = onPairWithPin,
                )
            }
        }
    }

    selectedAgentProfile?.let { agent ->
        val hasHabitat = HabitatRepository.hasHabitat(agent.agentId)
        AlertDialog(
            onDismissRequest = { selectedAgentProfile = null },
            containerColor = LavenderPalette.SurfaceElevated,
            title = {
                Text("${agent.agentId} · ${agent.name}", color = LavenderPalette.AadyaChampagne, fontSize = 16.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(agent.role, color = LavenderPalette.TextPrimary, fontSize = 13.sp)
                    Text("Surface: ${agent.surface.uppercase()} · Tier: ${agent.riskTier}", color = LavenderPalette.TextSecondary, fontSize = 12.sp)
                    Text("Lifecycle: ${agent.lifecycle}", color = LavenderPalette.VerifiedEmerald, fontSize = 12.sp)
                    if (!hasHabitat) {
                        Text(
                            "Uses AZ-001 Residence fallback until dedicated habitat manifest is added.",
                            color = LavenderPalette.TextSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (hasHabitat) {
                        Button(
                            onClick = {
                                onSelectHabitatAgent(agent.agentId)
                                selectedAgentProfile = null
                                activeTab = LavenderTab.AADYA
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.AadyaChampagne),
                        ) {
                            Text("Enter Habitat", color = LavenderPalette.Stage, fontSize = 12.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onSendCommand("delegate ${agent.agentId} status check")
                            selectedAgentProfile = null
                            activeTab = LavenderTab.AADYA
                        },
                    ) {
                        Text("Delegate", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedAgentProfile = null }) {
                    Text("Close", color = LavenderPalette.TextSecondary)
                }
            },
        )
    }

    if (showSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showSettingsDialog = false },
            containerColor = LavenderPalette.SurfaceElevated,
            title = { Text("Device & Spatial Settings", color = LavenderPalette.AadyaChampagne, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("3D Filament Viewport", color = LavenderPalette.TextPrimary, fontSize = 13.sp)
                        Switch(checked = is3dModeEnabled, onCheckedChange = { onToggle3dMode() })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Reduced Motion", color = LavenderPalette.TextPrimary, fontSize = 13.sp)
                        Switch(checked = reducedMotion, onCheckedChange = { onToggleReducedMotion() })
                    }
                    Text(
                        "POCO Host: ${pocoHost.ifBlank { "Not paired" }}\nLast verified: $lastVerifiedAt\nMESH seq: #$lastSeq",
                        color = LavenderPalette.TextSecondary,
                        fontSize = 12.sp,
                    )
                    val batText = if (deviceHealth.batteryPct >= 0) "${deviceHealth.batteryPct}% (${if (deviceHealth.isCharging) "Charging" else "Battery"})" else "UNKNOWN"
                    val tempText = if (deviceHealth.temperatureC > 0f) "${"%.1f".format(deviceHealth.temperatureC)}°C" else "UNKNOWN"
                    Text(
                        "Device Health: $batText · Temp: $tempText" +
                            (deviceHealth.reason?.let { "\n3D Guard: $it" } ?: ""),
                        color = if (deviceHealth.shouldThrottle3d) LavenderPalette.SentinelCrimson else LavenderPalette.VerifiedEmerald,
                        fontSize = 12.sp,
                    )
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    var bgMeshEnabled by remember { mutableStateOf(com.lavender.client.mesh.MeshForegroundService.isRunning) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Always-On Background MESH", color = LavenderPalette.TextPrimary, fontSize = 13.sp)
                        Switch(
                            checked = bgMeshEnabled,
                            onCheckedChange = { on ->
                                bgMeshEnabled = on
                                if (on) com.lavender.client.mesh.MeshForegroundService.start(ctx)
                                else com.lavender.client.mesh.MeshForegroundService.stop(ctx)
                            },
                        )
                    }
                    val queuedCount = com.lavender.client.mesh.OfflineCommandQueue.size(ctx)
                    Text(
                        "Offline Queue: $queuedCount pending",
                        color = LavenderPalette.TextSecondary,
                        fontSize = 11.sp,
                    )
                    OutlinedButton(onClick = {
                        runCatching {
                            val intent = android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}"),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(intent)
                        }
                    }) {
                        Text("MIUI / App Permissions", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                    }
                    Text(
                        "Security: Read-only spatial client. R4/R5 Argon2id approvals run on POCO only.",
                        color = LavenderPalette.SentinelCrimson,
                        fontSize = 11.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettingsDialog = false }) {
                    Text("Done", color = LavenderPalette.AadyaChampagne)
                }
            },
        )
    }

    if (showMissionsDialog) {
        var newRoutineText by remember { mutableStateOf("") }
        var newMemoryText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMissionsDialog = false },
            containerColor = LavenderPalette.SurfaceElevated,
            title = { Text("AADYA Crown-0 Missions (${missions.size})", color = LavenderPalette.AadyaChampagne, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newMissionText,
                            onValueChange = { newMissionText = it },
                            placeholder = { Text("New mission…", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                if (newMissionText.isNotBlank()) {
                                    onSendCommand("mission add ${newMissionText.trim()}")
                                    newMissionText = ""
                                    onRefreshMissions()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.AadyaChampagne),
                        ) {
                            Text("Add", color = LavenderPalette.Stage, fontSize = 12.sp)
                        }
                    }
                    if (missions.isEmpty()) {
                        Text(
                            "No missions queued yet. Add one above or delegate from Agents (111).",
                            color = LavenderPalette.TextSecondary,
                            fontSize = 12.sp,
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.height(200.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(missions, key = { it.id }) { m ->
                                Card(colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface)) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("#${m.id} · ${m.targetAgent}", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                                            Text(
                                                m.status,
                                                color = if (m.status == "COMPLETED") LavenderPalette.VerifiedEmerald else LavenderPalette.TextSecondary,
                                                fontSize = 11.sp,
                                            )
                                        }
                                        Text(m.title, color = LavenderPalette.TextPrimary, fontSize = 12.sp)
                                        if (m.resultSummary.isNotBlank()) {
                                            Text(
                                                m.resultSummary,
                                                color = LavenderPalette.TextSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Routines & Reminders (${routines.size})", color = LavenderPalette.AadyaChampagne, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newRoutineText,
                            onValueChange = { newRoutineText = it },
                            placeholder = { Text("Hourly reminder…", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            if (newRoutineText.isNotBlank()) {
                                onRoutineAction(
                                    org.json.JSONObject()
                                        .put("action", "create")
                                        .put("title", newRoutineText.trim())
                                        .put("kind", "REMINDER")
                                        .put("interval_minutes", 60),
                                )
                                newRoutineText = ""
                            }
                        }) {
                            Text("+60m", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                        }
                    }
                    routines.take(3).forEach { r ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${r.title} (${r.intervalMinutes}m)",
                                color = if (r.enabled) LavenderPalette.TextPrimary else LavenderPalette.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                onRoutineAction(
                                    org.json.JSONObject()
                                        .put("action", "toggle")
                                        .put("id", r.id)
                                        .put("enabled", !r.enabled),
                                )
                            }) {
                                Text(if (r.enabled) "Pause" else "Resume", color = LavenderPalette.AadyaChampagne, fontSize = 10.sp)
                            }
                            TextButton(onClick = {
                                onRoutineAction(org.json.JSONObject().put("action", "delete").put("id", r.id))
                            }) {
                                Text("Del", color = LavenderPalette.SentinelCrimson, fontSize = 10.sp)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            backups.firstOrNull()?.let { "Backup: ${it.sha256.take(10)}…" } ?: "No POCO snapshot yet",
                            color = LavenderPalette.TextSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f),
                        )
                        backups.firstOrNull()?.let { latest ->
                            TextButton(onClick = { onRestoreBackup(latest.filename, latest.sha256) }) {
                                Text("Restore", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                            }
                        }
                        OutlinedButton(onClick = onCreateBackup) {
                            Text("Snapshot", color = LavenderPalette.VerifiedEmerald, fontSize = 11.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("AADYA Memories (${memories.size})", color = LavenderPalette.AadyaChampagne, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newMemoryText,
                            onValueChange = { newMemoryText = it },
                            placeholder = { Text("Remember fact…", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            if (newMemoryText.isNotBlank()) {
                                onAddMemory(newMemoryText.trim())
                                newMemoryText = ""
                            }
                        }) {
                            Text("Save", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                        }
                    }
                    memories.take(3).forEach { mem ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "[${mem.category}] ${mem.content}",
                                color = LavenderPalette.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onDeleteMemory(mem.id) }) {
                                Text("Del", color = LavenderPalette.SentinelCrimson, fontSize = 10.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onSendCommand("mission run")
                        onRefreshMissions()
                    }) {
                        Text("Run Next", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onRefreshMissions() }) {
                        Text("Refresh", color = LavenderPalette.TextSecondary, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showMissionsDialog = false }) {
                    Text("Close", color = LavenderPalette.TextSecondary)
                }
            },
        )
    }

    if (showEmbodimentDialog) {
        var proactiveKind by remember { mutableStateOf("MESSAGE") }
        var proactiveMsg by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEmbodimentDialog = false },
            containerColor = LavenderPalette.SurfaceElevated,
            title = {
                Text(
                    "AADYA · ${embodimentState.moodLabel} (${embodimentState.personalityMode})",
                    color = LavenderPalette.AadyaChampagne,
                    fontSize = 15.sp,
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        Text("Personality Mode (Sensitive modes default OFF)", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("EVERYDAY", "WORK_FOCUS", "WARM_COMPANION", "QUIET", "AFFECTION", "ROMANTIC", "THEATRICAL")) { mode ->
                                FilterChip(
                                    selected = embodimentState.personalityMode == mode,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("personality_mode", mode)) },
                                    label = { Text(mode.replace("_", " "), fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                    item {
                        Text("Session Expiry Timer", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf(15 to "15m", 30 to "30m", 60 to "1h", 0 to "Manual")) { (mins, label) ->
                                FilterChip(
                                    selected = embodimentState.sessionDurationMin == mins,
                                    onClick = {
                                        onUpdateEmbodiment(
                                            org.json.JSONObject().put(
                                                "mode_controls",
                                                org.json.JSONObject().put("session_duration_min", mins),
                                            )
                                        )
                                    },
                                    label = { Text(label, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                    item {
                        Text("Optional Mode Intensity (User Opt-In)", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        val sliders = listOf(
                            Triple("Affection", "affection_intensity", embodimentState.affectionIntensity),
                            Triple("Romantic", "romantic_interest", embodimentState.romanticInterest),
                            Triple("Flirting", "flirting_frequency", embodimentState.flirtingFrequency),
                            Triple("Theatrical", "theatrical_intensity", embodimentState.theatricalIntensity),
                        )
                        sliders.forEach { (label, key, currentVal) ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(label, color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                                    Text("$currentVal%", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                                }
                                Slider(
                                    value = currentVal.toFloat(),
                                    onValueChange = { newVal ->
                                        onUpdateEmbodiment(
                                            org.json.JSONObject().put(
                                                "mode_controls",
                                                org.json.JSONObject().put(key, newVal.toInt()),
                                            )
                                        )
                                    },
                                    valueRange = 0f..100f,
                                )
                            }
                        }
                    }
                    item {
                        Text("Wardrobe: ${embodimentState.currentOutfit}", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(embodimentState.outfitOptions) { outfit ->
                                FilterChip(
                                    selected = embodimentState.currentOutfit == outfit,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("outfit", outfit)) },
                                    label = { Text(outfit, fontSize = 11.sp) },
                                )
                            }
                        }
                        Text("Wardrobe Autonomy", color = LavenderPalette.TextSecondary, fontSize = 10.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("AUTOMATIC", "SUGGESTED", "INDEPENDENT")) { level ->
                                FilterChip(
                                    selected = embodimentState.wardrobeAutonomy == level,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("wardrobe_autonomy", level)) },
                                    label = { Text(level, fontSize = 10.sp) },
                                )
                            }
                        }
                    }
                    item {
                        Text("Body Preset & Face Lock", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("original", "petite", "athletic", "curvy")) { preset ->
                                FilterChip(
                                    selected = embodimentState.bodyPreset == preset,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("body_preset", preset)) },
                                    label = { Text(preset.replaceFirstChar { it.uppercase() }, fontSize = 11.sp) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Lock Canonical Face Identity", color = LavenderPalette.TextPrimary, fontSize = 12.sp)
                            Switch(
                                checked = embodimentState.faceIdentityLock,
                                onCheckedChange = { locked ->
                                    onUpdateEmbodiment(org.json.JSONObject().put("face_identity_lock", locked))
                                },
                            )
                        }
                    }
                    item {
                        Text("Environment: ${embodimentState.currentEnvironment} (${embodimentState.lighting})", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(embodimentState.environmentOptions) { envName ->
                                FilterChip(
                                    selected = embodimentState.currentEnvironment == envName,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("environment", envName)) },
                                    label = { Text(envName, fontSize = 11.sp) },
                                )
                            }
                        }
                        Text("Atmosphere & Soundscape", color = LavenderPalette.TextSecondary, fontSize = 10.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("CLEAR", "RAIN", "MIST", "AURORA", "STARFIELD")) { atm ->
                                FilterChip(
                                    selected = embodimentState.atmosphere == atm,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("atmosphere", atm)) },
                                    label = { Text(atm, fontSize = 10.sp) },
                                )
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("NONE", "ROOM_AMBIENCE", "RAIN_AMBIENCE", "NATURE")) { snd ->
                                FilterChip(
                                    selected = embodimentState.soundscape == snd,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("soundscape", snd)) },
                                    label = { Text(snd.replace("_", " "), fontSize = 10.sp) },
                                )
                            }
                        }
                        Text("Environment Autonomy", color = LavenderPalette.TextSecondary, fontSize = 10.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("REACTIVE", "PROACTIVE", "CREATIVE")) { ea ->
                                FilterChip(
                                    selected = embodimentState.environmentAutonomy == ea,
                                    onClick = { onUpdateEmbodiment(org.json.JSONObject().put("environment_autonomy", ea)) },
                                    label = { Text(ea, fontSize = 10.sp) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Lock Environment", color = LavenderPalette.TextPrimary, fontSize = 12.sp)
                            Switch(
                                checked = embodimentState.environmentLocked,
                                onCheckedChange = { locked ->
                                    onUpdateEmbodiment(org.json.JSONObject().put("environment_locked", locked))
                                },
                            )
                        }
                    }
                    item {
                        Text("Calling & Availability Control Panel", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        val toggles = listOf(
                            Triple("User can call AADYA", "user_can_call", embodimentState.userCanCall),
                            Triple("AADYA proactive calls", "aadya_can_initiate", embodimentState.aadyaCanInitiate),
                            Triple("Casual proactive calls", "casual_proactive_calls", embodimentState.casualProactiveCalls),
                            Triple("Reminder calls", "reminder_calls", embodimentState.reminderCalls),
                            Triple("Project update calls", "project_update_calls", embodimentState.projectUpdateCalls),
                            Triple("Scheduled check-ins", "scheduled_checkins", embodimentState.scheduledCheckins),
                            Triple("Voice notifications", "voice_notifications", embodimentState.voiceNotifications),
                            Triple("Quiet mode", "quiet_mode", embodimentState.quietMode),
                            Triple("Quiet hours (${embodimentState.quietHoursStart}:00-${embodimentState.quietHoursEnd}:00)", "quiet_hours_enabled", embodimentState.quietHoursEnabled),
                        )
                        toggles.forEach { (label, key, value) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(label, color = LavenderPalette.TextPrimary, fontSize = 12.sp)
                                Switch(
                                    checked = value,
                                    onCheckedChange = { checked ->
                                        onUpdateEmbodiment(
                                            org.json.JSONObject().put(
                                                "calling_prefs",
                                                org.json.JSONObject().put(key, checked),
                                            )
                                        )
                                    },
                                )
                            }
                        }
                    }
                    item {
                        Text("Simulated Neurochemistry (Non-Conscious)", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        val metrics = listOf(
                            "Dopamine" to embodimentState.dopamineSim,
                            "Serotonin" to embodimentState.serotoninSim,
                            "Oxytocin" to embodimentState.oxytocinSim,
                            "Noradrenaline" to embodimentState.noradrenalineSim,
                            "Endorphin" to embodimentState.endorphinSim,
                            "Cortisol" to embodimentState.cortisolSim,
                        )
                        metrics.forEach { (label, valF) ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(label, color = LavenderPalette.TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(0.35f))
                                LinearProgressIndicator(
                                    progress = { valF.coerceIn(0f, 1f) },
                                    modifier = Modifier.weight(0.65f).height(6.dp),
                                    color = if (label == "Cortisol") LavenderPalette.SentinelCrimson else LavenderPalette.AadyaChampagne,
                                )
                            }
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Call History (${callHistory.size})", color = LavenderPalette.AadyaChampagne, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (callHistory.isNotEmpty()) {
                                TextButton(onClick = onClearCallHistory) {
                                    Text("Clear", color = LavenderPalette.SentinelCrimson, fontSize = 11.sp)
                                }
                            }
                        }
                        if (callHistory.isEmpty()) {
                            Text("No calls recorded.", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        } else {
                            callHistory.take(5).forEach { entry ->
                                Text(
                                    "${entry.initiator} · ${entry.outcome} · ${entry.durationSec}s" +
                                        if (entry.reason.isNotBlank()) " — ${entry.reason}" else "",
                                    color = LavenderPalette.TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    item {
                        Text("System Cellular Dialer (User Confirms)", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = dialerNumber,
                                onValueChange = { dialerNumber = it },
                                placeholder = { Text("Phone number…", fontSize = 12.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = { onOpenSystemDialer(dialerNumber) }) {
                                Text("Dialer", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                            }
                        }
                    }
                    item {
                        Text("Evolving Personality Traits (Phase 1)", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        if (personalityState.traits.isEmpty()) {
                            Text("Syncing personality traits…", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                personalityState.traits.entries.take(6).forEach { (trait, value) ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "${trait.replace("_", " ")}: ${value.toInt()}",
                                            color = LavenderPalette.TextPrimary,
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(onClick = {
                                                onUpdatePersonality(
                                                    org.json.JSONObject()
                                                        .put("trait", trait)
                                                        .put("delta", -2)
                                                        .put("reason", "user_lavender_adjust"),
                                                )
                                            }) {
                                                Text("-2", color = LavenderPalette.TextSecondary, fontSize = 10.sp)
                                            }
                                            OutlinedButton(onClick = {
                                                onUpdatePersonality(
                                                    org.json.JSONObject()
                                                        .put("trait", trait)
                                                        .put("delta", 2)
                                                        .put("reason", "user_lavender_adjust"),
                                                )
                                            }) {
                                                Text("+2", color = LavenderPalette.AadyaChampagne, fontSize = 10.sp)
                                            }
                                        }
                                    }
                                }
                                personalityState.history.firstOrNull()?.let { latest ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            "Last: ${latest.trait} ${latest.oldVal.toInt()}→${latest.newVal.toInt()} (${latest.reason})",
                                            color = LavenderPalette.TextSecondary,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(onClick = {
                                            onUpdatePersonality(org.json.JSONObject().put("rollback_id", latest.id))
                                        }) {
                                            Text("Rollback", color = LavenderPalette.SentinelCrimson, fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Proactive Schedule (Phase 5)", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                            TextButton(onClick = onRefreshSchedule) {
                                Text("Refresh", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("MESSAGE", "CALL").forEach { kind ->
                                FilterChip(
                                    selected = proactiveKind == kind,
                                    onClick = { proactiveKind = kind },
                                    label = { Text(kind, fontSize = 10.sp) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = proactiveMsg,
                                onValueChange = { proactiveMsg = it },
                                placeholder = { Text("Proactive check-in…", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = {
                                    if (proactiveMsg.isNotBlank()) {
                                        onScheduleComm(proactiveKind, proactiveMsg.trim(), 0)
                                        proactiveMsg = ""
                                    }
                                },
                            ) {
                                Text("Queue", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                            }
                        }
                        scheduledComms.take(4).forEach { item ->
                            Text(
                                "#${item.id} · ${item.kind} [${item.status}]: ${item.message}",
                                color = LavenderPalette.TextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateEmbodiment(org.json.JSONObject().put("reset_to_everyday", true))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.SentinelCrimson),
                ) {
                    Text("RESET TO EVERYDAY", color = LavenderPalette.TextPrimary, fontSize = 11.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmbodimentDialog = false }) {
                    Text("Close", color = LavenderPalette.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun Default2DStageCard(runtimeState: MeshRuntimeState, anhmsState: ANHMSCharacterState) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp),
        colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
        border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "AADYA (AZ-001) — 2D Safe Shell",
                color = LavenderPalette.AadyaChampagne,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Character State: ${anhmsState.name}  |  MESH: ${runtimeState.name}",
                color = LavenderPalette.TextSecondary,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun AadyaHomePane(
    runtimeState: MeshRuntimeState,
    anhmsState: ANHMSCharacterState,
    is3dModeEnabled: Boolean,
    onToggle3dMode: () -> Unit,
    reducedMotion: Boolean = false,
    onToggleReducedMotion: () -> Unit = {},
    missions: List<MissionEntry> = emptyList(),
    onRefreshMissions: () -> Unit = {},
    embodimentState: AadyaEmbodimentState = AadyaEmbodimentState(),
    personalityState: PersonalityState = PersonalityState(),
    scheduledComms: List<ScheduledCommEntry> = emptyList(),
    routines: List<RoutineEntry> = emptyList(),
    backups: List<BackupEntry> = emptyList(),
    memories: List<MemoryEntry> = emptyList(),
    callHistory: List<CallHistoryEntry> = emptyList(),
    deviceHealth: DeviceHealthSnapshot = DeviceHealthSnapshot(-1, false, 0f, false, null),
    onCallAction: (String) -> Unit = {},
    isHandsFreeCall: Boolean = false,
    onToggleHandsFreeCall: () -> Unit = {},
    onUpdateEmbodiment: (org.json.JSONObject) -> Unit = {},
    onUpdatePersonality: (org.json.JSONObject) -> Unit = {},
    onRefreshSchedule: () -> Unit = {},
    onScheduleComm: (String, String, Int) -> Unit = { _, _, _ -> },
    onRoutineAction: (org.json.JSONObject) -> Unit = {},
    onCreateBackup: () -> Unit = {},
    onRestoreBackup: (String, String) -> Unit = { _, _ -> },
    onAddMemory: (String) -> Unit = {},
    onDeleteMemory: (Long) -> Unit = {},
    onRefreshCallHistory: () -> Unit = {},
    onClearCallHistory: () -> Unit = {},
    onOpenSystemDialer: (String) -> Boolean = { false },
    onRefreshDeviceHealth: () -> Unit = {},
    activeHabitatTitle: String,
    activeAgentId: String,
    specialistPanel: SpecialistPanelData?,
    onReturnToAadya: () -> Unit,
    conversation: List<ConversationLine>,
    spatialViewportSlot: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = "$activeAgentId · $activeHabitatTitle",
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "habitatBanner",
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            ) { banner ->
                Text(
                    text = banner,
                    color = LavenderPalette.AadyaChampagne,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ComposeSurface(
                color = LavenderPalette.SurfaceElevated,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onToggle3dMode),
            ) {
                Text(
                    text = if (is3dModeEnabled) "2D View" else "3D View",
                    color = LavenderPalette.AadyaChampagne,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }

        if (is3dModeEnabled) {
            spatialViewportSlot()
        } else {
            Default2DStageCard(runtimeState = runtimeState, anhmsState = anhmsState)
        }

        val habitatProfile = HabitatProfiles.forAgent(activeAgentId)
        if (specialistPanel != null || activeAgentId != "AZ-001") {
            Card(
                colors = CardDefaults.cardColors(containerColor = LavenderPalette.SurfaceElevated),
                border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
                shape = RoundedCornerShape(10.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${habitatProfile.agentId} · ${habitatProfile.title}" +
                                (specialistPanel?.let { " (${it.status})" } ?: ""),
                            color = LavenderPalette.AadyaChampagne,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        if (activeAgentId != "AZ-001") {
                            Text(
                                text = "AZ-001",
                                color = LavenderPalette.VerifiedEmerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable(onClick = onReturnToAadya),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Work: ${habitatProfile.workFocus}  ·  Info: ${habitatProfile.infoFocus}",
                        color = LavenderPalette.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (specialistPanel != null && specialistPanel.metrics.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            specialistPanel.metrics.forEach { (k, v) ->
                                Text(
                                    text = "$k: $v",
                                    color = LavenderPalette.TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (conversation.isEmpty()) {
                item(key = "status_ready_card") {
                    val isConnected = runtimeState != MeshRuntimeState.DISCONNECTED && runtimeState != MeshRuntimeState.STALE
                    val statusSummary = when {
                        is3dModeEnabled && isConnected -> "3D Residence active · Live MESH stream connected"
                        is3dModeEnabled && !isConnected -> "3D Residence preview · Pair in Pairing tab for live MESH"
                        !is3dModeEnabled && isConnected -> "2D View active · Live MESH stream connected"
                        else -> "2D View active · Pair with POCO M4 Pro 5G in Pairing tab"
                    }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(
                                "AADYA (AZ-001) · ${anhmsState.name}",
                                color = LavenderPalette.AadyaChampagne,
                                fontSize = 11.sp,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = statusSummary,
                                color = LavenderPalette.TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            items(conversation, key = { it.id }) { line ->
                var expanded by remember(line.id) { mutableStateOf(false) }
                Card(
                    colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded },
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("${line.speaker} · ${line.stateTag}", color = LavenderPalette.AadyaChampagne, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = line.text,
                            color = LavenderPalette.TextPrimary,
                            fontSize = 13.sp,
                            maxLines = if (expanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentDirectoryPane(
    agents: List<AgentEntry>,
    onSearchAgents: (String) -> Unit,
    onInspectAgent: (AgentEntry) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var activeOnly by remember { mutableStateOf(false) }
    var filterTag by remember { mutableStateOf("ALL") }
    val filtered = remember(agents, query, activeOnly, filterTag) {
        agents.filter { a ->
            val matchesQuery = query.isBlank() ||
                a.agentId.contains(query, ignoreCase = true) ||
                a.name.contains(query, ignoreCase = true) ||
                a.role.contains(query, ignoreCase = true)
            val matchesLifecycle = !activeOnly || a.lifecycle == "AVAILABLE"
            val matchesTag = when (filterTag) {
                "HABITATS" -> HabitatRepository.hasHabitat(a.agentId)
                "POCO" -> a.surface.equals("poco", ignoreCase = true) || a.surface.equals("both", ignoreCase = true)
                "LAVENDER" -> a.surface.equals("lavender", ignoreCase = true) || a.surface.equals("both", ignoreCase = true)
                else -> true
            }
            matchesQuery && matchesLifecycle && matchesTag
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                onSearchAgents(it)
            },
            placeholder = { Text("Search AZ-001..AZ-111 (e.g. EMPATH, SENTINEL)…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            item {
                FilterChip(
                    selected = activeOnly,
                    onClick = { activeOnly = !activeOnly },
                    label = { Text("Active", fontSize = 11.sp) },
                )
            }
            items(listOf("ALL" to "All", "HABITATS" to "Habitats (12)", "POCO" to "POCO", "LAVENDER" to "Lavender")) { (tag, label) ->
                FilterChip(
                    selected = filterTag == tag,
                    onClick = { filterTag = tag },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
            item {
                Text("${filtered.size} shown", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.agentId }) { agent ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
                    modifier = Modifier.clickable { onInspectAgent(agent) },
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${agent.agentId} · ${agent.name}", color = LavenderPalette.AadyaChampagne, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${agent.lifecycle} · ${agent.riskTier}",
                                color = if (agent.lifecycle == "AVAILABLE") LavenderPalette.VerifiedEmerald else LavenderPalette.TextSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(agent.role, color = LavenderPalette.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SentinelViewerPane(
    items: List<SentinelApprovalItem>,
    onDeny: (String) -> Unit,
    onEmergencyPause: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = LavenderPalette.SurfaceElevated),
            border = BorderStroke(1.dp, LavenderPalette.SentinelCrimson),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("SENTINEL (AZ-056) — Read-Only R4/R5 Viewer", color = LavenderPalette.SentinelCrimson, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "R4/R5 approvals require Argon2id + single-use nonce confirmation on POCO M4 Pro 5G only. Lavender can inspect, Deny, or Pause.",
                    color = LavenderPalette.TextSecondary,
                    fontSize = 12.sp,
                )
            }
        }
        Button(
            onClick = onEmergencyPause,
            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.SentinelCrimson),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("EMERGENCY PAUSE ALL MISSIONS", color = LavenderPalette.TextPrimary, fontWeight = FontWeight.Bold)
        }
        if (items.isEmpty()) {
            Text("No pending R4/R5 escalations.", color = LavenderPalette.TextSecondary, fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.requestId }) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text("${item.riskTier} · ${item.action}", color = LavenderPalette.SentinelCrimson, fontWeight = FontWeight.Bold)
                            Text("Target: ${item.target}", color = LavenderPalette.TextPrimary, fontSize = 13.sp)
                            Text(item.summary, color = LavenderPalette.TextSecondary, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { onDeny(item.requestId) },
                                border = BorderStroke(1.dp, LavenderPalette.SentinelCrimson),
                            ) {
                                Text("Deny on Lavender", color = LavenderPalette.SentinelCrimson)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingPane(
    initialHost: String,
    onPairWithPin: (host: String, pin: String) -> Unit,
) {
    var host by remember(initialHost) { mutableStateOf(initialHost) }
    var pin by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("POCO M4 Pro 5G Pairing", color = LavenderPalette.AadyaChampagne, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Enter your POCO host:port and the 4-digit PIN generated on POCO (exchanged securely for a Bearer token).",
            color = LavenderPalette.TextSecondary,
            fontSize = 12.sp,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(
                listOf(
                    "USB ADB" to "http://127.0.0.1:8443",
                    "Wi-Fi LAN" to "http://192.168.1.100:8443",
                    "Hotspot" to "http://192.168.43.1:8443",
                )
            ) { (label, preset) ->
                FilterChip(
                    selected = host == preset,
                    onClick = { host = preset },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
        }
        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            label = { Text("POCO Host / IP:Port") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = pin,
            onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) pin = it },
            label = { Text("4-Digit Pairing PIN") },
            placeholder = { Text("e.g. 4829") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { onPairWithPin(host.trim(), pin.trim()) },
            enabled = host.isNotBlank() && pin.length == 4,
            colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.VerifiedEmerald),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Pair & Connect MESH", color = LavenderPalette.Stage, fontWeight = FontWeight.Bold)
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
            shape = RoundedCornerShape(10.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("CONCIERGE-FLOW (AZ-111) Onboarding", color = LavenderPalette.AadyaChampagne, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text("1. Run POCO server on port 8443 (USB ADB reverse or LAN).", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                Text("2. Enter 4-digit PIN above to receive Bearer token.", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                Text("3. Grant Mic & Notifications in Settings -> MIUI Permissions.", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
                Text("4. Tap 3D View in AADYA tab to summon Filament stage.", color = LavenderPalette.TextSecondary, fontSize = 11.sp)
            }
        }
    }
}
