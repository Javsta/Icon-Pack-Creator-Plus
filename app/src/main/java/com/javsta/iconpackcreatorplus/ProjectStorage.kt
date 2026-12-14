package com.javsta.iconpackcreatorplus

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SavedProjectConfig(
    val packName: String,
    val generatedPackageName: String,
    val generatedActivityName: String,
    val versionCode: Int,
    val versionName: String,
    val packLauncherIconUri: Uri?,
    val mappings: Map<String, IconMapping>,
    val dynamicCalendar: DynamicCalendarConfig = DynamicCalendarConfig(),
    val dynamicClock: DynamicClockConfig = DynamicClockConfig()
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

    fun exportProjectBackupZip(context: Context, destZipUri: Uri) {
        val current = loadProject(context)
        val addedEntries = mutableSetOf<String>()

        context.contentResolver.openOutputStream(destZipUri)?.use { rawOut ->
            ZipOutputStream(rawOut).use { zos ->
                var launcherEntryName = ""
                current.packLauncherIconUri?.let { uri ->
                    val file = File(uri.path ?: "")
                    if (file.exists()) {
                        launcherEntryName = "icons/pack_launcher_${file.name}"
                        if (addedEntries.add(launcherEntryName)) {
                            zos.putNextEntry(ZipEntry(launcherEntryName))
                            file.inputStream().use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }

                val mappingsArray = JSONArray()
                for (mapping in current.mappings.values) {
                    var iconEntryName = ""
                    mapping.imageUri?.let { uri ->
                        val file = File(uri.path ?: "")
                        if (file.exists()) {
                            iconEntryName = "icons/${file.name}"
                            if (addedEntries.add(iconEntryName)) {
                                zos.putNextEntry(ZipEntry(iconEntryName))
                                file.inputStream().use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    }

                    val targetsArray = JSONArray()
                    for (t in mapping.targets) {
                        targetsArray.put(
                            JSONObject().apply {
                                put("packageName", t.packageName)
                                put("activityName", t.activityName)
                            }
                        )
                    }

                    mappingsArray.put(
                        JSONObject().apply {
                            put("appId", mapping.appId)
                            put("appName", mapping.appName)
                            put("drawableName", mapping.drawableName)
                            put("zipIconPath", iconEntryName)
                            put("targets", targetsArray)
                        }
                    )
                }

                // Exportar Calendario Dinámico
                val calendarDaysObj = JSONObject()
                for ((day, uri) in current.dynamicCalendar.dayUris) {
                    val file = File(uri.path ?: "")
                    if (file.exists()) {
                        val calEntryName = "icons/cal_day_${day}_${file.name}"
                        if (addedEntries.add(calEntryName)) {
                            zos.putNextEntry(ZipEntry(calEntryName))
                            file.inputStream().use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                        calendarDaysObj.put(day.toString(), calEntryName)
                    }
                }

                val calendarTargetsArray = JSONArray()
                for (t in current.dynamicCalendar.targets) {
                    calendarTargetsArray.put(
                        JSONObject().apply {
                            put("packageName", t.packageName)
                            put("activityName", t.activityName)
                        }
                    )
                }

                val calendarJson = JSONObject().apply {
                    put("prefix", current.dynamicCalendar.prefix)
                    put("days", calendarDaysObj)
                    put("targets", calendarTargetsArray)
                }

                // Exportar Reloj Dinámico (5 capas)
                fun packClockLayer(uri: Uri?, tag: String): String {
                    val file = File(uri?.path ?: return "")
                    if (!file.exists()) return ""
                    val entryName = "icons/clock_${tag}_${file.name}"
                    if (addedEntries.add(entryName)) {
                        zos.putNextEntry(ZipEntry(entryName))
                        file.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                    return entryName
                }

                val clockTargetsArray = JSONArray()
                for (t in current.dynamicClock.targets) {
                    clockTargetsArray.put(
                        JSONObject().apply {
                            put("packageName", t.packageName)
                            put("activityName", t.activityName)
                        }
                    )
                }

                val clockJson = JSONObject().apply {
                    put("zipBgPath", packClockLayer(current.dynamicClock.backgroundUri, "bg"))
                    put("zipHourPath", packClockLayer(current.dynamicClock.hourUri, "hour"))
                    put("zipMinutePath", packClockLayer(current.dynamicClock.minuteUri, "minute"))
                    put("zipSecondPath", packClockLayer(current.dynamicClock.secondUri, "second"))
                    put("zipCenterPath", packClockLayer(current.dynamicClock.centerUri, "center"))
                    put("targets", clockTargetsArray)
                }

                val backupJson = JSONObject().apply {
                    put("backupVersion", 4)
                    put("packName", current.packName)
                    put("generatedPackageName", current.generatedPackageName)
                    put("generatedActivityName", current.generatedActivityName)
                    put("versionCode", current.versionCode)
                    put("versionName", current.versionName)
                    put("zipLauncherIconPath", launcherEntryName)
                    put("mappings", mappingsArray)
                    put("dynamicCalendar", calendarJson)
                    put("dynamicClock", clockJson)
                }

                zos.putNextEntry(ZipEntry(STATE_FILE))
                zos.write(backupJson.toString(2).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        } ?: throw IllegalStateException("No se pudo abrir el archivo destino para guardar el respaldo.")
    }

    fun restoreProjectBackupZip(context: Context, sourceZipUri: Uri): SavedProjectConfig {
        val tempDir = File(context.cacheDir, "restore_backup_${System.currentTimeMillis()}")
        if (tempDir.exists()) tempDir.deleteRecursively()
        tempDir.mkdirs()

        try {
            context.contentResolver.openInputStream(sourceZipUri)?.use { rawIn ->
                ZipInputStream(rawIn).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val outFile = File(tempDir, entry.name)
                            if (!outFile.canonicalPath.startsWith(tempDir.canonicalPath)) {
                                throw SecurityException("Entrada ZIP inválida: ${entry.name}")
                            }
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                zis.copyTo(out)
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
            } ?: throw IllegalStateException("No se pudo leer el archivo ZIP seleccionado.")

            val stateJsonFile = File(tempDir, STATE_FILE)
            if (!stateJsonFile.exists()) {
                throw IllegalArgumentException("El archivo ZIP no contiene un proyecto válido de Icon Pack Plus.")
            }

            val root = JSONObject(stateJsonFile.readText(Charsets.UTF_8))
            clearProject(context)

            val iconsDir = File(context.filesDir, ICONS_DIR)
            if (!iconsDir.exists()) iconsDir.mkdirs()

            val packName = root.optString("packName", "Mi Paquete Plus")
            val genPkg = root.optString("generatedPackageName", "com.javsta.mipaqueteplus")
            val genAct = root.optString("generatedActivityName", ".MainActivity")
            val verCode = root.optInt("versionCode", 1).coerceAtLeast(1)
            val verName = root.optString("versionName", "1.0").ifBlank { "1.0" }

            var restoredPackLauncherUri: Uri? = null
            val zipLauncherPath = root.optString("zipLauncherIconPath", "")
            if (zipLauncherPath.isNotEmpty()) {
                val extractedLauncher = File(tempDir, zipLauncherPath)
                if (extractedLauncher.exists()) {
                    val destLauncher = File(iconsDir, "pack_launcher_icon_${System.currentTimeMillis()}.png")
                    extractedLauncher.copyTo(destLauncher, overwrite = true)
                    restoredPackLauncherUri = Uri.fromFile(destLauncher)
                }
            }

            val restoredMappings = mutableMapOf<String, IconMapping>()
            val mappingsArray = root.optJSONArray("mappings") ?: JSONArray()
            for (i in 0 until mappingsArray.length()) {
                val obj = mappingsArray.getJSONObject(i)
                val appId = obj.getString("appId")
                val appName = obj.optString("appName", "")
                val drawableName = obj.getString("drawableName")
                val zipIconPath = obj.optString("zipIconPath", "")

                var restoredIconUri: Uri? = null
                if (zipIconPath.isNotEmpty()) {
                    val extractedIcon = File(tempDir, zipIconPath)
                    if (extractedIcon.exists()) {
                        val destIcon = File(iconsDir, "${drawableName}_${System.currentTimeMillis()}_$i.png")
                        extractedIcon.copyTo(destIcon, overwrite = true)
                        restoredIconUri = Uri.fromFile(destIcon)
                    }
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

                if (restoredIconUri != null || targetsList.size > 1 || appId.startsWith("custom_")) {
                    restoredMappings[appId] = IconMapping(
                        appId = appId,
                        appName = appName,
                        drawableName = drawableName,
                        imageUri = restoredIconUri,
                        targets = targetsList
                    )
                }
            }

            // Restaurar Calendario Dinámico
            val calObj = root.optJSONObject("dynamicCalendar")
            val restoredCalendar = if (calObj != null) {
                val prefix = calObj.optString("prefix", "ic_calendar_").ifBlank { "ic_calendar_" }
                val daysMap = mutableMapOf<Int, Uri>()
                val daysJson = calObj.optJSONObject("days")
                if (daysJson != null) {
                    val keys = daysJson.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val dayNum = key.toIntOrNull() ?: continue
                        val zipPath = daysJson.optString(key, "")
                        if (dayNum in 1..31 && zipPath.isNotEmpty()) {
                            val extracted = File(tempDir, zipPath)
                            if (extracted.exists()) {
                                val destDay = File(iconsDir, "ic_calendar_day_${dayNum}_${System.currentTimeMillis()}.png")
                                extracted.copyTo(destDay, overwrite = true)
                                daysMap[dayNum] = Uri.fromFile(destDay)
                            }
                        }
                    }
                }
                val calTargets = mutableListOf<ComponentTarget>()
                val calTargetsArr = calObj.optJSONArray("targets") ?: JSONArray()
                for (j in 0 until calTargetsArr.length()) {
                    val tObj = calTargetsArr.getJSONObject(j)
                    calTargets.add(
                        ComponentTarget(
                            packageName = tObj.getString("packageName"),
                            activityName = tObj.getString("activityName")
                        )
                    )
                }
                DynamicCalendarConfig(
                    prefix = prefix,
                    dayUris = daysMap,
                    targets = calTargets
                )
            } else {
                DynamicCalendarConfig()
            }

            // Restaurar Reloj Dinámico (5 capas)
            val clockObj = root.optJSONObject("dynamicClock")
            val restoredClock = if (clockObj != null) {
                fun unpackClockLayer(jsonKey: String, prefixName: String): Uri? {
                    val zipPath = clockObj.optString(jsonKey, "")
                    if (zipPath.isEmpty()) return null
                    val extracted = File(tempDir, zipPath)
                    if (!extracted.exists()) return null
                    val dest = File(iconsDir, "${prefixName}_${System.currentTimeMillis()}.png")
                    extracted.copyTo(dest, overwrite = true)
                    return Uri.fromFile(dest)
                }

                val clockTargets = mutableListOf<ComponentTarget>()
                val clockTargetsArr = clockObj.optJSONArray("targets") ?: JSONArray()
                for (j in 0 until clockTargetsArr.length()) {
                    val tObj = clockTargetsArr.getJSONObject(j)
                    clockTargets.add(
                        ComponentTarget(
                            packageName = tObj.getString("packageName"),
                            activityName = tObj.getString("activityName")
                        )
                    )
                }

                DynamicClockConfig(
                    backgroundUri = unpackClockLayer("zipBgPath", "ic_clock_bg"),
                    hourUri = unpackClockLayer("zipHourPath", "ic_clock_hour"),
                    minuteUri = unpackClockLayer("zipMinutePath", "ic_clock_minute"),
                    secondUri = unpackClockLayer("zipSecondPath", "ic_clock_second"),
                    centerUri = unpackClockLayer("zipCenterPath", "ic_clock_center"),
                    targets = clockTargets
                )
            } else {
                DynamicClockConfig()
            }

            saveProject(
                context = context,
                packName = packName,
                generatedPackageName = genPkg,
                generatedActivityName = genAct,
                versionCode = verCode,
                versionName = verName,
                packLauncherIconUri = restoredPackLauncherUri,
                mappings = restoredMappings,
                dynamicCalendar = restoredCalendar,
                dynamicClock = restoredClock
            )

            return loadProject(context)
        } finally {
            tempDir.deleteRecursively()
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
        mappings: Map<String, IconMapping>,
        dynamicCalendar: DynamicCalendarConfig = DynamicCalendarConfig(),
        dynamicClock: DynamicClockConfig = DynamicClockConfig()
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

            val daysObj = JSONObject()
            for ((day, uri) in dynamicCalendar.dayUris) {
                if (day in 1..31) {
                    daysObj.put(day.toString(), uri.toString())
                }
            }
            val calTargetsArray = JSONArray()
            for (t in dynamicCalendar.targets) {
                calTargetsArray.put(
                    JSONObject().apply {
                        put("packageName", t.packageName)
                        put("activityName", t.activityName)
                    }
                )
            }
            put(
                "dynamicCalendar",
                JSONObject().apply {
                    put("prefix", dynamicCalendar.prefix)
                    put("days", daysObj)
                    put("targets", calTargetsArray)
                }
            )

            val clockTargetsArray = JSONArray()
            for (t in dynamicClock.targets) {
                clockTargetsArray.put(
                    JSONObject().apply {
                        put("packageName", t.packageName)
                        put("activityName", t.activityName)
                    }
                )
            }
            put(
                "dynamicClock",
                JSONObject().apply {
                    put("backgroundUri", dynamicClock.backgroundUri?.toString() ?: "")
                    put("hourUri", dynamicClock.hourUri?.toString() ?: "")
                    put("minuteUri", dynamicClock.minuteUri?.toString() ?: "")
                    put("secondUri", dynamicClock.secondUri?.toString() ?: "")
                    put("centerUri", dynamicClock.centerUri?.toString() ?: "")
                    put("targets", clockTargetsArray)
                }
            )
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
                mappings = emptyMap(),
                dynamicCalendar = DynamicCalendarConfig(),
                dynamicClock = DynamicClockConfig()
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

                if (parsedUri != null || targetsList.size > 1 || appId.startsWith("custom_")) {
                    loadedMappings[appId] = IconMapping(
                        appId = appId,
                        appName = appName,
                        drawableName = drawableName,
                        imageUri = parsedUri,
                        targets = targetsList
                    )
                }
            }

            val calObj = root.optJSONObject("dynamicCalendar")
            val loadedCalendar = if (calObj != null) {
                val prefix = calObj.optString("prefix", "ic_calendar_").ifBlank { "ic_calendar_" }
                val daysMap = mutableMapOf<Int, Uri>()
                val daysJson = calObj.optJSONObject("days")
                if (daysJson != null) {
                    val keys = daysJson.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val dayNum = key.toIntOrNull() ?: continue
                        val uriStr = daysJson.optString(key, "")
                        if (dayNum in 1..31 && uriStr.isNotEmpty()) {
                            val uri = Uri.parse(uriStr)
                            if (uri.scheme == "file" && File(uri.path ?: "").exists()) {
                                daysMap[dayNum] = uri
                            }
                        }
                    }
                }
                val calTargets = mutableListOf<ComponentTarget>()
                val calTargetsArr = calObj.optJSONArray("targets") ?: JSONArray()
                for (j in 0 until calTargetsArr.length()) {
                    val tObj = calTargetsArr.getJSONObject(j)
                    calTargets.add(
                        ComponentTarget(
                            packageName = tObj.getString("packageName"),
                            activityName = tObj.getString("activityName")
                        )
                    )
                }
                DynamicCalendarConfig(
                    prefix = prefix,
                    dayUris = daysMap,
                    targets = calTargets
                )
            } else {
                DynamicCalendarConfig()
            }

            val clockObj = root.optJSONObject("dynamicClock")
            val loadedClock = if (clockObj != null) {
                fun parseFileUri(key: String): Uri? {
                    val str = clockObj.optString(key, "")
                    if (str.isEmpty()) return null
                    val uri = Uri.parse(str)
                    return if (uri.scheme == "file" && File(uri.path ?: "").exists()) uri else null
                }

                val clockTargets = mutableListOf<ComponentTarget>()
                val clockTargetsArr = clockObj.optJSONArray("targets") ?: JSONArray()
                for (j in 0 until clockTargetsArr.length()) {
                    val tObj = clockTargetsArr.getJSONObject(j)
                    clockTargets.add(
                        ComponentTarget(
                            packageName = tObj.getString("packageName"),
                            activityName = tObj.getString("activityName")
                        )
                    )
                }

                DynamicClockConfig(
                    backgroundUri = parseFileUri("backgroundUri"),
                    hourUri = parseFileUri("hourUri"),
                    minuteUri = parseFileUri("minuteUri"),
                    secondUri = parseFileUri("secondUri"),
                    centerUri = parseFileUri("centerUri"),
                    targets = clockTargets
                )
            } else {
                DynamicClockConfig()
            }

            SavedProjectConfig(
                packName = packName,
                generatedPackageName = genPkg,
                generatedActivityName = genAct,
                versionCode = verCode,
                versionName = verName,
                packLauncherIconUri = parsedPackIconUri,
                mappings = loadedMappings,
                dynamicCalendar = loadedCalendar,
                dynamicClock = loadedClock
            )
        } catch (e: Exception) {
            SavedProjectConfig(
                packName = "Mi Paquete Plus",
                generatedPackageName = "com.javsta.mipaqueteplus",
                generatedActivityName = ".MainActivity",
                versionCode = 1,
                versionName = "1.0",
                packLauncherIconUri = null,
                mappings = emptyMap(),
                dynamicCalendar = DynamicCalendarConfig(),
                dynamicClock = DynamicClockConfig()
            )
        }
    }
}
