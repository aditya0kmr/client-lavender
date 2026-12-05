package com.lavender.client.mesh

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MeshRuntimeState {
    UNKNOWN,
    STALE,
    ROADMAP,
    REGISTERED,
    AVAILABLE,
    QUEUED,
    RUNNING,
    WAITING_FOR_INPUT,
    APPROVAL_REQUIRED,
    VERIFYING,
    COMPLETED,
    FAILED,
    BLOCKED,
    DISCONNECTED;

    companion object {
        fun fromWire(raw: String?): MeshRuntimeState =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

enum class ANHMSCharacterState {
    DORMANT,
    IDLE,
    ATTENTIVE,
    THINKING,
    WORKING,
    SPEAKING,
    AWAITING_USER,
    GUARDED,
    CELEBRATING,
    RECOVERING,
    OFFLINE;

    companion object {
        fun fromRuntime(state: MeshRuntimeState): ANHMSCharacterState = when (state) {
            MeshRuntimeState.UNKNOWN, MeshRuntimeState.ROADMAP -> DORMANT
            MeshRuntimeState.REGISTERED -> IDLE
            MeshRuntimeState.AVAILABLE -> ATTENTIVE
            MeshRuntimeState.QUEUED -> THINKING
            MeshRuntimeState.RUNNING -> WORKING
            MeshRuntimeState.VERIFYING -> SPEAKING
            MeshRuntimeState.WAITING_FOR_INPUT -> AWAITING_USER
            MeshRuntimeState.APPROVAL_REQUIRED, MeshRuntimeState.BLOCKED -> GUARDED
            MeshRuntimeState.COMPLETED -> CELEBRATING
            MeshRuntimeState.STALE, MeshRuntimeState.FAILED -> RECOVERING
            MeshRuntimeState.DISCONNECTED -> OFFLINE
        }

        fun fromWire(raw: String?, fallbackRuntime: MeshRuntimeState): ANHMSCharacterState =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
                ?: fromRuntime(fallbackRuntime)
    }
}

data class MeshEvent(
    val eventId: String,
    val seq: Long,
    val state: MeshRuntimeState,
    val anhmsState: ANHMSCharacterState,
    val agentId: String,
    val correlationId: String,
    val timestampSec: Double,
    val summary: String,
    val freshnessTtlMs: Long = 5000L,
    val eventHash: String = "",
)

data class AgentEntry(
    val agentId: String,
    val name: String,
    val role: String,
    val surface: String,
    val riskTier: String,
    val lifecycle: String,
)

data class SentinelApprovalItem(
    val requestId: String,
    val action: String,
    val target: String,
    val riskTier: String,
    val summary: String,
)

data class ConversationLine(
    val id: String = UUID.randomUUID().toString(),
    val speaker: String,
    val text: String,
    val stateTag: String,
)

object MeshJsonParser {
    fun parseMeshEvent(jsonStr: String): MeshEvent {
        val obj = JSONObject(jsonStr)
        val rt = MeshRuntimeState.fromWire(obj.optString("state", "UNKNOWN"))
        val anhms = ANHMSCharacterState.fromWire(obj.optString("anhms_state", ""), rt)
        val payload = obj.optJSONObject("payload") ?: JSONObject()
        val summary = payload.optString("reply", "")
            .ifBlank { payload.optString("action", "") }
            .ifBlank { payload.optString("status", "") }
            .ifBlank { rt.name }
        return MeshEvent(
            eventId = obj.optString("event_id", UUID.randomUUID().toString()),
            seq = obj.optLong("seq", 0L),
            state = rt,
            anhmsState = anhms,
            agentId = obj.optString("agent_id", "AZ-001"),
            correlationId = obj.optString("correlation_id", ""),
            timestampSec = obj.optDouble("timestamp", 0.0),
            summary = summary,
            freshnessTtlMs = obj.optLong("freshness_ttl_ms", 5000L),
            eventHash = obj.optString("hash", ""),
        )
    }

    fun parseAgentsResponse(jsonStr: String): List<AgentEntry> {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("agents") ?: JSONArray()
        val out = ArrayList<AgentEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val id = item.optString("agent_id", "")
            val lifecycle = if (id in setOf("AZ-001", "AZ-004", "AZ-009", "AZ-033", "AZ-034", "AZ-039", "AZ-049", "AZ-056", "AZ-106", "AZ-110", "AZ-111")) {
                "AVAILABLE"
            } else {
                item.optString("lifecycle", "REGISTERED")
            }
            out.add(
                AgentEntry(
                    agentId = id,
                    name = item.optString("name", ""),
                    role = item.optString("role", ""),
                    surface = item.optString("surface", "poco"),
                    riskTier = item.optString("risk_tier", "R1"),
                    lifecycle = lifecycle,
                )
            )
        }
        return out
    }

    fun parseSentinelPending(jsonStr: String): List<SentinelApprovalItem> {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("pending") ?: obj.optJSONArray("requests") ?: JSONArray()
        val out = ArrayList<SentinelApprovalItem>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                SentinelApprovalItem(
                    requestId = item.optString("id", item.optString("request_id", "")),
                    action = item.optString("action_type", item.optString("action", "RESTRICTED_ACTION")),
                    target = item.optString("target", "POCO Core"),
                    riskTier = item.optString("risk_level", item.optString("risk_tier", "R4")),
                    summary = item.optString("action_class", "Requires POCO Operator Confirmation"),
                )
            )
        }
        return out
    }

    fun parseMissionsResponse(jsonStr: String): List<MissionEntry> {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("missions") ?: JSONArray()
        val out = ArrayList<MissionEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                MissionEntry(
                    id = item.optLong("id", 0L),
                    title = item.optString("title", ""),
                    targetAgent = item.optString("target_agent", "AZ-001"),
                    status = item.optString("status", "UNKNOWN"),
                    resultSummary = item.optString("result_summary", ""),
                )
            )
        }
        return out
    }

    fun parseEmbodimentState(jsonStr: String): AadyaEmbodimentState {
        val obj = JSONObject(jsonStr)
        val neuro = obj.optJSONObject("neurochem") ?: JSONObject()
        val mc = obj.optJSONObject("mode_controls") ?: JSONObject()
        val app = obj.optJSONObject("appearance") ?: JSONObject()
        val wardrobe = obj.optJSONObject("wardrobe") ?: JSONObject()
        val env = obj.optJSONObject("environment") ?: JSONObject()
        val cp = obj.optJSONObject("calling_prefs") ?: JSONObject()
        val call = obj.optJSONObject("active_call") ?: JSONObject()
        val catalogs = obj.optJSONObject("catalogs") ?: JSONObject()
        val outfitsArr = catalogs.optJSONArray("outfits") ?: JSONArray()
        val envsArr = catalogs.optJSONArray("environments") ?: JSONArray()
        val outfits = (0 until outfitsArr.length()).map { outfitsArr.getString(it) }
        val envs = (0 until envsArr.length()).map { envsArr.getJSONObject(it).optString("name", "") }.filter { it.isNotBlank() }
        return AadyaEmbodimentState(
            moodLabel = obj.optString("mood_label", "CALM"),
            personalityMode = obj.optString("personality_mode", "EVERYDAY"),
            intimateModeEnabled = obj.optBoolean("intimate_mode_enabled", false),
            dopamineSim = neuro.optDouble("dopamine_sim", 0.58).toFloat(),
            serotoninSim = neuro.optDouble("serotonin_sim", 0.66).toFloat(),
            oxytocinSim = neuro.optDouble("oxytocin_sim", 0.52).toFloat(),
            noradrenalineSim = neuro.optDouble("noradrenaline_sim", 0.44).toFloat(),
            endorphinSim = neuro.optDouble("endorphin_sim", 0.55).toFloat(),
            cortisolSim = neuro.optDouble("cortisol_sim", 0.22).toFloat(),
            affectionIntensity = mc.optInt("affection_intensity", 25),
            romanticInterest = mc.optInt("romantic_interest", 0),
            flirtingFrequency = mc.optInt("flirting_frequency", 0),
            theatricalIntensity = mc.optInt("theatrical_intensity", 0),
            sessionDurationMin = mc.optInt("session_duration_min", 0),
            bodyPreset = app.optString("body_preset", "original"),
            hairStyle = app.optString("hair_style", "Natural Waves"),
            faceIdentityLock = app.optBoolean("face_identity_lock", true),
            currentOutfit = wardrobe.optString("current_outfit", "Basalt Tailored Blazer"),
            wardrobeAutonomy = wardrobe.optString("wardrobe_autonomy", "SUGGESTED"),
            currentEnvironment = env.optString("current_environment", "Central Residence"),
            lighting = env.optString("lighting", "NEUTRAL_WARM"),
            environmentAutonomy = env.optString("environment_autonomy", "REACTIVE"),
            environmentLocked = env.optBoolean("environment_locked", false),
            atmosphere = env.optString("atmosphere", "CLEAR"),
            soundscape = env.optString("soundscape", "ROOM_AMBIENCE"),
            callStatus = call.optString("status", "IDLE"),
            userCanCall = cp.optBoolean("user_can_call", true),
            aadyaCanInitiate = cp.optBoolean("aadya_can_initiate", false),
            casualProactiveCalls = cp.optBoolean("casual_proactive_calls", false),
            reminderCalls = cp.optBoolean("reminder_calls", true),
            projectUpdateCalls = cp.optBoolean("project_update_calls", true),
            scheduledCheckins = cp.optBoolean("scheduled_checkins", false),
            voiceNotifications = cp.optBoolean("voice_notifications", true),
            quietMode = cp.optBoolean("quiet_mode", false),
            quietHoursEnabled = cp.optBoolean("quiet_hours_enabled", true),
            quietHoursStart = cp.optInt("quiet_hours_start", 22),
            quietHoursEnd = cp.optInt("quiet_hours_end", 7),
            maxDailyProactive = cp.optInt("max_daily_proactive", 1),
            outfitOptions = outfits.ifEmpty { listOf("Basalt Tailored Blazer", "Warm Slate Lounge", "Crisp Studio Coat", "Minimal Evening Charcoal") },
            environmentOptions = envs.ifEmpty { listOf("Central Residence", "Studio Daylight", "Evening Amber Lounge", "Deep Focus Study") },
        )
    }

    fun parseRoutines(jsonStr: String): List<RoutineEntry> {
        val root = JSONObject(jsonStr)
        val arr = root.optJSONArray("routines") ?: return emptyList()
        val out = ArrayList<RoutineEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                RoutineEntry(
                    id = item.optLong("id", 0L),
                    title = item.optString("title", ""),
                    kind = item.optString("kind", "REMINDER"),
                    intervalMinutes = item.optInt("interval_minutes", 60),
                    enabled = item.optBoolean("enabled", true),
                )
            )
        }
        return out
    }

    fun parseBackups(jsonStr: String): List<BackupEntry> {
        val root = JSONObject(jsonStr)
        val arr = root.optJSONArray("backups") ?: return emptyList()
        val out = ArrayList<BackupEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                BackupEntry(
                    filename = item.optString("filename", ""),
                    sizeBytes = item.optLong("size_bytes", 0L),
                    sha256 = item.optString("sha256", ""),
                )
            )
        }
        return out
    }

    fun parseMemories(jsonStr: String): List<MemoryEntry> {
        val root = JSONObject(jsonStr)
        val arr = root.optJSONArray("memories") ?: return emptyList()
        val out = ArrayList<MemoryEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                MemoryEntry(
                    id = item.optLong("id", 0L),
                    category = item.optString("category", "user_memory"),
                    content = item.optString("content", ""),
                )
            )
        }
        return out
    }

    fun parseCallHistoryResponse(jsonStr: String): List<CallHistoryEntry> {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("history") ?: JSONArray()
        val out = ArrayList<CallHistoryEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                CallHistoryEntry(
                    callId = item.optString("call_id", ""),
                    initiator = item.optString("initiator", "user"),
                    outcome = item.optString("outcome", "COMPLETED"),
                    reason = item.optString("reason", ""),
                    durationSec = item.optInt("duration_sec", 0),
                )
            )
        }
        return out
    }

    fun parsePersonalityState(jsonStr: String): PersonalityState {
        val obj = JSONObject(jsonStr)
        val traitsObj = obj.optJSONObject("traits") ?: JSONObject()
        val traits = linkedMapOf<String, Float>()
        val keys = traitsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            traits[k] = traitsObj.optDouble(k, 50.0).toFloat()
        }
        val histArr = obj.optJSONArray("history") ?: JSONArray()
        val history = ArrayList<PersonalityHistoryEntry>(histArr.length())
        for (i in 0 until histArr.length()) {
            val h = histArr.getJSONObject(i)
            history.add(
                PersonalityHistoryEntry(
                    id = h.optLong("id", 0L),
                    trait = h.optString("trait", ""),
                    oldVal = h.optDouble("old_val", 0.0).toFloat(),
                    newVal = h.optDouble("new_val", 0.0).toFloat(),
                    reason = h.optString("reason", ""),
                )
            )
        }
        return PersonalityState(traits = traits, history = history)
    }

    fun parseScheduledComms(jsonStr: String): List<ScheduledCommEntry> {
        val obj = JSONObject(jsonStr)
        val arr = obj.optJSONArray("scheduled") ?: JSONArray()
        val out = ArrayList<ScheduledCommEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            out.add(
                ScheduledCommEntry(
                    id = item.optLong("id", 0L),
                    kind = item.optString("kind", "MESSAGE"),
                    message = item.optString("message", ""),
                    status = item.optString("status", "PENDING"),
                )
            )
        }
        return out
    }

    fun isMonotonicAdvance(lastSeq: Long, incomingSeq: Long): Boolean = incomingSeq > lastSeq
}

