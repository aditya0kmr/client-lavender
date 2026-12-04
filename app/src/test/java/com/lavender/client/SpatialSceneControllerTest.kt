package com.lavender.client

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.spatial.AnimationClipResolver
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
    fun resolvesClipsAcrossAll11AnhmStatesAndStaticFallback() {
        val xbotClips = listOf("agree", "headShake", "idle", "run", "sad_pose", "sneak_pose", "walk")
        assertEquals(2, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.IDLE, xbotClips))
        assertEquals(0, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.SPEAKING, xbotClips))
        assertEquals(5, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.THINKING, xbotClips))
        assertEquals(6, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.WORKING, xbotClips))
        assertEquals(3, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.CELEBRATING, xbotClips))
        assertEquals(4, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.RECOVERING, xbotClips))
        ANHMSCharacterState.entries.forEach { state ->
            assertTrue(AnimationClipResolver.resolveClipIndex(state, xbotClips) >= 0)
        }
        // Static mesh (0 animations) returns -1 cleanly
        assertEquals(-1, AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.IDLE, emptyList()))
    }

    @Test
    fun frameWatchdogTriggersOnlyAfter5SecondsAbove50ms() {
        val wd = FrameWatchdog(maxFrameMs = 50.0f, sustainedWindowMs = 5_000L)
        assertFalse(wd.recordFrame(55f, 1_000L))
        assertFalse(wd.recordFrame(60f, 4_500L))
        assertFalse(wd.recordFrame(16f, 4_800L))
        assertFalse(wd.recordFrame(55f, 5_000L))
        assertFalse(wd.recordFrame(55f, 9_900L))
        assertTrue(wd.recordFrame(55f, 10_000L))
    }

    private fun buildSyntheticGlb(json: String): ByteArray {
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
        return buf.array()
    }

    @Test
    fun assetBudgetGuardAcceptsRiggedHumanoidAndRejectsWebpAndOverBudget() {
        val humanoid = File("src/main/assets/models/aadya_humanoid.glb")
        assertTrue("Rigged humanoid GLB should exist", humanoid.exists())
        val okHum = AssetBudgetGuard.validateExternalGlb(humanoid)
        assertTrue(okHum.allowed)
        assertFalse(okHum.hasWebpTextures)
        assertTrue(okHum.triangleCount in 1..50_000)

        // Reject WebP textures
        val webpBytes = buildSyntheticGlb(
            """{"asset":{"version":"2.0"},"images":[{"mimeType":"image/webp"}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"accessors":[{"count":300}]}"""
        )
        val tmpWebp = File.createTempFile("webp", ".glb")
        try {
            tmpWebp.writeBytes(webpBytes)
            val rejWebp = AssetBudgetGuard.validateExternalGlb(tmpWebp)
            assertFalse(rejWebp.allowed)
            assertTrue(rejWebp.hasWebpTextures)
        } finally {
            tmpWebp.delete()
        }

        // Reject >50k triangles
        val overBytes = buildSyntheticGlb(
            """{"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"accessors":[{"count":180000}]}"""
        )
        val tmpOver = File.createTempFile("overbudget", ".glb")
        try {
            tmpOver.writeBytes(overBytes)
            val rejOver = AssetBudgetGuard.validateExternalGlb(tmpOver)
            assertFalse(rejOver.allowed)
            assertEquals(60_000, rejOver.triangleCount)
        } finally {
            tmpOver.delete()
        }
    }
}
