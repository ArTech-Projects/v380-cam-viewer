package com.local.v380lite.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.local.v380lite.data.PtzPreset

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PtzControlPanel(
    isLocked: Boolean,
    onToggleLock: (Boolean) -> Unit,
    presets: List<PtzPreset>,
    onMoveStart: (x: Float, y: Float) -> Unit,
    onMoveStop: () -> Unit,
    onAddPreset: (String) -> Unit,
    onGotoPreset: (PtzPreset) -> Unit,
    onRenamePreset: (PtzPreset, String) -> Unit,
    onDeletePreset: (PtzPreset) -> Unit,
    compactMode: Boolean = false
) {
    var showAddPresetDialog by remember { mutableStateOf(false) }
    var editingPreset by remember { mutableStateOf<PtzPreset?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (compactMode) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compactMode) 8.dp else 12.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = if (compactMode) 6.dp else 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = if (isLocked) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                    Column {
                        Text(
                            text = if (isLocked) "PTZ Locked" else "PTZ Unlocked",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (isLocked) {
                                "Unlock to move & edit presets"
                            } else {
                                "Hold arrows to pan/tilt"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = !isLocked,
                    onCheckedChange = { unlocked -> onToggleLock(!unlocked) }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "PTZ Presets",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { showAddPresetDialog = true },
                    enabled = !isLocked,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Preset", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (presets.isEmpty()) {
                Text(
                    text = "No presets saved yet. Unlock PTZ and tap + Add Preset.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(presets, key = { "${it.token}_${it.name}" }) { preset ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .combinedClickable(
                                    onClick = { onGotoPreset(preset) },
                                    onLongClick = { editingPreset = preset }
                                )
                        ) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isLocked) 0.4f else 1f),
            contentAlignment = Alignment.Center
        ) {
            val buttonSize = if (compactMode) 46.dp else 54.dp
            val horizontalGap = if (compactMode) 28.dp else 36.dp
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HoldMoveButton(
                    icon = Icons.Default.KeyboardArrowUp,
                    contentDescription = "Tilt Up",
                    enabled = !isLocked,
                    sizeDp = buttonSize,
                    onPressStart = { onMoveStart(0f, 0.5f) },
                    onPressEnd = onMoveStop
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(horizontalGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HoldMoveButton(
                        icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Pan Left",
                        enabled = !isLocked,
                        sizeDp = buttonSize,
                        onPressStart = { onMoveStart(-0.5f, 0f) },
                        onPressEnd = onMoveStop
                    )
                    HoldMoveButton(
                        icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Pan Right",
                        enabled = !isLocked,
                        sizeDp = buttonSize,
                        onPressStart = { onMoveStart(0.5f, 0f) },
                        onPressEnd = onMoveStop
                    )
                }
                HoldMoveButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Tilt Down",
                    enabled = !isLocked,
                    sizeDp = buttonSize,
                    onPressStart = { onMoveStart(0f, -0.5f) },
                    onPressEnd = onMoveStop
                )
            }
        }
    }

    if (showAddPresetDialog) {
        var label by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddPresetDialog = false },
            title = { Text("Save PTZ Preset") },
            text = {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Preset Label") },
                    placeholder = { Text("Front Gate") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = label.isNotBlank(),
                    onClick = {
                        onAddPreset(label.trim())
                        showAddPresetDialog = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddPresetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    editingPreset?.let { preset ->
        var updatedLabel by remember(preset) { mutableStateOf(preset.name) }
        AlertDialog(
            onDismissRequest = { editingPreset = null },
            title = { Text("Edit Preset") },
            text = {
                OutlinedTextField(
                    value = updatedLabel,
                    onValueChange = { updatedLabel = it },
                    label = { Text("Preset Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = updatedLabel.isNotBlank(),
                    onClick = {
                        onRenamePreset(preset, updatedLabel.trim())
                        editingPreset = null
                    }
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            onDeletePreset(preset)
                            editingPreset = null
                        }
                    ) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { editingPreset = null }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun HoldMoveButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    sizeDp: Dp,
    onPressStart: () -> Unit,
    onPressEnd: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        onPressStart()
                        try {
                            tryAwaitRelease()
                        } finally {
                            onPressEnd()
                        }
                    }
                )
            }
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp)
        )
    }
}
