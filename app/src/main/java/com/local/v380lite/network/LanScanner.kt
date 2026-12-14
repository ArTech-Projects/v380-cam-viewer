package com.local.v380lite.network

import com.local.v380lite.data.DiscoveredDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

sealed class LanScanEvent {
    data class Progress(val scanned: Int, val total: Int, val subnetPrefix: String) : LanScanEvent()
    data class Found(val device: DiscoveredDevice) : LanScanEvent()
    data class Completed(val totalFound: Int) : LanScanEvent()
}

object LanScanner {

    fun detectLocalSubnetPrefix(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidateIps = mutableListOf<String>()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidateIps.add(addr.hostAddress ?: continue)
                    }
                }
            }
            val preferred = candidateIps.firstOrNull { it.startsWith("192.168.") }
                ?: candidateIps.firstOrNull()
            if (preferred != null) {
                preferred.substringBeforeLast(".")
            } else {
                "192.168.1"
            }
        } catch (_: Exception) {
            "192.168.1"
        }
    }

    fun scanSubnet(
        subnetPrefix: String = detectLocalSubnetPrefix(),
        timeoutMs: Int = 350
    ): Flow<LanScanEvent> = channelFlow {
        val totalHosts = 254
        val scannedCounter = AtomicInteger(0)
        val foundCounter = AtomicInteger(0)
        val semaphore = Semaphore(48)

        send(LanScanEvent.Progress(0, totalHosts, subnetPrefix))

        coroutineScope {
            val jobs = (1..totalHosts).map { host ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val ip = "$subnetPrefix.$host"
                        val has554 = isPortOpen(ip, 554, timeoutMs)
                        val has8899 = isPortOpen(ip, 8899, timeoutMs)
                        if (has554 || has8899) {
                            foundCounter.incrementAndGet()
                            send(
                                LanScanEvent.Found(
                                    DiscoveredDevice(
                                        ipAddress = ip,
                                        hasRtsp554 = has554,
                                        hasOnvif8899 = has8899
                                    )
                                )
                            )
                        }
                        val done = scannedCounter.incrementAndGet()
                        if (done % 8 == 0 || done == totalHosts) {
                            send(LanScanEvent.Progress(done, totalHosts, subnetPrefix))
                        }
                    }
                }
            }
            jobs.awaitAll()
        }

        send(LanScanEvent.Completed(foundCounter.get()))
    }

    private suspend fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean =
        withContext(Dispatchers.IO) {
            var socket: Socket? = null
            try {
                socket = Socket()
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            } catch (_: Exception) {
                false
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
            }
        }
}