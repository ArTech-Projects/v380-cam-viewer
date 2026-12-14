package com.local.v380lite.network

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Lightweight pure-Kotlin RTSP-over-TCP H.264 recorder that muxes incoming NALUs
 * directly into a standard MP4 file via Android's MediaMuxer.
 */
class RtspRecorder {

    @Volatile
    private var isRecordingFlag = false
    private var recordJob: Job? = null
    private var activeSocket: Socket? = null

    val isRecording: Boolean
        get() = isRecordingFlag

    fun startRecording(
        scope: CoroutineScope,
        rtspUrl: String,
        outputFile: File,
        onError: (String) -> Unit,
        onStopped: (File?) -> Unit
    ) {
        if (isRecordingFlag) return
        isRecordingFlag = true

        recordJob = scope.launch(Dispatchers.IO) {
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var videoTrackIndex = -1
            var socket: Socket? = null
            var savedFile: File? = null

            try {
                val uri = URI(rtspUrl)
                val host = uri.host ?: throw IllegalArgumentException("Invalid RTSP host")
                val port = if (uri.port > 0) uri.port else 554
                val userInfo = uri.rawUserInfo
                val username = userInfo?.substringBefore(":")?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
                val password = userInfo?.substringAfter(":", "")?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
                val cleanUrl = "rtsp://$host:$port${uri.rawPath ?: ""}${uri.rawQuery?.let { "?$it" } ?: ""}"

                socket = Socket()
                activeSocket = socket
                socket.connect(InetSocketAddress(host, port), 5000)
                socket.soTimeout = 5000

                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = socket.getOutputStream()

                var cseq = 1
                var authHeader: String? = null
                var wwwAuthChallenge: String? = null

                // 1. DESCRIBE (with automatic Digest/Basic auth retry)
                var describeResp = sendRtspCommand(
                    output, input, "DESCRIBE", cleanUrl, cseq++,
                    mapOf("Accept" to "application/sdp"), authHeader
                )
                if (describeResp.statusCode == 401 && username.isNotBlank()) {
                    wwwAuthChallenge = describeResp.headers["www-authenticate"]
                    authHeader = buildAuthHeader(wwwAuthChallenge, "DESCRIBE", cleanUrl, username, password)
                    describeResp = sendRtspCommand(
                        output, input, "DESCRIBE", cleanUrl, cseq++,
                        mapOf("Accept" to "application/sdp"), authHeader
                    )
                }
                if (describeResp.statusCode !in 200..299) {
                    throw IllegalStateException("RTSP DESCRIBE failed: HTTP ${describeResp.statusCode}")
                }

                val sdp = parseH264Sdp(describeResp.body, cleanUrl)
                val setupUrl = sdp.controlUrl
                if (wwwAuthChallenge != null) {
                    authHeader = buildAuthHeader(wwwAuthChallenge, "SETUP", setupUrl, username, password)
                }

                // 2. SETUP (RTP over TCP interleaved)
                val setupResp = sendRtspCommand(
                    output, input, "SETUP", setupUrl, cseq++,
                    mapOf("Transport" to "RTP/AVP/TCP;unicast;interleaved=0-1"),
                    authHeader
                )
                if (setupResp.statusCode !in 200..299) {
                    throw IllegalStateException("RTSP SETUP failed: HTTP ${setupResp.statusCode}")
                }
                val sessionId = setupResp.headers["session"]?.substringBefore(";")?.trim()

                // 3. PLAY
                val playHeaders = mutableMapOf("Range" to "npt=0.000-")
                if (sessionId != null) playHeaders["Session"] = sessionId
                if (wwwAuthChallenge != null) {
                    authHeader = buildAuthHeader(wwwAuthChallenge, "PLAY", cleanUrl, username, password)
                }
                val playResp = sendRtspCommand(
                    output, input, "PLAY", cleanUrl, cseq++, playHeaders, authHeader
                )
                if (playResp.statusCode !in 200..299) {
                    throw IllegalStateException("RTSP PLAY failed: HTTP ${playResp.statusCode}")
                }

                // Prepare MediaMuxer once we have SPS/PPS
                var sps: ByteArray? = sdp.sps
                var pps: ByteArray? = sdp.pps
                var startTimestampRtp: Long = -1L
                val fuBuffer = ByteArrayOutputStream()
                var collectingFu = false
                val bufferInfo = MediaCodec.BufferInfo()

                fun tryStartMuxer() {
                    if (muxerStarted || sps == null || pps == null) return
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + sps!!))
                    format.setByteBuffer("csd-1", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + pps!!))
                    muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    videoTrackIndex = muxer!!.addTrack(format)
                    muxer!!.start()
                    muxerStarted = true
                }

