package com.lavender.client

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshJsonParser
import com.lavender.client.mesh.MeshRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshModelsTest {
    @Test
    fun all14RuntimeStatesMapToValidAnhmStates() {
        assertEquals(14, MeshRuntimeState.entries.size)
        assertEquals(11, ANHMSCharacterState.entries.size)
        MeshRuntimeState.entries.forEach { rt ->
            val mapped = ANHMSCharacterState.fromRuntime(rt)
            assertTrue(mapped in ANHMSCharacterState.entries)
        }
        assertEquals(ANHMSCharacterState.GUARDED, ANHMSCharacterState.fromRuntime(MeshRuntimeState.APPROVAL_REQUIRED))
        assertEquals(ANHMSCharacterState.OFFLINE, ANHMSCharacterState.fromRuntime(MeshRuntimeState.DISCONNECTED))
    }

    @Test
    fun parsesMeshEnvelopeAndMonotonicSeq() {
        val raw = """
            {
              "type": "mesh_event",
              "seq": 42,
              "state": "RUNNING",
              "anhms_state": "WORKING",
              "agent_id": "AZ-001",
              "correlation_id": "cmd-1",
              "timestamp": 1733294000.0,
              "payload": {"action": "briefing"}
            }
        """.trimIndent()
        val evt = MeshJsonParser.parseMeshEvent(raw)
        assertEquals(42L, evt.seq)
        assertEquals(MeshRuntimeState.RUNNING, evt.state)
        assertEquals(ANHMSCharacterState.WORKING, evt.anhmsState)
        assertEquals("briefing", evt.summary)
        assertTrue(MeshJsonParser.isMonotonicAdvance(41L, evt.seq))
        assertFalse(MeshJsonParser.isMonotonicAdvance(42L, evt.seq))
    }

    @Test
    fun parses111AgentSearchResponse() {
        val raw = """
            {
              "count": 1,
              "agents": [
                {"agent_id": "AZ-110", "name": "EMPATH-PULSE", "role": "Affective cadence", "surface": "both", "risk_tier": "R1"}
              ]
            }
        """.trimIndent()
        val list = MeshJsonParser.parseAgentsResponse(raw)
        assertEquals(1, list.size)
        assertEquals("AZ-110", list[0].agentId)
        assertEquals("AVAILABLE", list[0].lifecycle)
    }

    @Test
    fun offlineQueueBlocksSensitiveSentinelCommands() {
        assertTrue(com.lavender.client.mesh.OfflineCommandQueue.canQueueOffline("remember check lights"))
        assertFalse(com.lavender.client.mesh.OfflineCommandQueue.canQueueOffline("emergency_pause"))
        assertFalse(com.lavender.client.mesh.OfflineCommandQueue.canQueueOffline("sentinel_deny:req-1"))
        assertFalse(com.lavender.client.mesh.OfflineCommandQueue.canQueueOffline("   "))
    }
}
