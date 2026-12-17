package com.local.v380lite.network

import android.util.Base64
import com.local.v380lite.data.CameraConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class OnvifClient {

    private val profileTokenCache = ConcurrentHashMap<String, String>()

    suspend fun continuousMove(
        camera: CameraConfig,
        xVelocity: Float,
        yVelocity: Float,
        preferWan: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val token = resolveProfileToken(camera, preferWan)
            val body = """
                <tptz:ContinuousMove xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema">
                    <tptz:ProfileToken>${escapeXml(token)}</tptz:ProfileToken>
                    <tptz:Velocity>
                        <tt:PanTilt x="$xVelocity" y="$yVelocity"/>
                    </tptz:Velocity>
                </tptz:ContinuousMove>
            """.trimIndent()
            sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/ptz_service", "/onvif/device_service", "/onvif/PTZ"),
                soapAction = "http://www.onvif.org/ver20/ptz/wsdl/ContinuousMove",
                bodyXml = body
            )
            Unit
        }
    }

    suspend fun stop(
        camera: CameraConfig,
        preferWan: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val token = resolveProfileToken(camera, preferWan)
            val body = """
                <tptz:Stop xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
                    <tptz:ProfileToken>${escapeXml(token)}</tptz:ProfileToken>
                    <tptz:PanTilt>true</tptz:PanTilt>
                    <tptz:Zoom>true</tptz:Zoom>
                </tptz:Stop>
            """.trimIndent()
            sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/ptz_service", "/onvif/device_service", "/onvif/PTZ"),
                soapAction = "http://www.onvif.org/ver20/ptz/wsdl/Stop",
                bodyXml = body
            )
            Unit
        }
    }

    suspend fun setPreset(
        camera: CameraConfig,
        presetName: String,
        preferWan: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = resolveProfileToken(camera, preferWan)
            val body = """
                <tptz:SetPreset xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
                    <tptz:ProfileToken>${escapeXml(token)}</tptz:ProfileToken>
                    <tptz:PresetName>${escapeXml(presetName)}</tptz:PresetName>
                </tptz:SetPreset>
            """.trimIndent()
            val response = sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/ptz_service", "/onvif/device_service", "/onvif/PTZ"),
                soapAction = "http://www.onvif.org/ver20/ptz/wsdl/SetPreset",
                bodyXml = body
            )
            extractTagValue(response, "PresetToken")
                ?: extractTagValue(response, "token")
                ?: throw IllegalStateException("Camera did not return a PresetToken.")
        }
    }

    suspend fun gotoPreset(
        camera: CameraConfig,
        presetToken: String,
        preferWan: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val token = resolveProfileToken(camera, preferWan)
            val body = """
                <tptz:GotoPreset xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema">
                    <tptz:ProfileToken>${escapeXml(token)}</tptz:ProfileToken>
                    <tptz:PresetToken>${escapeXml(presetToken)}</tptz:PresetToken>
                    <tptz:Speed>
                        <tt:PanTilt x="0.5" y="0.5"/>
                    </tptz:Speed>
                </tptz:GotoPreset>
            """.trimIndent()
            sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/ptz_service", "/onvif/device_service", "/onvif/PTZ"),
                soapAction = "http://www.onvif.org/ver20/ptz/wsdl/GotoPreset",
                bodyXml = body
            )
            Unit
        }
    }

    suspend fun removePreset(
        camera: CameraConfig,
        presetToken: String,
        preferWan: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val token = resolveProfileToken(camera, preferWan)
            val body = """
                <tptz:RemovePreset xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
                    <tptz:ProfileToken>${escapeXml(token)}</tptz:ProfileToken>
                    <tptz:PresetToken>${escapeXml(presetToken)}</tptz:PresetToken>
                </tptz:RemovePreset>
            """.trimIndent()
            sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/ptz_service", "/onvif/device_service", "/onvif/PTZ"),
                soapAction = "http://www.onvif.org/ver20/ptz/wsdl/RemovePreset",
                bodyXml = body
            )
            Unit
        }
    }

    private fun resolveProfileToken(camera: CameraConfig, preferWan: Boolean): String {
        val cacheKey = "${camera.id}_${if (preferWan) "wan" else "lan"}"
        profileTokenCache[cacheKey]?.let { return it }
        val body = """<trt:GetProfiles xmlns:trt="http://www.onvif.org/ver10/media/wsdl"/>"""
        val token = try {
            val response = sendSoapWithFallback(
                camera = camera,
                preferWan = preferWan,
                paths = listOf("/onvif/media_service", "/onvif/device_service", "/onvif/Media"),
                soapAction = "http://www.onvif.org/ver10/media/wsdl/GetProfiles",
                bodyXml = body
            )
            extractAttributeValue(response, "Profiles", "token")
                ?: extractAttributeValue(response, "Profile", "token")
                ?: "Profile_1"
        } catch (_: Exception) {
            "Profile_1"
        }
        profileTokenCache[cacheKey] = token
        return token
    }

    private fun sendSoapWithFallback(
        camera: CameraConfig,
        preferWan: Boolean,
        paths: List<String>,
        soapAction: String,
        bodyXml: String
    ): String {
        val host = camera.effectiveHost(preferWan)
        val primaryPort = camera.effectiveOnvifPort(preferWan)
        val ports = linkedSetOf(primaryPort, 80)
        var lastError: Exception? = null

        for (port in ports) {
            for (path in paths) {
                try {
                    return executeSoapRequest(
                        ip = host,
                        port = port,
                        path = path,
                        username = camera.username,
                        password = camera.password,
                        soapAction = soapAction,
                        bodyXml = bodyXml
                    )
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw lastError ?: IllegalStateException("ONVIF request failed")
    }

    private fun executeSoapRequest(
        ip: String,
        port: Int,
        path: String,
        username: String,
        password: String,
        soapAction: String,
        bodyXml: String
    ): String {
        val url = URL("http://$ip:$port$path")
        val envelope = buildSoapEnvelope(username, password, bodyXml)
        val firstResp = postSoap(url, envelope, soapAction, authHeader = null)

        if (firstResp.code == 401 && username.isNotBlank()) {
            val wwwAuth = firstResp.wwwAuthenticate.orEmpty()
            val authHeader = if (wwwAuth.startsWith("Digest", ignoreCase = true)) {
                buildDigestAuthHeader(wwwAuth, "POST", path, username, password)
            } else {
                val creds = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
                "Basic $creds"
            }
            val retryResp = postSoap(url, envelope, soapAction, authHeader = authHeader)
            if (retryResp.code in 200..299) {
                return retryResp.body
            }
            throw IllegalStateException("HTTP ${retryResp.code}: ${retryResp.body}")
        }

        if (firstResp.code in 200..299) {
            return firstResp.body
        }
        throw IllegalStateException("HTTP ${firstResp.code}: ${firstResp.body}")
    }

    private data class HttpResponse(
        val code: Int,
        val body: String,
        val wwwAuthenticate: String?
    )

    private fun postSoap(
        url: URL,
        envelope: String,
        soapAction: String,
        authHeader: String?
    ): HttpResponse {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 3000
            readTimeout = 4000
            doOutput = true
            setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8; action=\"$soapAction\"")
            if (authHeader != null) {
                setRequestProperty("Authorization", authHeader)
            }
        }

        return try {
            conn.outputStream.use { os ->
                os.write(envelope.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()
            HttpResponse(
                code = code,
                body = body,
                wwwAuthenticate = conn.getHeaderField("WWW-Authenticate")
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun buildSoapEnvelope(username: String, password: String, bodyXml: String): String {
        val securityHeader = if (username.isNotBlank()) {
            val nonceBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val created = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())

            val md = MessageDigest.getInstance("SHA-1")
            md.update(nonceBytes)
            md.update(created.toByteArray(Charsets.UTF_8))
            md.update(password.toByteArray(Charsets.UTF_8))
            val passwordDigest = Base64.encodeToString(md.digest(), Base64.NO_WRAP)
            val nonceBase64 = Base64.encodeToString(nonceBytes, Base64.NO_WRAP)

            """
            <s:Header>
                <wsse:Security s:mustUnderstand="1" xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd" xmlns:wsu="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">
                    <wsse:UsernameToken>
                        <wsse:Username>${escapeXml(username)}</wsse:Username>
                        <wsse:Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$passwordDigest</wsse:Password>
                        <wsse:Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">$nonceBase64</wsse:Nonce>
                        <wsu:Created>$created</wsu:Created>
                    </wsse:UsernameToken>
                </wsse:Security>
            </s:Header>
            """.trimIndent()
        } else {
            ""
        }

        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">
    $securityHeader
    <s:Body>
        $bodyXml
    </s:Body>
</s:Envelope>"""
    }

    private fun buildDigestAuthHeader(
        wwwAuthenticate: String,
        method: String,
        uri: String,
        username: String,
        password: String
    ): String {
        val realm = parseDigestParam(wwwAuthenticate, "realm").orEmpty()
        val nonce = parseDigestParam(wwwAuthenticate, "nonce").orEmpty()
        val qop = parseDigestParam(wwwAuthenticate, "qop")
        val opaque = parseDigestParam(wwwAuthenticate, "opaque")

        val ha1 = md5Hex("$username:$realm:$password")
        val ha2 = md5Hex("$method:$uri")
        val cnonce = "%08x".format(SecureRandom().nextInt())
        val nc = "00000001"

        val response = if (qop != null && qop.contains("auth", ignoreCase = true)) {
            md5Hex("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
        } else {
            md5Hex("$ha1:$nonce:$ha2")
        }

        val sb = StringBuilder()
        sb.append("Digest username=\"$username\", ")
        sb.append("realm=\"$realm\", ")
        sb.append("nonce=\"$nonce\", ")
        sb.append("uri=\"$uri\", ")
        if (qop != null && qop.contains("auth", ignoreCase = true)) {
            sb.append("qop=auth, nc=$nc, cnonce=\"$cnonce\", ")
        }
        if (opaque != null) {
            sb.append("opaque=\"$opaque\", ")
        }
        sb.append("response=\"$response\"")
        return sb.toString()
    }

    private fun parseDigestParam(header: String, key: String): String? {
        val quotedRegex = Regex("""$key="([^"]*)"""")
        quotedRegex.find(header)?.groupValues?.getOrNull(1)?.let { return it }
        val unquotedRegex = Regex("""$key=([^,\s]+)""")
        return unquotedRegex.find(header)?.groupValues?.getOrNull(1)
    }

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun extractTagValue(xml: String, tagName: String): String? {
        val regex = Regex("""<(?:[a-zA-Z0-9_-]+:)?$tagName[^>]*>([^<]+)</(?:[a-zA-Z0-9_-]+:)?$tagName>""")
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractAttributeValue(xml: String, tagName: String, attrName: String): String? {
        val regex = Regex("""<(?:[a-zA-Z0-9_-]+:)?$tagName[^>]*\b$attrName="([^"]+)"""")
        return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun escapeXml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
}
