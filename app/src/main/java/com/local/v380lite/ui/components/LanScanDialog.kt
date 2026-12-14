package com.local.v380lite.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.v380lite.data.DiscoveredDevice
import com.local.v380lite.network.LanScanEvent
import com.local.v380lite.network.LanScanner

@Composable
fun LanScanDialog(
    onSelectIp: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var subnetPrefix by remember { mutableStateOf(LanScanner.detectLocalSubnetPrefix()) }
    var scanTrigger by remember { mutableIntStateOf(0) }
    var isScanning by remember { mutableStateOf(true) }
    var progressScanned by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(254) }
    val discovered = remember { mutableStateListOf<DiscoveredDevice>() }

    LaunchedEffect(scanTrigger) {
        isScanning = true
        discovered.clear()
        progressScanned = 0
        LanScanner.scanSubnet(subnetPrefix).collect { event ->
            when (event) {
                is LanScanEvent.Progress -> {
                    progressScanned = event.scanned
                    progressTotal = event.total
                }
                is LanScanEvent.Found -> {
                    discovered.add(event.device)
                }
                is LanScanEvent.Completed -> {
                    isScanning = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("LAN Camera Scanner") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = subnetPrefix,
                        onValueChange = { subnetPrefix = it },
                        label = { Text("Subnet (e.g. 192.168.1)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { scanTrigger++ },
                        enabled = !isScanning
                    ) {
                        Text("Rescan")
                    }
                }

                LinearProgressIndicator(
                    progress = {
                        if (progressTotal > 0) progressScanned.toFloat() / progressTotal.toFloat() else 0f
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (isScanning) {
                        "Scanning $subnetPrefix.1–254 ($progressScanned/$progressTotal)..."
                    } else {
                        "Scan complete. Found ${discovered.size} device(s)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(discovered, key = { it.ipAddress }) { device ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectIp(device.ipAddress) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = device.ipAddress,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (device.hasRtsp554) {
                                        AssistChip(onClick = { onSelectIp(device.ipAddress) }, label = { Text("554") })
                                    }
                                    if (device.hasOnvif8899) {
                                        AssistChip(onClick = { onSelectIp(device.ipAddress) }, label = { Text("8899") })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}