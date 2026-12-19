package com.local.v380lite

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.local.v380lite.data.CameraRepository
import com.local.v380lite.data.RecordedClip
import com.local.v380lite.ui.screens.CameraListScreen
import com.local.v380lite.ui.screens.LivePlayerScreen
import com.local.v380lite.ui.screens.RecordingsScreen
import com.local.v380lite.ui.theme.V380LiteCamTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repository = CameraRepository(applicationContext)

        setContent {
            V380LiteCamTheme {
                val cameras by repository.cameras.collectAsState()
                var selectedCameraId by remember { mutableStateOf<String?>(null) }
                var selectedTab by remember { mutableIntStateOf(0) }
                var clips by remember { mutableStateOf<List<RecordedClip>>(repository.listRecordings()) }

                val activeCamera = cameras.firstOrNull { it.id == selectedCameraId }

                if (activeCamera != null) {
                    LivePlayerScreen(
                        camera = activeCamera,
                        cameras = cameras,
                        onSelectCamera = { picked -> selectedCameraId = picked.id },
                        recordingsDir = repository.getRecordingsDir(),
                        onBack = {
                            selectedCameraId = null
                            clips = repository.listRecordings()
                        },
                        onTransportChange = { protocol ->
                            repository.updateTransport(activeCamera.id, protocol)
                        },
                        onAddPreset = { preset ->
                            repository.addPreset(activeCamera.id, preset)
                        },
                        onRenamePreset = { token, newName ->
                            repository.renamePreset(activeCamera.id, token, newName)
                        },
                        onDeletePreset = { token ->
                            repository.deletePreset(activeCamera.id, token)
                        }
                    )
                } else {
                    Scaffold(
                        bottomBar = {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Default.Videocam, contentDescription = "Cameras") },
                                    label = { Text("Cameras") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = {
                                        selectedTab = 1
                                        clips = repository.listRecordings()
                                    },
                                    icon = { Icon(Icons.Default.VideoLibrary, contentDescription = "Recordings") },
                                    label = { Text("Recordings") }
                                )
                            }
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            when (selectedTab) {
                                0 -> CameraListScreen(
                                    cameras = cameras,
                                    onOpenCamera = { camera -> selectedCameraId = camera.id },
                                    onSaveCamera = { camera -> repository.upsertCamera(camera) },
                                    onDeleteCamera = { id -> repository.deleteCamera(id) }
                                )
                                1 -> RecordingsScreen(
                                    clips = clips,
                                    onRefresh = { clips = repository.listRecordings() },
                                    onDeleteClip = { clip ->
                                        repository.deleteRecording(clip.filePath)
                                        clips = repository.listRecordings()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
