package com.lavender.client.media

import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.ui.PlayerView
import com.lavender.client.mesh.SpectraChannel
import com.lavender.client.ui.LavenderPalette

object SpectraPlaybackPolicy {
    const val MAX_BUFFER_BYTES: Int = 4 * 1024 * 1024

    fun shouldPause3dViewport(isMediaPanelActive: Boolean, isVideoPlaying: Boolean): Boolean =
        isMediaPanelActive && isVideoPlaying
}

@OptIn(UnstableApi::class)
@Composable
fun SpectraMediaPanel(
    channels: List<SpectraChannel>,
    onSearchChannels: (String) -> Unit,
    onPlayingStateChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var query by remember { mutableStateOf("") }
    var activeChannel by remember { mutableStateOf<SpectraChannel?>(null) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, 64 * 1024))
            .setBufferDurationsMs(2_500, 10_000, 1_000, 2_000)
            .setTargetBufferBytes(SpectraPlaybackPolicy.MAX_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        onPlayingStateChanged(isPlaying)
                    }
                })
            }
    }

    fun stopAndDetachPlayer() {
        playerViewRef?.player = null
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        onPlayingStateChanged(false)
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
                onPlayingStateChanged(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stopAndDetachPlayer()
            playerViewRef = null
            exoPlayer.release()
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "SPECTRA (AZ-060) — IPTV & Media3 (3D paused during playback)",
            color = LavenderPalette.AadyaChampagne,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
        )

        if (activeChannel != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        playerViewRef = this
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                    playerViewRef = view
                },
                onRelease = { view ->
                    view.player = null
                    if (playerViewRef === view) {
                        playerViewRef = null
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Now: ${activeChannel!!.name}", color = LavenderPalette.VerifiedEmerald, fontSize = 12.sp)
                Button(
                    onClick = {
                        stopAndDetachPlayer()
                        activeChannel = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LavenderPalette.SentinelCrimson),
                ) {
                    Text("Stop", color = LavenderPalette.TextPrimary, fontSize = 11.sp)
                }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                onSearchChannels(it)
            },
            placeholder = { Text("Search IPTV channels (<50ms)…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(channels, key = { "${it.name}:${it.url}" }) { ch ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = LavenderPalette.Surface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            activeChannel = ch
                            exoPlayer.setMediaItem(MediaItem.fromUri(ch.url))
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = true
                        },
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(ch.name, color = LavenderPalette.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(ch.url, color = LavenderPalette.TextSecondary, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
