package com.lavender.client.spatial

import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshRuntimeState
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class HabitatZone(
    val label: String,
    val eye: FloatArray,
    val target: FloatArray,
) {
    PRESENCE(
        label = "Presence",
        eye = floatArrayOf(0.18f, 1.24f, 2.55f),
        target = floatArrayOf(0.0f, 1.10f, 0.15f),
    ),
    WORK(
        label = "Work",
        eye = floatArrayOf(-0.95f, 1.28f, 2.35f),
        target = floatArrayOf(-0.55f, 0.92f, -0.10f),
    ),
    INFORMATION(
        label = "Info",
        eye = floatArrayOf(1.05f, 1.32f, 2.45f),
        target = floatArrayOf(0.55f, 0.95f, -0.10f),
    ),
}

enum class AssetTier(val tag: String) {
    RIGGED_PROTOTYPE_HUMANOID("RIGGED_PROTOTYPE_HUMANOID"),
    PROTOTYPE_PLACEHOLDER("PROTOTYPE_PLACEHOLDER"),
    EXTERNAL_VERIFIED("EXTERNAL_VERIFIED"),
}

data class AssetBudgetResult(
    val allowed: Boolean,
    val triangleCount: Int,
    val fileSizeBytes: Long,
    val hasWebpTextures: Boolean,
    val reason: String,
)

object AssetBudgetGuard {
    const val MAX_APK_BYTES: Long = 180L * 1024L * 1024L
    const val MAX_EXTERNAL_GLB_BYTES: Long = 15L * 1024L * 1024L
    const val MAX_EXTERNAL_TRIANGLES: Int = 50_000
    const val MAX_CUSTOM_AADYA_TRIANGLES: Int = 35_000
    const val MAX_ACTIVE_HABITAT_TRIANGLES: Int = 15_000
    private const val GLTF_MAGIC = 0x46546C67
    private const val JSON_CHUNK_TYPE = 0x4E4F534A

    fun validateExternalGlb(file: File): AssetBudgetResult {
        if (!file.exists() || !file.isFile) {
            return AssetBudgetResult(false, 0, 0L, false, "External GLB not found")
        }
        val size = file.length()
        if (size > MAX_EXTERNAL_GLB_BYTES) {
            return AssetBudgetResult(false, 0, size, false, "Rejected: file size ${size / (1024 * 1024)}MB > 15MB budget")
        }
        return runCatching {
            validateGlbBytes(file.readBytes(), MAX_EXTERNAL_TRIANGLES)
        }.getOrElse { err ->
            AssetBudgetResult(false, 0, size, false, "Invalid GLB: ${err.message}")
        }
    }

    fun validateGlbBytes(bytes: ByteArray, maxTriangles: Int = MAX_EXTERNAL_TRIANGLES): AssetBudgetResult {
        val size = bytes.size.toLong()
        if (size > MAX_EXTERNAL_GLB_BYTES) {
            return AssetBudgetResult(false, 0, size, false, "Rejected: size ${size / (1024 * 1024)}MB > 15MB budget")
        }
        return runCatching {
            val (tris, hasWebp) = inspectGlbStats(bytes)
            when {
                hasWebp -> AssetBudgetResult(false, tris, size, true, "Rejected: image/webp texture unsupported by Android gltfio")
                tris > maxTriangles -> AssetBudgetResult(false, tris, size, false, "Rejected: $tris triangles > $maxTriangles budget")
                else -> AssetBudgetResult(true, tris, size, false, "OK")
            }
        }.getOrElse { err ->
            AssetBudgetResult(false, 0, size, false, "Invalid GLB: ${err.message}")
        }
    }

    fun inspectGlbTriangleCount(bytes: ByteArray): Int = inspectGlbStats(bytes).first

