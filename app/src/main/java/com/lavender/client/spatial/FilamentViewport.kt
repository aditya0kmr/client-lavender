package com.lavender.client.spatial

import android.content.Context
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    onAutoFallbackTo2D: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var manualZone by remember { mutableStateOf<HabitatZone?>(null) }
    var showHud by remember { mutableStateOf(true) }
    var fps by remember { mutableFloatStateOf(0f) }
    var frameMs by remember { mutableFloatStateOf(0f) }
    var activeTier by remember { mutableStateOf(AssetTier.PROTOTYPE_PLACEHOLDER) }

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

    // Pause/resume Choreographer cleanly on lifecycle transitions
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

    // Update directive whenever MESH state or manual zone changes
    holder.currentDirective = directive
    holder.onMetrics = { newFps, newFrameMs ->
        fps = newFps
        frameMs = newFrameMs
    }
    holder.onWatchdogFallback = onAutoFallbackTo2D

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(230.dp)
                .background(LavenderPalette.Stage, RoundedCornerShape(14.dp))
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).also { sv ->
                        holder.attachSurfaceView(sv)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Top-left toggleable HUD chip (FPS + ms + asset tier)
            if (showHud) {
                ComposeSurface(
                    color = LavenderPalette.Surface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, LavenderPalette.BorderMuted),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    Text(
                        text = "${"%.1f".format(fps)} FPS · ${"%.1f".format(frameMs)}ms · ${activeTier.tag}",
                        color = LavenderPalette.TextSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            TextButton(
                onClick = { showHud = !showHud },
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Text(if (showHud) "Hide HUD" else "HUD", color = LavenderPalette.AadyaChampagne, fontSize = 10.sp)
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

private class FilamentSceneHolder(private val context: Context) {
    // Default to OPENGL ES 3.0+ for Adreno 512 stability
    private val engine: Engine = Engine.create(Engine.Backend.OPENGL)
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val lightEntity: Int = EntityManager.get().create()
    private val materialProvider: MaterialProvider = UbershaderProvider(engine)
    private val assetLoader: AssetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
    private val resourceLoader: ResourceLoader = ResourceLoader(engine)
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val watchdog = FrameWatchdog()

    private var swapChain: SwapChain? = null
    private var asset: FilamentAsset? = null
    private var avatarEntity: Int = 0
    private var running = false
    private var destroyed = false
    private var lastRenderNs = 0L
    private var phase = 0f

    var activeTier: AssetTier = AssetTier.PROTOTYPE_PLACEHOLDER
        private set
    var currentDirective: SceneDirective =
        SpatialSceneController.deriveDirective(MeshRuntimeState.REGISTERED, ANHMSCharacterState.IDLE)
    var onMetrics: ((Float, Float) -> Unit)? = null
    var onWatchdogFallback: ((String) -> Unit)? = null

    init {
        view.scene = scene
        view.camera = camera
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            clearColor = floatArrayOf(0.035f, 0.043f, 0.063f, 1.0f) // #090B10
        }
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1.0f, 0.97f, 0.90f)
            .intensity(75_000f)
            .direction(0.25f, -0.85f, -0.45f)
            .castShadows(false)
            .build(engine, lightEntity)
        scene.addEntity(lightEntity)

        loadAssetWithBudgetGuard()
        setupUiHelper()
    }

    private fun loadAssetWithBudgetGuard() {
        val extDir = context.getExternalFilesDir("models")
        val extGlb = extDir?.listFiles()?.firstOrNull { it.extension.equals("glb", ignoreCase = true) }
        val buffer: ByteBuffer = if (extGlb != null) {
            val check = AssetBudgetGuard.validateExternalGlb(extGlb)
            if (check.allowed) {
                activeTier = AssetTier.EXTERNAL_VERIFIED
                ByteBuffer.wrap(extGlb.readBytes())
            } else {
                activeTier = AssetTier.PROTOTYPE_PLACEHOLDER
                readBundledPrototype()
            }
        } else {
            activeTier = AssetTier.PROTOTYPE_PLACEHOLDER
            readBundledPrototype()
        }

        val loaded = assetLoader.createAsset(buffer)
        if (loaded != null) {
            resourceLoader.loadResources(loaded)
            loaded.releaseSourceData()
            scene.addEntities(loaded.entities)
            avatarEntity = loaded.getFirstEntityByName("AADYA_Avatar")
            asset = loaded
        }
    }

    private fun readBundledPrototype(): ByteBuffer {
        val bytes = context.assets.open("models/aadya_residence_prototype.glb").use { it.readBytes() }
        return ByteBuffer.wrap(bytes)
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
            val instantFps = if (dtSec > 0f) (1f / dtSec).coerceAtMost(60f) else 30f
            onMetrics?.invoke(instantFps, elapsedMs)

            if (watchdog.recordFrame(elapsedMs, System.currentTimeMillis())) {
                pause()
                onWatchdogFallback?.invoke("Auto-fallback to 2D: frame time >50ms for 5s")
            }
        }
    }

    private fun applyDirective(dtSec: Float) {
        val d = currentDirective
        camera.lookAt(
            d.zone.eye[0].toDouble(), d.zone.eye[1].toDouble(), d.zone.eye[2].toDouble(),
            d.zone.target[0].toDouble(), d.zone.target[1].toDouble(), d.zone.target[2].toDouble(),
            0.0, 1.0, 0.0,
        )
        val li = engine.lightManager.getInstance(lightEntity)
        if (li != 0) {
            engine.lightManager.setIntensity(li, d.lightIntensity)
            engine.lightManager.setColor(li, d.accentRgb[0], d.accentRgb[1], d.accentRgb[2])
        }
        if (!d.isPaused && avatarEntity != 0 && d.motionAmplitude > 0f) {
            phase += dtSec * 2.2f
            val tm = engine.transformManager
            val ti = tm.getInstance(avatarEntity)
            if (ti != 0) {
                val bobY = 0.885f + sin(phase) * d.motionAmplitude
                tm.setTransform(
                    ti,
                    floatArrayOf(
                        1f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f,
                        0f, 0f, 1f, 0f,
                        0f, bobY, 0.2f, 1f,
                    ),
                )
            }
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
        asset?.let {
            scene.removeEntities(it.entities)
            assetLoader.destroyAsset(it)
            asset = null
        }
        swapChain?.let {
            engine.destroySwapChain(it)
            swapChain = null
        }
        resourceLoader.destroy()
        assetLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        engine.destroyEntity(cameraEntity)
        engine.destroyEntity(lightEntity)
        engine.destroy()
    }
}
