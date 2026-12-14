package com.local.v380lite.data

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class CameraRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("v380_lite_prefs", Context.MODE_PRIVATE)
    private val keyCameras = "cameras_json"

    private val _cameras = MutableStateFlow<List<CameraConfig>>(emptyList())
    val cameras: StateFlow<List<CameraConfig>> = _cameras.asStateFlow()

    init {
        _cameras.value = loadFromPrefs()
    }

    fun upsertCamera(camera: CameraConfig) {
        val current = _cameras.value.toMutableList()
        val index = current.indexOfFirst { it.id == camera.id }
        if (index >= 0) {
            current[index] = camera
        } else {
            current.add(camera)
        }
        saveToPrefs(current)
        _cameras.value = current
    }

    fun deleteCamera(cameraId: String) {
        val updated = _cameras.value.filterNot { it.id == cameraId }
        saveToPrefs(updated)
        _cameras.value = updated
    }

    fun updateTransport(cameraId: String, protocol: TransportProtocol) {
        val current = _cameras.value.toMutableList()
        val idx = current.indexOfFirst { it.id == cameraId }
        if (idx >= 0) {
            current[idx] = current[idx].copy(preferredTransport = protocol)
            saveToPrefs(current)
            _cameras.value = current
        }
    }

    fun addPreset(cameraId: String, preset: PtzPreset) {
        val current = _cameras.value.toMutableList()
        val idx = current.indexOfFirst { it.id == cameraId }
        if (idx >= 0) {
            val existing = current[idx].presets.filterNot { it.token == preset.token }
            current[idx] = current[idx].copy(presets = existing + preset)
            saveToPrefs(current)
            _cameras.value = current
        }
    }

    fun renamePreset(cameraId: String, token: String, newName: String) {
        val current = _cameras.value.toMutableList()
        val idx = current.indexOfFirst { it.id == cameraId }
        if (idx >= 0) {
            val updatedPresets = current[idx].presets.map {
                if (it.token == token) it.copy(name = newName) else it
            }
            current[idx] = current[idx].copy(presets = updatedPresets)
            saveToPrefs(current)
            _cameras.value = current
        }
    }

    fun deletePreset(cameraId: String, token: String) {
        val current = _cameras.value.toMutableList()
        val idx = current.indexOfFirst { it.id == cameraId }
        if (idx >= 0) {
            val updatedPresets = current[idx].presets.filterNot { it.token == token }
            current[idx] = current[idx].copy(presets = updatedPresets)
            saveToPrefs(current)
            _cameras.value = current
        }
    }

    fun getRecordingsDir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        val dir = File(base, "V380LiteCam")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listRecordings(): List<RecordedClip> {
        val dir = getRecordingsDir()
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("mp4", ignoreCase = true) && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.map {
                RecordedClip(
                    fileName = it.name,
                    filePath = it.absolutePath,
                    sizeBytes = it.length(),
                    lastModifiedMs = it.lastModified()
                )
            }
            ?: emptyList()
    }

    fun deleteRecording(filePath: String): Boolean {
        val file = File(filePath)
        return file.exists() && file.delete()
    }

    private fun saveToPrefs(list: List<CameraConfig>) {
        val array = JSONArray()
        for (cam in list) {
            val presetsArr = JSONArray()
            for (preset in cam.presets) {
                presetsArr.put(
                    JSONObject().apply {
                        put("token", preset.token)
                        put("name", preset.name)
                    }
                )
            }
            array.put(
                JSONObject().apply {
                    put("id", cam.id)
                    put("name", cam.name)
                    put("ipAddress", cam.ipAddress)
                    put("rtspPort", cam.rtspPort)
                    put("onvifPort", cam.onvifPort)
                    put("username", cam.username)
                    put("password", cam.password)
                    put("cameraType", cam.cameraType.name)
                    put("customRtspPath", cam.customRtspPath)
                    put("customLens2RtspPath", cam.customLens2RtspPath)
                    put("preferredTransport", cam.preferredTransport.name)
                    put("presets", presetsArr)
                }
            )
        }
        prefs.edit().putString(keyCameras, array.toString()).apply()
    }

    private fun loadFromPrefs(): List<CameraConfig> {
        val raw = prefs.getString(keyCameras, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<CameraConfig>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val presetsList = mutableListOf<PtzPreset>()
                val presetsArr = obj.optJSONArray("presets")
                if (presetsArr != null) {
                    for (j in 0 until presetsArr.length()) {
                        val pObj = presetsArr.getJSONObject(j)
                        presetsList.add(
                            PtzPreset(
                                token = pObj.optString("token"),
                                name = pObj.optString("name")
                            )
                        )
                    }
                }
                result.add(
                    CameraConfig(
                        id = obj.optString("id"),
                        name = obj.optString("name"),
                        ipAddress = obj.optString("ipAddress"),
                        rtspPort = obj.optInt("rtspPort", 554),
                        onvifPort = obj.optInt("onvifPort", 8899),
                        username = obj.optString("username", "admin"),
                        password = obj.optString("password", ""),
                        cameraType = runCatching {
                            CameraType.valueOf(obj.optString("cameraType", CameraType.SINGLE_LENS.name))
                        }.getOrDefault(CameraType.SINGLE_LENS),
                        customRtspPath = obj.optString("customRtspPath", ""),
                        customLens2RtspPath = obj.optString("customLens2RtspPath", ""),
                        preferredTransport = runCatching {
                            TransportProtocol.valueOf(
                                obj.optString("preferredTransport", TransportProtocol.TCP.name)
                            )
                        }.getOrDefault(TransportProtocol.TCP),
                        presets = presetsList
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }
}