    fun inspectGlbStats(bytes: ByteArray): Pair<Int, Boolean> {
        require(bytes.size >= 20) { "GLB too small" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        require(magic == GLTF_MAGIC) { "Not a glTF 2.0 binary" }
        buf.int // version
        buf.int // total length
        val chunkLen = buf.int
        val chunkType = buf.int
        require(chunkType == JSON_CHUNK_TYPE && chunkLen > 0 && 20 + chunkLen <= bytes.size) {
            "Missing JSON chunk"
        }
        val jsonStr = String(bytes, 20, chunkLen, Charsets.UTF_8)
        val gltf = JSONObject(jsonStr)

        var hasWebp = false
        val images = gltf.optJSONArray("images")
        if (images != null) {
            for (i in 0 until images.length()) {
                val mime = images.getJSONObject(i).optString("mimeType", "").lowercase()
                if (mime == "image/webp") {
                    hasWebp = true
                    break
                }
            }
        }

        val accessors = gltf.optJSONArray("accessors")
        val meshes = gltf.optJSONArray("meshes") ?: return 0 to hasWebp
        var tris = 0
        for (m in 0 until meshes.length()) {
            val prims = meshes.getJSONObject(m).optJSONArray("primitives") ?: continue
            for (p in 0 until prims.length()) {
                val prim = prims.getJSONObject(p)
                val idxAcc = prim.optInt("indices", -1)
                if (idxAcc >= 0 && accessors != null && idxAcc < accessors.length()) {
                    tris += accessors.getJSONObject(idxAcc).optInt("count", 0) / 3
                } else {
                    val attrs = prim.optJSONObject("attributes")
                    val posAcc = attrs?.optInt("POSITION", -1) ?: -1
                    if (posAcc >= 0 && accessors != null && posAcc < accessors.length()) {
                        tris += accessors.getJSONObject(posAcc).optInt("count", 0) / 3
                    }
                }
            }
        }
        return tris to hasWebp
    }
}

object AnimationClipResolver {
    fun resolveClipIndex(anhmsState: ANHMSCharacterState, clipNames: List<String>): Int {
        if (clipNames.isEmpty()) return -1
        val preferences: List<String> = when (anhmsState) {
            ANHMSCharacterState.IDLE,
            ANHMSCharacterState.DORMANT,
            ANHMSCharacterState.AWAITING_USER,
            ANHMSCharacterState.GUARDED -> listOf("idle", "stand")
            ANHMSCharacterState.ATTENTIVE,
            ANHMSCharacterState.SPEAKING -> listOf("agree", "talk", "idle")
            ANHMSCharacterState.THINKING -> listOf("sneak_pose", "idle")
            ANHMSCharacterState.WORKING -> listOf("walk", "run", "idle")
            ANHMSCharacterState.CELEBRATING -> listOf("run", "agree", "idle")
            ANHMSCharacterState.RECOVERING -> listOf("sad_pose", "headshake", "idle")
            ANHMSCharacterState.OFFLINE -> listOf("idle")
        }
        for (pref in preferences) {
            val exact = clipNames.indexOfFirst { it.equals(pref, ignoreCase = true) }
            if (exact >= 0) return exact
            val sub = clipNames.indexOfFirst { it.contains(pref, ignoreCase = true) }
            if (sub >= 0) return sub
        }
        return 0
    }
}

class FrameWatchdog(
    private val maxFrameMs: Float = 50.0f,
    private val sustainedWindowMs: Long = 5_000L,
    private val dropWindowFrames: Int = 100,
    private val maxDropRatio: Float = 0.15f,
) {
    private var slowStreakStartMs: Long? = null
    private var windowFrames: Int = 0
    private var droppedFrames: Int = 0

    fun recordFrame(frameMs: Float, nowMs: Long): Boolean {
        windowFrames++
        if (frameMs > maxFrameMs) {
            droppedFrames++
        }
        if (windowFrames >= dropWindowFrames) {
            val ratio = droppedFrames.toFloat() / windowFrames.toFloat()
            windowFrames = 0
            droppedFrames = 0
            if (ratio > maxDropRatio) {
                return true
            }
        }
        if (frameMs > maxFrameMs) {
            val start = slowStreakStartMs
            if (start == null) {
                slowStreakStartMs = nowMs
                return false
            }
            return (nowMs - start) >= sustainedWindowMs
        } else {
            slowStreakStartMs = null
            return false
        }
    }

    fun reset() {
        slowStreakStartMs = null
        windowFrames = 0
        droppedFrames = 0
    }
}

data class SceneDirective(
    val zone: HabitatZone,
    val anhmsState: ANHMSCharacterState,
    val lightIntensity: Float,
    val accentRgb: FloatArray,
    val motionAmplitude: Float,
    val animationSpeed: Float,
    val isPaused: Boolean,
    val isDimmed: Boolean,
    val approvalBannerVisible: Boolean,
)

object SpatialSceneController {
    private val WARM_KEY_4200K = floatArrayOf(1.0f, 0.91f, 0.82f)
    private val CRIMSON = floatArrayOf(0.96f, 0.32f, 0.40f)
    private val SOFT_GOLD_KEY = floatArrayOf(0.98f, 0.90f, 0.78f)
    private val MUTED_SLATE = floatArrayOf(0.45f, 0.50f, 0.58f)

