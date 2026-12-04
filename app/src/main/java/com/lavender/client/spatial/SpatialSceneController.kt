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
        eye = floatArrayOf(0.45f, 1.35f, 1.85f),
        target = floatArrayOf(0.0f, 1.15f, 0.0f),
    ),
    WORK(
        label = "Work",
        eye = floatArrayOf(-1.15f, 1.45f, 2.15f),
        target = floatArrayOf(-0.35f, 0.95f, -0.2f),
    ),
    INFORMATION(
        label = "Info",
        eye = floatArrayOf(1.25f, 1.60f, 2.50f),
        target = floatArrayOf(0.0f, 0.90f, 0.0f),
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
    const val MAX_EXTERNAL_GLB_BYTES: Long = 15L * 1024L * 1024L
    const val MAX_EXTERNAL_TRIANGLES: Int = 50_000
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
            val bytes = file.readBytes()
            val (tris, hasWebp) = inspectGlbStats(bytes)
            when {
                hasWebp -> AssetBudgetResult(false, tris, size, true, "Rejected: image/webp texture unsupported by Android gltfio")
                tris > MAX_EXTERNAL_TRIANGLES -> AssetBudgetResult(false, tris, size, false, "Rejected: $tris triangles > $MAX_EXTERNAL_TRIANGLES budget")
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
) {
    private var slowStreakStartMs: Long? = null

    fun recordFrame(frameMs: Float, nowMs: Long): Boolean {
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
    private val CHAMPAGNE = floatArrayOf(0.95f, 0.85f, 0.65f)
    private val CRIMSON = floatArrayOf(0.96f, 0.25f, 0.37f)
    private val EMERALD = floatArrayOf(0.10f, 0.82f, 0.58f)
    private val MUTED_SLATE = floatArrayOf(0.35f, 0.42f, 0.52f)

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
                lightIntensity = 95_000f,
                accentRgb = EMERALD,
                motionAmplitude = if (anhmsState == ANHMSCharacterState.CELEBRATING) 0.03f else 0.015f,
                animationSpeed = 1.0f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.QUEUED, MeshRuntimeState.RUNNING -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 90_000f,
                accentRgb = CHAMPAGNE,
                motionAmplitude = 0.025f,
                animationSpeed = 1.0f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            else -> SceneDirective(
                zone = zone,
                anhmsState = anhmsState,
                lightIntensity = 80_000f,
                accentRgb = CHAMPAGNE,
                motionAmplitude = 0.012f,
                animationSpeed = 0.85f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
        }
    }
}
