package com.lavender.client

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.spatial.AnhmProceduralMotion
import com.lavender.client.spatial.AnimationClipResolver
import com.lavender.client.spatial.AssetBudgetGuard
import com.lavender.client.spatial.CameraOrbitController
import com.lavender.client.spatial.FrameWatchdog
import com.lavender.client.spatial.HabitatArchetype
import com.lavender.client.spatial.HabitatProfiles
import com.lavender.client.spatial.HabitatZone
import com.lavender.client.spatial.ParticleTransitionController
import com.lavender.client.spatial.PresentationState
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

    @Test
    fun particleTransitionChoreographyIsBoundedAndInterruptible() {
        val pc = ParticleTransitionController()
        assertEquals(PresentationState.HIDDEN, pc.state)
        assertFalse(pc.isParticlesActive)

        pc.onStageSummon(HabitatZone.PRESENCE)
        assertEquals(PresentationState.SUMMONING, pc.state)
        assertTrue(pc.isParticlesActive)
        repeat(7) { pc.step(0.1f, disabledByContext = false) }
        assertEquals(PresentationState.ASSEMBLED, pc.state)
        assertFalse(pc.isParticlesActive)

        pc.onZoneShift(HabitatZone.PRESENCE, HabitatZone.WORK)
        assertEquals(PresentationState.DISSOLVING, pc.state)
        pc.step(0.1f, disabledByContext = false)
        pc.step(0.05f, disabledByContext = false)
        assertEquals(PresentationState.TRANSFERRING, pc.state)

        // Interrupt mid-transfer into degraded mode
        pc.onDegraded()
        assertEquals(PresentationState.DEGRADED, pc.state)
        assertFalse(pc.isParticlesActive)
    }

    @Test
    fun apkBudgetAndModularHabitatsAndProceduralMotionMatchContract() {
        assertEquals(180L * 1024L * 1024L, AssetBudgetGuard.MAX_APK_BYTES)
        assertEquals(15_000, AssetBudgetGuard.MAX_ACTIVE_HABITAT_TRIANGLES)

        assertEquals(HabitatArchetype.RESIDENCE, HabitatProfiles.forAgent("AZ-001").archetype)
        assertEquals(HabitatArchetype.EVIDENCE_LAB, HabitatProfiles.forAgent("AZ-005").archetype)
        assertEquals(HabitatArchetype.MEMORY_ARCHIVE, HabitatProfiles.forAgent("AZ-006").archetype)
        assertEquals(HabitatArchetype.ENGINEERING_WORKSHOP, HabitatProfiles.forAgent("AZ-023").archetype)
        assertEquals(HabitatArchetype.KNOWLEDGE_GRAPH, HabitatProfiles.forAgent("AZ-039").archetype)
        assertEquals(HabitatArchetype.SECURITY_CHAMBER, HabitatProfiles.forAgent("AZ-056").archetype)
        assertEquals(HabitatArchetype.GEOSPATIAL_GLOBE, HabitatProfiles.forAgent("AZ-106").archetype)

        val paused = AnhmProceduralMotion.sample(ANHMSCharacterState.SPEAKING, 1.2f, isPaused = true)
        assertEquals(0f, paused.bobY)
        assertEquals(0f, paused.yawRad)
        val speaking = AnhmProceduralMotion.sample(ANHMSCharacterState.SPEAKING, 0.4f, isPaused = false)
        assertTrue(speaking.bobY != 0f || speaking.yawRad != 0f)
    }

    @Test
    fun cameraOrbitClampsAndInterpolatesSmoothly() {
        assertEquals(CameraOrbitController.MIN_ZOOM, CameraOrbitController.clampZoom(0.1f))
        assertEquals(CameraOrbitController.MAX_ZOOM, CameraOrbitController.clampZoom(5.0f))
        assertEquals(CameraOrbitController.MAX_YAW_RAD, CameraOrbitController.clampYaw(4.0f))
        assertEquals(-CameraOrbitController.MAX_YAW_RAD, CameraOrbitController.clampYaw(-4.0f))
        assertEquals(CameraOrbitController.MIN_PITCH_RAD, CameraOrbitController.clampPitch(-2.0f))
        assertEquals(CameraOrbitController.MAX_PITCH_RAD, CameraOrbitController.clampPitch(2.0f))

        val presencePose = CameraOrbitController.computeTargetPose(HabitatZone.PRESENCE, 1.0f, 0f, 0f)
        val workPose = CameraOrbitController.computeTargetPose(HabitatZone.WORK, 1.0f, 0f, 0f)
        assertTrue(presencePose.eyeX > workPose.eyeX)

        val mid = CameraOrbitController.lerpPose(presencePose, workPose, dtSec = 0.033f)
        assertTrue(mid.eyeX < presencePose.eyeX && mid.eyeX > workPose.eyeX)

        var converged = presencePose
        repeat(60) {
            converged = CameraOrbitController.lerpPose(converged, workPose, dtSec = 0.033f)
        }
        assertEquals(workPose.eyeX, converged.eyeX, 0.01f)
        assertEquals(workPose.eyeZ, converged.eyeZ, 0.01f)
    }

    @Test
    fun atmosphereMotesRenderRainAndAurora() {
        val ptc = ParticleTransitionController()
        val rain = ptc.sampleAtmosphereMote(0, "RAIN", 0.5f)
        assertTrue(rain.scale > 0f && rain.y > 0f)
        val aurora = ptc.sampleAtmosphereMote(4, "AURORA", 1.2f)
        assertTrue(aurora.scale > 0f && aurora.z < 0f)
        val clear = ptc.sampleAtmosphereMote(0, "CLEAR", 1.0f)
        assertEquals(0f, clear.scale)
    }

    @Test
    fun frameWatchdogTriggersOn100FrameDropRatioAbove15Percent() {
        val wd = FrameWatchdog()
        var triggered = false
        for (i in 0 until 100) {
            val ms = if (i % 5 == 0) 60f else 16f // 20% dropped (> 15%), non-consecutive
            if (wd.recordFrame(ms, i * 33L)) triggered = true
        }
        assertTrue(triggered)
    }
}