    fun deriveDirective(
        runtimeState: MeshRuntimeState,
        anhmsState: ANHMSCharacterState,
        manualZoneOverride: HabitatZone? = null,
    ): SceneDirective {
        val autoZone = when (runtimeState) {
            MeshRuntimeState.QUEUED, MeshRuntimeState.RUNNING -> HabitatZone.WORK
            MeshRuntimeState.VERIFYING, MeshRuntimeState.COMPLETED -> HabitatZone.INFORMATION
            else -> HabitatZone.PRESENCE
        }
        val zone = manualZoneOverride ?: autoZone

        return when (runtimeState) {
            MeshRuntimeState.APPROVAL_REQUIRED, MeshRuntimeState.BLOCKED -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 65_000f,
                accentRgb = CRIMSON,
                motionAmplitude = 0f,
                animationSpeed = 0f,
                isPaused = true,
                isDimmed = false,
                approvalBannerVisible = true,
            )
            MeshRuntimeState.DISCONNECTED -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 18_000f,
                accentRgb = MUTED_SLATE,
                motionAmplitude = 0f,
                animationSpeed = 0f,
                isPaused = true,
                isDimmed = true,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.STALE, MeshRuntimeState.FAILED -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 42_000f,
                accentRgb = CRIMSON,
                motionAmplitude = 0.01f,
                animationSpeed = 0.6f,
                isPaused = false,
                isDimmed = true,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.VERIFYING, MeshRuntimeState.COMPLETED -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 88_000f,
                accentRgb = SOFT_GOLD_KEY,
                motionAmplitude = if (anhmsState == ANHMSCharacterState.CELEBRATING) 0.03f else 0.015f,
                animationSpeed = 1.0f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.QUEUED, MeshRuntimeState.RUNNING -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 86_000f,
                accentRgb = WARM_KEY_4200K,
                motionAmplitude = 0.025f,
                animationSpeed = 1.0f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            else -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 85_000f,
                accentRgb = WARM_KEY_4200K,
                motionAmplitude = 0.012f,
                animationSpeed = 0.85f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
        }
    }
}

/**
 * Logical presentation states for the PRISM AURORA particle transition layer,
 * strictly decoupled from task execution state.
 */
enum class PresentationState {
    HIDDEN,
    SUMMONING,
    ASSEMBLED,
    DISSOLVING,
    TRANSFERRING,
    REASSEMBLING,
    DEGRADED,
}

data class ParticleMotePose(
    val x: Float,
    val y: Float,
    val z: Float,
    val scale: Float,
)

/**
 * Bounded, interruptible particle choreography controller (24 motes, 0 draw calls when dormant).
 */
