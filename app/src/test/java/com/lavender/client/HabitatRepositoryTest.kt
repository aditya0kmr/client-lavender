package com.lavender.client

import com.lavender.client.spatial.HabitatRepository
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class HabitatRepositoryTest {
    @Test
    fun allPilotHabitatManifestsParseCleanly() {
        for (id in listOf("AZ-001", "AZ-005", "AZ-006", "AZ-015", "AZ-023", "AZ-034", "AZ-037", "AZ-039", "AZ-056", "AZ-059", "AZ-060", "AZ-106")) {
            val f = File("src/main/assets/habitats/$id.json")
            val manifest = HabitatRepository.parseManifest(f.readText())
            assertEquals(id, manifest.agentId)
        }
    }

    @Test
    fun parsesSpecialistPanelWithUnknownFallback() {
        val panel = HabitatRepository.parseSpecialistPanel(
            "AZ-005",
            "Evidence Laboratory",
            """{"status":"UNKNOWN"}""",
        )
        assertEquals("UNKNOWN", panel.status)
        assertEquals("UNKNOWN", panel.metrics.first { it.first == "Cases" }.second)
    }
}
