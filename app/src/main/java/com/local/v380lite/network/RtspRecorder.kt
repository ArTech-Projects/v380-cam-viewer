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

/**
 * Pure-Kotlin RTSP-over-TCP H.264/H.265 recorder that muxes incoming NALUs
 * directly into a playable MP4 file via Android's MediaMuxer.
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
            var sampleCount = 0
            var firstPtsUs = -1L
            var lastPtsUs = 0L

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

                val sdp = parseVideoSdp(describeResp.body, cleanUrl)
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

                val isHevc = sdp.isHevc
                var sps: ByteArray? = sdp.sps
                var pps: ByteArray? = sdp.pps
                var vps: ByteArray? = sdp.vps
                var width = sdp.width ?: 1280
                var height = sdp.height ?: 720
                var startTimestampRtp: Long = -1L
                val fuBuffer = ByteArrayOutputStream()
                var collectingFu = false
                var fuIsKeyFrame = false
                val bufferInfo = MediaCodec.BufferInfo()

                fun tryStartMuxer() {
                    if (muxerStarted) return
                    if (isHevc) {
                        if (vps == null || sps == null || pps == null) return
                        parseHevcDimensions(sps!!)?.let { (w, h) ->
                            width = w
                            height = h
                        }
                        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height)
                        val csd = ByteArrayOutputStream().apply {
                            write(byteArrayOf(0, 0, 0, 1))
                            write(vps!!)
                            write(byteArrayOf(0, 0, 0, 1))
                            write(sps!!)
                            write(byteArrayOf(0, 0, 0, 1))
                            write(pps!!)
                        }.toByteArray()
                        format.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                        outputFile.parentFile?.mkdirs()
                        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        videoTrackIndex = muxer!!.addTrack(format)
                        muxer!!.start()
                        muxerStarted = true
                    } else {
                        if (sps == null || pps == null) return
                        parseAvcDimensions(sps!!)?.let { (w, h) ->
                            width = w
                            height = h
                        }
                        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                        format.setByteBuffer("csd-0", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + sps!!))
                        format.setByteBuffer("csd-1", ByteBuffer.wrap(byteArrayOf(0, 0, 0, 1) + pps!!))
                        outputFile.parentFile?.mkdirs()
                        muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        videoTrackIndex = muxer!!.addTrack(format)
                        muxer!!.start()
                        muxerStarted = true
                    }
                }

                tryStartMuxer()

                // 4. Read interleaved RTP frames (handling RTSP responses/announcements mid-stream)
                while (isActive && isRecordingFlag) {
                    val b = try {
                        input.read()
                    } catch (_: java.net.SocketTimeoutException) {
                        if (isActive && isRecordingFlag) continue else break
                    }
                    if (b == -1) break
                    if (b != 0x24) { // '$'
                        if (b == 'R'.code || b == 'O'.code || b == 'A'.code) {
                            val firstLine = readRemainderOfLine(input, b.toChar().toString())
                            if (firstLine.startsWith("RTSP/", ignoreCase = true)) {
                                skipRtspMessageRemainder(input)
                            }
                        }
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

                    val completedNals = mutableListOf<Pair<ByteArray, Boolean>>()

                    if (!isHevc) {
                        val nalHeader = packet[offset].toInt() and 0xFF
                        val nalType = nalHeader and 0x1F
                        when (nalType) {
                            in 1..23 -> {
                                collectingFu = false
                                completedNals.add(packet.copyOfRange(offset, end) to (nalType == 5))
                            }
                            24 -> { // STAP-A
                                collectingFu = false
                                var pos = offset + 1
                                while (pos + 2 <= end) {
                                    val nalSize = ((packet[pos].toInt() and 0xFF) shl 8) or
                                        (packet[pos + 1].toInt() and 0xFF)
                                    pos += 2
                                    if (pos + nalSize <= end && nalSize > 0) {
                                        val singleNal = packet.copyOfRange(pos, pos + nalSize)
                                        val singleType = singleNal[0].toInt() and 0x1F
                                        completedNals.add(singleNal to (singleType == 5))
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
                                    val reconstructedType = fuHeader and 0x1F
                                    val reconstructedHeader = (nalHeader and 0xE0) or reconstructedType
                                    if (isStart) {
                                        fuBuffer.reset()
                                        fuBuffer.write(reconstructedHeader)
                                        fuBuffer.write(packet, offset + 2, end - (offset + 2))
                                        collectingFu = true
                                        fuIsKeyFrame = (reconstructedType == 5)
                                    } else if (collectingFu) {
                                        fuBuffer.write(packet, offset + 2, end - (offset + 2))
                                        if (isEnd) {
                                            completedNals.add(fuBuffer.toByteArray() to fuIsKeyFrame)
                                            fuBuffer.reset()
                                            collectingFu = false
                                            fuIsKeyFrame = false
                                        }
                                    }
                                }
                            }
                        }

                        for ((nal, isKey) in completedNals) {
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
                            var ptsUs = (deltaTicks * 1_000_000L) / 90_000L
                            if (sampleCount > 0 && ptsUs <= lastPtsUs) {
                                ptsUs = lastPtsUs + 33_333L
                            }
                            if (firstPtsUs < 0L) firstPtsUs = ptsUs
                            lastPtsUs = ptsUs

                            val annexB = byteArrayOf(0, 0, 0, 1) + nal
                            val byteBuf = ByteBuffer.wrap(annexB)
                            bufferInfo.set(
                                0,
                                annexB.size,
                                ptsUs,
                                if (isKey || type == 5) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            )
                            muxer?.writeSampleData(videoTrackIndex, byteBuf, bufferInfo)
                            sampleCount++
                        }
                    } else {
                        if (offset + 2 > end) continue
                        val nalHeader0 = packet[offset].toInt() and 0xFF
                        val nalType = (nalHeader0 ushr 1) and 0x3F
                        when (nalType) {
                            49 -> { // HEVC FU
                                if (offset + 3 <= end) {
                                    val fuHeader = packet[offset + 2].toInt() and 0xFF
                                    val isStart = (fuHeader and 0x80) != 0
                                    val isEnd = (fuHeader and 0x40) != 0
                                    val innerType = fuHeader and 0x3F
                                    val newHdr0 = (nalHeader0 and 0x81) or ((innerType and 0x3F) shl 1)
                                    val newHdr1 = packet[offset + 1].toInt() and 0xFF
                                    if (isStart) {
                                        fuBuffer.reset()
                                        fuBuffer.write(newHdr0)
                                        fuBuffer.write(newHdr1)
                                        fuBuffer.write(packet, offset + 3, end - (offset + 3))
                                        collectingFu = true
                                        fuIsKeyFrame = innerType in 16..21
                                    } else if (collectingFu) {
                                        fuBuffer.write(packet, offset + 3, end - (offset + 3))
                                        if (isEnd) {
                                            completedNals.add(fuBuffer.toByteArray() to fuIsKeyFrame)
                                            fuBuffer.reset()
                                            collectingFu = false
                                            fuIsKeyFrame = false
                                        }
                                    }
                                }
                            }
                            48 -> { // HEVC AP
                                collectingFu = false
                                var pos = offset + 2
                                while (pos + 2 <= end) {
                                    val nalSize = ((packet[pos].toInt() and 0xFF) shl 8) or
                                        (packet[pos + 1].toInt() and 0xFF)
                                    pos += 2
                                    if (pos + nalSize <= end && nalSize > 0) {
                                        val singleNal = packet.copyOfRange(pos, pos + nalSize)
                                        val singleType = ((singleNal[0].toInt() and 0xFF) ushr 1) and 0x3F
                                        completedNals.add(singleNal to (singleType in 16..21))
                                        pos += nalSize
                                    } else {
                                        break
                                    }
                                }
                            }
                            else -> {
                                collectingFu = false
                                completedNals.add(packet.copyOfRange(offset, end) to (nalType in 16..21))
                            }
                        }

                        for ((nal, isKey) in completedNals) {
                            val type = ((nal[0].toInt() and 0xFF) ushr 1) and 0x3F
                            if (type == 32) {
                                vps = nal
                                tryStartMuxer()
                                continue
                            }
                            if (type == 33) {
                                sps = nal
                                tryStartMuxer()
                                continue
                            }
                            if (type == 34) {
                                pps = nal
                                tryStartMuxer()
                                continue
                            }
                            if (!muxerStarted) continue

                            if (startTimestampRtp < 0) startTimestampRtp = rtpTimestamp
                            val deltaTicks = (rtpTimestamp - startTimestampRtp) and 0xFFFFFFFFL
                            var ptsUs = (deltaTicks * 1_000_000L) / 90_000L
                            if (sampleCount > 0 && ptsUs <= lastPtsUs) {
                                ptsUs = lastPtsUs + 33_333L
                            }
                            if (firstPtsUs < 0L) firstPtsUs = ptsUs
                            lastPtsUs = ptsUs

                            val annexB = byteArrayOf(0, 0, 0, 1) + nal
                            val byteBuf = ByteBuffer.wrap(annexB)
                            bufferInfo.set(
                                0,
                                annexB.size,
                                ptsUs,
                                if (isKey || type in 16..21) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            )
                            muxer?.writeSampleData(videoTrackIndex, byteBuf, bufferInfo)
                            sampleCount++
                        }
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

                if (muxerStarted && sampleCount > 0) {
                    try {
                        muxer?.stop()
                    } catch (_: Exception) {
                    }
                    muxer?.release()
                    muxer = null
                    muxerStarted = false

                    val durationMs = ((lastPtsUs - firstPtsUs).coerceAtLeast(0L)) / 1000L
                    if (outputFile.exists() && outputFile.length() > 0L && durationMs > 0L) {
                        savedFile = outputFile
                    } else if (outputFile.exists() && outputFile.length() > 0L) {
                        savedFile = outputFile
                    }
                }
            } catch (e: Exception) {
                if (isRecordingFlag) {
                    onError(e.message ?: "Recording error")
                }
            } finally {
                isRecordingFlag = false
                try {
                    if (muxerStarted && sampleCount == 0) {
                        muxer?.release()
                        if (outputFile.exists()) outputFile.delete()
                    } else if (muxerStarted) {
                        muxer?.stop()
                        muxer?.release()
                    }
                } catch (_: Exception) {
                    try {
                        muxer?.release()
                    } catch (_: Exception) {
                    }
                }
                if (sampleCount == 0 && outputFile.exists()) {
                    outputFile.delete()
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

    private fun readRemainderOfLine(input: DataInputStream, prefix: String): String {
        val baos = ByteArrayOutputStream()
        baos.write(prefix.toByteArray(Charsets.UTF_8))
        while (true) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return baos.toString("UTF-8")
    }

    private fun skipRtspMessageRemainder(input: DataInputStream) {
        var contentLength = 0
        while (true) {
            val line = readLineCrLf(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                if (key == "content-length") {
                    contentLength = value.toIntOrNull() ?: 0
                }
            }
        }
        if (contentLength > 0) {
            var remaining = contentLength
            val buf = ByteArray(minOf(remaining, 4096))
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(remaining, buf.size))
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private data class RtspResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String
    )

    private data class VideoSdpInfo(
        val controlUrl: String,
        val payloadType: Int,
        val isHevc: Boolean,
        val vps: ByteArray?,
        val sps: ByteArray?,
        val pps: ByteArray?,
        val width: Int?,
        val height: Int?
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

    private fun parseVideoSdp(sdp: String, baseUrl: String): VideoSdpInfo {
        var inVideoSection = false
        var payloadType = -1
        var isHevc = false
        var control: String? = null
        var vps: ByteArray? = null
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var width: Int? = null
        var height: Int? = null

        for (rawLine in sdp.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("m=")) {
                inVideoSection = line.startsWith("m=video")
                if (inVideoSection) {
                    val tokens = line.removePrefix("m=video ").split(" ")
                    if (tokens.size >= 4) {
                        payloadType = tokens.drop(3).firstOrNull()?.toIntOrNull() ?: -1
                    }
                }
            } else if (inVideoSection) {
                if (line.startsWith("a=rtpmap:")) {
                    val after = line.removePrefix("a=rtpmap:")
                    val pt = after.substringBefore(" ").toIntOrNull()
                    val codec = after.substringAfter(" ", "")
                    if (codec.contains("H265", ignoreCase = true) || codec.contains("HEVC", ignoreCase = true)) {
                        isHevc = true
                        if (pt != null) payloadType = pt
                    } else if (codec.contains("H264", ignoreCase = true)) {
                        isHevc = false
                        if (pt != null) payloadType = pt
                    }
                } else if (line.startsWith("a=control:")) {
                    control = line.removePrefix("a=control:").trim()
                } else if (line.startsWith("a=fmtp:")) {
                    if (line.contains("sprop-parameter-sets=")) {
                        val paramStr = line.substringAfter("sprop-parameter-sets=").substringBefore(";").substringBefore(" ")
                        val parts = paramStr.split(",")
                        if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                            sps = runCatching { Base64.decode(parts[0].trim(), Base64.DEFAULT) }.getOrNull()
                        }
                        if (parts.size > 1 && parts[1].isNotBlank()) {
                            pps = runCatching { Base64.decode(parts[1].trim(), Base64.DEFAULT) }.getOrNull()
                        }
                    }
                    extractSpropBase64(line, "sprop-vps")?.let { vps = it }
                    extractSpropBase64(line, "sprop-sps")?.let { sps = it }
                    extractSpropBase64(line, "sprop-pps")?.let { pps = it }
                } else if (line.startsWith("a=cliprect:")) {
                    val parts = line.removePrefix("a=cliprect:").split(",")
                    if (parts.size == 4) {
                        val top = parts[0].trim().toIntOrNull()
                        val left = parts[1].trim().toIntOrNull()
                        val bottom = parts[2].trim().toIntOrNull()
                        val right = parts[3].trim().toIntOrNull()
                        if (top != null && left != null && bottom != null && right != null && right > left && bottom > top) {
                            width = right - left
                            height = bottom - top
                        }
                    }
                }
            }
        }

        val resolvedControl = when {
            control.isNullOrBlank() -> baseUrl
            control.startsWith("rtsp://", ignoreCase = true) -> control
            else -> baseUrl.trimEnd('/') + "/" + control.trimStart('/')
        }
        return VideoSdpInfo(resolvedControl, payloadType, isHevc, vps, sps, pps, width, height)
    }

    private fun extractSpropBase64(fmtpLine: String, key: String): ByteArray? {
        val idx = fmtpLine.indexOf("$key=")
        if (idx < 0) return null
        val rawVal = fmtpLine.substring(idx + key.length + 1)
            .substringBefore(";")
            .substringBefore(" ")
            .trim()
        if (rawVal.isBlank()) return null
        return runCatching { Base64.decode(rawVal, Base64.DEFAULT) }.getOrNull()
    }

    private fun parseAvcDimensions(sps: ByteArray): Pair<Int, Int>? {
        return try {
            val rbsp = toRbsp(sps, startIndex = 1)
            val reader = BitReader(rbsp)
            val profileIdc = reader.readBits(8)
            reader.readBits(8) // constraint flags
            reader.readBits(8) // level_idc
            reader.readUe() // seq_parameter_set_id

            if (profileIdc in listOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
                val chromaFormatIdc = reader.readUe()
                if (chromaFormatIdc == 3) {
                    reader.readBit() // separate_colour_plane_flag
                }
                reader.readUe() // bit_depth_luma_minus8
                reader.readUe() // bit_depth_chroma_minus8
                reader.readBit() // qpprime_y_zero_transform_bypass_flag
                val seqScalingMatrixPresent = reader.readBit()
                if (seqScalingMatrixPresent == 1) {
                    val count = if (chromaFormatIdc != 3) 8 else 12
                    for (i in 0 until count) {
                        if (reader.readBit() == 1) {
                            skipScalingList(reader, if (i < 6) 16 else 64)
                        }
                    }
                }
            }

            reader.readUe() // log2_max_frame_num_minus4
            val picOrderCntType = reader.readUe()
            if (picOrderCntType == 0) {
                reader.readUe() // log2_max_pic_order_cnt_lsb_minus4
            } else if (picOrderCntType == 1) {
                reader.readBit() // delta_pic_order_always_zero_flag
                reader.readSe() // offset_for_non_ref_pic
                reader.readSe() // offset_for_top_to_bottom_field
                val numRefFramesInPicOrderCntCycle = reader.readUe()
                for (i in 0 until numRefFramesInPicOrderCntCycle) {
                    reader.readSe()
                }
            }

            reader.readUe() // max_num_ref_frames
            reader.readBit() // gaps_in_frame_num_value_allowed_flag
            val picWidthInMbsMinus1 = reader.readUe()
            val picHeightInMapUnitsMinus1 = reader.readUe()
            val frameMbsOnlyFlag = reader.readBit()
            val frameHeightInMbs = (picHeightInMapUnitsMinus1 + 1) * (if (frameMbsOnlyFlag == 1) 1 else 2)
            if (frameMbsOnlyFlag == 0) {
                reader.readBit() // mb_adaptive_frame_field_flag
            }
            reader.readBit() // direct_8x8_inference_flag
            val frameCroppingFlag = reader.readBit()
            var cropLeft = 0
            var cropRight = 0
            var cropTop = 0
            var cropBottom = 0
            if (frameCroppingFlag == 1) {
                cropLeft = reader.readUe()
                cropRight = reader.readUe()
                cropTop = reader.readUe()
                cropBottom = reader.readUe()
            }

            val width = (picWidthInMbsMinus1 + 1) * 16 - (cropLeft + cropRight) * 2
            val height = frameHeightInMbs * 16 - (cropTop + cropBottom) * 2 * (if (frameMbsOnlyFlag == 1) 1 else 2)
            if (width in 16..7680 && height in 16..4320) width to height else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseHevcDimensions(sps: ByteArray): Pair<Int, Int>? {
        return try {
            val rbsp = toRbsp(sps, startIndex = 2)
            val reader = BitReader(rbsp)
            reader.readBits(4) // sps_video_parameter_set_id
            val maxSubLayersMinus1 = reader.readBits(3)
            reader.readBit() // sps_temporal_id_nesting_flag

            // profile_tier_level
            reader.readBits(2) // general_profile_space
            reader.readBit() // general_tier_flag
            reader.readBits(5) // general_profile_idc
            reader.readBits(32) // general_profile_compatibility_flags
            reader.readBit() // general_progressive_source_flag
            reader.readBit() // general_interlaced_source_flag
            reader.readBit() // general_non_packed_constraint_flag
            reader.readBit() // general_frame_only_constraint_flag
            reader.readBits(44) // general_reserved_zero_44bits
            reader.readBits(8) // general_level_idc

            val subLayerProfilePresentFlag = IntArray(maxSubLayersMinus1)
            val subLayerLevelPresentFlag = IntArray(maxSubLayersMinus1)
            for (i in 0 until maxSubLayersMinus1) {
                subLayerProfilePresentFlag[i] = reader.readBit()
                subLayerLevelPresentFlag[i] = reader.readBit()
            }
            if (maxSubLayersMinus1 > 0) {
                for (i in maxSubLayersMinus1 until 8) {
                    reader.readBits(2)
                }
            }
            for (i in 0 until maxSubLayersMinus1) {
                if (subLayerProfilePresentFlag[i] == 1) reader.readBits(88)
                if (subLayerLevelPresentFlag[i] == 1) reader.readBits(8)
            }

            reader.readUe() // sps_seq_parameter_set_id
            val chromaFormatIdc = reader.readUe()
            if (chromaFormatIdc == 3) {
                reader.readBit() // separate_colour_plane_flag
            }
            val picWidthInLumaSamples = reader.readUe()
            val picHeightInLumaSamples = reader.readUe()
            val conformanceWindowFlag = reader.readBit()
            var width = picWidthInLumaSamples
            var height = picHeightInLumaSamples
            if (conformanceWindowFlag == 1) {
                val left = reader.readUe()
                val right = reader.readUe()
                val top = reader.readUe()
                val bottom = reader.readUe()
                val subWidthC = if (chromaFormatIdc in 1..2) 2 else 1
                val subHeightC = if (chromaFormatIdc == 1) 2 else 1
                width -= (left + right) * subWidthC
                height -= (top + bottom) * subHeightC
            }
            if (width in 16..7680 && height in 16..4320) width to height else null
        } catch (_: Exception) {
            null
        }
    }

    private fun skipScalingList(reader: BitReader, size: Int) {
        var lastScale = 8
        var nextScale = 8
        for (j in 0 until size) {
            if (nextScale != 0) {
                val deltaScale = reader.readSe()
                nextScale = (lastScale + deltaScale + 256) % 256
            }
            lastScale = if (nextScale == 0) lastScale else nextScale
        }
    }

    private fun toRbsp(nal: ByteArray, startIndex: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var zeros = 0
        for (i in startIndex until nal.size) {
            val b = nal[i].toInt() and 0xFF
            if (zeros == 2 && b == 0x03) {
                zeros = 0
                continue
            }
            out.write(b)
            zeros = if (b == 0x00) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private class BitReader(private val data: ByteArray) {
        private var bitPos = 0

        fun readBit(): Int {
            if (bitPos >= data.size * 8) throw IllegalStateException("End of RBSP")
            val byteIdx = bitPos ushr 3
            val shift = 7 - (bitPos and 7)
            bitPos++
            return (data[byteIdx].toInt() ushr shift) and 1
        }

        fun readBits(count: Int): Int {
            var value = 0
            repeat(count) {
                value = (value shl 1) or readBit()
            }
            return value
        }

        fun readUe(): Int {
            var leadingZeros = 0
            while (readBit() == 0) {
                leadingZeros++
            }
            if (leadingZeros == 0) return 0
            return (1 shl leadingZeros) - 1 + readBits(leadingZeros)
        }

        fun readSe(): Int {
            val ue = readUe()
            val sign = if ((ue and 1) == 0) -1 else 1
            return sign * ((ue + 1) ushr 1)
        }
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
            val qop = Regex("""qop="([^"]*)"""").find(wwwAuth)?.groupValues?.getOrNull(1)
            val opaque = Regex("""opaque="([^"]*)"""").find(wwwAuth)?.groupValues?.getOrNull(1)
            val ha1 = md5Hex("$username:$realm:$password")
            val ha2 = md5Hex("$method:$uri")
            val response = if (qop != null && qop.contains("auth", ignoreCase = true)) {
                val nc = "00000001"
                val cnonce = "01234567"
                md5Hex("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
            } else {
                md5Hex("$ha1:$nonce:$ha2")
            }
            val sb = StringBuilder()
            sb.append("Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\"")
            if (qop != null && qop.contains("auth", ignoreCase = true)) {
                sb.append(", qop=auth, nc=00000001, cnonce=\"01234567\"")
            }
            if (opaque != null) {
                sb.append(", opaque=\"$opaque\"")
            }
            sb.append(", response=\"$response\"")
            return sb.toString()
        }
        val basic = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
        return "Basic $basic"
    }

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
