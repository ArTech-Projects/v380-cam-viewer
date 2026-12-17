package com.local.v380lite.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.local.v380lite.data.CameraConfig
import com.local.v380lite.data.CameraType
import java.util.UUID

@Composable
fun CameraFormDialog(
    initialCamera: CameraConfig?,
    prefilledIp: String? = null,
    onOpenScanner: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (CameraConfig) -> Unit
) {
    var name by remember(initialCamera) { mutableStateOf(initialCamera?.name ?: "") }
    var ipAddress by remember(initialCamera, prefilledIp) {
        mutableStateOf(prefilledIp ?: initialCamera?.ipAddress ?: "")
    }
    var wanHost by remember(initialCamera) {
        mutableStateOf(initialCamera?.wanHost ?: "")
    }
    var wanRtspPort by remember(initialCamera) {
        mutableStateOf(initialCamera?.wanRtspPort?.toString() ?: "")
    }
    var wanOnvifPort by remember(initialCamera) {
        mutableStateOf(initialCamera?.wanOnvifPort?.toString() ?: "")
    }
    var rtspPort by remember(initialCamera) {
        mutableStateOf((initialCamera?.rtspPort ?: 554).toString())
    }
    var onvifPort by remember(initialCamera) {
        mutableStateOf((initialCamera?.onvifPort ?: 8899).toString())
    }
    var username by remember(initialCamera) {
        mutableStateOf(initialCamera?.username ?: "admin")
    }
    var password by remember(initialCamera) {
        mutableStateOf(initialCamera?.password ?: "")
    }
    var cameraType by remember(initialCamera) {
        mutableStateOf(initialCamera?.cameraType ?: CameraType.SINGLE_LENS)
    }
    var customRtspPath by remember(initialCamera) {
        mutableStateOf(initialCamera?.customRtspPath ?: "")
    }
    var customLens2RtspPath by remember(initialCamera) {
        mutableStateOf(initialCamera?.customLens2RtspPath ?: "")
    }

    val isValid = name.isNotBlank() && ipAddress.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialCamera == null) "Add Camera" else "Edit Camera")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Camera Name") },
                    placeholder = { Text("Front Porch") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ipAddress,
                        onValueChange = { ipAddress = it },
                        label = { Text("LAN IP Address") },
                        placeholder = { Text("192.168.254.100") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onOpenScanner,
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        Icon(Icons.Default.Radar, contentDescription = "Scan LAN")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = rtspPort,
                        onValueChange = { rtspPort = it.filter(Char::isDigit) },
                        label = { Text("RTSP Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = onvifPort,
                        onValueChange = { onvifPort = it.filter(Char::isDigit) },
                        label = { Text("ONVIF Port") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "WAN / Remote Access (Optional)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = wanHost,
                    onValueChange = { wanHost = it },
                    label = { Text("Public IP or DDNS (Optional)") },
                    placeholder = { Text("mycam.ddns.net") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = wanRtspPort,
                        onValueChange = { wanRtspPort = it.filter(Char::isDigit) },
                        label = { Text("WAN RTSP Port") },
                        placeholder = { Text("554") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = wanOnvifPort,
                        onValueChange = { wanOnvifPort = it.filter(Char::isDigit) },
                        label = { Text("WAN ONVIF Port") },
                        placeholder = { Text("8899") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = "Camera Type",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CameraType.entries.forEach { type ->
                        FilterChip(
                            selected = cameraType == type,
                            onClick = { cameraType = type },
                            label = { Text(type.displayName) }
                        )
                    }
                }

                OutlinedTextField(
                    value = customRtspPath,
                    onValueChange = { customRtspPath = it },
                    label = { Text("Custom RTSP Path (Optional)") },
                    placeholder = { Text("live/ch00_1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (cameraType == CameraType.DUAL_LENS) {
                    OutlinedTextField(
                        value = customLens2RtspPath,
                        onValueChange = { customLens2RtspPath = it },
                        label = { Text("Custom Lens 2 Path (Optional)") },
                        placeholder = { Text("live/ch01_1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    val saved = CameraConfig(
                        id = initialCamera?.id ?: UUID.randomUUID().toString(),
                        name = name.trim(),
                        ipAddress = ipAddress.trim(),
                        wanHost = wanHost.trim(),
                        wanRtspPort = wanRtspPort.toIntOrNull(),
                        wanOnvifPort = wanOnvifPort.toIntOrNull(),
                        rtspPort = rtspPort.toIntOrNull() ?: 554,
                        onvifPort = onvifPort.toIntOrNull() ?: 8899,
                        username = username.trim(),
                        password = password,
                        cameraType = cameraType,
                        customRtspPath = customRtspPath.trim(),
                        customLens2RtspPath = customLens2RtspPath.trim(),
                        preferredTransport = initialCamera?.preferredTransport
                            ?: com.local.v380lite.data.TransportProtocol.TCP,
                        presets = initialCamera?.presets ?: emptyList()
                    )
                    onSave(saved)
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
