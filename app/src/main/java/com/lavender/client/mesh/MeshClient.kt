package com.lavender.client.mesh

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.lavender.client.spatial.HabitatRepository
import com.lavender.client.spatial.SpecialistPanelData
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class VoicePttResult(
    val event: MeshEvent,
    val transcript: String,
    val replyText: String,
    val audioWavB64: String?,
    val sttStatus: String,
)

data class SpectraChannel(
    val name: String,
    val url: String,
    val score: Double = 100.0,
)

object MeshAuthStore {
    private const val PREFS_NAME = "lavender_mesh_auth"
    private const val KEY_HOST = "poco_host"
    private const val KEY_TOKEN_LEGACY = "bearer_token"
    private const val KEY_TOKEN_ENC = "enc_bearer_token"
    private const val KEY_ALIAS = "lavender_mesh_aes"

    private fun getOrCreateKey(): javax.crypto.SecretKey? = runCatching {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? javax.crypto.SecretKey) ?: run {
            val gen = javax.crypto.KeyGenerator.getInstance(
                android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore",
            )
            gen.init(
                android.security.keystore.KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                        android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            gen.generateKey()
        }
    }.getOrNull()

    private fun encryptToken(plain: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val iv = android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP)
        val ct = android.util.Base64.encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
        "$iv:$ct"
    }.getOrNull()

    private fun decryptToken(blob: String): String? = runCatching {
        val parts = blob.split(":", limit = 2)
        if (parts.size != 2) return null
        val key = getOrCreateKey() ?: return null
        val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
        val ct = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    fun save(context: Context, host: String, token: String) {
        val cleanHost = host.trim()
        val cleanTok = token.trim()
        val enc = encryptToken(cleanTok)
        val editor = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOST, cleanHost)
        if (enc != null) {
            editor.putString(KEY_TOKEN_ENC, enc).remove(KEY_TOKEN_LEGACY)
        } else {
            editor.putString(KEY_TOKEN_LEGACY, cleanTok)
        }
        editor.apply()
    }

    fun load(context: Context): Pair<String, String>? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val host = prefs.getString(KEY_HOST, null)?.trim().orEmpty()
        val enc = prefs.getString(KEY_TOKEN_ENC, null)
        val dec = enc?.let { decryptToken(it) }?.trim().orEmpty()
        val legacy = prefs.getString(KEY_TOKEN_LEGACY, null)?.trim().orEmpty()
        val token = if (dec.isNotBlank()) dec else {
            if (legacy.isNotBlank() && host.isNotBlank()) {
                save(context, host, legacy) // auto-migrate plaintext -> Keystore AES-GCM
            }
            legacy
        }
        return if (host.isNotBlank() && token.isNotBlank()) host to token else null
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

object OfflineCommandQueue {
    private const val PREFS_NAME = "lavender_offline_queue"
    private const val KEY_ITEMS = "queued_commands"
    private const val MAX_ITEMS = 25

    fun canQueueOffline(action: String): Boolean {
        val clean = action.trim().lowercase()
        if (clean.isEmpty()) return false
        if (clean == "emergency_pause" || clean.startsWith("sentinel_deny:")) return false
        return true
    }

    @Synchronized
    fun enqueue(context: Context, action: String): Int {
        if (!canQueueOffline(action)) return size(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = runCatching { org.json.JSONArray(prefs.getString(KEY_ITEMS, "[]")) }.getOrElse { org.json.JSONArray() }
        arr.put(action.trim())
        val trimmed = org.json.JSONArray()
        val start = maxOf(0, arr.length() - MAX_ITEMS)
        for (i in start until arr.length()) {
            trimmed.put(arr.getString(i))
        }
        prefs.edit().putString(KEY_ITEMS, trimmed.toString()).apply()
        return trimmed.length()
    }

    @Synchronized
    fun drainAll(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = runCatching { org.json.JSONArray(prefs.getString(KEY_ITEMS, "[]")) }.getOrElse { org.json.JSONArray() }
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "").trim()
            if (v.isNotEmpty()) out.add(v)
        }
        prefs.edit().putString(KEY_ITEMS, "[]").apply()
        return out
    }

    @Synchronized
    fun size(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = runCatching { org.json.JSONArray(prefs.getString(KEY_ITEMS, "[]")) }.getOrElse { org.json.JSONArray() }
        return arr.length()
    }
}

class MeshClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()
) {
    private var activeWs: WebSocket? = null
    @Volatile
    private var manualDisconnect: Boolean = false
    private var reconnectAttempt: Int = 0
    @Volatile
    private var lastSeenSeq: Long = 0L
    private val reconnectHandler = Handler(Looper.getMainLooper())
    private var pendingReconnect: Runnable? = null

    private fun normalizeBaseUrl(hostInput: String): String {
        val trimmed = hostInput.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
    }

    private fun toWsUrl(baseUrl: String): String =
        baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws/mesh"

    fun connectWebSocket(
        hostInput: String,
        bearerToken: String,
        onEvent: (MeshEvent) -> Unit,
        onStateChange: (MeshRuntimeState, String?) -> Unit,
        onHeartbeat: (Long) -> Unit = {},
    ) {
        disconnect()
        manualDisconnect = false
        openWebSocketInternal(hostInput, bearerToken, onEvent, onStateChange, onHeartbeat)
    }

    fun sendWsPing(): Boolean = activeWs?.send("""{"type":"ping"}""") ?: false

    private fun openWebSocketInternal(
        hostInput: String,
        bearerToken: String,
        onEvent: (MeshEvent) -> Unit,
        onStateChange: (MeshRuntimeState, String?) -> Unit,
        onHeartbeat: (Long) -> Unit = {},
    ) {
        val base = normalizeBaseUrl(hostInput)
        if (base.isEmpty() || bearerToken.isBlank()) {
            onStateChange(MeshRuntimeState.DISCONNECTED, "Configure POCO host and Bearer token")
            return
        }
        // Strictly Authorization: Bearer header — never ?token= query parameter
        val wsUrl = toWsUrl(base) + if (lastSeenSeq > 0L) "?after_seq=$lastSeenSeq" else ""
        val req = Request.Builder()
            .url(wsUrl)
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .build()

        activeWs = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                onStateChange(MeshRuntimeState.AVAILABLE, null)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    val msgType = obj.optString("type")
                    if (msgType == "mesh_event") {
                        val evt = MeshJsonParser.parseMeshEvent(text)
                        if (evt.seq > lastSeenSeq) lastSeenSeq = evt.seq
                        onEvent(evt)
                    } else if (msgType == "pong") {
                        onHeartbeat(obj.optLong("seq", lastSeenSeq))
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = t.message ?: "Connection lost"
                onStateChange(MeshRuntimeState.DISCONNECTED, msg)
                val code = response?.code ?: 0
                if (!manualDisconnect && code != 401 && code != 403) {
                    scheduleReconnect(hostInput, bearerToken, onEvent, onStateChange, onHeartbeat)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onStateChange(MeshRuntimeState.DISCONNECTED, reason.ifBlank { "Closed ($code)" })
                if (!manualDisconnect && code != 1000 && code != 4401) {
                    scheduleReconnect(hostInput, bearerToken, onEvent, onStateChange, onHeartbeat)
                }
            }
        })
    }

    private fun scheduleReconnect(
        hostInput: String,
        bearerToken: String,
        onEvent: (MeshEvent) -> Unit,
        onStateChange: (MeshRuntimeState, String?) -> Unit,
        onHeartbeat: (Long) -> Unit,
    ) {
        pendingReconnect?.let { reconnectHandler.removeCallbacks(it) }
        val delayMs = when (reconnectAttempt) {
            0 -> 2_000L
            1 -> 4_000L
            2 -> 8_000L
            else -> 15_000L
        }
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(4)
        val task = Runnable {
            if (!manualDisconnect) {
                openWebSocketInternal(hostInput, bearerToken, onEvent, onStateChange, onHeartbeat)
            }
        }
        pendingReconnect = task
        reconnectHandler.postDelayed(task, delayMs)
    }

    fun disconnect() {
        manualDisconnect = true
        pendingReconnect?.let { reconnectHandler.removeCallbacks(it) }
        pendingReconnect = null
        activeWs?.close(1000, "Client closed")
        activeWs = null
    }

    fun pairWithPin(hostInput: String, pin: String): Result<String> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        val cleanPin = pin.trim()
        require(base.isNotEmpty() && cleanPin.length == 4) { "Host and 4-digit PIN required" }
        val payload = JSONObject()
            .put("pin", cleanPin)
            .put("device_id", "redmi_lavender")
            .toString()
        val req = Request.Builder()
            .url("$base/api/mesh/pair")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Pair failed: HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            root.getString("token")
        }
    }

    fun fetchState(hostInput: String, bearerToken: String): Result<MeshEvent> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/state")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseMeshEvent(resp.body?.string().orEmpty())
        }
    }

    fun fetchAgents(hostInput: String, bearerToken: String, query: String = ""): Result<List<AgentEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val qEncoded = java.net.URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$base/api/mesh/agents?q=$qEncoded")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseAgentsResponse(resp.body?.string().orEmpty())
        }
    }

    fun fetchMissions(hostInput: String, bearerToken: String): Result<List<MissionEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/missions")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseMissionsResponse(resp.body?.string().orEmpty())
        }
    }

    fun fetchEmbodiment(hostInput: String, bearerToken: String): Result<AadyaEmbodimentState> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/embodiment")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseEmbodimentState(resp.body?.string().orEmpty())
        }
    }

    fun updateEmbodiment(hostInput: String, bearerToken: String, patch: JSONObject): Result<AadyaEmbodimentState> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/embodiment")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(patch.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseEmbodimentState(resp.body?.string().orEmpty())
        }
    }

    fun controlAadyaCall(hostInput: String, bearerToken: String, action: String, reason: String = ""): Result<AadyaEmbodimentState> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val payload = JSONObject().put("action", action).put("reason", reason).toString()
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/call")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Call error: HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            MeshJsonParser.parseEmbodimentState(root.getJSONObject("state").toString())
        }
    }

    fun fetchCallHistory(hostInput: String, bearerToken: String): Result<List<CallHistoryEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/calls/history")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseCallHistoryResponse(resp.body?.string().orEmpty())
        }
    }

    fun clearCallHistory(hostInput: String, bearerToken: String): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/calls/history")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun fetchPersonality(hostInput: String, bearerToken: String): Result<PersonalityState> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/personality")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parsePersonalityState(resp.body?.string().orEmpty())
        }
    }

    fun postPersonality(hostInput: String, bearerToken: String, body: JSONObject): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/personality")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun fetchSchedule(hostInput: String, bearerToken: String): Result<List<ScheduledCommEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/schedule")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseScheduledComms(resp.body?.string().orEmpty())
        }
    }

    fun scheduleComm(hostInput: String, bearerToken: String, kind: String, message: String, delaySec: Int = 0): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val payload = JSONObject().put("kind", kind).put("message", message).put("delay_sec", delaySec).toString()
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/schedule")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun fetchSentinelPending(hostInput: String, bearerToken: String): Result<List<SentinelApprovalItem>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/sentinel/pending")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseSentinelPending(resp.body?.string().orEmpty())
        }
    }

    fun fetchSpecialistPanel(
        hostInput: String,
        bearerToken: String,
        agentId: String,
        title: String,
        endpoint: String,
    ): Result<SpecialistPanelData> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base$endpoint")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            HabitatRepository.parseSpecialistPanel(agentId, title, resp.body?.string().orEmpty())
        }
    }

    fun sendCommand(
        hostInput: String,
        bearerToken: String,
        action: String,
        agentId: String = "AZ-001",
        state: MeshRuntimeState = MeshRuntimeState.QUEUED,
        commandId: String = UUID.randomUUID().toString(),
    ): Result<MeshEvent> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val payload = JSONObject()
            .put("command_id", commandId)
            .put("action", action)
            .put("agent_id", agentId)
            .put("state", state.name)
            .put("risk_tier", "R1")
            .toString()
        val req = Request.Builder()
            .url("$base/api/mesh/command")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            MeshJsonParser.parseMeshEvent(root.getJSONObject("event").toString())
        }
    }

    fun sendVoicePtt(
        hostInput: String,
        bearerToken: String,
        pcmBytes: ByteArray,
        commandId: String = UUID.randomUUID().toString(),
    ): Result<VoicePttResult> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/voice/ptt")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .addHeader("X-Command-Id", commandId)
            .post(pcmBytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            val evtObj = root.getJSONObject("event")
            val payload = evtObj.optJSONObject("payload") ?: JSONObject()
            val wavB64 = if (payload.isNull("audio_wav_b64")) null else payload.optString("audio_wav_b64", "").ifBlank { null }
            VoicePttResult(
                event = MeshJsonParser.parseMeshEvent(evtObj.toString()),
                transcript = payload.optString("transcript", ""),
                replyText = payload.optString("reply_text", ""),
                audioWavB64 = wavB64,
                sttStatus = payload.optString("stt_status", "UNAVAILABLE"),
            )
        }
    }

    fun fetchSpectraChannels(
        hostInput: String,
        bearerToken: String,
        query: String = "",
    ): Result<List<SpectraChannel>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val qEncoded = java.net.URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$base/api/mesh/spectra/channels?q=$qEncoded")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val root = JSONObject(resp.body?.string().orEmpty())
            val arr = root.optJSONArray("channels") ?: return@use emptyList()
            val out = ArrayList<SpectraChannel>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                out.add(
                    SpectraChannel(
                        name = item.optString("name", "Stream"),
                        url = item.optString("url", ""),
                        score = item.optDouble("score", 100.0),
                    )
                )
            }
            out
        }
    }

    fun fetchRoutines(hostInput: String, bearerToken: String): Result<List<RoutineEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/routines")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseRoutines(resp.body?.string().orEmpty())
        }
    }

    fun postRoutine(hostInput: String, bearerToken: String, body: JSONObject): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/routines")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun fetchBackups(hostInput: String, bearerToken: String): Result<List<BackupEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/backups")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseBackups(resp.body?.string().orEmpty())
        }
    }

    fun createBackup(hostInput: String, bearerToken: String): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/backups")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun restoreBackup(hostInput: String, bearerToken: String, filename: String, sha256: String): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val payload = JSONObject().put("filename", filename).put("sha256", sha256).toString()
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/backups/restore")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun fetchMemories(hostInput: String, bearerToken: String, query: String = ""): Result<List<MemoryEntry>> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val qEnc = java.net.URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/memories?q=$qEnc")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            MeshJsonParser.parseMemories(resp.body?.string().orEmpty())
        }
    }

    fun addMemory(hostInput: String, bearerToken: String, content: String): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val payload = JSONObject().put("content", content).toString()
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/memories")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }

    fun deleteMemory(hostInput: String, bearerToken: String, memoryId: Long): Result<Unit> = runCatching {
        val base = normalizeBaseUrl(hostInput)
        require(base.isNotEmpty() && bearerToken.isNotBlank()) { "Host and Bearer token required" }
        val req = Request.Builder()
            .url("$base/api/mesh/aadya/memories?id=$memoryId")
            .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
        }
    }
}
