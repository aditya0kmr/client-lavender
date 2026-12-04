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
        eye = floatArrayOf(0.0f, 1.85f, 3.3f),
        target = floatArrayOf(0.0f, 0.95f, 0.2f),
    ),
    WORK(
        label = "Work",
        eye = floatArrayOf(-1.2f, 1.55f, 2.3f),
        target = floatArrayOf(-1.9f, 0.55f, -0.4f),
    ),
    INFORMATION(
        label = "Info",
        eye = floatArrayOf(1.3f, 1.65f, 2.4f),
        target = floatArrayOf(1.9f, 0.95f, -0.5f),
    ),
}

enum class AssetTier(val tag: String) {
    PROTOTYPE_PLACEHOLDER("PROTOTYPE_PLACEHOLDER"),
    EXTERNAL_VERIFIED("EXTERNAL_VERIFIED"),
}

data class AssetBudgetResult(
    val allowed: Boolean,
    val triangleCount: Int,
    val fileSizeBytes: Long,
    val reason: String,
)

object AssetBudgetGuard {
    const val MAX_EXTERNAL_GLB_BYTES: Long = 15L * 1024L * 1024L
    const val MAX_EXTERNAL_TRIANGLES: Int = 50_000
    private const val GLTF_MAGIC = 0x46546C67
    private const val JSON_CHUNK_TYPE = 0x4E4F534A

    fun validateExternalGlb(file: File): AssetBudgetResult {
        if (!file.exists() || !file.isFile) {
            return AssetBudgetResult(false, 0, 0L, "External GLB not found")
        }
        val size = file.length()
        if (size > MAX_EXTERNAL_GLB_BYTES) {
            return AssetBudgetResult(false, 0, size, "Rejected: file size ${size / (1024 * 1024)}MB > 15MB budget")
        }
        return runCatching {
            val bytes = file.readBytes()
            val tris = inspectGlbTriangleCount(bytes)
            if (tris > MAX_EXTERNAL_TRIANGLES) {
                AssetBudgetResult(false, tris, size, "Rejected: $tris triangles > $MAX_EXTERNAL_TRIANGLES budget")
            } else {
                AssetBudgetResult(true, tris, size, "OK")
            }
        }.getOrElse { err ->
            AssetBudgetResult(false, 0, size, "Invalid GLB: ${err.message}")
        }
    }

    fun inspectGlbTriangleCount(bytes: ByteArray): Int {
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
        val accessors = gltf.optJSONArray("accessors")
        val meshes = gltf.optJSONArray("meshes") ?: return 0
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
        return tris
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
    val lightIntensity: Float,
    val accentRgb: FloatArray,
    val motionAmplitude: Float,
    val isPaused: Boolean,
    val isDimmed: Boolean,
    val approvalBannerVisible: Boolean,
)

object SpatialSceneController {
    private val CHAMPAGNE = floatArrayOf(0.90f, 0.76f, 0.48f)
    private val CRIMSON = floatArrayOf(0.96f, 0.25f, 0.37f)
    private val EMERALD = floatArrayOf(0.06f, 0.72f, 0.50f)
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
                lightIntensity = 65_000f,
                accentRgb = CRIMSON,
                motionAmplitude = 0f,
                isPaused = true,
                isDimmed = false,
                approvalBannerVisible = true,
            )
            MeshRuntimeState.DISCONNECTED -> SceneDirective(
                zone = zone,
                lightIntensity = 18_000f,
                accentRgb = MUTED_SLATE,
                motionAmplitude = 0f,
                isPaused = true,
                isDimmed = true,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.STALE, MeshRuntimeState.FAILED -> SceneDirective(
                zone = zone,
                lightIntensity = 38_000f,
                accentRgb = CRIMSON,
                motionAmplitude = 0.01f,
                isPaused = false,
                isDimmed = true,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.VERIFYING, MeshRuntimeState.COMPLETED -> SceneDirective(
                zone = zone,
                lightIntensity = 95_000f,
                accentRgb = EMERALD,
                motionAmplitude = if (anhmsState == ANHMSCharacterState.CELEBRATING) 0.04f else 0.02f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            MeshRuntimeState.QUEUED, MeshRuntimeState.RUNNING -> SceneDirective(
                zone = zone,
                lightIntensity = 90_000f,
                accentRgb = CHAMPAGNE,
                motionAmplitude = 0.035f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
            else -> SceneDirective(
                zone = zone,
                lightIntensity = 75_000f,
                accentRgb = CHAMPAGNE,
                motionAmplitude = 0.015f,
                isPaused = false,
                isDimmed = false,
                approvalBannerVisible = false,
            )
        }
    }
}
