package com.lavender.client.spatial

import android.content.Context
import org.json.JSONObject

data class HabitatManifest(
    val agentId: String,
    val name: String,
    val habitatTitle: String,
    val endpoint: String,
)

data class SpecialistPanelData(
    val agentId: String,
    val title: String,
    val status: String,
    val metrics: List<Pair<String, String>>,
)

object HabitatRepository {
    val PILOT_IDS = setOf("AZ-001", "AZ-005", "AZ-006", "AZ-023")

    fun parseManifest(jsonStr: String): HabitatManifest {
        val obj = JSONObject(jsonStr)
        return HabitatManifest(
            agentId = obj.getString("agent_id"),
            name = obj.getString("name"),
            habitatTitle = obj.getString("habitat_title"),
            endpoint = obj.getString("endpoint"),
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
            else -> {
                metrics.add("MESH State" to obj.optString("state", "UNKNOWN"))
                metrics.add("ANHMS" to obj.optString("anhms_state", "UNKNOWN"))
            }
        }
        return SpecialistPanelData(agentId = agentId, title = title, status = status, metrics = metrics)
    }
}
