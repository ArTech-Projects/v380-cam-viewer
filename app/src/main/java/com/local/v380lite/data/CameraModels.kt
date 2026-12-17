package com.local.v380lite.data

import java.net.URLEncoder
import java.util.UUID

enum class CameraType(val displayName: String) {
    SINGLE_LENS("Single-Lens"),
    DUAL_LENS("Dual-Lens")
}

enum class TransportProtocol(val displayName: String) {
    TCP("TCP"),
    UDP("UDP")
}

enum class DualLensCropMode(val displayName: String) {
    FULL("Both"),
    TOP("Top"),
    BOTTOM("Bottom")
}

data class PtzPreset(
    val token: String,
    val name: String
)

data class CameraConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val ipAddress: String,
    val wanHost: String = "",
    val wanRtspPort: Int? = null,
    val wanOnvifPort: Int? = null,
    val rtspPort: Int = 554,
    val onvifPort: Int = 8899,
    val username: String = "admin",
    val password: String = "",
    val cameraType: CameraType = CameraType.SINGLE_LENS,
    val customRtspPath: String = "",
    val customLens2RtspPath: String = "",
    val preferredTransport: TransportProtocol = TransportProtocol.TCP,
    val presets: List<PtzPreset> = emptyList()
) {
    fun effectiveHost(preferWan: Boolean = false): String {
        val trimmedWan = wanHost.trim()
        return if (preferWan && trimmedWan.isNotBlank()) trimmedWan else ipAddress.trim()
    }

    fun effectiveRtspPort(preferWan: Boolean = false): Int {
        return if (preferWan && wanHost.trim().isNotBlank() && wanRtspPort != null) {
            wanRtspPort
        } else {
            rtspPort
        }
    }

    fun effectiveOnvifPort(preferWan: Boolean = false): Int {
        return if (preferWan && wanHost.trim().isNotBlank() && wanOnvifPort != null) {
            wanOnvifPort
        } else {
            onvifPort
        }
    }

    fun buildRtspUrl(
        lensIndex: Int = 1,
        highQuality: Boolean = false,
        preferWan: Boolean = false
    ): String {
        val host = effectiveHost(preferWan)
        val port = effectiveRtspPort(preferWan)
        val rawPath = when {
            lensIndex == 2 && cameraType == CameraType.DUAL_LENS -> {
                customLens2RtspPath.trim().ifBlank {
                    if (highQuality) "live/ch01_0" else "live/ch01_1"
                }
            }
            else -> {
                customRtspPath.trim().ifBlank {
                    if (highQuality) "live/ch00_0" else "live/ch00_1"
                }
            }
        }.removePrefix("/")

        val authPrefix = if (username.isNotBlank()) {
            val encodedUser = URLEncoder.encode(username, "UTF-8")
            if (password.isNotBlank()) {
                val encodedPass = URLEncoder.encode(password, "UTF-8")
                "$encodedUser:$encodedPass@"
            } else {
                "$encodedUser@"
            }
        } else {
            ""
        }

        return "rtsp://$authPrefix$host:$port/$rawPath"
    }
}

data class DiscoveredDevice(
    val ipAddress: String,
    val hasRtsp554: Boolean,
    val hasOnvif8899: Boolean
)

data class RecordedClip(
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)