class ParticleTransitionController(
    val moteCount: Int = DEFAULT_MOTE_COUNT,
) {
    companion object {
        const val DEFAULT_MOTE_COUNT = 24
        const val SUMMON_DURATION_SEC = 0.65f
        const val DISSOLVE_DURATION_SEC = 0.12f
        const val TRANSFER_DURATION_SEC = 0.26f
        const val REASSEMBLE_DURATION_SEC = 0.14f
    }

    var state: PresentationState = PresentationState.HIDDEN
        private set
    private var elapsedSec: Float = 0f
    private var fromZone: HabitatZone = HabitatZone.PRESENCE
    private var toZone: HabitatZone = HabitatZone.PRESENCE

    val isParticlesActive: Boolean
        get() = state == PresentationState.SUMMONING ||
            state == PresentationState.DISSOLVING ||
            state == PresentationState.TRANSFERRING ||
            state == PresentationState.REASSEMBLING

    fun onStageSummon(zone: HabitatZone) {
        if (state == PresentationState.DEGRADED) return
        fromZone = zone
        toZone = zone
        elapsedSec = 0f
        state = PresentationState.SUMMONING
    }

    fun onZoneShift(previous: HabitatZone, next: HabitatZone) {
        if (previous == next || state == PresentationState.DEGRADED || state == PresentationState.HIDDEN) return
        fromZone = previous
        toZone = next
        elapsedSec = 0f
        state = PresentationState.DISSOLVING
    }

    fun onHide() {
        elapsedSec = 0f
        state = PresentationState.HIDDEN
    }

    fun onDegraded() {
        elapsedSec = 0f
        state = PresentationState.DEGRADED
    }

    fun step(dtSec: Float, disabledByContext: Boolean): Boolean {
        if (disabledByContext) {
            if (state != PresentationState.HIDDEN && state != PresentationState.DEGRADED) {
                state = PresentationState.ASSEMBLED
                elapsedSec = 0f
            }
            return false
        }
        if (!isParticlesActive) return false

        elapsedSec += dtSec.coerceIn(0f, 0.1f)
        when (state) {
            PresentationState.SUMMONING -> {
                if (elapsedSec >= SUMMON_DURATION_SEC) {
                    state = PresentationState.ASSEMBLED
                    elapsedSec = 0f
                }
            }
            PresentationState.DISSOLVING -> {
                if (elapsedSec >= DISSOLVE_DURATION_SEC) {
                    elapsedSec -= DISSOLVE_DURATION_SEC
                    state = PresentationState.TRANSFERRING
                }
            }
            PresentationState.TRANSFERRING -> {
                if (elapsedSec >= TRANSFER_DURATION_SEC) {
                    elapsedSec -= TRANSFER_DURATION_SEC
                    state = PresentationState.REASSEMBLING
                }
            }
            PresentationState.REASSEMBLING -> {
                if (elapsedSec >= REASSEMBLE_DURATION_SEC) {
                    state = PresentationState.ASSEMBLED
                    elapsedSec = 0f
                }
            }
            else -> Unit
        }
        return isParticlesActive
    }

    fun sampleMote(index: Int): ParticleMotePose {
        if (!isParticlesActive || index !in 0 until moteCount) {
            return ParticleMotePose(0f, -10f, 0f, 0f)
        }
        val phase = index.toFloat() / moteCount.toFloat()
        val angle = (phase * 6.2831855f) + elapsedSec * 5.2f
        val baseY = 0.25f + phase * 1.55f
        val (radius, scale) = when (state) {
            PresentationState.SUMMONING -> {
                val t = (elapsedSec / SUMMON_DURATION_SEC).coerceIn(0f, 1f)
                val r = 0.85f * (1f - t) + 0.16f
                val s = 0.022f * kotlin.math.sin(t * 3.1415927f).coerceAtLeast(0.15f)
                r to s
            }
            PresentationState.DISSOLVING -> {
                val t = (elapsedSec / DISSOLVE_DURATION_SEC).coerceIn(0f, 1f)
                (0.18f + t * 0.45f) to (0.020f * (0.4f + 0.6f * t))
            }
            PresentationState.TRANSFERRING -> {
                val t = (elapsedSec / TRANSFER_DURATION_SEC).coerceIn(0f, 1f)
                val arc = kotlin.math.sin(t * 3.1415927f) * 0.55f
                (0.35f + arc) to 0.022f
            }
            PresentationState.REASSEMBLING -> {
                val t = (elapsedSec / REASSEMBLE_DURATION_SEC).coerceIn(0f, 1f)
                (0.45f * (1f - t) + 0.14f) to (0.020f * (1f - t * 0.7f))
            }
            else -> 0f to 0f
        }
        val zoneBiasX = when (state) {
            PresentationState.TRANSFERRING -> {
                val t = (elapsedSec / TRANSFER_DURATION_SEC).coerceIn(0f, 1f)
                (fromZone.target[0] * (1f - t) + toZone.target[0] * t) * 0.45f
            }
            else -> 0f
        }
        return ParticleMotePose(
            x = zoneBiasX + kotlin.math.cos(angle) * radius,
            y = baseY + kotlin.math.sin(angle * 1.5f) * 0.08f,
            z = 0.20f + kotlin.math.sin(angle) * radius,
            scale = scale,
        )
    }

    fun sampleAtmosphereMote(index: Int, atmosphere: String, elapsedSec: Float): ParticleMotePose {
        if (index !in 0 until moteCount) return ParticleMotePose(0f, -10f, 0f, 0f)
        val phase = index.toFloat() / moteCount.toFloat()
        val angle = phase * 6.2831855f
        return when (atmosphere.uppercase()) {
            "RAIN" -> {
                val x = kotlin.math.cos(angle * 2f) * (0.65f + (index % 4) * 0.25f)
                val z = kotlin.math.sin(angle * 2f) * (0.55f + (index % 3) * 0.25f)
                val fall = (elapsedSec * 1.85f + phase * 2.2f) % 2.2f
                val y = 2.35f - fall
                ParticleMotePose(x = x, y = y, z = z, scale = 0.012f)
            }
            "AURORA" -> {
                val x = -1.3f + phase * 2.6f
                val y = 1.65f + kotlin.math.sin(elapsedSec * 0.9f + phase * 5.0f) * 0.28f
                val z = -0.95f + kotlin.math.cos(elapsedSec * 0.6f + phase * 3.0f) * 0.25f
                val s = 0.024f + 0.010f * kotlin.math.sin(elapsedSec * 1.4f + phase * 6.0f)
                ParticleMotePose(x = x, y = y, z = z, scale = s)
            }
            "STARFIELD" -> {
                val r = 1.65f + (index % 5) * 0.22f
                val a = angle + elapsedSec * 0.08f
                val x = kotlin.math.cos(a) * r
                val z = kotlin.math.sin(a) * r - 0.35f
                val y = 0.45f + ((index * 7) % moteCount).toFloat() / moteCount.toFloat() * 1.85f
                val s = 0.010f + 0.008f * kotlin.math.abs(kotlin.math.sin(elapsedSec * 1.6f + phase * 9.0f))
                ParticleMotePose(x = x, y = y, z = z, scale = s)
            }
            "MIST" -> {
                val a = angle + elapsedSec * 0.22f
                val r = 0.70f + (index % 4) * 0.22f
                val x = kotlin.math.cos(a) * r
                val z = kotlin.math.sin(a) * r
                val y = 0.22f + (index % 6) * 0.11f + kotlin.math.sin(elapsedSec * 0.7f + phase * 4f) * 0.05f
                ParticleMotePose(x = x, y = y, z = z, scale = 0.022f)
            }
            else -> ParticleMotePose(0f, -10f, 0f, 0f)
        }
    }
}