                tryStartMuxer()

                // 4. Read interleaved RTP frames
                while (isActive && isRecordingFlag) {
                    val b = input.read()
                    if (b == -1) break
                    if (b != 0x24) { // '$'
                        continue
                    }
                    val channel = input.read()
                    val length = input.readUnsignedShort()
                    if (length <= 0 || length > 65535) continue
                    val packet = ByteArray(length)
                    input.readFully(packet)

                    if (channel != 0 || packet.size < 12) continue

                    val payloadType = packet[1].toInt() and 0x7F
                    if (sdp.payloadType != -1 && payloadType != sdp.payloadType) continue

                    val rtpTimestamp = ((packet[4].toLong() and 0xFF) shl 24) or
                        ((packet[5].toLong() and 0xFF) shl 16) or
                        ((packet[6].toLong() and 0xFF) shl 8) or
                        (packet[7].toLong() and 0xFF)

                    val csrcCount = packet[0].toInt() and 0x0F
                    var offset = 12 + csrcCount * 4
                    val hasExtension = (packet[0].toInt() and 0x10) != 0
                    if (hasExtension && offset + 4 <= packet.size) {
                        val extLen = ((packet[offset + 2].toInt() and 0xFF) shl 8) or
                            (packet[offset + 3].toInt() and 0xFF)
                        offset += 4 + extLen * 4
                    }
                    val hasPadding = (packet[0].toInt() and 0x20) != 0
                    var end = packet.size
                    if (hasPadding && end > offset) {
                        val padLen = packet[end - 1].toInt() and 0xFF
                        if (padLen in 1..(end - offset)) end -= padLen
                    }
                    if (offset >= end) continue

                    val nalHeader = packet[offset].toInt() and 0xFF
                    val nalType = nalHeader and 0x1F

                    val completedNals = mutableListOf<ByteArray>()
                    when (nalType) {
                        in 1..23 -> {
                            collectingFu = false
                            completedNals.add(packet.copyOfRange(offset, end))
                        }
                        24 -> { // STAP-A
                            collectingFu = false
                            var pos = offset + 1
                            while (pos + 2 <= end) {
                                val nalSize = ((packet[pos].toInt() and 0xFF) shl 8) or
                                    (packet[pos + 1].toInt() and 0xFF)
                                pos += 2
                                if (pos + nalSize <= end && nalSize > 0) {
                                    completedNals.add(packet.copyOfRange(pos, pos + nalSize))
                                    pos += nalSize
                                } else {
                                    break
                                }
                            }
                        }
                        28 -> { // FU-A
                            if (offset + 2 <= end) {
                                val fuHeader = packet[offset + 1].toInt() and 0xFF
                                val isStart = (fuHeader and 0x80) != 0
                                val isEnd = (fuHeader and 0x40) != 0
                                val reconstructedHeader = (nalHeader and 0xE0) or (fuHeader and 0x1F)
                                if (isStart) {
                                    fuBuffer.reset()
                                    fuBuffer.write(reconstructedHeader)
                                    fuBuffer.write(packet, offset + 2, end - (offset + 2))
                                    collectingFu = true
                                } else if (collectingFu) {
                                    fuBuffer.write(packet, offset + 2, end - (offset + 2))
                                    if (isEnd) {
                                        completedNals.add(fuBuffer.toByteArray())
                                        fuBuffer.reset()
                                        collectingFu = false
                                    }
                                }
                            }
                        }
                    }

                    for (nal in completedNals) {
                        val type = nal[0].toInt() and 0x1F
                        if (type == 7) {
                            sps = nal
                            tryStartMuxer()
                            continue
                        }
                        if (type == 8) {
                            pps = nal
                            tryStartMuxer()
                            continue
                        }
                        if (!muxerStarted) continue

                        if (startTimestampRtp < 0) startTimestampRtp = rtpTimestamp
                        val deltaTicks = (rtpTimestamp - startTimestampRtp) and 0xFFFFFFFFL
                        val ptsUs = (deltaTicks * 1_000_000L) / 90_000L

                        val annexB = byteArrayOf(0, 0, 0, 1) + nal
                        val byteBuf = ByteBuffer.wrap(annexB)
                        bufferInfo.set(
                            0,
                            annexB.size,
                            ptsUs,
                            if (type == 5) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        )
                        muxer?.writeSampleData(videoTrackIndex, byteBuf, bufferInfo)
                    }
                }

