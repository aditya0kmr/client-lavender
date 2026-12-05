package com.lavender.client.spatial

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.MaterialProvider
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.lavender.client.mesh.ANHMSCharacterState
import com.lavender.client.mesh.MeshRuntimeState
import com.lavender.client.ui.LavenderPalette
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.sin

private const val TARGET_FRAME_INTERVAL_NS = 33_333_333L // 30 FPS lock

@Composable
fun FilamentViewport(
    runtimeState: MeshRuntimeState,
    anhmsState: ANHMSCharacterState,
    activeAgentId: String = "AZ-001",
    reducedMotion: Boolean = false,
    environmentLighting: String = "NEUTRAL_WARM",
    bodyPreset: String = "original",
    atmosphere: String = "CLEAR",
    moodLabel: String = "CALM",
    speechEnvelope: Float = 0f,
    onAutoFallbackTo2D: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var manualZone by remember { mutableStateOf<HabitatZone?>(null) }
    var showHud by remember { mutableStateOf(true) }
    var fps by remember { mutableFloatStateOf(0f) }
    var frameMs by remember { mutableFloatStateOf(0f) }
    var activeTier by remember { mutableStateOf(AssetTier.RIGGED_PROTOTYPE_HUMANOID) }

    val directive = remember(runtimeState, anhmsState, manualZone) {
        SpatialSceneController.deriveDirective(runtimeState, anhmsState, manualZone)
    }

    val holder = remember {
        runCatching {
            Filament.init()
            Gltfio.init()
            FilamentSceneHolder(context)
        }.getOrElse { err ->
            onAutoFallbackTo2D("Filament init failed: ${err.message}")
            null
        }
    }

    if (holder == null) return

    activeTier = holder.activeTier

    DisposableEffect(lifecycleOwner, holder) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> holder.resume()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> holder.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder.destroy()
        }
    }

    var cameraZoom by remember { mutableFloatStateOf(1.0f) }
    var cameraYawRad by remember { mutableFloatStateOf(0.0f) }
    var cameraPitchRad by remember { mutableFloatStateOf(0.0f) }

    LaunchedEffect(activeAgentId, holder) {
        holder.setActiveAgent(activeAgentId)
    }

    SideEffect {
        holder.currentDirective = directive
        holder.reducedMotion = reducedMotion
        holder.environmentLighting = environmentLighting
        holder.bodyPreset = bodyPreset
        holder.atmosphere = atmosphere
        holder.moodLabel = moodLabel
        holder.speechEnvelope = speechEnvelope
        holder.cameraZoom = cameraZoom
        holder.cameraYawRad = cameraYawRad
        holder.cameraPitchRad = cameraPitchRad
        holder.onMetrics = { newFps, newFrameMs ->
            fps = newFps
            frameMs = newFrameMs
        }
        holder.onWatchdogFallback = onAutoFallbackTo2D
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(14.dp))
                .clipToBounds()
                .background(LavenderPalette.Stage)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        cameraZoom = CameraOrbitController.clampZoom(cameraZoom / zoom.coerceAtLeast(0.5f))
                        cameraYawRad = CameraOrbitController.clampYaw(cameraYawRad - pan.x * 0.0055f)
                        cameraPitchRad = CameraOrbitController.clampPitch(cameraPitchRad + pan.y * 0.0035f)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            cameraZoom = 1.0f
                            cameraYawRad = 0.0f
                            cameraPitchRad = 0.0f
                        }
                    )
                }
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        setZOrderOnTop(false)
                        setZOrderMediaOverlay(false)
                        holder.attachSurfaceView(this)
                    }
                },
                modifier = Modifier.fillMaxSize().clipToBounds(),
            )

            if (showHud) {
                TelemetryHudBadge(
                    fps = fps,
                    frameMs = frameMs,
                    tierTag = activeTier.tag,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                )
            }

            TextButton(
                onClick = { showHud = !showHud },
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Text(if (showHud) "Hide HUD" else "HUD", color = LavenderPalette.AadyaChampagne, fontSize = 10.sp)
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("+" to -0.12f, "−" to 0.12f).forEach { (symbol, delta) ->
                    ComposeSurface(
                        color = Color(0xFF141926).copy(alpha = 0.80f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { cameraZoom = CameraOrbitController.clampZoom(cameraZoom + delta) },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Text(symbol, color = LavenderPalette.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (directive.approvalBannerVisible) {
                ComposeSurface(
                    color = LavenderPalette.SentinelCrimson.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp),
                ) {
                    Text(
                        text = "MOTION PAUSED · R4/R5 APPROVAL REQUIRED ON POCO",
                        color = LavenderPalette.TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HabitatZone.entries.forEach { z ->
                FilterChip(
                    selected = directive.zone == z,
                    onClick = { manualZone = if (manualZone == z) null else z },
                    label = { Text(z.label, fontSize = 11.sp) },
                )
            }
        }
    }
}

@Composable
private fun TelemetryHudBadge(
    fps: Float,
    frameMs: Float,
    tierTag: String,
    modifier: Modifier = Modifier,
) {
    ComposeSurface(
        color = LavenderPalette.Surface.copy(alpha = 0.85f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
        modifier = modifier,
    ) {
        Text(
            text = "${"%.1f".format(fps)} FPS · ${"%.1f".format(frameMs)}ms · $tierTag",
            color = LavenderPalette.TextSecondary,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private class FilamentSceneHolder(private val context: Context) {
    // OpenGL ES 3.0+ for Redmi Note 7S (Adreno 512) driver stability
    private val engine: Engine = Engine.create(Engine.Backend.OPENGL)
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val keyLightEntity: Int = EntityManager.get().create()
    private val rimLightEntity: Int = EntityManager.get().create()
    private val indirectLight: IndirectLight
    private val materialProvider: MaterialProvider = UbershaderProvider(engine)
    private val assetLoader: AssetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
    private val resourceLoader: ResourceLoader = ResourceLoader(engine)
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val watchdog = FrameWatchdog()

    private var swapChain: SwapChain? = null
    private var characterAsset: FilamentAsset? = null
    private var stageAsset: FilamentAsset? = null
    private var particleAsset: FilamentAsset? = null
    private var particleMoteEntities: IntArray = IntArray(0)
    private var particlesAttached = false
    private val particles = ParticleTransitionController()
    private var currentHabitatProfile: HabitatProfile = HabitatProfiles.forAgent("AZ-001")
    private var lastZone: HabitatZone = HabitatZone.PRESENCE
    private var lastFrameMs: Float = 0f
    private var clipNames: List<String> = emptyList()
    private var baseScale: Float = 1.0f
    private var baseTranslateY: Float = 0.0f
    private var cachedRootTi: Int = 0
    private var morphTargetsCache: List<Triple<Int, IntArray, FloatArray>> = emptyList()
    private var running = false
    private var destroyed = false
    private var lastRenderNs = 0L
    private var lastMetricsReportNs = 0L
    private var animElapsedSec = 0f
    private var currentCamPose: CameraPose = CameraOrbitController.computeTargetPose(
        HabitatZone.PRESENCE, 1.0f, 0.0f, 0.0f
    )

    var activeTier: AssetTier = AssetTier.RIGGED_PROTOTYPE_HUMANOID
        private set
    var cameraZoom: Float = 1.0f
    var cameraYawRad: Float = 0.0f
    var cameraPitchRad: Float = 0.0f
    var reducedMotion: Boolean = false
    var environmentLighting: String = "NEUTRAL_WARM"
    var bodyPreset: String = "original"
    var atmosphere: String = "CLEAR"
    var moodLabel: String = "CALM"
    var speechEnvelope: Float = 0f
    var currentDirective: SceneDirective =
        SpatialSceneController.deriveDirective(MeshRuntimeState.REGISTERED, ANHMSCharacterState.IDLE)
    var onMetrics: ((Float, Float) -> Unit)? = null
    var onWatchdogFallback: ((String) -> Unit)? = null

    init {
        view.scene = scene
        view.camera = camera
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
        view.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
            enabled = true
            minScale = 0.75f
            maxScale = 1.0f
        }
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = floatArrayOf(0.012f, 0.016f, 0.028f, 1.0f) // Rich obsidian-indigo studio backdrop
        }

        // 3-Point Architectural Lighting Rig (4200K Neutral-Warm Key + Crisp Rim + Architectural IBL)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.93f, 0.86f)
            .intensity(92_000f)
            .direction(0.38f, -0.72f, -0.58f)
            .castShadows(false)
            .build(engine, keyLightEntity)
        scene.addEntity(keyLightEntity)

        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.72f, 0.86f, 1.0f)
            .intensity(52_000f)
            .direction(-0.48f, -0.28f, 0.82f)
            .castShadows(false)
            .build(engine, rimLightEntity)
        scene.addEntity(rimLightEntity)

        val irradianceBands = floatArrayOf(
            0.34f, 0.36f, 0.42f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.0f,
        )
        indirectLight = IndirectLight.Builder()
            .irradiance(3, irradianceBands)
            .intensity(38_000f)
            .build(engine)
        scene.indirectLight = indirectLight

        loadStageBackdrop()
        loadParticleMotes()
        loadCharacterAsset()
        lastZone = currentDirective.zone
        particles.onStageSummon(lastZone)
        setupUiHelper()
    }

    fun setActiveAgent(agentId: String) {
        if (destroyed) return
        val nextProfile = HabitatProfiles.forAgent(agentId)
        if (nextProfile.agentId == currentHabitatProfile.agentId && stageAsset != null) return
        currentHabitatProfile = nextProfile
        loadStageBackdrop()
        particles.onZoneShift(lastZone, currentDirective.zone)
    }

    private fun loadStageBackdrop() {
        runCatching {
            stageAsset?.let { prev ->
                scene.removeEntities(prev.entities)
                assetLoader.destroyAsset(prev)
                stageAsset = null
            }
            val bytes = buildArchitecturalResidenceGlb(currentHabitatProfile)
            val loaded = assetLoader.createAsset(ByteBuffer.wrap(bytes)) ?: return
            resourceLoader.loadResources(loaded)
            loaded.releaseSourceData()
            scene.addEntities(loaded.entities)
            stageAsset = loaded
        }
    }

    private fun buildArchitecturalResidenceGlb(profile: HabitatProfile): ByteArray {
        val posList = ArrayList<Float>()
        val normList = ArrayList<Float>()
        val idxList = ArrayList<Short>()
        val primitives = ArrayList<Triple<Int, Int, Int>>() // (firstIdx, count, materialIdx)

        fun addVertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float): Short {
            val idx = (posList.size / 3).toShort()
            posList.add(x); posList.add(y); posList.add(z)
            normList.add(nx); normList.add(ny); normList.add(nz)
            return idx
        }

        fun addQuad(a: Short, b: Short, c: Short, d: Short) {
            idxList.add(a); idxList.add(b); idxList.add(c)
            idxList.add(a); idxList.add(c); idxList.add(d)
        }

        fun addOctagonPrism(cx: Float, cz: Float, y0: Float, y1: Float, r: Float, matIdx: Int) {
            val startIdx = idxList.size
            val sides = 8
            val topCenter = addVertex(cx, y1, cz, 0f, 1f, 0f)
            val botCenter = addVertex(cx, y0, cz, 0f, -1f, 0f)
            val topRing = ShortArray(sides)
            val botRing = ShortArray(sides)
            for (i in 0 until sides) {
                val a = (i * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()
                val px = cx + kotlin.math.cos(a) * r
                val pz = cz + kotlin.math.sin(a) * r
                topRing[i] = addVertex(px, y1, pz, 0f, 1f, 0f)
                botRing[i] = addVertex(px, y0, pz, 0f, -1f, 0f)
            }
            for (i in 0 until sides) {
                val next = (i + 1) % sides
                idxList.add(topCenter); idxList.add(topRing[next]); idxList.add(topRing[i])
                idxList.add(botCenter); idxList.add(botRing[i]); idxList.add(botRing[next])

                val a = ((i + 0.5f) * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()
                val nx = kotlin.math.cos(a)
                val nz = kotlin.math.sin(a)
                val p0x = cx + kotlin.math.cos((i * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()) * r
                val p0z = cz + kotlin.math.sin((i * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()) * r
                val p1x = cx + kotlin.math.cos((next * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()) * r
                val p1z = cz + kotlin.math.sin((next * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()) * r
                val sb0 = addVertex(p0x, y0, p0z, nx, 0f, nz)
                val sb1 = addVertex(p1x, y0, p1z, nx, 0f, nz)
                val st1 = addVertex(p1x, y1, p1z, nx, 0f, nz)
                val st0 = addVertex(p0x, y1, p0z, nx, 0f, nz)
                addQuad(sb0, sb1, st1, st0)
            }
            primitives.add(Triple(startIdx, idxList.size - startIdx, matIdx))
        }

        fun addOctagonRing(cx: Float, cz: Float, y0: Float, y1: Float, innerR: Float, outerR: Float, matIdx: Int) {
            val startIdx = idxList.size
            val sides = 8
            for (i in 0 until sides) {
                val next = (i + 1) % sides
                val a0 = (i * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()
                val a1 = (next * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()
                val amid = ((i + 0.5f) * 2.0 * Math.PI / sides + Math.PI / 8.0).toFloat()
                val nx = kotlin.math.cos(amid)
                val nz = kotlin.math.sin(amid)

                val ox0 = cx + kotlin.math.cos(a0) * outerR; val oz0 = cz + kotlin.math.sin(a0) * outerR
                val ox1 = cx + kotlin.math.cos(a1) * outerR; val oz1 = cz + kotlin.math.sin(a1) * outerR
                val ix0 = cx + kotlin.math.cos(a0) * innerR; val iz0 = cz + kotlin.math.sin(a0) * innerR
                val ix1 = cx + kotlin.math.cos(a1) * innerR; val iz1 = cz + kotlin.math.sin(a1) * innerR

                // Top bevel strip
                addQuad(
                    addVertex(ix0, y1, iz0, 0f, 1f, 0f),
                    addVertex(ix1, y1, iz1, 0f, 1f, 0f),
                    addVertex(ox1, y1, oz1, 0f, 1f, 0f),
                    addVertex(ox0, y1, oz0, 0f, 1f, 0f),
                )
                // Outer perimeter face
                addQuad(
                    addVertex(ox0, y0, oz0, nx, 0f, nz),
                    addVertex(ox1, y0, oz1, nx, 0f, nz),
                    addVertex(ox1, y1, oz1, nx, 0f, nz),
                    addVertex(ox0, y1, oz0, nx, 0f, nz),
                )
            }
            primitives.add(Triple(startIdx, idxList.size - startIdx, matIdx))
        }

        fun addBox(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, matIdx: Int, tiltRad: Float = 0f) {
            val startIdx = idxList.size
            val cosT = kotlin.math.cos(tiltRad)
            val sinT = kotlin.math.sin(tiltRad)
            fun v(lx: Float, ly: Float, lz: Float, nx: Float, ny: Float, nz: Float): Short {
                val ry = ly * cosT - lz * sinT
                val rz = ly * sinT + lz * cosT
                val rny = ny * cosT - nz * sinT
                val rnz = ny * sinT + nz * cosT
                return addVertex(cx + lx, cy + ry, cz + rz, nx, rny, rnz)
            }
            // Front (+Z), Back (-Z), Left (-X), Right (+X), Top (+Y), Bottom (-Y)
            addQuad(v(-hx, -hy, hz, 0f, 0f, 1f), v(hx, -hy, hz, 0f, 0f, 1f), v(hx, hy, hz, 0f, 0f, 1f), v(-hx, hy, hz, 0f, 0f, 1f))
            addQuad(v(hx, -hy, -hz, 0f, 0f, -1f), v(-hx, -hy, -hz, 0f, 0f, -1f), v(-hx, hy, -hz, 0f, 0f, -1f), v(hx, hy, -hz, 0f, 0f, -1f))
            addQuad(v(-hx, -hy, -hz, -1f, 0f, 0f), v(-hx, -hy, hz, -1f, 0f, 0f), v(-hx, hy, hz, -1f, 0f, 0f), v(-hx, hy, -hz, -1f, 0f, 0f))
            addQuad(v(hx, -hy, hz, 1f, 0f, 0f), v(hx, -hy, -hz, 1f, 0f, 0f), v(hx, hy, -hz, 1f, 0f, 0f), v(hx, hy, hz, 1f, 0f, 0f))
            addQuad(v(-hx, hy, hz, 0f, 1f, 0f), v(hx, hy, hz, 0f, 1f, 0f), v(hx, hy, -hz, 0f, 1f, 0f), v(-hx, hy, -hz, 0f, 1f, 0f))
            addQuad(v(-hx, -hy, -hz, 0f, -1f, 0f), v(hx, -hy, -hz, 0f, -1f, 0f), v(hx, -hy, hz, 0f, -1f, 0f), v(-hx, -hy, hz, 0f, -1f, 0f))
            primitives.add(Triple(startIdx, idxList.size - startIdx, matIdx))
        }

        // 1. Wide studio floor deck + architectural back wall + stepped octagonal dais
        addOctagonPrism(0f, 0.0f, -0.025f, 0.0f, 3.80f, 0) // Architectural studio floor
        addOctagonRing(0f, 0.20f, -0.002f, 0.004f, 1.85f, 1.90f, 3) // Outer studio floor ring
        addBox(0f, 1.45f, -1.65f, 2.40f, 1.50f, 0.04f, 1) // Rear architectural slate wall
        addBox(0f, 2.75f, -1.58f, 2.20f, 0.02f, 0.03f, 2) // Warm architectural crown strip
        val outerTrimMat = if (profile.archetype == HabitatArchetype.SECURITY_CHAMBER) 5 else 3
        val innerTrimMat = if (profile.archetype == HabitatArchetype.MEMORY_ARCHIVE) 2 else 2
        addOctagonPrism(0f, 0.20f, 0.00f, 0.08f, 1.12f, 0) // Lower basalt step
        addOctagonRing(0f, 0.20f, 0.068f, 0.083f, 1.095f, 1.135f, outerTrimMat) // Outer perimeter trim ring
        addOctagonPrism(0f, 0.20f, 0.08f, 0.16f, 0.78f, 1) // Upper obsidian dais
        addOctagonRing(0f, 0.20f, 0.148f, 0.163f, 0.755f, 0.795f, innerTrimMat) // Inner perimeter trim ring

        // 2. Role-specific Work & Info habitat architecture (<500 tris total)
        when (profile.archetype) {
            HabitatArchetype.EVIDENCE_LAB -> {
                addBox(-1.12f, 0.22f, -0.30f, 0.48f, 0.22f, 0.30f, 1) // Stepped lower evidence plinth
                addBox(-1.12f, 0.56f, -0.30f, 0.42f, 0.14f, 0.24f, 0) // Central evidence table base
                addBox(-1.12f, 0.72f, -0.30f, 0.52f, 0.024f, 0.34f, 4) // Glass evidence analysis slab
                addBox(-1.12f, 0.74f, 0.03f, 0.50f, 0.010f, 0.014f, 3) // Analytical cyan table rim
                addBox(0.96f, 0.98f, -0.34f, 0.24f, 0.78f, 0.025f, 4) // Floating comparison slate A
                addBox(1.38f, 0.98f, -0.14f, 0.24f, 0.78f, 0.025f, 4) // Floating comparison slate B
                addBox(1.17f, 1.80f, -0.24f, 0.46f, 0.016f, 0.032f, 3) // Analytical cyan bridge
            }
            HabitatArchetype.MEMORY_ARCHIVE -> {
                addBox(-1.26f, 0.92f, -0.38f, 0.20f, 0.92f, 0.18f, 1) // Archive monolith column 1
                addBox(-1.26f, 1.86f, -0.38f, 0.21f, 0.018f, 0.19f, 2) // Warm amber-gold cap 1
                addBox(-0.84f, 0.74f, -0.22f, 0.18f, 0.74f, 0.16f, 0) // Archive monolith column 2
                addBox(-0.84f, 1.50f, -0.22f, 0.19f, 0.016f, 0.17f, 2) // Warm amber-gold cap 2
                addBox(1.02f, 0.88f, -0.30f, 0.22f, 0.88f, 0.028f, 4) // Provenance index slab
                addBox(1.34f, 0.76f, -0.12f, 0.22f, 0.76f, 0.028f, 4) // Retention index slab
                addBox(1.18f, 0.08f, -0.21f, 0.42f, 0.08f, 0.18f, 1) // Archive slab plinth
            }
            HabitatArchetype.ENGINEERING_WORKSHOP -> {
                addBox(-1.12f, 0.24f, -0.32f, 0.48f, 0.24f, 0.28f, 0) // Lower workbench tier
                addBox(-1.12f, 0.62f, -0.32f, 0.54f, 0.028f, 0.32f, 1) // Upper basalt workbench
                addBox(-1.38f, 1.06f, -0.46f, 0.18f, 0.40f, 0.14f, 0) // Build-pipeline rack
                addBox(-0.98f, 1.04f, -0.48f, 0.34f, 0.24f, 0.02f, 4, tiltRad = -0.10f) // Diff monitor
                addBox(1.12f, 0.96f, -0.25f, 0.34f, 0.80f, 0.025f, 4) // Diff inspection frame
                addBox(1.12f, 1.78f, -0.25f, 0.35f, 0.016f, 0.032f, 3) // Neutral-cyan CI header
                addBox(1.12f, 0.14f, -0.25f, 0.35f, 0.016f, 0.032f, 2) // Gold workshop trim
            }
            HabitatArchetype.SECURITY_CHAMBER -> {
                addBox(-1.10f, 0.38f, -0.30f, 0.36f, 0.38f, 0.24f, 1) // Dark-slate audit desk base
                addBox(-1.10f, 0.78f, -0.30f, 0.42f, 0.026f, 0.28f, 0) // Audit desk slab
                addBox(-1.10f, 0.80f, -0.02f, 0.40f, 0.012f, 0.016f, 5) // Crimson-amber warning trim
                addBox(1.12f, 0.98f, -0.25f, 0.34f, 0.88f, 0.028f, 4) // Read-only policy monolith
                addBox(1.12f, 1.88f, -0.25f, 0.35f, 0.020f, 0.036f, 5) // Crimson policy crown
                addBox(1.12f, 0.08f, -0.25f, 0.35f, 0.08f, 0.20f, 1) // Policy monolith plinth
            }
            HabitatArchetype.KNOWLEDGE_GRAPH -> {
                addBox(-1.28f, 0.62f, -0.34f, 0.14f, 0.14f, 0.14f, 4) // Graph node A
                addBox(-0.88f, 1.05f, -0.20f, 0.16f, 0.16f, 0.16f, 3) // Graph node B
                addBox(-1.08f, 0.84f, -0.27f, 0.28f, 0.014f, 0.014f, 2, tiltRad = 0.45f) // Graph link A-B
                addBox(1.04f, 0.86f, -0.26f, 0.28f, 0.72f, 0.024f, 4) // Topology matrix slate
                addBox(1.04f, 1.60f, -0.26f, 0.30f, 0.014f, 0.028f, 3) // Graph cyan header
            }
            HabitatArchetype.GEOSPATIAL_GLOBE -> {
                addBox(-1.12f, 0.30f, -0.32f, 0.34f, 0.30f, 0.24f, 1) // Geospatial pedestal
                addOctagonRing(-1.12f, -0.32f, 0.72f, 0.76f, 0.28f, 0.34f, 3) // Equatorial orbital ring
                addBox(-1.12f, 0.78f, -0.32f, 0.16f, 0.16f, 0.16f, 4) // Core globe prism
                addBox(1.14f, 0.94f, -0.24f, 0.30f, 0.80f, 0.024f, 4) // Coordinate telemetry panel
                addBox(1.14f, 1.76f, -0.24f, 0.31f, 0.016f, 0.030f, 3) // Cyan telemetry crown
            }
            HabitatArchetype.RESIDENCE -> {
                addBox(-1.12f, 0.34f, -0.32f, 0.30f, 0.34f, 0.22f, 0) // Basalt pedestal
                addBox(-1.12f, 0.70f, -0.32f, 0.42f, 0.025f, 0.28f, 4, tiltRad = 0.22f) // Glass/slate desk
                addBox(-1.12f, 0.72f, -0.05f, 0.41f, 0.008f, 0.012f, 3, tiltRad = 0.22f) // Muted-cyan console trim
                addBox(1.12f, 0.06f, -0.25f, 0.32f, 0.06f, 0.20f, 1) // Obsidian plinth
                addBox(1.12f, 0.96f, -0.25f, 0.30f, 0.84f, 0.025f, 4) // Translucent slate panel
                addBox(1.12f, 1.81f, -0.25f, 0.31f, 0.014f, 0.032f, 2) // Warm-gold crown trim
                addBox(1.12f, 0.12f, -0.25f, 0.31f, 0.014f, 0.032f, 3) // Muted-cyan base trim
            }
        }

        val posBytes = posList.size * 4
        val normBytes = normList.size * 4
        val idxBytes = idxList.size * 2
        val rawBin = ByteBuffer.allocate(posBytes + normBytes + idxBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        posList.forEach { rawBin.putFloat(it) }
        normList.forEach { rawBin.putFloat(it) }
        idxList.forEach { rawBin.putShort(it) }
        val binArray = rawBin.array()
        val binPad = (4 - (binArray.size % 4)) % 4
        val paddedBin = binArray + ByteArray(binPad)

        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in posList.indices step 3) {
            minX = minOf(minX, posList[i]); maxX = maxOf(maxX, posList[i])
            minY = minOf(minY, posList[i + 1]); maxY = maxOf(maxY, posList[i + 1])
            minZ = minOf(minZ, posList[i + 2]); maxZ = maxOf(maxZ, posList[i + 2])
        }

        val primJson = primitives.mapIndexed { pIdx, (_, _, matIdx) ->
            """{"attributes":{"POSITION":0,"NORMAL":1},"indices":${2 + pIdx},"material":$matIdx}"""
        }.joinToString(",")
        val idxAccessors = primitives.joinToString(",") { (start, count, _) ->
            """{"bufferView":2,"byteOffset":${start * 2},"componentType":5123,"count":$count,"type":"SCALAR"}"""
        }
        val vertCount = posList.size / 3
        val json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"ArchitecturalResidence","mesh":0}],"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[0.055,0.068,0.095,1.0],"metallicFactor":0.15,"roughnessFactor":0.78}},{"pbrMetallicRoughness":{"baseColorFactor":[0.028,0.035,0.052,1.0],"metallicFactor":0.25,"roughnessFactor":0.55}},{"pbrMetallicRoughness":{"baseColorFactor":[0.85,0.70,0.40,1.0],"metallicFactor":0.80,"roughnessFactor":0.30},"emissiveFactor":[0.32,0.25,0.12]},{"pbrMetallicRoughness":{"baseColorFactor":[0.18,0.42,0.50,1.0],"metallicFactor":0.50,"roughnessFactor":0.35},"emissiveFactor":[0.06,0.18,0.22]},{"pbrMetallicRoughness":{"baseColorFactor":[0.075,0.105,0.145,0.86],"metallicFactor":0.35,"roughnessFactor":0.22},"alphaMode":"BLEND"},{"pbrMetallicRoughness":{"baseColorFactor":[0.90,0.28,0.34,1.0],"metallicFactor":0.60,"roughnessFactor":0.32},"emissiveFactor":[0.35,0.08,0.10]}],"meshes":[{"primitives":[$primJson]}],"buffers":[{"byteLength":${binArray.size}}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":$posBytes,"target":34962},{"buffer":0,"byteOffset":$posBytes,"byteLength":$normBytes,"target":34962},{"buffer":0,"byteOffset":${posBytes + normBytes},"byteLength":$idxBytes,"target":34963}],"accessors":[{"bufferView":0,"componentType":5126,"count":$vertCount,"type":"VEC3","min":[$minX,$minY,$minZ],"max":[$maxX,$maxY,$maxZ]},{"bufferView":1,"componentType":5126,"count":$vertCount,"type":"VEC3"},$idxAccessors]}"""

        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonBytes.size % 4)) % 4
        val paddedJson = jsonBytes + ByteArray(jsonPad) { 0x20 }
        val totalLen = 12 + 8 + paddedJson.size + 8 + paddedBin.size
        val out = ByteBuffer.allocate(totalLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67)
        out.putInt(2)
        out.putInt(totalLen)
        out.putInt(paddedJson.size)
        out.putInt(0x4E4F534A)
        out.put(paddedJson)
        out.putInt(paddedBin.size)
        out.putInt(0x004E4942)
        out.put(paddedBin)
        return out.array()
    }

    private fun loadCharacterAsset() {
        val extDir = context.getExternalFilesDir("models")
        val preferredExt = extDir?.let { File(it, "aadya_mobile_test.glb") }
        val extGlb = if (preferredExt != null && preferredExt.exists()) {
            preferredExt
        } else {
            extDir?.listFiles()?.firstOrNull { it.extension.equals("glb", ignoreCase = true) }
        }

        val buffer: ByteBuffer = if (extGlb != null) {
            val check = AssetBudgetGuard.validateExternalGlb(extGlb)
            if (check.allowed) {
                activeTier = AssetTier.EXTERNAL_VERIFIED
                ByteBuffer.wrap(extGlb.readBytes())
            } else {
                Log.w("FilamentViewport", "External GLB rejected (${check.reason}); using bundled rigged humanoid")
                readBundledHumanoidOrPlaceholder()
            }
        } else {
            readBundledHumanoidOrPlaceholder()
        }

        val loaded = assetLoader.createAsset(buffer) ?: return
        resourceLoader.loadResources(loaded)
        loaded.releaseSourceData()
        scene.addEntities(loaded.entities)
        characterAsset = loaded

        val animator = loaded.instance.animator
        clipNames = (0 until animator.animationCount).map { idx ->
            animator.getAnimationName(idx) ?: "clip_$idx"
        }

        // Evaluate base idle bone matrices first
        if (animator.animationCount > 0) {
            val idleIdx = AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.IDLE, clipNames)
            if (idleIdx >= 0) {
                animator.applyAnimation(idleIdx, 0f)
                animator.updateBoneMatrices()
            }
        }

        // Normalize height to ~1.70m standing at y=0 on the Presence dais.
        // Note: Mixamo/Xbot glTFs have Armature scale=0.01 so static boundingBox can report ~0.018m
        // while animated bone matrices evaluate to ~1.80m; guard against 100x over-scaling.
        val box = loaded.boundingBox
        val halfY = box.halfExtent[1].coerceAtLeast(0.005f)
        val rawHeight = halfY * 2f
        if (animator.animationCount > 0 && rawHeight < 0.1f) {
            baseScale = 0.95f
            baseTranslateY = 0.0f
        } else {
            baseScale = (1.70f / rawHeight).coerceIn(0.005f, 3.0f)
            val minY = box.center[1] - halfY
            baseTranslateY = -minY * baseScale + if (activeTier == AssetTier.EXTERNAL_VERIFIED) 0.42f else 0.0f
        }

        val tm = engine.transformManager
        cachedRootTi = tm.getInstance(loaded.root)
        if (cachedRootTi == 0) {
            tm.create(loaded.root)
            cachedRootTi = tm.getInstance(loaded.root)
        }
        val rm = engine.renderableManager
        val cachedMorphs = ArrayList<Triple<Int, IntArray, FloatArray>>()
        for (ent in loaded.entities) {
            val names = loaded.getMorphTargetNames(ent)
            if (names.isEmpty()) continue
            val ri = rm.getInstance(ent)
            if (ri == 0) continue
            val roles = IntArray(names.size) { idx ->
                val n = names[idx].lowercase()
                when {
                    "jawopen" in n || "mouthopen" in n -> 1
                    "eyeblink" in n -> 2
                    "mouthsmile" in n -> 3
                    else -> 0
                }
            }
            cachedMorphs.add(Triple(ri, roles, FloatArray(names.size)))
        }
        morphTargetsCache = cachedMorphs

        Log.i("FilamentViewport", "Loaded ${activeTier.tag} (rawH=$rawHeight, scale=$baseScale) with ${clipNames.size} clips: $clipNames")
    }

    private fun readBundledHumanoidOrPlaceholder(): ByteBuffer {
        // 1. Default rigged skeletal baseline (Xbot.glb: 7 clips for full ANHMS state machine)
        val xbotBytes = runCatching { context.assets.open("models/Xbot.glb").use { it.readBytes() } }.getOrNull()
        if (xbotBytes != null) {
            activeTier = AssetTier.RIGGED_PROTOTYPE_HUMANOID
            return ByteBuffer.wrap(xbotBytes)
        }
        // 2. Optional custom adult AADYA asset slot (<=35k tris, non-WebP)
        val customBytes = runCatching { context.assets.open("models/aadya_humanoid.glb").use { it.readBytes() } }.getOrNull()
        if (customBytes != null) {
            val budget = AssetBudgetGuard.validateGlbBytes(customBytes, AssetBudgetGuard.MAX_CUSTOM_AADYA_TRIANGLES)
            if (budget.allowed) {
                activeTier = AssetTier.EXTERNAL_VERIFIED
                return ByteBuffer.wrap(customBytes)
            }
        }
        // 3. Minimal geometric placeholder
        val bytes = context.assets.open("models/aadya_residence_prototype.glb").use { it.readBytes() }
        activeTier = AssetTier.PROTOTYPE_PLACEHOLDER
        return ByteBuffer.wrap(bytes)
    }

    private fun loadParticleMotes() {
        runCatching {
            val glb = buildParticleMoteGlb(particles.moteCount)
            val loaded = assetLoader.createAsset(ByteBuffer.wrap(glb)) ?: return
            resourceLoader.loadResources(loaded)
            loaded.releaseSourceData()
            particleAsset = loaded
            particleMoteEntities = (0 until particles.moteCount).mapNotNull { idx ->
                loaded.getFirstEntityByName("Mote_$idx").takeIf { it != 0 }
            }.toIntArray()
        }
    }

    private fun buildParticleMoteGlb(count: Int): ByteArray {
        // Minimal valid glTF 2.0 binary: 1 tetrahedron mesh (4 tris), 1 emissive PRISM champagne material, N node motes
        val positions = floatArrayOf(
            0f, 1f, 0f,
            -0.866f, -0.5f, 0.5f,
            0.866f, -0.5f, 0.5f,
            0f, -0.5f, -1.0f,
        )
        val indices = shortArrayOf(
            0, 1, 2,
            0, 2, 3,
            0, 3, 1,
            1, 3, 2,
        )
        val binBuf = ByteBuffer.allocate(positions.size * 4 + indices.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        positions.forEach { binBuf.putFloat(it) }
        indices.forEach { binBuf.putShort(it) }
        val rawBin = binBuf.array()
        val binPad = (4 - (rawBin.size % 4)) % 4
        val paddedBin = rawBin + ByteArray(binPad)

        val nodesJson = (0 until count).joinToString(",") { i ->
            """{"name":"Mote_$i","mesh":0,"translation":[0,-10,0],"scale":[0,0,0]}"""
        }
        val sceneNodes = (0 until count).joinToString(",") { it.toString() }
        val json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[$sceneNodes]}],"nodes":[$nodesJson],"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[0.92,0.82,0.58,1.0],"metallicFactor":0.1,"roughnessFactor":0.3},"emissiveFactor":[0.90,0.78,0.52]}],"meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],"buffers":[{"byteLength":${rawBin.size}}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":48,"target":34962},{"buffer":0,"byteOffset":48,"byteLength":24,"target":34963}],"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3","min":[-0.866,-0.5,-1.0],"max":[0.866,1.0,0.5]},{"bufferView":1,"componentType":5123,"count":12,"type":"SCALAR"}]}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonBytes.size % 4)) % 4
        val paddedJson = jsonBytes + ByteArray(jsonPad) { 0x20 }

        val totalLen = 12 + 8 + paddedJson.size + 8 + paddedBin.size
        val out = ByteBuffer.allocate(totalLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67) // glTF
        out.putInt(2)
        out.putInt(totalLen)
        out.putInt(paddedJson.size)
        out.putInt(0x4E4F534A) // JSON
        out.put(paddedJson)
        out.putInt(paddedBin.size)
        out.putInt(0x004E4942) // BIN
        out.put(paddedBin)
        return out.array()
    }

    private fun setupUiHelper() {
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let {
                    engine.destroySwapChain(it)
                    swapChain = null
                }
            }

            override fun onResized(width: Int, height: Int) {
                view.viewport = Viewport(0, 0, width, height)
                val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
                camera.setProjection(45.0, aspect, 0.1, 50.0, Camera.Fov.VERTICAL)
            }
        }
    }

    fun attachSurfaceView(surfaceView: SurfaceView) {
        uiHelper.attachTo(surfaceView)
        resume()
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || destroyed) return
            Choreographer.getInstance().postFrameCallback(this)

            if (lastRenderNs != 0L && (frameTimeNanos - lastRenderNs) < TARGET_FRAME_INTERVAL_NS) {
                return
            }
            val startNs = System.nanoTime()
            val dtSec = if (lastRenderNs == 0L) 0.033f else ((frameTimeNanos - lastRenderNs) / 1_000_000_000f)
            lastRenderNs = frameTimeNanos

            val sc = swapChain ?: return
            applyDirective(dtSec)
            if (renderer.beginFrame(sc, frameTimeNanos)) {
                renderer.render(view)
                renderer.endFrame()
            }

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000f
            lastFrameMs = elapsedMs
            if (frameTimeNanos - lastMetricsReportNs >= 500_000_000L) {
                lastMetricsReportNs = frameTimeNanos
                val instantFps = if (dtSec > 0f) (1f / dtSec).coerceAtMost(60f) else 30f
                onMetrics?.invoke(instantFps, elapsedMs)
            }

            if (watchdog.recordFrame(elapsedMs, System.currentTimeMillis())) {
                particles.onDegraded()
                updateParticleMotes(dtSec, disabledByContext = true)
                pause()
                onWatchdogFallback?.invoke("Auto-fallback to 2D: frame time >50ms for 5s")
            }
        }
    }

    private fun applyDirective(dtSec: Float) {
        val d = currentDirective
        if (d.zone != lastZone) {
            particles.onZoneShift(lastZone, d.zone)
            lastZone = d.zone
        }
        updateParticleMotes(dtSec, disabledByContext = reducedMotion || d.isPaused || d.isDimmed || lastFrameMs > 50f)

        val targetPose = CameraOrbitController.computeTargetPose(
            zone = d.zone,
            zoom = cameraZoom,
            yawOffsetRad = cameraYawRad,
            pitchOffsetRad = cameraPitchRad,
        )
        currentCamPose = CameraOrbitController.lerpPose(
            currentCamPose,
            targetPose,
            dtSec,
            speed = if (reducedMotion) 60f else 7.5f,
        )
        camera.lookAt(
            currentCamPose.eyeX.toDouble(),
            currentCamPose.eyeY.toDouble(),
            currentCamPose.eyeZ.toDouble(),
            currentCamPose.targetX.toDouble(),
            currentCamPose.targetY.toDouble(),
            currentCamPose.targetZ.toDouble(),
            0.0, 1.0, 0.0,
        )
        val li = engine.lightManager.getInstance(keyLightEntity)
        if (li != 0) {
            val useProfileLight = !d.isDimmed && !d.approvalBannerVisible
            val keyRgb = if (useProfileLight) {
                when (environmentLighting) {
                    "DAYLIGHT_CRISP" -> floatArrayOf(0.92f, 0.97f, 1.0f)
                    "AMBER_LOW" -> floatArrayOf(1.0f, 0.78f, 0.52f)
                    "COOL_SLATE" -> floatArrayOf(0.80f, 0.94f, 0.92f)
                    "STARLIGHT_DEEP" -> floatArrayOf(0.76f, 0.80f, 1.0f)
                    "NATURE_SOFT" -> floatArrayOf(0.84f, 0.98f, 0.86f)
                    "WARM_STUDIO" -> floatArrayOf(1.0f, 0.86f, 0.90f)
                    else -> currentHabitatProfile.keyColorRgb
                }
            } else d.accentRgb
            val keyInt = if (useProfileLight) {
                when (environmentLighting) {
                    "DAYLIGHT_CRISP" -> 96_000f
                    "AMBER_LOW" -> 62_000f
                    "COOL_SLATE" -> 76_000f
                    else -> currentHabitatProfile.keyIntensity
                }
            } else d.lightIntensity
            engine.lightManager.setIntensity(li, keyInt)
            engine.lightManager.setColor(li, keyRgb[0], keyRgb[1], keyRgb[2])
        }
        val ri = engine.lightManager.getInstance(rimLightEntity)
        if (ri != 0) {
            val moodRim = when (moodLabel.uppercase()) {
                "ROMANTIC", "AFFECTIONATE" -> floatArrayOf(0.95f, 0.56f, 0.72f)
                "ENERGIZED", "PLAYFUL" -> floatArrayOf(0.96f, 0.80f, 0.44f)
                "QUIET" -> floatArrayOf(0.42f, 0.52f, 0.68f)
                else -> currentHabitatProfile.rimColorRgb
            }
            engine.lightManager.setIntensity(ri, currentHabitatProfile.rimIntensity)
            engine.lightManager.setColor(ri, moodRim[0], moodRim[1], moodRim[2])
        }
        renderer.clearOptions = renderer.clearOptions.apply {
            clear = true
            clearColor = when (atmosphere.uppercase()) {
                "RAIN" -> floatArrayOf(0.008f, 0.015f, 0.032f, 1.0f)
                "AURORA" -> floatArrayOf(0.008f, 0.024f, 0.026f, 1.0f)
                "STARFIELD" -> floatArrayOf(0.005f, 0.007f, 0.020f, 1.0f)
                "MIST" -> floatArrayOf(0.020f, 0.024f, 0.034f, 1.0f)
                else -> floatArrayOf(0.012f, 0.016f, 0.028f, 1.0f)
            }
        }

        val charAsset = characterAsset ?: return
        val tm = engine.transformManager
        val rootTi = cachedRootTi
        val animator = charAsset.instance.animator

        if (!d.isPaused && !reducedMotion) {
            animElapsedSec += dtSec * d.animationSpeed
        }

        val motion = AnhmProceduralMotion.sample(d.anhmsState, animElapsedSec, d.isPaused || reducedMotion)
        val voicePulse = if (d.anhmsState == ANHMSCharacterState.SPEAKING && !reducedMotion) speechEnvelope * 0.014f else 0f
        val cosY = kotlin.math.cos(motion.yawRad)
        val sinY = kotlin.math.sin(motion.yawRad)

        val (bx, by, bz) = when (bodyPreset) {
            "petite" -> Triple(0.94f, 0.94f, 0.94f)
            "athletic" -> Triple(1.03f, 1.01f, 1.00f)
            "curvy" -> Triple(1.06f, 1.00f, 1.06f)
            else -> Triple(1.00f, 1.00f, 1.00f)
        }
        val sx = baseScale * bx
        val sy = baseScale * by
        val sz = baseScale * bz

        if (animator.animationCount > 0) {
            val idleIdx = AnimationClipResolver.resolveClipIndex(ANHMSCharacterState.IDLE, clipNames)
            val targetIdx = AnimationClipResolver.resolveClipIndex(d.anhmsState, clipNames)
            // Always apply full-body idle base first so partial/additive clips never snap to T-pose
            if (idleIdx >= 0) {
                val idleDur = animator.getAnimationDuration(idleIdx).coerceAtLeast(0.1f)
                animator.applyAnimation(idleIdx, animElapsedSec % idleDur)
            }
            if (targetIdx >= 0 && targetIdx != idleIdx) {
                val targetDur = animator.getAnimationDuration(targetIdx).coerceAtLeast(0.1f)
                animator.applyAnimation(targetIdx, animElapsedSec % targetDur)
            }
            animator.updateBoneMatrices()
            applyMorphBlendshapes(charAsset, d.anhmsState)
            if (rootTi != 0) {
                tm.setTransform(
                    rootTi,
                    floatArrayOf(
                        sx * cosY, 0f, -sz * sinY, 0f,
                        0f, sy, 0f, 0f,
                        sx * sinY, 0f, sz * cosY, 0f,
                        0f, baseTranslateY + 0.16f + motion.bobY * 0.5f + voicePulse, 0.2f, 1f,
                    ),
                )
            }
        } else if (rootTi != 0) {
            // Static mesh fallback: ANHMS state-driven procedural breathing + subtle gaze/posture
            tm.setTransform(
                rootTi,
                floatArrayOf(
                    sx * cosY, 0f, -sz * sinY, 0f,
                    0f, sy, 0f, 0f,
                    sx * sinY, 0f, sz * cosY, 0f,
                    0f, baseTranslateY + 0.16f + motion.bobY, 0.2f, 1f,
                ),
            )
        }
    }

    private fun applyMorphBlendshapes(asset: FilamentAsset, state: ANHMSCharacterState) {
        if (morphTargetsCache.isEmpty()) return
        val rm = engine.renderableManager
        val blinkPhase = animElapsedSec % 4.2f
        val blinkWeight = if (!reducedMotion && blinkPhase > 4.05f) 1.0f else 0.0f
        val jawWeight = if (state == ANHMSCharacterState.SPEAKING && !reducedMotion) speechEnvelope.coerceIn(0f, 0.85f) else 0f
        val smileWeight = when (moodLabel.uppercase()) {
            "WARM", "AFFECTIONATE", "ROMANTIC", "PLAYFUL", "ENERGIZED" -> 0.45f
            else -> 0.15f
        }
        for ((ri, roles, weights) in morphTargetsCache) {
            for (i in roles.indices) {
                weights[i] = when (roles[i]) {
                    1 -> jawWeight
                    2 -> blinkWeight
                    3 -> smileWeight
                    else -> 0f
                }
            }
            rm.setMorphWeights(ri, weights, 0)
        }
    }

    private fun updateParticleMotes(dtSec: Float, disabledByContext: Boolean) {
        val asset = particleAsset ?: return
        val transitionActive = particles.step(dtSec, disabledByContext)
        val atm = atmosphere.uppercase()
        val atmosphereActive = !disabledByContext && atm != "CLEAR" && atm in setOf("RAIN", "AURORA", "STARFIELD", "MIST")
        if (!transitionActive && !atmosphereActive) {
            if (particlesAttached) {
                scene.removeEntities(asset.entities)
                particlesAttached = false
            }
            return
        }
        if (!particlesAttached) {
            scene.addEntities(asset.entities)
            particlesAttached = true
        }
        val tm = engine.transformManager
        for (i in particleMoteEntities.indices) {
            val ent = particleMoteEntities[i]
            val ti = tm.getInstance(ent)
            if (ti == 0) continue
            val p = if (transitionActive) {
                particles.sampleMote(i)
            } else {
                particles.sampleAtmosphereMote(i, atm, animElapsedSec)
            }
            val sx = p.scale
            val sy = if (!transitionActive && atm == "RAIN") p.scale * 3.4f else p.scale
            tm.setTransform(
                ti,
                floatArrayOf(
                    sx, 0f, 0f, 0f,
                    0f, sy, 0f, 0f,
                    0f, 0f, sx, 0f,
                    p.x, p.y, p.z, 1f,
                ),
            )
        }
    }

    fun resume() {
        if (running || destroyed) return
        running = true
        lastRenderNs = 0L
        watchdog.reset()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        pause()
        uiHelper.detach()
        engine.flushAndWait()
        characterAsset?.let {
            scene.removeEntities(it.entities)
            assetLoader.destroyAsset(it)
            characterAsset = null
        }
        stageAsset?.let {
            scene.removeEntities(it.entities)
            assetLoader.destroyAsset(it)
            stageAsset = null
        }
        particleAsset?.let {
            if (particlesAttached) {
                scene.removeEntities(it.entities)
                particlesAttached = false
            }
            assetLoader.destroyAsset(it)
            particleAsset = null
            particleMoteEntities = IntArray(0)
        }
        particles.onHide()
        swapChain?.let {
            engine.destroySwapChain(it)
            swapChain = null
        }
        resourceLoader.destroy()
        assetLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
        engine.destroyIndirectLight(indirectLight)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        engine.destroyEntity(cameraEntity)
        engine.destroyEntity(keyLightEntity)
        engine.destroyEntity(rimLightEntity)
        engine.destroy()
    }
}