enum class HabitatArchetype {
    RESIDENCE,
    EVIDENCE_LAB,
    MEMORY_ARCHIVE,
    ENGINEERING_WORKSHOP,
    SECURITY_CHAMBER,
    KNOWLEDGE_GRAPH,
    GEOSPATIAL_GLOBE,
}

data class HabitatProfile(
    val agentId: String,
    val title: String,
    val archetype: HabitatArchetype,
    val keyColorRgb: FloatArray,
    val keyIntensity: Float,
    val rimColorRgb: FloatArray,
    val rimIntensity: Float,
    val accentColorRgb: FloatArray,
    val workFocus: String = "Command & Presence",
    val infoFocus: String = "Live MESH & Telemetry",
)

object HabitatProfiles {
    fun forAgent(agentId: String): HabitatProfile = when (agentId.uppercase()) {
        "AZ-005" -> HabitatProfile(
            agentId = "AZ-005",
            title = "Evidence Laboratory",
            archetype = HabitatArchetype.EVIDENCE_LAB,
            keyColorRgb = floatArrayOf(0.84f, 0.92f, 1.0f),
            keyIntensity = 86_000f,
            rimColorRgb = floatArrayOf(0.45f, 0.78f, 1.0f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.24f, 0.62f, 0.85f),
            workFocus = "Evidence Comparison",
            infoFocus = "Cross-Examination Matrix",
        )
        "AZ-006" -> HabitatProfile(
            agentId = "AZ-006",
            title = "Memory Archive",
            archetype = HabitatArchetype.MEMORY_ARCHIVE,
            keyColorRgb = floatArrayOf(1.0f, 0.86f, 0.68f),
            keyIntensity = 82_000f,
            rimColorRgb = floatArrayOf(0.88f, 0.72f, 0.45f),
            rimIntensity = 44_000f,
            accentColorRgb = floatArrayOf(0.85f, 0.68f, 0.36f),
            workFocus = "Provenance & Retention Audit",
            infoFocus = "FTS5 Index Slates",
        )
        "AZ-023" -> HabitatProfile(
            agentId = "AZ-023",
            title = "Engineering Workshop",
            archetype = HabitatArchetype.ENGINEERING_WORKSHOP,
            keyColorRgb = floatArrayOf(0.96f, 0.97f, 1.0f),
            keyIntensity = 90_000f,
            rimColorRgb = floatArrayOf(0.55f, 0.76f, 0.96f),
            rimIntensity = 46_000f,
            accentColorRgb = floatArrayOf(0.32f, 0.68f, 0.82f),
            workFocus = "Diff / Build Check",
            infoFocus = "Branch & Pipeline Status",
        )
        "AZ-056" -> HabitatProfile(
            agentId = "AZ-056",
            title = "Security Chamber",
            archetype = HabitatArchetype.SECURITY_CHAMBER,
            keyColorRgb = floatArrayOf(0.98f, 0.84f, 0.85f),
            keyIntensity = 78_000f,
            rimColorRgb = floatArrayOf(0.95f, 0.35f, 0.42f),
            rimIntensity = 50_000f,
            accentColorRgb = floatArrayOf(0.92f, 0.25f, 0.35f),
            workFocus = "Read-Only Risk & Policy Audit",
            infoFocus = "POCO-Only R4/R5 Guardrail",
        )
        "AZ-034" -> HabitatProfile(
            agentId = "AZ-034",
            title = "Authenticated Transport & Telemetry Relay",
            archetype = HabitatArchetype.KNOWLEDGE_GRAPH,
            keyColorRgb = floatArrayOf(0.84f, 0.94f, 1.0f),
            keyIntensity = 86_000f,
            rimColorRgb = floatArrayOf(0.22f, 0.74f, 0.97f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.22f, 0.74f, 0.97f),
            workFocus = "Monotonic Seq & WS Bus",
            infoFocus = "Encrypted Link Telemetry",
        )
        "AZ-039" -> HabitatProfile(
            agentId = "AZ-039",
            title = "3D Knowledge Graph Explorer",
            archetype = HabitatArchetype.KNOWLEDGE_GRAPH,
            keyColorRgb = floatArrayOf(0.86f, 0.98f, 0.94f),
            keyIntensity = 86_000f,
            rimColorRgb = floatArrayOf(0.45f, 0.90f, 0.78f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.48f, 0.88f, 0.76f),
            workFocus = "Entity & Dependency Graph",
            infoFocus = "Live MESH Topology",
        )
        "AZ-059" -> HabitatProfile(
            agentId = "AZ-059",
            title = "Privacy-Gated Multi-Engine AI Router",
            archetype = HabitatArchetype.KNOWLEDGE_GRAPH,
            keyColorRgb = floatArrayOf(0.90f, 0.86f, 1.0f),
            keyIntensity = 84_000f,
            rimColorRgb = floatArrayOf(0.65f, 0.55f, 0.98f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.65f, 0.55f, 0.98f),
            workFocus = "Local-First Inference Cascade",
            infoFocus = "Privacy Gate & Soul Integrity",
        )
        "AZ-060" -> HabitatProfile(
            agentId = "AZ-060",
            title = "Fast-Path Intent & Stream Router",
            archetype = HabitatArchetype.ENGINEERING_WORKSHOP,
            keyColorRgb = floatArrayOf(1.0f, 0.86f, 0.92f),
            keyIntensity = 86_000f,
            rimColorRgb = floatArrayOf(0.96f, 0.45f, 0.71f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.96f, 0.45f, 0.71f),
            workFocus = "RapidFuzz Channel Index",
            infoFocus = "Live Stream Directory",
        )
        "AZ-106" -> HabitatProfile(
            agentId = "AZ-106",
            title = "Geospatial Telemetry Surface",
            archetype = HabitatArchetype.GEOSPATIAL_GLOBE,
            keyColorRgb = floatArrayOf(0.84f, 0.94f, 1.0f),
            keyIntensity = 88_000f,
            rimColorRgb = floatArrayOf(0.44f, 0.83f, 1.0f),
            rimIntensity = 48_000f,
            accentColorRgb = floatArrayOf(0.44f, 0.83f, 1.0f),
            workFocus = "Regional & Node Grid",
            infoFocus = "Spatial Telemetry",
        )
        "AZ-001" -> HabitatProfile(
            agentId = "AZ-001",
            title = "Central Intelligence Residence",
            archetype = HabitatArchetype.RESIDENCE,
            keyColorRgb = floatArrayOf(1.0f, 0.93f, 0.86f),
            keyIntensity = 92_000f,
            rimColorRgb = floatArrayOf(0.72f, 0.86f, 1.0f),
            rimIntensity = 52_000f,
            accentColorRgb = floatArrayOf(0.85f, 0.70f, 0.40f),
            workFocus = "Sovereign Command Console",
            infoFocus = "Residence Telemetry",
        )
        else -> {
            val id = agentId.uppercase()
            val num = id.removePrefix("AZ-").toIntOrNull() ?: 1
            val archetypes = listOf(
                HabitatArchetype.EVIDENCE_LAB,
                HabitatArchetype.MEMORY_ARCHIVE,
                HabitatArchetype.ENGINEERING_WORKSHOP,
                HabitatArchetype.SECURITY_CHAMBER,
                HabitatArchetype.KNOWLEDGE_GRAPH,
                HabitatArchetype.GEOSPATIAL_GLOBE,
                HabitatArchetype.RESIDENCE,
            )
            val arch = archetypes[num % archetypes.size]
            val accent = when (arch) {
                HabitatArchetype.SECURITY_CHAMBER -> floatArrayOf(0.95f, 0.42f, 0.42f)
                HabitatArchetype.ENGINEERING_WORKSHOP -> floatArrayOf(0.44f, 0.83f, 1.0f)
                HabitatArchetype.MEMORY_ARCHIVE -> floatArrayOf(0.20f, 0.83f, 0.60f)
                HabitatArchetype.EVIDENCE_LAB -> floatArrayOf(0.65f, 0.55f, 0.98f)
                else -> floatArrayOf(0.88f, 0.76f, 0.46f)
            }
            HabitatProfile(
                agentId = id,
                title = "$id Specialist Sanctum",
                archetype = arch,
                keyColorRgb = floatArrayOf(1.0f, 0.93f, 0.86f),
                keyIntensity = 92_000f,
                rimColorRgb = accent,
                rimIntensity = 52_000f,
                accentColorRgb = accent,
                workFocus = "$id Operations Console",
                infoFocus = "$id Telemetry",
            )
        }
    }
}