                // Best-effort TEARDOWN
                if (sessionId != null) {
                    runCatching {
                        sendRtspCommand(
                            output, input, "TEARDOWN", cleanUrl, cseq,
                            mapOf("Session" to sessionId), authHeader
                        )
                    }
                }

                if (muxerStarted && outputFile.exists() && outputFile.length() > 0L) {
                    savedFile = outputFile
                }
            } catch (e: Exception) {
                if (isRecordingFlag) {
                    onError(e.message ?: "Recording error")
                }
            } finally {
                isRecordingFlag = false
                try {
                    if (muxerStarted) {
                        muxer?.stop()
                    }
                    muxer?.release()
                } catch (_: Exception) {
                }
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
                activeSocket = null
                onStopped(savedFile)
            }
        }
    }

    fun stopRecording() {
        isRecordingFlag = false
        try {
            activeSocket?.close()
        } catch (_: Exception) {
        }
        recordJob?.cancel()
        recordJob = null
    }

    private data class RtspResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String
    )

    private data class H264SdpInfo(
        val controlUrl: String,
        val payloadType: Int,
        val sps: ByteArray?,
        val pps: ByteArray?
    )

    private fun sendRtspCommand(
        output: OutputStream,
        input: DataInputStream,
        method: String,
        url: String,
        cseq: Int,
        extraHeaders: Map<String, String>,
        authHeader: String?
    ): RtspResponse {
        val sb = StringBuilder()
        sb.append("$method $url RTSP/1.0\r\n")
        sb.append("CSeq: $cseq\r\n")
        sb.append("User-Agent: V380LiteCam/1.0\r\n")
        if (authHeader != null) {
            sb.append("Authorization: $authHeader\r\n")
        }
        for ((k, v) in extraHeaders) {
            sb.append("$k: $v\r\n")
        }
        sb.append("\r\n")
        output.write(sb.toString().toByteArray(Charsets.US_ASCII))
        output.flush()

        val statusLine = readLineCrLf(input) ?: throw IllegalStateException("EOF from RTSP server")
        val statusCode = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 500
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLineCrLf(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }
        val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLen > 0) {
            val buf = ByteArray(contentLen)
            input.readFully(buf)
            String(buf, Charsets.UTF_8)
        } else {
            ""
        }
        return RtspResponse(statusCode, headers, body)
    }

    private fun readLineCrLf(input: DataInputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
        }
    }

    private fun parseH264Sdp(sdp: String, baseUrl: String): H264SdpInfo {
        var inVideoSection = false
        var payloadType = -1
        var control: String? = null
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        for (rawLine in sdp.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("m=")) {
                inVideoSection = line.startsWith("m=video")
            } else if (inVideoSection) {
                if (line.startsWith("a=rtpmap:") && line.contains("H264", ignoreCase = true)) {
                    payloadType = line.removePrefix("a=rtpmap:").substringBefore(" ").toIntOrNull() ?: -1
                } else if (line.startsWith("a=control:")) {
                    control = line.removePrefix("a=control:").trim()
                } else if (line.startsWith("a=fmtp:") && line.contains("sprop-parameter-sets=")) {
                    val paramStr = line.substringAfter("sprop-parameter-sets=").substringBefore(";")
                    val parts = paramStr.split(",")
                    if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                        sps = runCatching { Base64.decode(parts[0].trim(), Base64.DEFAULT) }.getOrNull()
                    }
                    if (parts.size > 1 && parts[1].isNotBlank()) {
                        pps = runCatching { Base64.decode(parts[1].trim(), Base64.DEFAULT) }.getOrNull()
                    }
                }
            }
        }

        val resolvedControl = when {
            control.isNullOrBlank() -> baseUrl
            control.startsWith("rtsp://", ignoreCase = true) -> control
            else -> baseUrl.trimEnd('/') + "/" + control.trimStart('/')
        }
        return H264SdpInfo(resolvedControl, payloadType, sps, pps)
    }

    private fun buildAuthHeader(
        wwwAuth: String?,
        method: String,
        uri: String,
        username: String,
        password: String
    ): String? {
        if (wwwAuth == null) return null
        if (wwwAuth.startsWith("Digest", ignoreCase = true)) {
            val realm = Regex("""realm="([^"]*)"""").find(wwwAuth)?.groupValues?.getOrNull(1).orEmpty()
            val nonce = Regex("""nonce="([^"]*)"""").find(wwwAuth)?.groupValues?.getOrNull(1).orEmpty()
            val ha1 = md5Hex("$username:$realm:$password")
            val ha2 = md5Hex("$method:$uri")
            val response = md5Hex("$ha1:$nonce:$ha2")
            return "Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\""
        }
        val basic = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
        return "Basic $basic"
    }

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}