package com.lavender.client

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.spatial.AssetBudgetGuard
import com.lavender.client.spatial.FrameWatchdog
import com.lavender.client.spatial.HabitatZone
import com.lavender.client.spatial.SpatialSceneController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpatialSceneControllerTest {
    @Test
    fun anhmsAndMeshStatesDriveExpectedSceneDirectives() {
        val running = SpatialSceneController.deriveDirective(MeshRuntimeState.RUNNING, ANHMSCharacterState.WORKING)
        assertEquals(HabitatZone.WORK, running.zone)
        assertFalse(running.isPaused)
        assertFalse(running.isDimmed)

        val approval = SpatialSceneController.deriveDirective(MeshRuntimeState.APPROVAL_REQUIRED, ANHMSCharacterState.GUARDED)
        assertTrue(approval.isPaused)
        assertEquals(0f, approval.motionAmplitude)
        assertTrue(approval.approvalBannerVisible)

        val disconnected = SpatialSceneController.deriveDirective(MeshRuntimeState.DISCONNECTED, ANHMSCharacterState.OFFLINE)
        assertTrue(disconnected.isPaused)
        assertTrue(disconnected.isDimmed)

        val completed = SpatialSceneController.deriveDirective(MeshRuntimeState.COMPLETED, ANHMSCharacterState.CELEBRATING)
        assertEquals(HabitatZone.INFORMATION, completed.zone)
        assertFalse(completed.isPaused)
    }

    @Test
    fun frameWatchdogTriggersOnlyAfter5SecondsAbove50ms() {
        val wd = FrameWatchdog(maxFrameMs = 50.0f, sustainedWindowMs = 5_000L)
        assertFalse(wd.recordFrame(55f, 1_000L))
        assertFalse(wd.recordFrame(60f, 4_500L))
        // Good frame resets streak
        assertFalse(wd.recordFrame(16f, 4_800L))
        assertFalse(wd.recordFrame(55f, 5_000L))
        assertFalse(wd.recordFrame(55f, 9_900L))
        // Sustained >= 5000ms triggers fallback
        assertTrue(wd.recordFrame(55f, 10_000L))
    }

    @Test
    fun assetBudgetGuardAcceptsPrototypeAndRejectsOverBudgetGlb() {
        val proto = File("src/main/assets/models/aadya_residence_prototype.glb")
        assertTrue("Prototype GLB should exist", proto.exists())
        val okRes = AssetBudgetGuard.validateExternalGlb(proto)
        assertTrue(okRes.allowed)
        assertEquals(72, okRes.triangleCount)

        // Build synthetic GLB header claiming 60,000 triangles (> 50k budget)
        val json = """{"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"accessors":[{"count":180000}]}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val pad = (4 - (jsonBytes.size % 4)) % 4
        val paddedJson = jsonBytes + ByteArray(pad) { ' '.code.toByte() }
        val totalLen = 12 + 8 + paddedJson.size
        val buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46546C67)
        buf.putInt(2)
        buf.putInt(totalLen)
        buf.putInt(paddedJson.size)
        buf.putInt(0x4E4F534A)
        buf.put(paddedJson)

        val tmp = File.createTempFile("overbudget", ".glb")
        try {
            tmp.writeBytes(buf.array())
            val rej = AssetBudgetGuard.validateExternalGlb(tmp)
            assertFalse(rej.allowed)
            assertEquals(60_000, rej.triangleCount)
        } finally {
            tmp.delete()
        }
    }
}