data class ProceduralMotionSample(
    val bobY: Float,
    val yawRad: Float,
    val tiltZ: Float,
)

object AnhmProceduralMotion {
    fun sample(state: ANHMSCharacterState, elapsedSec: Float, isPaused: Boolean): ProceduralMotionSample {
        if (isPaused || state == ANHMSCharacterState.OFFLINE) {
            return ProceduralMotionSample(0f, 0f, 0f)
        }
        return when (state) {
            ANHMSCharacterState.SPEAKING -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 4.2f) * 0.012f,
                yawRad = kotlin.math.sin(elapsedSec * 1.9f) * 0.08f,
                tiltZ = kotlin.math.sin(elapsedSec * 2.6f) * 0.02f,
            )
            ANHMSCharacterState.THINKING -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 1.5f) * 0.006f,
                yawRad = 0.14f + kotlin.math.sin(elapsedSec * 0.8f) * 0.04f,
                tiltZ = 0.03f,
            )
            ANHMSCharacterState.WORKING -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 3.0f) * 0.010f,
                yawRad = -0.18f + kotlin.math.sin(elapsedSec * 1.6f) * 0.05f,
                tiltZ = 0f,
            )
            ANHMSCharacterState.ATTENTIVE -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 2.2f) * 0.008f,
                yawRad = kotlin.math.sin(elapsedSec * 1.0f) * 0.05f,
                tiltZ = 0f,
            )
            ANHMSCharacterState.CELEBRATING -> ProceduralMotionSample(
                bobY = kotlin.math.abs(kotlin.math.sin(elapsedSec * 4.5f)) * 0.028f,
                yawRad = kotlin.math.sin(elapsedSec * 2.2f) * 0.10f,
                tiltZ = 0f,
            )
            ANHMSCharacterState.GUARDED -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 1.2f) * 0.004f,
                yawRad = 0f,
                tiltZ = 0f,
            )
            else -> ProceduralMotionSample(
                bobY = kotlin.math.sin(elapsedSec * 1.8f) * 0.007f,
                yawRad = kotlin.math.sin(elapsedSec * 0.6f) * 0.03f,
                tiltZ = 0f,
            )
        }
    }
}

