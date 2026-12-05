package com.lavender.client

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.device.CallNotificationHelper
import com.lavender.client.device.CellularCallAdapter
import com.lavender.client.device.DeviceHealthPolicy
import com.lavender.client.device.DeviceHealthSnapshot
import com.lavender.client.mesh.AadyaEmbodimentState
import com.lavender.client.mesh.AgentEntry
import com.lavender.client.mesh.BackupEntry
import com.lavender.client.mesh.CallHistoryEntry
import com.lavender.client.mesh.MemoryEntry
import com.lavender.client.mesh.PersonalityState
import com.lavender.client.mesh.RoutineEntry
import com.lavender.client.mesh.ScheduledCommEntry
import com.lavender.client.mesh.ConversationLine
import com.lavender.client.mesh.MeshAuthStore
import com.lavender.client.mesh.MeshClient
import com.lavender.client.mesh.MeshJsonParser
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.mesh.MissionEntry
import com.lavender.client.mesh.OfflineCommandQueue
import com.lavender.client.mesh.SentinelApprovalItem
import com.lavender.client.mesh.SpectraChannel
import com.lavender.client.media.AmbientSoundscapePlayer
import com.lavender.client.media.SpectraPlaybackPolicy
import com.lavender.client.spatial.FilamentViewport
import com.lavender.client.spatial.HabitatRepository
import com.lavender.client.spatial.SpecialistPanelData
import com.lavender.client.ui.LavenderShellScreen
import com.lavender.client.ui.LavenderTheme
import com.lavender.client.voice.VoiceLoopController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val meshClient = MeshClient()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var runtimeState by mutableStateOf(MeshRuntimeState.DISCONNECTED)
    private var anhmsState by mutableStateOf(ANHMSCharacterState.OFFLINE)
    private var lastSeq by mutableLongStateOf(0L)
    private var lastVerifiedAt by mutableStateOf("Never")
    private var connectionError by mutableStateOf<String?>(null)
    private var is3dModeEnabled by mutableStateOf(false)
    private var reducedMotion by mutableStateOf(false)
    private var pocoHost by mutableStateOf("")
    private var bearerToken by mutableStateOf("")
    private var activeHabitatTitle by mutableStateOf("Central Intelligence Residence")
    private var activeAgentId by mutableStateOf("AZ-001")
    private var specialistPanel by mutableStateOf<SpecialistPanelData?>(null)
    private var voiceCaption by mutableStateOf<String?>(null)
    private var isTtsEnabled by mutableStateOf(false)
    private var isMicActive by mutableStateOf(false)
    private var usePocoOfflinePtt by mutableStateOf(true)
    private lateinit var voiceController: VoiceLoopController
    private val ambientPlayer = AmbientSoundscapePlayer()

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerPtt()
        } else {
            voiceCaption = "Mic permission denied: using text command dock"
        }
    }

    private val conversation = mutableStateListOf<ConversationLine>()
    private val agents = mutableStateListOf<AgentEntry>()
    private val sentinelItems = mutableStateListOf<SentinelApprovalItem>()
    private val spectraChannels = mutableStateListOf<SpectraChannel>()
    private val missions = mutableStateListOf<MissionEntry>()
    private val callHistory = mutableStateListOf<CallHistoryEntry>()
    private var embodimentState by mutableStateOf(AadyaEmbodimentState())
    private var personalityState by mutableStateOf(PersonalityState())
    private val scheduledComms = mutableStateListOf<ScheduledCommEntry>()
    private val routines = mutableStateListOf<RoutineEntry>()
    private val backups = mutableStateListOf<BackupEntry>()
    private val memories = mutableStateListOf<MemoryEntry>()
    private var deviceHealth by mutableStateOf(DeviceHealthSnapshot(-1, false, 0f, false, null))
    private var isVideoPlaying by mutableStateOf(false)
    private var speechEnvelope by androidx.compose.runtime.mutableFloatStateOf(0f)
    private var lastTelemetryWallMs by mutableStateOf(0L)
    private var isHandsFreeCall by mutableStateOf(false)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val handsFreeRearmRunnable = Runnable {
        if (isHandsFreeCall && embodimentState.callStatus == "IN_CALL" && !isMicActive) {
            triggerPtt(autoStopOnSilence = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceController = VoiceLoopController(
            context = this,
            onListeningChanged = { listening ->
                runOnUiThread {
                    isMicActive = listening
                    if (listening) {
                        anhmsState = ANHMSCharacterState.ATTENTIVE
                        voiceCaption = "Listening..."
                    } else if (anhmsState == ANHMSCharacterState.ATTENTIVE) {
                        anhmsState = ANHMSCharacterState.IDLE
                    }
                }
            },
            onSpeakingChanged = { speaking ->
                runOnUiThread {
                    anhmsState = if (speaking) ANHMSCharacterState.SPEAKING else ANHMSCharacterState.IDLE
                    mainHandler.removeCallbacks(handsFreeRearmRunnable)
                    if (!speaking && isHandsFreeCall && embodimentState.callStatus == "IN_CALL") {
                        mainHandler.postDelayed(handsFreeRearmRunnable, 350L)
                    }
                }
            },
            onTranscript = { text ->
                runOnUiThread {
                    voiceCaption = "Heard: $text"
                    dispatchCommand(text)
                }
            },
            onStatusMessage = { msg ->
                runOnUiThread { voiceCaption = msg }
            },
            onOfflinePcmCaptured = { pcmBytes ->
                dispatchOfflineVoicePtt(pcmBytes)
            },
            onSpeechAmplitude = { amp ->
                speechEnvelope = amp
            },
        )
        val savedAuth = MeshAuthStore.load(this)
        if (savedAuth != null) {
            pocoHost = savedAuth.first
            bearerToken = savedAuth.second
        }
        usePocoOfflinePtt = !voiceController.isRomSttAvailable() || pocoHost.isNotBlank()
        if (savedAuth != null) {
            connectAndSync()
        }
        refreshDeviceHealth()
        CallNotificationHelper.showQuickCallNotification(this)
        if (intent?.action == "com.lavender.client.ACTION_CALL_AADYA") {
            handleCallAction("start")
        }
        setContent {
            androidx.compose.runtime.LaunchedEffect(embodimentState.soundscape, embodimentState.quietMode) {
                ambientPlayer.setSoundscape(embodimentState.soundscape, embodimentState.quietMode)
            }
            androidx.compose.runtime.LaunchedEffect(runtimeState) {
                while (true) {
                    kotlinx.coroutines.delay(5_000L)
                    if (lastTelemetryWallMs > 0L &&
                        runtimeState in setOf(MeshRuntimeState.AVAILABLE, MeshRuntimeState.QUEUED, MeshRuntimeState.RUNNING, MeshRuntimeState.VERIFYING)
                    ) {
                        val elapsed = System.currentTimeMillis() - lastTelemetryWallMs
                        if (elapsed > 10_000L) {
                            meshClient.sendWsPing()
                        }
                        if (elapsed > 22_000L) {
                            runtimeState = MeshRuntimeState.STALE
                        }
                    }
                }
            }
            LavenderTheme {
                LavenderShellScreen(
                    runtimeState = runtimeState,
                    anhmsState = anhmsState,
                    lastSeq = lastSeq,
                    lastVerifiedAt = lastVerifiedAt,
                    connectionError = connectionError,
                    is3dModeEnabled = is3dModeEnabled,
                    onToggle3dMode = { is3dModeEnabled = !is3dModeEnabled },
                    reducedMotion = reducedMotion,
                    onToggleReducedMotion = { reducedMotion = !reducedMotion },
                    missions = missions,
                    onRefreshMissions = { refreshMissions() },
                    embodimentState = embodimentState,
                    personalityState = personalityState,
                    scheduledComms = scheduledComms,
                    routines = routines,
                    backups = backups,
                    memories = memories,
                    callHistory = callHistory,
                    deviceHealth = deviceHealth,
                    onCallAction = { act -> handleCallAction(act) },
                    isHandsFreeCall = isHandsFreeCall,
                    onToggleHandsFreeCall = {
                        isHandsFreeCall = !isHandsFreeCall
                        mainHandler.removeCallbacks(handsFreeRearmRunnable)
                        if (isHandsFreeCall && embodimentState.callStatus == "IN_CALL" && !isMicActive) {
                            triggerPtt(autoStopOnSilence = true)
                        }
                    },
                    onUpdateEmbodiment = { jsonPatch -> patchEmbodiment(jsonPatch) },
                    onUpdatePersonality = { body -> evolveOrRollbackPersonality(body) },
                    onRefreshSchedule = { refreshSchedule() },
                    onScheduleComm = { kind, msg, delaySec -> scheduleProactiveComm(kind, msg, delaySec) },
                    onRoutineAction = { body -> handleRoutineAction(body) },
                    onCreateBackup = { triggerBackup() },
                    onRestoreBackup = { fname, sha -> restoreLatestBackup(fname, sha) },
                    onAddMemory = { txt -> addUserMemory(txt) },
                    onDeleteMemory = { mid -> deleteUserMemory(mid) },
                    onRefreshCallHistory = { refreshCallHistory() },
                    onClearCallHistory = { clearCallHistory() },
                    onOpenSystemDialer = { num -> CellularCallAdapter.openSystemDialer(this, num) },
                    onRefreshDeviceHealth = { refreshDeviceHealth() },
                    conversation = conversation,
                    agents = agents,
                    sentinelItems = sentinelItems,
                    pocoHost = pocoHost,
                    onPairWithPin = { host, pin ->
                        pairAndConnect(host, pin)
                    },
                    onSendCommand = { text -> dispatchCommand(text) },
                    onSearchAgents = { query -> refreshAgents(query) },
                    onDenySentinel = { reqId ->
                        dispatchCommand("sentinel_deny:$reqId")
                    },
                    onEmergencyPause = {
                        dispatchCommand("emergency_pause")
                    },
                    activeHabitatTitle = activeHabitatTitle,
                    activeAgentId = activeAgentId,
                    specialistPanel = specialistPanel,
                    onSelectHabitatAgent = { aid -> switchHabitat(aid) },
                    voiceCaption = voiceCaption,
                    isTtsEnabled = isTtsEnabled,
                    isMicActive = isMicActive,
                    usePocoOfflinePtt = usePocoOfflinePtt,
                    onToggleTts = {
                        isTtsEnabled = !isTtsEnabled
                        if (!isTtsEnabled) voiceController.bargeInStopAll()
                    },
                    onTogglePttMode = {
                        usePocoOfflinePtt = !usePocoOfflinePtt
                    },
                    onStartPushToTalk = {
                        triggerPtt()
                    },
                    onBargeInStop = {
                        voiceController.bargeInStopAll()
                        anhmsState = ANHMSCharacterState.IDLE
                        voiceCaption = "Stopped"
                    },
                    spectraChannels = spectraChannels,
                    onSearchSpectra = { q -> refreshSpectra(q) },
                    onMediaPlayingChanged = { playing ->
                        isVideoPlaying = playing
                        if (SpectraPlaybackPolicy.shouldPause3dViewport(true, playing)) {
                            is3dModeEnabled = false
                        }
                    },
                    spatialViewportSlot = {
                        FilamentViewport(
                            runtimeState = runtimeState,
                            anhmsState = anhmsState,
                            activeAgentId = activeAgentId,
                            reducedMotion = reducedMotion,
                            environmentLighting = embodimentState.lighting,
                            bodyPreset = embodimentState.bodyPreset,
                            atmosphere = embodimentState.atmosphere,
                            moodLabel = embodimentState.moodLabel,
                            speechEnvelope = speechEnvelope,
                            onAutoFallbackTo2D = { reason ->
                                is3dModeEnabled = false
                                connectionError = reason
                            },
                        )
                    },
                )
            }
        }
    }

    private fun stampNow(): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    private fun pairAndConnect(host: String, pin: String) {
        pocoHost = host
        connectionError = null
        ioExecutor.execute {
            val res = meshClient.pairWithPin(host, pin)
            runOnUiThread {
                res.onSuccess { tok ->
                    bearerToken = tok
                    MeshAuthStore.save(this@MainActivity, host, tok)
                    connectAndSync()
                }.onFailure { err ->
                    connectionError = err.message ?: "PIN pairing failed"
                }
            }
        }
    }

    private fun connectAndSync() {
        meshClient.connectWebSocket(
            hostInput = pocoHost,
            bearerToken = bearerToken,
            onEvent = { evt ->
                runOnUiThread {
                    if (MeshJsonParser.isMonotonicAdvance(lastSeq, evt.seq)) {
                        lastSeq = evt.seq
                        runtimeState = evt.state
                        anhmsState = evt.anhmsState
                        lastVerifiedAt = stampNow()
                        lastTelemetryWallMs = System.currentTimeMillis()
                        connectionError = null
                        conversation.add(
                            0,
                            ConversationLine(
                                speaker = evt.agentId,
                                text = evt.summary,
                                stateTag = "${evt.state.name}/${evt.anhmsState.name}",
                            )
                        )
                        if (evt.agentId == "AZ-001" && (evt.summary.startsWith("[") || evt.state == MeshRuntimeState.RUNNING)) {
                            CallNotificationHelper.showProactiveAlert(
                                this,
                                "AADYA (AZ-001)",
                                evt.summary,
                                isCall = evt.state == MeshRuntimeState.RUNNING,
                            )
                        }
                    }
                }
            },
            onStateChange = { state, err ->
                runOnUiThread {
                    runtimeState = state
                    anhmsState = ANHMSCharacterState.fromRuntime(state)
                    connectionError = err
                    if (state == MeshRuntimeState.AVAILABLE) {
                        lastTelemetryWallMs = System.currentTimeMillis()
                        flushOfflineQueue()
                    }
                }
            },
            onHeartbeat = { _ ->
                runOnUiThread {
                    lastTelemetryWallMs = System.currentTimeMillis()
                    lastVerifiedAt = stampNow()
                    if (runtimeState == MeshRuntimeState.STALE) {
                        runtimeState = MeshRuntimeState.AVAILABLE
                        anhmsState = ANHMSCharacterState.fromRuntime(MeshRuntimeState.AVAILABLE)
                    }
                }
            },
        )
        refreshAgents("")
        refreshSentinel()
        refreshSpectra("")
        refreshMissions()
        patchEmbodiment(org.json.JSONObject().put("session_started", true))
        refreshPersonality()
        refreshSchedule()
        refreshRoutines()
        refreshBackups()
        refreshMemories()
        refreshCallHistory()
    }

    private fun refreshDeviceHealth() {
        val snap = DeviceHealthPolicy.readSnapshot(this)
        deviceHealth = snap
        if (snap.shouldThrottle3d && is3dModeEnabled) {
            is3dModeEnabled = false
            connectionError = snap.reason
        }
    }

    private fun refreshCallHistory() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchCallHistory(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    callHistory.clear()
                    callHistory.addAll(list)
                }
            }
        }
    }

    private fun clearCallHistory() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.clearCallHistory(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { callHistory.clear() }
            }
        }
    }

    private fun refreshPersonality() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchPersonality(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { state -> personalityState = state }
            }
        }
    }

    private fun evolveOrRollbackPersonality(body: org.json.JSONObject) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.postPersonality(pocoHost, bearerToken, body)
            runOnUiThread {
                res.onSuccess { refreshPersonality() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun refreshSchedule() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchSchedule(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    scheduledComms.clear()
                    scheduledComms.addAll(list)
                }
            }
        }
    }

    private fun scheduleProactiveComm(kind: String, message: String, delaySec: Int = 0) {
        if (pocoHost.isBlank() || bearerToken.isBlank() || message.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.scheduleComm(pocoHost, bearerToken, kind, message, delaySec)
            runOnUiThread {
                res.onSuccess { refreshSchedule() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun refreshRoutines() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchRoutines(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    routines.clear()
                    routines.addAll(list)
                }
            }
        }
    }

    private fun handleRoutineAction(body: org.json.JSONObject) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.postRoutine(pocoHost, bearerToken, body)
            runOnUiThread {
                res.onSuccess { refreshRoutines() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun refreshBackups() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchBackups(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    backups.clear()
                    backups.addAll(list)
                }
            }
        }
    }

    private fun triggerBackup() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.createBackup(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { refreshBackups() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun restoreLatestBackup(filename: String, sha256: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.restoreBackup(pocoHost, bearerToken, filename, sha256)
            runOnUiThread {
                res.onSuccess {
                    refreshEmbodiment()
                    refreshPersonality()
                    refreshRoutines()
                    voiceCaption = "Snapshot restored ($filename)"
                }.onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun refreshMemories() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchMemories(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    memories.clear()
                    memories.addAll(list)
                }
            }
        }
    }

    private fun addUserMemory(content: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank() || content.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.addMemory(pocoHost, bearerToken, content)
            runOnUiThread {
                res.onSuccess { refreshMemories() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun deleteUserMemory(id: Long) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.deleteMemory(pocoHost, bearerToken, id)
            runOnUiThread {
                res.onSuccess { refreshMemories() }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun refreshEmbodiment() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchEmbodiment(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { st -> embodimentState = st }
            }
        }
    }

    private fun patchEmbodiment(patch: org.json.JSONObject) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.updateEmbodiment(pocoHost, bearerToken, patch)
            runOnUiThread {
                res.onSuccess { st -> embodimentState = st }
                    .onFailure { err -> connectionError = err.message }
            }
        }
    }

    private fun handleCallAction(action: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) {
            voiceCaption = "Pair with POCO first to call AADYA"
            return
        }
        ioExecutor.execute {
            val res = meshClient.controlAadyaCall(pocoHost, bearerToken, action)
            runOnUiThread {
                res.onSuccess { st ->
                    embodimentState = st
                    when (action.lowercase()) {
                        "start" -> {
                            isTtsEnabled = true
                            voiceCaption = "In Call with AADYA (${st.moodLabel})"
                            voiceController.speakIfEnabled("I'm here. What's on your mind?", true)
                        }
                        "mute" -> {
                            isHandsFreeCall = false
                            mainHandler.removeCallbacks(handsFreeRearmRunnable)
                            voiceController.bargeInStopAll()
                            voiceCaption = "Call muted"
                        }
                        "unmute" -> {
                            voiceCaption = "Call resumed"
                            triggerPtt(autoStopOnSilence = isHandsFreeCall)
                        }
                        "end" -> {
                            isHandsFreeCall = false
                            mainHandler.removeCallbacks(handsFreeRearmRunnable)
                            voiceController.bargeInStopAll()
                            anhmsState = ANHMSCharacterState.IDLE
                            voiceCaption = "Call ended"
                            refreshCallHistory()
                        }
                        "reject" -> {
                            isHandsFreeCall = false
                            mainHandler.removeCallbacks(handsFreeRearmRunnable)
                            voiceController.bargeInStopAll()
                            anhmsState = ANHMSCharacterState.IDLE
                            voiceCaption = "Call declined"
                            refreshCallHistory()
                        }
                    }
                }.onFailure { err ->
                    voiceCaption = err.message ?: "Call action failed"
                }
            }
        }
    }

    private fun refreshMissions() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchMissions(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    missions.clear()
                    missions.addAll(list)
                }
            }
        }
    }

    private fun dispatchCommand(text: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) {
            if (OfflineCommandQueue.canQueueOffline(text)) {
                val count = OfflineCommandQueue.enqueue(this, text)
                conversation.add(
                    0,
                    ConversationLine(
                        speaker = "LOCAL",
                        text = "Queued offline (#$count, will sync on connect): $text",
                        stateTag = "OFFLINE_QUEUE",
                    ),
                )
            }
            return
        }
        ioExecutor.execute {
            val res = meshClient.sendCommand(pocoHost, bearerToken, action = text)
            runOnUiThread {
                res.onSuccess { evt ->
                    if (MeshJsonParser.isMonotonicAdvance(lastSeq, evt.seq)) {
                        lastSeq = evt.seq
                        runtimeState = evt.state
                        anhmsState = evt.anhmsState
                        lastVerifiedAt = stampNow()
                        if (evt.state == MeshRuntimeState.COMPLETED) {
                            voiceCaption = evt.summary
                            voiceController.speakIfEnabled(evt.summary, isTtsEnabled)
                        }
                    }
                }.onFailure { err ->
                    connectionError = err.message
                    if (OfflineCommandQueue.canQueueOffline(text) && err.message?.contains("401") != true && err.message?.contains("403") != true) {
                        val count = OfflineCommandQueue.enqueue(this, text)
                        conversation.add(
                            0,
                            ConversationLine(
                                speaker = "LOCAL",
                                text = "Offline (#$count queued): $text",
                                stateTag = "OFFLINE_QUEUE",
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun flushOfflineQueue() {
        val pending = OfflineCommandQueue.drainAll(this)
        if (pending.isEmpty() || pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            for (cmd in pending) {
                meshClient.sendCommand(pocoHost, bearerToken, action = cmd)
            }
        }
    }

    private fun refreshAgents(query: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchAgents(pocoHost, bearerToken, query)
            runOnUiThread {
                res.onSuccess { list ->
                    agents.clear()
                    agents.addAll(list)
                }
            }
        }
    }

    private fun refreshSentinel() {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchSentinelPending(pocoHost, bearerToken)
            runOnUiThread {
                res.onSuccess { list ->
                    sentinelItems.clear()
                    sentinelItems.addAll(list)
                }
            }
        }
    }

    private fun refreshSpectra(query: String) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) return
        ioExecutor.execute {
            val res = meshClient.fetchSpectraChannels(pocoHost, bearerToken, query)
            runOnUiThread {
                res.onSuccess { list ->
                    spectraChannels.clear()
                    spectraChannels.addAll(list)
                }
            }
        }
    }

    private fun switchHabitat(agentId: String) {
        val manifest = HabitatRepository.loadManifest(this, agentId) ?: return
        activeAgentId = manifest.agentId
        activeHabitatTitle = manifest.habitatTitle
        if (pocoHost.isBlank() || bearerToken.isBlank()) {
            specialistPanel = SpecialistPanelData(manifest.agentId, manifest.habitatTitle, "UNKNOWN", emptyList())
            return
        }
        ioExecutor.execute {
            val res = meshClient.fetchSpecialistPanel(pocoHost, bearerToken, manifest.agentId, manifest.habitatTitle, manifest.endpoint)
            runOnUiThread {
                res.onSuccess { specialistPanel = it }
                    .onFailure { specialistPanel = SpecialistPanelData(manifest.agentId, manifest.habitatTitle, "UNKNOWN", emptyList()) }
            }
        }
    }

    private fun triggerPtt(autoStopOnSilence: Boolean = false) {
        val launchPerm = { audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        if (usePocoOfflinePtt && pocoHost.isNotBlank() && bearerToken.isNotBlank()) {
            voiceController.startOrStopOfflinePcmPtt(launchPerm, autoStopOnSilence = autoStopOnSilence)
        } else {
            voiceController.startRomPushToTalk(launchPerm)
        }
    }

    private fun dispatchOfflineVoicePtt(pcmBytes: ByteArray) {
        if (pocoHost.isBlank() || bearerToken.isBlank()) {
            runOnUiThread { voiceCaption = "Pair with POCO first to use offline PTT" }
            return
        }
        ioExecutor.execute {
            val res = meshClient.sendVoicePtt(pocoHost, bearerToken, pcmBytes)
            runOnUiThread {
                res.onSuccess { ptt ->
                    val evt = ptt.event
                    if (MeshJsonParser.isMonotonicAdvance(lastSeq, evt.seq)) {
                        lastSeq = evt.seq
                        runtimeState = evt.state
                        lastVerifiedAt = stampNow()
                    }
                    voiceCaption = if (ptt.sttStatus == "UNAVAILABLE") {
                        "POCO STT unavailable: use text dock"
                    } else {
                        "${ptt.transcript} -> ${ptt.replyText}"
                    }
                    if (ptt.transcript.isNotBlank()) {
                        conversation.add(
                            0,
                            ConversationLine(
                                id = "voice-u-${System.nanoTime()}",
                                speaker = "You",
                                text = ptt.transcript,
                                stateTag = "VOICE",
                            ),
                        )
                    }
                    if (ptt.replyText.isNotBlank()) {
                        conversation.add(
                            0,
                            ConversationLine(
                                id = "voice-a-${System.nanoTime()}",
                                speaker = "AADYA",
                                text = ptt.replyText,
                                stateTag = evt.state.name,
                            ),
                        )
                    }
                    while (conversation.size > 60) {
                        conversation.removeAt(conversation.lastIndex)
                    }
                    val wavBytes = ptt.audioWavB64?.let {
                        runCatching { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }.getOrNull()
                    }
                    voiceController.playWavBytesOrFallbackTts(wavBytes, ptt.replyText, isTtsEnabled)
                }.onFailure { err ->
                    connectionError = err.message
                    if (err.message?.contains("401") == true || err.message?.contains("403") == true) {
                        voiceController.bargeInStopAll()
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        isHandsFreeCall = false
        mainHandler.removeCallbacks(handsFreeRearmRunnable)
        ambientPlayer.stop()
        if (::voiceController.isInitialized) voiceController.bargeInStopAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        ambientPlayer.stop()
        if (::voiceController.isInitialized) voiceController.destroy()
        meshClient.disconnect()
        ioExecutor.shutdownNow()
    }
}
