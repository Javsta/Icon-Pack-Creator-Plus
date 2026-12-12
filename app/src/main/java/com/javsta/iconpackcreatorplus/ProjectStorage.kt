package com.javsta.iconpackcreatorplus

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class SavedProjectConfig(
    val packName: String,
    val generatedPackageName: String,
    val generatedActivityName: String,
    val versionCode: Int,
    val versionName: String,
    val packLauncherIconUri: Uri?,
    val mappings: Map<String, IconMapping>
)

object ProjectStorage {
    private const val STATE_FILE = "project_state.json"
    private const val ICONS_DIR = "saved_icons"

    fun copyIconToInternalStorage(context: Context, sourceUri: Uri, drawableName: String): Uri {
        if (sourceUri.scheme == "file") {
            val existing = File(sourceUri.path ?: "")
            if (existing.exists() && existing.parentFile?.name == ICONS_DIR) {
                return sourceUri
            }
        }

        val dir = File(context.filesDir, ICONS_DIR)
        if (!dir.exists()) dir.mkdirs()

        val destFile = File(dir, "${drawableName}_${System.currentTimeMillis()}.png")
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        }

        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith("${drawableName}_") && file.absolutePath != destFile.absolutePath) {
                file.delete()
            }
        }

        return Uri.fromFile(destFile)
    }

    fun clearProject(context: Context) {
        val stateFile = File(context.filesDir, STATE_FILE)
        if (stateFile.exists()) {
            stateFile.delete()
        }
        val iconsDir = File(context.filesDir, ICONS_DIR)
        if (iconsDir.exists()) {
            iconsDir.deleteRecursively()
        }
    }

    fun saveProject(
        context: Context,
        packName: String,
        generatedPackageName: String,
        generatedActivityName: String,
        versionCode: Int,
        versionName: String,
        packLauncherIconUri: Uri?,
        mappings: Map<String, IconMapping>
    ) {
        val root = JSONObject().apply {
            put("packName", packName)
            put("generatedPackageName", generatedPackageName)
            put("generatedActivityName", generatedActivityName)
            put("versionCode", versionCode)
            put("versionName", versionName)
            put("packLauncherIconUri", packLauncherIconUri?.toString() ?: "")

            val mappingsArray = JSONArray()
            for (mapping in mappings.values) {
                val obj = JSONObject().apply {
                    put("appId", mapping.appId)
                    put("appName", mapping.appName)
                    put("drawableName", mapping.drawableName)
                    put("imageUri", mapping.imageUri?.toString() ?: "")

                    val targetsArray = JSONArray()
                    for (t in mapping.targets) {
                        targetsArray.put(
                            JSONObject().apply {
                                put("packageName", t.packageName)
                                put("activityName", t.activityName)
                            }
                        )
                    }
                    put("targets", targetsArray)
                }
                mappingsArray.put(obj)
            }
            put("mappings", mappingsArray)
        }

        File(context.filesDir, STATE_FILE).writeText(root.toString(), Charsets.UTF_8)
    }

    fun loadProject(context: Context): SavedProjectConfig {
        val file = File(context.filesDir, STATE_FILE)
        if (!file.exists()) {
            return SavedProjectConfig(
                packName = "Mi Paquete Plus",
                generatedPackageName = "com.javsta.mipaqueteplus",
                generatedActivityName = ".MainActivity",
                versionCode = 1,
                versionName = "1.0",
                packLauncherIconUri = null,
                mappings = emptyMap()
            )
        }

        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val packName = root.optString("packName", "Mi Paquete Plus")
            val genPkg = root.optString("generatedPackageName", "com.javsta.mipaqueteplus")
            val genAct = root.optString("generatedActivityName", ".MainActivity")
            val verCode = root.optInt("versionCode", 1).coerceAtLeast(1)
            val verName = root.optString("versionName", "1.0").ifBlank { "1.0" }
            val packIconStr = root.optString("packLauncherIconUri", "")
            val parsedPackIconUri = if (packIconStr.isNotEmpty()) {
                val uri = Uri.parse(packIconStr)
                if (uri.scheme == "file" && File(uri.path ?: "").exists()) uri else null
            } else {
                null
            }

            val loadedMappings = mutableMapOf<String, IconMapping>()
            val mappingsArray = root.optJSONArray("mappings") ?: JSONArray()

            for (i in 0 until mappingsArray.length()) {
                val obj = mappingsArray.getJSONObject(i)
                val appId = obj.getString("appId")
                val appName = obj.getString("appName")
                val drawableName = obj.getString("drawableName")
                val uriStr = obj.optString("imageUri", "")

                val parsedUri = if (uriStr.isNotEmpty()) {
                    val uri = Uri.parse(uriStr)
                    if (uri.scheme == "file" && File(uri.path ?: "").exists()) uri else null
                } else {
                    null
                }

                val targetsList = mutableListOf<ComponentTarget>()
                val targetsArray = obj.optJSONArray("targets") ?: JSONArray()
                for (j in 0 until targetsArray.length()) {
                    val tObj = targetsArray.getJSONObject(j)
                    targetsList.add(
                        ComponentTarget(
                            packageName = tObj.getString("packageName"),
                            activityName = tObj.getString("activityName")
                        )
                    )
                }

                if (parsedUri != null || targetsList.size > 1) {
                    loadedMappings[appId] = IconMapping(
                        appId = appId,
                        appName = appName,
                        drawableName = drawableName,
                        imageUri = parsedUri,
                        targets = targetsList
                    )
                }
            }

            SavedProjectConfig(
                packName = packName,
                generatedPackageName = genPkg,
                generatedActivityName = genAct,
                versionCode = verCode,
                versionName = verName,
                packLauncherIconUri = parsedPackIconUri,
                mappings = loadedMappings
            )
        } catch (e: Exception) {
            SavedProjectConfig(
                packName = "Mi Paquete Plus",
                generatedPackageName = "com.javsta.mipaqueteplus",
                generatedActivityName = ".MainActivity",
                versionCode = 1,
                versionName = "1.0",
                packLauncherIconUri = null,
                mappings = emptyMap()
            )
        }
    }
}