data class CameraPose(
    val eyeX: Float,
    val eyeY: Float,
    val eyeZ: Float,
    val targetX: Float,
    val targetY: Float,
    val targetZ: Float,
)

object CameraOrbitController {
    const val MIN_ZOOM = 0.65f
    const val MAX_ZOOM = 1.55f
    const val MAX_YAW_RAD = 1.35f
    const val MIN_PITCH_RAD = -0.30f
    const val MAX_PITCH_RAD = 0.50f

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    fun clampYaw(yawRad: Float): Float = yawRad.coerceIn(-MAX_YAW_RAD, MAX_YAW_RAD)
    fun clampPitch(pitchRad: Float): Float = pitchRad.coerceIn(MIN_PITCH_RAD, MAX_PITCH_RAD)

    fun computeTargetPose(
        zone: HabitatZone,
        zoom: Float,
        yawOffsetRad: Float,
        pitchOffsetRad: Float,
    ): CameraPose {
        val z = clampZoom(zoom)
        val yaw = clampYaw(yawOffsetRad)
        val pitch = clampPitch(pitchOffsetRad)

        val tx = zone.target[0]
        val ty = zone.target[1]
        val tz = zone.target[2]

        val dx = (zone.eye[0] - tx) * z
        val dy = (zone.eye[1] - ty) * z
        val dz = (zone.eye[2] - tz) * z

        val cosY = kotlin.math.cos(yaw)
        val sinY = kotlin.math.sin(yaw)
        val rx = dx * cosY + dz * sinY
        val rz = -dx * sinY + dz * cosY

        val horiz = kotlin.math.sqrt(rx * rx + rz * rz).coerceAtLeast(0.01f)
        val ry = (dy + horiz * kotlin.math.sin(pitch)).coerceAtLeast(-0.65f)

        return CameraPose(
            eyeX = tx + rx,
            eyeY = ty + ry,
            eyeZ = tz + rz,
            targetX = tx,
            targetY = ty,
            targetZ = tz,
        )
    }

    fun lerpPose(current: CameraPose, target: CameraPose, dtSec: Float, speed: Float = 7.5f): CameraPose {
        val alpha = (1f - kotlin.math.exp(-speed * dtSec.coerceAtLeast(0f))).coerceIn(0f, 1f)
        fun mix(a: Float, b: Float): Float = a + (b - a) * alpha
        return CameraPose(
            eyeX = mix(current.eyeX, target.eyeX),
            eyeY = mix(current.eyeY, target.eyeY),
            eyeZ = mix(current.eyeZ, target.eyeZ),
            targetX = mix(current.targetX, target.targetX),
            targetY = mix(current.targetY, target.targetY),
            targetZ = mix(current.targetZ, target.targetZ),
        )
    }
}
