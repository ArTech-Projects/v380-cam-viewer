package com.local.v380lite.ui.screens

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.OpenInFull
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.local.v380lite.data.CameraConfig
import com.local.v380lite.data.CameraType
import com.local.v380lite.data.DualLensCropMode
import com.local.v380lite.data.PtzPreset
import com.local.v380lite.data.TransportProtocol
import com.local.v380lite.network.OnvifClient
import com.local.v380lite.network.RtspRecorder
import com.local.v380lite.ui.components.PtzControlPanel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer as VlcMediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LivePlayerScreen(
    camera: CameraConfig,
    cameras: List<CameraConfig> = listOf(camera),
    onSelectCamera: (CameraConfig) -> Unit = {},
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

    BackHandler(enabled = true) {
        if (recorder.isRecording) {
            recorder.stopRecording()
        }
        onBack()
    }

    val allCameras = remember(cameras, camera) {
        if (cameras.any { it.id == camera.id }) cameras else listOf(camera) + cameras
    }

    var gridViewEnabled by remember { mutableStateOf(false) }
    var focusedGridCamera by remember(camera.id) { mutableStateOf(camera) }

    LaunchedEffect(camera.id) {
        focusedGridCamera = camera
    }

    val targetCamera = if (gridViewEnabled) focusedGridCamera else camera

    val useWanEndpoint = remember(context, targetCamera.wanHost) {
        targetCamera.wanHost.isNotBlank() && !isConnectedToLocalWiFi(context)
    }

    var activeLens by remember(targetCamera.id) { mutableIntStateOf(1) }
    var cropMode by remember(targetCamera.id) { mutableStateOf(DualLensCropMode.FULL) }
    var highQuality by remember(targetCamera.id) { mutableStateOf(false) }
    var expandedView by remember { mutableStateOf(false) }
    var transport by remember(targetCamera.id) { mutableStateOf(targetCamera.preferredTransport) }
    var reconnectNonce by remember { mutableIntStateOf(0) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffsetX by remember { mutableFloatStateOf(0f) }
    var panOffsetY by remember { mutableFloatStateOf(0f) }

    var isPtzLocked by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var vlcLayoutRef by remember { mutableStateOf<VLCVideoLayout?>(null) }

    val activeHost = remember(targetCamera, useWanEndpoint) {
        targetCamera.effectiveHost(preferWan = useWanEndpoint)
    }

    val rtspUrl = remember(targetCamera, activeLens, highQuality, useWanEndpoint) {
        targetCamera.buildRtspUrl(
            lensIndex = activeLens,
            highQuality = highQuality,
            preferWan = useWanEndpoint
        )
    }

    val libVlc = remember(context) {
        LibVLC(
            context,
            arrayListOf(
                "--network-caching=300",
                "--rtsp-frame-buffer-size=500000"
            )
        )
    }
    val vlcPlayer = remember(libVlc) {
        VlcMediaPlayer(libVlc)
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    DisposableEffect(vlcPlayer, libVlc) {
        val listener = VlcMediaPlayer.EventListener { event ->
            mainHandler.post {
                when (event.type) {
                    VlcMediaPlayer.Event.Opening -> {
                        isBuffering = true
                    }
                    VlcMediaPlayer.Event.Buffering -> {
                        if (event.buffering >= 100f || vlcPlayer.isPlaying) {
                            isBuffering = false
                        }
                    }
                    VlcMediaPlayer.Event.Playing,
                    VlcMediaPlayer.Event.Vout,
                    VlcMediaPlayer.Event.TimeChanged,
                    VlcMediaPlayer.Event.PositionChanged -> {
                        isBuffering = false
                        errorText = null
                    }
                    VlcMediaPlayer.Event.EncounteredError -> {
                        isBuffering = false
                        errorText = "Unable to open RTSP stream"
                    }
                }
            }
        }
        vlcPlayer.setEventListener(listener)
        onDispose {
            recorder.stopRecording()
            vlcPlayer.stop()
            vlcPlayer.detachViews()
            vlcPlayer.setEventListener(null)
            vlcPlayer.release()
            libVlc.release()
        }
    }

    LaunchedEffect(rtspUrl, transport, reconnectNonce, vlcLayoutRef, gridViewEnabled) {
        val layout = vlcLayoutRef ?: return@LaunchedEffect
        isBuffering = true
        errorText = null
        zoomScale = 1f
        panOffsetX = 0f
        panOffsetY = 0f

        vlcPlayer.detachViews()
        vlcPlayer.attachViews(layout, null, false, false)
        val media = Media(libVlc, Uri.parse(rtspUrl))
        if (transport == TransportProtocol.TCP) {
            media.addOption(":rtsp-tcp")
        }
        vlcPlayer.media = media
        media.release()
        vlcPlayer.play()

        delay(2500L)
        if (vlcPlayer.isPlaying) {
            isBuffering = false
        }
    }

    val cropScaleY = when (cropMode) {
        DualLensCropMode.FULL -> 1f
        DualLensCropMode.TOP, DualLensCropMode.BOTTOM -> 2f
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(targetCamera.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (gridViewEnabled) {
                                "Grid (${allCameras.size.coerceAtMost(4)} cams) • ${transport.displayName}"
                            } else {
                                "$activeHost • ${transport.displayName}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (recorder.isRecording) recorder.stopRecording()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { gridViewEnabled = !gridViewEnabled }) {
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = if (gridViewEnabled) "Single View" else "Grid View",
                            tint = if (gridViewEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    IconButton(onClick = { expandedView = !expandedView }) {
                        Icon(
                            imageVector = if (expandedView) {
                                Icons.Default.CloseFullscreen
                            } else {
                                Icons.Default.OpenInFull
                            },
                            contentDescription = if (expandedView) "Compact View" else "Expand View"
                        )
                    }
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
            verticalArrangement = Arrangement.spacedBy(if (expandedView) 8.dp else 12.dp)
        ) {
            if (allCameras.size > 1) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(allCameras, key = { it.id }) { cam ->
                        val isSelected = cam.id == targetCamera.id
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (recorder.isRecording) {
                                    recorder.stopRecording()
                                    isRecording = false
                                }
                                focusedGridCamera = cam
                                if (!gridViewEnabled) {
                                    onSelectCamera(cam)
                                } else {
                                    reconnectNonce++
                                }
                            },
                            label = { Text(cam.name) }
                        )
                    }
                }
            }

            if (gridViewEnabled) {
                val gridCameras = allCameras.take(4)
                CameraGridSection(
                    gridCameras = gridCameras,
                    activeCameraId = targetCamera.id,
                    activePlayer = vlcPlayer,
                    activeLibVlc = libVlc,
                    activeLayoutRef = vlcLayoutRef,
                    onActiveLayoutCreated = { vlcLayoutRef = it },
                    isBuffering = isBuffering,
                    errorText = errorText,
                    onSelectGridCamera = { picked ->
                        if (picked.id != targetCamera.id) {
                            if (recorder.isRecording) {
                                recorder.stopRecording()
                                isRecording = false
                            }
                            focusedGridCamera = picked
                            onSelectCamera(picked)
                            reconnectNonce++
                        }
                    }
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (expandedView) {
                                Modifier.height(340.dp)
                            } else {
                                Modifier.aspectRatio(4f / 3f)
                            }
                        )
                        .background(Color.Black)
                        .clipToBounds()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    zoomScale = 1f
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                }
                            )
                        }
                        .pointerInput(cropMode) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (zoomScale * zoom).coerceIn(1f, 5f)
                                zoomScale = nextScale
                                if (nextScale <= 1.01f) {
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                } else {
                                    val maxX = (size.width * (nextScale - 1f)) / 2f
                                    val maxY = (size.height * (nextScale - 1f)) / 2f
                                    panOffsetX = (panOffsetX + pan.x).coerceIn(-maxX, maxX)
                                    panOffsetY = (panOffsetY + pan.y).coerceIn(-maxY, maxY)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VLCVideoLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                vlcLayoutRef = this
                            }
                        },
                        update = { view ->
                            vlcLayoutRef = view
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale * cropScaleY
                                translationX = panOffsetX
                                translationY = panOffsetY
                            }
                    )

                    if (isBuffering) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }

                    if (zoomScale > 1.05f) {
                        OutlinedButton(
                            onClick = {
                                zoomScale = 1f
                                panOffsetX = 0f
                                panOffsetY = 0f
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        ) {
                            Text("${"%.1f".format(zoomScale)}x • Reset")
                        }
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
            }

            Text(
                text = "URL: $rtspUrl",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (targetCamera.cameraType == CameraType.DUAL_LENS) {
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

            if (targetCamera.cameraType == CameraType.DUAL_LENS) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "View Split:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    DualLensCropMode.entries.forEach { mode ->
                        FilterChip(
                            selected = cropMode == mode,
                            onClick = { cropMode = mode },
                            label = { Text(mode.displayName) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        captureSnapshot(context, vlcLayoutRef, targetCamera.name)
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
                            val safeName = targetCamera.name.replace(Regex("[^a-zA-Z0-9_-]"), "_")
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
                                            "No video frames recorded"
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

            PtzControlPanel(
                isLocked = isPtzLocked,
                onToggleLock = { locked -> isPtzLocked = locked },
                presets = targetCamera.presets,
                compactMode = expandedView,
                onMoveStart = { x, y ->
                    scope.launch {
                        onvifClient.continuousMove(targetCamera, x, y, preferWan = useWanEndpoint).onFailure {
                            Toast.makeText(context, "PTZ move failed: ${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onMoveStop = {
                    scope.launch {
                        onvifClient.stop(targetCamera, preferWan = useWanEndpoint)
                    }
                },
                onAddPreset = { label ->
                    scope.launch {
                        onvifClient.setPreset(targetCamera, label, preferWan = useWanEndpoint)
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
                        onvifClient.gotoPreset(targetCamera, preset.token, preferWan = useWanEndpoint)
                            .onSuccess {
                                Toast.makeText(context, "Sent preset: ${preset.name}", Toast.LENGTH_SHORT).show()
                            }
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
                        onvifClient.removePreset(targetCamera, preset.token, preferWan = useWanEndpoint)
                        onDeletePreset(preset.token)
                    }
                }
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CameraGridSection(
    gridCameras: List<CameraConfig>,
    activeCameraId: String,
    activePlayer: VlcMediaPlayer,
    activeLibVlc: LibVLC,
    activeLayoutRef: VLCVideoLayout?,
    onActiveLayoutCreated: (VLCVideoLayout) -> Unit,
    isBuffering: Boolean,
    errorText: String?,
    onSelectGridCamera: (CameraConfig) -> Unit
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val rows = if (gridCameras.size <= 2) {
            listOf(gridCameras)
        } else {
            gridCameras.chunked(2)
        }

        rows.forEach { rowCams ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (gridCameras.size <= 2) 220.dp else 185.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowCams.forEach { cam ->
                    val isActive = cam.id == activeCameraId
                    val preferWan = cam.wanHost.isNotBlank() && !isConnectedToLocalWiFi(context)
                    val camUrl = remember(cam, preferWan) {
                        cam.buildRtspUrl(lensIndex = 1, highQuality = false, preferWan = preferWan)
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.Black,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable { onSelectGridCamera(cam) }
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (isActive) {
                                AndroidView(
                                    factory = { ctx ->
                                        VLCVideoLayout(ctx).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            onActiveLayoutCreated(this)
                                        }
                                    },
                                    update = { view ->
                                        if (activeLayoutRef !== view) {
                                            onActiveLayoutCreated(view)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (isBuffering) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .align(Alignment.Center),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                errorText?.let { err ->
                                    Text(
                                        text = err,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                            .padding(6.dp)
                                    )
                                }
                            } else {
                                var tileBuffering by remember(camUrl) { mutableStateOf(true) }
                                var tileError by remember(camUrl) { mutableStateOf(false) }
                                var tileLayout by remember(camUrl) { mutableStateOf<VLCVideoLayout?>(null) }
                                val tilePlayer = remember(activeLibVlc, camUrl) {
                                    VlcMediaPlayer(activeLibVlc)
                                }

                                DisposableEffect(tilePlayer, camUrl) {
                                    val listener = VlcMediaPlayer.EventListener { event ->
                                        mainHandler.post {
                                            when (event.type) {
                                                VlcMediaPlayer.Event.Playing,
                                                VlcMediaPlayer.Event.Vout,
                                                VlcMediaPlayer.Event.TimeChanged -> {
                                                    tileBuffering = false
                                                    tileError = false
                                                }
                                                VlcMediaPlayer.Event.EncounteredError -> {
                                                    tileBuffering = false
                                                    tileError = true
                                                }
                                            }
                                        }
                                    }
                                    tilePlayer.setEventListener(listener)
                                    onDispose {
                                        tilePlayer.stop()
                                        tilePlayer.detachViews()
                                        tilePlayer.setEventListener(null)
                                        tilePlayer.release()
                                    }
                                }

                                LaunchedEffect(tileLayout, camUrl, cam.preferredTransport) {
                                    val vOut = tileLayout ?: return@LaunchedEffect
                                    tileBuffering = true
                                    tileError = false
                                    tilePlayer.detachViews()
                                    tilePlayer.attachViews(vOut, null, false, false)
                                    val media = Media(activeLibVlc, Uri.parse(camUrl))
                                    if (cam.preferredTransport == TransportProtocol.TCP) {
                                        media.addOption(":rtsp-tcp")
                                    }
                                    tilePlayer.media = media
                                    media.release()
                                    tilePlayer.play()
                                }

                                AndroidView(
                                    factory = { ctx ->
                                        VLCVideoLayout(ctx).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            tileLayout = this
                                        }
                                    },
                                    update = { view -> tileLayout = view },
                                    modifier = Modifier.fillMaxSize()
                                )

                                if (tileBuffering) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .align(Alignment.Center),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (tileError) {
                                    Text(
                                        text = "No signal",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                            .padding(6.dp)
                                    )
                                }
                            }

                            Surface(
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                } else {
                                    Color.Black.copy(alpha = 0.65f)
                                },
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(6.dp)
                            ) {
                                Text(
                                    text = if (isActive) "${cam.name} (PTZ/Rec)" else cam.name,
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
                if (rowCams.size == 1 && gridCameras.size > 2) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

private fun isConnectedToLocalWiFi(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return true
    val activeNetwork = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
    return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}

private fun captureSnapshot(
    context: Context,
    vlcLayout: VLCVideoLayout?,
    cameraName: String
) {
    val surfaceView = findFirstSurfaceView(vlcLayout)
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

private fun findFirstSurfaceView(view: View?): SurfaceView? {
    if (view == null) return null
    if (view is SurfaceView) return view
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            val found = findFirstSurfaceView(view.getChildAt(i))
            if (found != null) return found
        }
    }
    return null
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
