package com.lavender.client.spatial

import android.content.Context
import org.json.JSONObject

data class HabitatManifest(
    val agentId: String,
    val name: String,
    val habitatTitle: String,
    val endpoint: String,
    val accentHex: String = "#E2C275",
)

data class SpecialistPanelData(
    val agentId: String,
    val title: String,
    val status: String,
    val metrics: List<Pair<String, String>>,
)

object HabitatRepository {
    val PILOT_IDS = setOf(
        "AZ-001", "AZ-005", "AZ-006", "AZ-015", "AZ-023",
        "AZ-034", "AZ-037", "AZ-039", "AZ-056", "AZ-059", "AZ-060", "AZ-106",
    )

    fun hasHabitat(agentId: String): Boolean =
        agentId.trim().uppercase().matches(Regex("AZ-\\d{3}"))

    fun parseManifest(jsonStr: String): HabitatManifest {
        val obj = JSONObject(jsonStr)
        return HabitatManifest(
            agentId = obj.getString("agent_id"),
            name = obj.getString("name"),
            habitatTitle = obj.getString("habitat_title"),
            endpoint = obj.getString("endpoint"),
            accentHex = obj.optString("accent_hex", "#E2C275"),
        )
    }

    fun loadManifest(context: Context, agentId: String): HabitatManifest? = runCatching {
        val id = agentId.trim().uppercase()
        val raw = context.assets.open("habitats/$id.json").bufferedReader().use { it.readText() }
        parseManifest(raw)
    }.getOrNull()

    fun parseSpecialistPanel(agentId: String, title: String, jsonStr: String): SpecialistPanelData {
        val obj = JSONObject(jsonStr)
        val status = obj.optString("status", "UNKNOWN")
        val metrics = mutableListOf<Pair<String, String>>()
        when (agentId.uppercase()) {
            "AZ-005" -> {
                metrics.add("Cases" to obj.opt("case_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
                metrics.add("Evidence" to obj.opt("evidence_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-006" -> {
                metrics.add("Memories" to obj.opt("count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-023" -> {
                metrics.add("Branch" to obj.optString("branch", "UNKNOWN"))
                metrics.add("Dirty Files" to obj.opt("dirty_files")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-056" -> {
                metrics.add("FINANCE-LOCK" to obj.optString("finance_lock", "ACTIVE"))
                metrics.add("Pending R4/R5" to obj.opt("pending_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
                metrics.add("Audits" to obj.opt("audit_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-037" -> {
                metrics.add("Missions" to obj.opt("mission_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-015" -> {
                metrics.add("Tasks" to obj.opt("tasks_count")?.toString().orEmpty().ifBlank { "UNKNOWN" })
                metrics.add("Vault" to obj.optString("latest_backup", "UNKNOWN"))
            }
            "AZ-034" -> {
                metrics.add("Transport" to "POCO-Lavender MESH")
                metrics.add("State" to obj.optString("state", "UNKNOWN"))
                metrics.add("Seq" to obj.opt("seq")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-039" -> {
                metrics.add("Graph Mode" to "Tri-Node MESH")
                metrics.add("State" to obj.optString("state", "UNKNOWN"))
                metrics.add("Seq" to obj.opt("seq")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            "AZ-059" -> {
                val localReady = obj.optBoolean("local_ready", false)
                metrics.add("Local LLM" to if (localReady) "READY" else "FALLBACK")
                metrics.add("Soul Lock" to obj.optString("soul_status", "UNKNOWN"))
            }
            "AZ-060" -> {
                val count = obj.optJSONArray("channels")?.length()?.toString() ?: "UNKNOWN"
                metrics.add("Channels" to count)
                metrics.add("Router" to "RapidFuzz <50ms")
            }
            "AZ-106" -> {
                metrics.add("Surface" to "Lavender Mobile")
                metrics.add("State" to obj.optString("state", "UNKNOWN"))
                metrics.add("Seq" to obj.opt("seq")?.toString().orEmpty().ifBlank { "UNKNOWN" })
            }
            else -> {
                if (obj.has("role") || obj.has("mission_count")) {
                    metrics.add("Tier" to obj.optString("risk_tier", "UNKNOWN"))
                    metrics.add("Missions" to obj.opt("mission_count")?.toString().orEmpty().ifBlank { "0" })
                    metrics.add("Last Run" to obj.optString("last_mission", "IDLE"))
                    metrics.add("GitHub" to obj.optString("github_repo", "aditya0kmr/aeonix-prism"))
                } else {
                    metrics.add("MESH State" to obj.optString("state", "UNKNOWN"))
                    metrics.add("ANHMS" to obj.optString("anhms_state", "UNKNOWN"))
                }
            }
        }
        return SpecialistPanelData(agentId = agentId, title = title, status = status, metrics = metrics)
    }
}