data class PersonalityHistoryEntry(
    val id: Long,
    val trait: String,
    val oldVal: Float,
    val newVal: Float,
    val reason: String,
)

data class PersonalityState(
    val traits: Map<String, Float> = emptyMap(),
    val history: List<PersonalityHistoryEntry> = emptyList(),
)

data class ScheduledCommEntry(
    val id: Long,
    val kind: String,
    val message: String,
    val status: String,
)

data class CallHistoryEntry(
    val callId: String,
    val initiator: String,
    val outcome: String,
    val reason: String,
    val durationSec: Int,
)

data class MissionEntry(
    val id: Long,
    val title: String,
    val targetAgent: String,
    val status: String,
    val resultSummary: String,
)

data class AadyaEmbodimentState(
    val moodLabel: String = "CALM",
    val personalityMode: String = "EVERYDAY",
    val intimateModeEnabled: Boolean = false,
    val dopamineSim: Float = 0.58f,
    val serotoninSim: Float = 0.66f,
    val oxytocinSim: Float = 0.52f,
    val noradrenalineSim: Float = 0.44f,
    val endorphinSim: Float = 0.55f,
    val cortisolSim: Float = 0.22f,
    val affectionIntensity: Int = 25,
    val romanticInterest: Int = 0,
    val flirtingFrequency: Int = 0,
    val theatricalIntensity: Int = 0,
    val sessionDurationMin: Int = 0,
    val bodyPreset: String = "original",
    val hairStyle: String = "Natural Waves",
    val faceIdentityLock: Boolean = true,
    val currentOutfit: String = "Basalt Tailored Blazer",
    val wardrobeAutonomy: String = "SUGGESTED",
    val currentEnvironment: String = "Central Residence",
    val lighting: String = "NEUTRAL_WARM",
    val environmentAutonomy: String = "REACTIVE",
    val environmentLocked: Boolean = false,
    val atmosphere: String = "CLEAR",
    val soundscape: String = "ROOM_AMBIENCE",
    val callStatus: String = "IDLE",
    val userCanCall: Boolean = true,
    val aadyaCanInitiate: Boolean = false,
    val casualProactiveCalls: Boolean = false,
    val reminderCalls: Boolean = true,
    val projectUpdateCalls: Boolean = true,
    val scheduledCheckins: Boolean = false,
    val voiceNotifications: Boolean = true,
    val quietMode: Boolean = false,
    val quietHoursEnabled: Boolean = true,
    val quietHoursStart: Int = 22,
    val quietHoursEnd: Int = 7,
    val maxDailyProactive: Int = 1,
    val outfitOptions: List<String> = listOf("Basalt Tailored Blazer", "Warm Slate Lounge", "Crisp Studio Coat", "Minimal Evening Charcoal"),
    val environmentOptions: List<String> = listOf("Central Residence", "Studio Daylight", "Evening Amber Lounge", "Deep Focus Study"),
)

data class RoutineEntry(
    val id: Long,
    val title: String,
    val kind: String,
    val intervalMinutes: Int,
    val enabled: Boolean,
)

data class BackupEntry(
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class MemoryEntry(
    val id: Long,
    val category: String,
    val content: String,
)
