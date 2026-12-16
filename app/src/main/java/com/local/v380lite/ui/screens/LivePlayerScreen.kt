package com.local.v380lite.ui.screens

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import com.local.v380lite.data.CameraConfig
import com.local.v380lite.data.CameraType
import com.local.v380lite.data.PtzPreset
import com.local.v380lite.data.TransportProtocol
import com.local.v380lite.network.OnvifClient
import com.local.v380lite.network.RtspRecorder
import com.local.v380lite.ui.components.PtzControlPanel
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(
    camera: CameraConfig,
    recordingsDir: File,
    onBack: () -> Unit,
    onTransportChange: (TransportProtocol) -> Unit,
    onAddPreset: (PtzPreset) -> Unit,
    onRenamePreset: (String, String) -> Unit,
    onDeletePreset: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onvifClient = remember { OnvifClient() }
    val recorder = remember { RtspRecorder() }

    var activeLens by remember { mutableIntStateOf(1) }
    var highQuality by remember { mutableStateOf(false) }
    var transport by remember(camera.id) { mutableStateOf(camera.preferredTransport) }
    var reconnectNonce by remember { mutableIntStateOf(0) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // Accidental-Touch Protection: locked by default
    var isPtzLocked by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    val rtspUrl = remember(camera, activeLens, highQuality) {
        camera.buildRtspUrl(lensIndex = activeLens, highQuality = highQuality)
    }

val exoPlayer = remember(context) {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                1000,
                5000,
                500,
                1000
            )
            .build()
        ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    errorText = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorText = error.localizedMessage ?: "RTSP playback error"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            recorder.stopRecording()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

LaunchedEffect(rtspUrl, transport, reconnectNonce) {
        isBuffering = true
        errorText = null
        val mediaSource = RtspMediaSource.Factory()
            .setForceUseRtpTcp(transport == TransportProtocol.TCP)
            .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
            .setTimeoutMs(10000L)
            .createMediaSource(MediaItem.fromUri(rtspUrl))
        exoPlayer.setMediaSource(mediaSource)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(camera.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${camera.ipAddress} • ${transport.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { reconnectNonce++ }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reconnect")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Video Viewport (Zero swipe/drag gestures attached)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            player = exoPlayer
                            playerViewRef = this
                        }
                    },
                    update = { view ->
                        view.player = exoPlayer
                        playerViewRef = view
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (isBuffering) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }

                errorText?.let { err ->
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            Text(
                text = "URL: $rtspUrl",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            // Transport, Quality & Dual-Lens Switcher Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (camera.cameraType == CameraType.DUAL_LENS) {
                    SingleChoiceSegmentedButtonRow {
                        SegmentedButton(
                            selected = activeLens == 1,
                            onClick = { activeLens = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text("Lens 1")
                        }
                        SegmentedButton(
                            selected = activeLens == 2,
                            onClick = { activeLens = 2 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text("Lens 2")
                        }
                    }
                } else {
                    Text(
                        text = if (highQuality) "Main Stream (HD)" else "Sub Stream (Fast)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = highQuality,
                        onClick = { highQuality = !highQuality },
                        label = { Text(if (highQuality) "HD" else "SD") }
                    )
                    FilterChip(
                        selected = transport == TransportProtocol.TCP,
                        onClick = {
                            val next = if (transport == TransportProtocol.TCP) {
                                TransportProtocol.UDP
                            } else {
                                TransportProtocol.TCP
                            }
                            transport = next
                            onTransportChange(next)
                        },
                        label = { Text(transport.displayName) }
                    )
                }
            }

            // Snapshot & Record Action Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        captureSnapshot(context, playerViewRef, camera.name)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Snapshot")
                }

                Button(
                    onClick = {
                        if (isRecording) {
                            recorder.stopRecording()
                            isRecording = false
                        } else {
                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                            val safeName = camera.name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                            val outFile = File(recordingsDir, "${safeName}_$stamp.mp4")
                            isRecording = true
                            recorder.startRecording(
                                scope = scope,
                                rtspUrl = rtspUrl,
                                outputFile = outFile,
                                onError = { msg ->
                                    scope.launch {
                                        isRecording = false
                                        Toast.makeText(context, "Record error: $msg", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onStopped = { saved ->
                                    scope.launch {
                                        isRecording = false
                                        val message = if (saved != null) {
                                            "Saved clip: ${saved.name}"
                                        } else {
                                            "Recording stopped"
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    },
                    colors = if (isRecording) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRecording) "Stop" else "Record")
                }
            }

            // ONVIF PTZ Controls & Presets Bar
            PtzControlPanel(
                isLocked = isPtzLocked,
                onToggleLock = { locked -> isPtzLocked = locked },
                presets = camera.presets,
                onMoveStart = { x, y ->
                    scope.launch {
                        onvifClient.continuousMove(camera, x, y).onFailure {
                            Toast.makeText(context, "PTZ move failed: ${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onMoveStop = {
                    scope.launch {
                        onvifClient.stop(camera)
                    }
                },
                onAddPreset = { label ->
                    scope.launch {
                        onvifClient.setPreset(camera, label)
                            .onSuccess { token ->
                                onAddPreset(PtzPreset(token = token, name = label))
                                Toast.makeText(context, "Saved preset: $label", Toast.LENGTH_SHORT).show()
                            }
                            .onFailure {
                                Toast.makeText(context, "SetPreset failed: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                    }
                },
                onGotoPreset = { preset ->
                    scope.launch {
                        onvifClient.gotoPreset(camera, preset.token)
                            .onFailure {
                                Toast.makeText(context, "GotoPreset failed: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                    }
                },
                onRenamePreset = { preset, newLabel ->
                    onRenamePreset(preset.token, newLabel)
                },
                onDeletePreset = { preset ->
                    scope.launch {
                        onvifClient.removePreset(camera, preset.token)
                        onDeletePreset(preset.token)
                    }
                }
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun captureSnapshot(
    context: Context,
    playerView: PlayerView?,
    cameraName: String
) {
    val surfaceView = playerView?.videoSurfaceView as? SurfaceView
    if (surfaceView == null || surfaceView.width <= 0 || surfaceView.height <= 0) {
        Toast.makeText(context, "Video frame not ready", Toast.LENGTH_SHORT).show()
        return
    }

    val bitmap = Bitmap.createBitmap(surfaceView.width, surfaceView.height, Bitmap.Config.ARGB_8888)
    PixelCopy.request(
        surfaceView,
        bitmap,
        { copyResult ->
            if (copyResult == PixelCopy.SUCCESS) {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val safeName = cameraName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                val fileName = "${safeName}_$stamp.jpg"
                val saved = saveBitmapToGalleryOrApp(context, bitmap, fileName)
                Toast.makeText(
                    context,
                    if (saved) "Snapshot saved: $fileName" else "Failed to save snapshot",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(context, "Snapshot capture failed ($copyResult)", Toast.LENGTH_SHORT).show()
            }
        },
        Handler(Looper.getMainLooper())
    )
}

private fun saveBitmapToGalleryOrApp(context: Context, bitmap: Bitmap, fileName: String): Boolean {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/V380LiteCam")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            true
        } else {
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                "V380LiteCam"
            )
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            true
        }
    } catch (_: Exception) {
        false
    }
}
