package com.local.v380lite.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.v380lite.data.CameraConfig
import com.local.v380lite.ui.components.CameraFormDialog
import com.local.v380lite.ui.components.LanScanDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraListScreen(
    cameras: List<CameraConfig>,
    onOpenCamera: (CameraConfig) -> Unit,
    onSaveCamera: (CameraConfig) -> Unit,
    onDeleteCamera: (String) -> Unit
) {
    var showFormDialog by remember { mutableStateOf(false) }
    var editingCamera by remember { mutableStateOf<CameraConfig?>(null) }
    var showLanScanner by remember { mutableStateOf(false) }
    var prefilledIp by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("V380LiteCam") },
                actions = {
                    IconButton(onClick = { showLanScanner = true }) {
                        Icon(Icons.Default.Radar, contentDescription = "Scan LAN")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingCamera = null
                    prefilledIp = null
                    showFormDialog = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Camera")
            }
        }
    ) { padding ->
        if (cameras.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    Text(
                        text = "No cameras configured",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Tap + to add a camera manually or use the radar icon to scan your LAN.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(cameras, key = { it.id }) { camera ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenCamera(camera) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = camera.name,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "${camera.ipAddress}:${camera.rtspPort} (ONVIF ${camera.onvifPort})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AssistChip(
                                        onClick = { onOpenCamera(camera) },
                                        label = { Text(camera.cameraType.displayName) }
                                    )
                                    AssistChip(
                                        onClick = { onOpenCamera(camera) },
                                        label = { Text(camera.preferredTransport.displayName) }
                                    )
                                }
                            }

                            Row {
                                IconButton(
                                    onClick = {
                                        editingCamera = camera
                                        prefilledIp = null
                                        showFormDialog = true
                                    }
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit")
                                }
                                IconButton(onClick = { onDeleteCamera(camera.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFormDialog) {
        CameraFormDialog(
            initialCamera = editingCamera,
            prefilledIp = prefilledIp,
            onOpenScanner = { showLanScanner = true },
            onDismiss = { showFormDialog = false },
            onSave = { saved ->
                onSaveCamera(saved)
                showFormDialog = false
            }
        )
    }

    if (showLanScanner) {
        LanScanDialog(
            onSelectIp = { ip ->
                prefilledIp = ip
                showLanScanner = false
                if (!showFormDialog) {
                    editingCamera = null
                    showFormDialog = true
                }
            },
            onDismiss = { showLanScanner = false }
        )
    }
}