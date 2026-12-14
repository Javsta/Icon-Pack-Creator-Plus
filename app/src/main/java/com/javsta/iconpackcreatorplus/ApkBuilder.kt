package com.javsta.iconpackcreatorplus

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.android.apksig.ApkSigner
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ComponentTarget(
    val packageName: String,
    val activityName: String
) {
    fun normalizedActivity(): String {
        val pkg = packageName.trim()
        val act = activityName.trim()
        return if (act.startsWith(".")) "$pkg$act" else act
    }

    fun toComponentInfo(): String = "ComponentInfo{${packageName.trim()}/${normalizedActivity()}}"
}

data class IconMapping(
    val appId: String,
    val appName: String,
    val drawableName: String,
    val imageUri: Uri?,
    val targets: List<ComponentTarget>
)

data class DynamicCalendarConfig(
    val prefix: String = "ic_calendar_",
    val dayUris: Map<Int, Uri> = emptyMap(),
    val targets: List<ComponentTarget> = emptyList()
)

data class DynamicClockConfig(
    val backgroundUri: Uri? = null,
    val hourUri: Uri? = null,
    val minuteUri: Uri? = null,
    val secondUri: Uri? = null,
    val centerUri: Uri? = null,
    val targets: List<ComponentTarget> = emptyList()
)

object ApkBuilder {

    fun buildAndSignIconPackApk(
        context: Context,
        packName: String,
        targetPackageName: String,
        targetActivityName: String,
        versionCode: Int = 1,
        versionName: String = "1.0",
        packLauncherIconUri: Uri?,
        mappings: List<IconMapping>,
        dynamicCalendar: DynamicCalendarConfig = DynamicCalendarConfig(),
        dynamicClock: DynamicClockConfig = DynamicClockConfig()
    ): String {
        val activeMappings = mappings
            .filter { it.imageUri != null && it.targets.isNotEmpty() }
            .mapIndexed { index, item ->
                val cleanResName = item.drawableName
                    .lowercase()
                    .replace(Regex("[^a-z0-9_]"), "_")
                    .let { if (it.isEmpty() || !it[0].isLetter()) "ic_$it" else it }
                item.copy(drawableName = "${cleanResName}_$index")
            }

        val cleanCalendarPrefix = dynamicCalendar.prefix
            .lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
            .let { if (it.isEmpty() || !it[0].isLetter()) "ic_calendar_" else if (it.endsWith("_")) it else "${it}_" }

        val validCalendarDays = dynamicCalendar.dayUris
            .filterKeys { it in 1..31 }
            .toSortedMap()

        val validCalendarTargets = dynamicCalendar.targets
            .filter { it.packageName.isNotBlank() && it.activityName.isNotBlank() }

        val hasActiveCalendar = validCalendarDays.isNotEmpty() && validCalendarTargets.isNotEmpty()

        val validClockTargets = dynamicClock.targets
            .filter { it.packageName.isNotBlank() && it.activityName.isNotBlank() }

        val hasActiveClock = dynamicClock.backgroundUri != null && validClockTargets.isNotEmpty()

        val displayPackName = packName.trim().ifEmpty { "Icon Pack" }
        val safeName = displayPackName.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifEmpty { "IconPack" }
        val outputFileName = "${safeName}.apk"
        val cleanPkg = targetPackageName.trim().ifEmpty { "com.javsta.custom.iconpack" }
        val safeVersionCode = versionCode.coerceAtLeast(1)
        val safeVersionName = versionName.trim().ifEmpty { "1.0" }

        val unsignedApk = File(context.cacheDir, "${safeName}_unsigned.apk")
        val signedCacheApk = File(context.cacheDir, "${safeName}_signed.apk")

        // 1. Extraer plantilla base desde assets
        val templateEntries = mutableMapOf<String, ByteArray>()
        context.assets.open("template.apk").use { input ->
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.name.startsWith("META-INF/")) {
                        templateEntries[entry.name] = zis.readBytes()
                    }
                    entry = zis.nextEntry
                }
            }
        }

        // 2. Icono de lanzamiento del APK generado
        if (packLauncherIconUri != null) {
            decodeToStandardPngBytes(context, packLauncherIconUri, 192)?.let { pngBytes ->
                templateEntries["res/drawable/ic_pack_launcher.png"] = pngBytes
                templateEntries["res/drawable-v4/ic_pack_launcher.png"] = pngBytes
            }
        }

        // 3. Registrar dinámicamente TODOS los drawables + IDs del reloj en resources.arsc
        val iconAssetPaths = linkedMapOf<String, String>()
        for (item in activeMappings) {
            iconAssetPaths[item.drawableName] = "res/drawable-nodpi/${item.drawableName}.png"
        }

        val activeCalendarDrawables = mutableListOf<String>()
        if (hasActiveCalendar) {
            for ((day, uri) in validCalendarDays) {
                val resName = "${cleanCalendarPrefix}$day"
                val pngBytes = decodeToStandardPngBytes(context, uri, 192) ?: continue
                templateEntries["res/drawable-nodpi/${resName}.png"] = pngBytes
                iconAssetPaths[resName] = "res/drawable-nodpi/${resName}.png"
                activeCalendarDrawables.add(resName)
            }
        }

        var clockBgResName = ""
        var clockHourResName = ""
        var clockMinuteResName = ""
        var clockSecondResName = ""
        var clockCenterResName = ""
        var clockHourRotResName = ""
        var clockMinuteRotResName = ""
        var clockSecondRotResName = ""
        var clockHandsLayerResName = ""
        var clockAdaptiveResName = ""
        val activeClockDrawables = mutableListOf<String>()

        if (hasActiveClock) {
            dynamicClock.backgroundUri?.let { uri ->
                decodeToStandardPngBytes(context, uri, 192)?.let { pngBytes ->
                    clockBgResName = "ic_clock_bg"
                    templateEntries["res/drawable-nodpi/${clockBgResName}.png"] = pngBytes
                    iconAssetPaths[clockBgResName] = "res/drawable-nodpi/${clockBgResName}.png"
                    activeClockDrawables.add(clockBgResName)
                }
            }
            if (clockBgResName.isNotEmpty()) {
                dynamicClock.hourUri?.let { uri ->
                    decodeToStandardPngBytes(context, uri, 192)?.let { pngBytes ->
                        clockHourResName = "ic_clock_hour"
                        templateEntries["res/drawable-nodpi/${clockHourResName}.png"] = pngBytes
                        iconAssetPaths[clockHourResName] = "res/drawable-nodpi/${clockHourResName}.png"
                        activeClockDrawables.add(clockHourResName)

                        clockHourRotResName = "ic_clock_hour_rot"
                        iconAssetPaths[clockHourRotResName] = "res/drawable/${clockHourRotResName}.xml"
                    }
                }
                dynamicClock.minuteUri?.let { uri ->
                    decodeToStandardPngBytes(context, uri, 192)?.let { pngBytes ->
                        clockMinuteResName = "ic_clock_minute"
                        templateEntries["res/drawable-nodpi/${clockMinuteResName}.png"] = pngBytes
                        iconAssetPaths[clockMinuteResName] = "res/drawable-nodpi/${clockMinuteResName}.png"
                        activeClockDrawables.add(clockMinuteResName)

                        clockMinuteRotResName = "ic_clock_minute_rot"
                        iconAssetPaths[clockMinuteRotResName] = "res/drawable/${clockMinuteRotResName}.xml"
                    }
                }
                dynamicClock.secondUri?.let { uri ->
                    decodeToStandardPngBytes(context, uri, 192)?.let { pngBytes ->
                        clockSecondResName = "ic_clock_second"
                        templateEntries["res/drawable-nodpi/${clockSecondResName}.png"] = pngBytes
                        iconAssetPaths[clockSecondResName] = "res/drawable-nodpi/${clockSecondResName}.png"
                        activeClockDrawables.add(clockSecondResName)

                        clockSecondRotResName = "ic_clock_second_rot"
                        iconAssetPaths[clockSecondRotResName] = "res/drawable/${clockSecondRotResName}.xml"
                    }
                }
                dynamicClock.centerUri?.let { uri ->
                    decodeToStandardPngBytes(context, uri, 192)?.let { pngBytes ->
                        clockCenterResName = "ic_clock_center"
                        templateEntries["res/drawable-nodpi/${clockCenterResName}.png"] = pngBytes
                        iconAssetPaths[clockCenterResName] = "res/drawable-nodpi/${clockCenterResName}.png"
                        activeClockDrawables.add(clockCenterResName)
                    }
                }

                // Foreground <layer-list> con las manecillas rotables
                clockHandsLayerResName = "ic_clock_hands_layer"
                iconAssetPaths[clockHandsLayerResName] = "res/drawable/${clockHandsLayerResName}.xml"

                // <adaptive-icon> principal requerido por ClockDrawableWrapper de Launcher3 / One4Home
                clockAdaptiveResName = "ic_clock_dynamic"
                iconAssetPaths[clockAdaptiveResName] = "res/drawable/${clockAdaptiveResName}.xml"
            }
        }

        val clockIdNames = if (clockAdaptiveResName.isNotEmpty()) {
            listOf("hour", "minute", "second")
        } else {
            emptyList()
        }

        val assignedDrawableIds = mutableMapOf<String, Int>()
        val assignedIdResourceIds = mutableMapOf<String, Int>()
        val assignedIntIds = mutableMapOf<String, Int>()

        val clockIntegerValues = if (clockAdaptiveResName.isNotEmpty()) {
            val ints = linkedMapOf<String, Int>()
            // Dentro de <adaptive-icon>, el <foreground> es un <layer-list> donde las manecillas empiezan en índice 0
            var nextLayerIdx = 0
            if (clockHourResName.isNotEmpty()) {
                ints["hour_layer_index"] = nextLayerIdx++
            }
            if (clockMinuteResName.isNotEmpty()) {
                ints["minute_layer_index"] = nextLayerIdx++
            }
            if (clockSecondResName.isNotEmpty()) {
                ints["second_layer_index"] = nextLayerIdx++
            }
            ints["default_hour"] = 0
            ints["default_minute"] = 0
            ints["default_second"] = 0
            ints
        } else {
            emptyMap()
        }

        templateEntries["resources.arsc"]?.let { arscBytes ->
            templateEntries["resources.arsc"] = patchResourcesArsc(
                arsc = arscBytes,
                newDrawables = iconAssetPaths,
                newIds = clockIdNames,
                newIntegers = clockIntegerValues,
                appLabelReplacement = displayPackName,
                outDrawableIds = assignedDrawableIds,
                outIdResourceIds = assignedIdResourceIds,
                outIntegerIds = assignedIntIds
            )
        }

        // 4. Construir <rotate> para cada manecilla + <layer-list> foreground + <adaptive-icon>
        if (clockAdaptiveResName.isNotEmpty()) {
            val foregroundLayers = mutableListOf<Pair<Int, Int?>>()

            if (clockHourResName.isNotEmpty()) {
                val hrPngId = assignedDrawableIds[clockHourResName] ?: 0
                val hrRotId = assignedDrawableIds[clockHourRotResName] ?: 0
                if (hrPngId != 0 && hrRotId != 0) {
                    templateEntries["res/drawable/${clockHourRotResName}.xml"] = buildBinaryRotateDrawableXml(hrPngId)
                    foregroundLayers.add(hrRotId to assignedIdResourceIds["hour"])
                }
            }
            if (clockMinuteResName.isNotEmpty()) {
                val minPngId = assignedDrawableIds[clockMinuteResName] ?: 0
                val minRotId = assignedDrawableIds[clockMinuteRotResName] ?: 0
                if (minPngId != 0 && minRotId != 0) {
                    templateEntries["res/drawable/${clockMinuteRotResName}.xml"] = buildBinaryRotateDrawableXml(minPngId)
                    foregroundLayers.add(minRotId to assignedIdResourceIds["minute"])
                }
            }
            if (clockSecondResName.isNotEmpty()) {
                val secPngId = assignedDrawableIds[clockSecondResName] ?: 0
                val secRotId = assignedDrawableIds[clockSecondRotResName] ?: 0
                if (secPngId != 0 && secRotId != 0) {
                    templateEntries["res/drawable/${clockSecondRotResName}.xml"] = buildBinaryRotateDrawableXml(secPngId)
                    foregroundLayers.add(secRotId to assignedIdResourceIds["second"])
                }
            }
            if (clockCenterResName.isNotEmpty()) {
                val ctrId = assignedDrawableIds[clockCenterResName] ?: 0
                if (ctrId != 0) foregroundLayers.add(ctrId to null)
            }

            templateEntries["res/drawable/${clockHandsLayerResName}.xml"] = buildBinaryLayerListXml(foregroundLayers)

            val bgId = assignedDrawableIds[clockBgResName] ?: 0
            val fgLayerId = assignedDrawableIds[clockHandsLayerResName] ?: 0
            if (bgId != 0 && fgLayerId != 0) {
                templateEntries["res/drawable/${clockAdaptiveResName}.xml"] = buildBinaryAdaptiveIconXml(
                    backgroundDrawableId = bgId,
                    foregroundDrawableId = fgLayerId
                )
            }
        }

        // 5. Parchear AndroidManifest.xml binario (cadenas + versionCode + versionName + meta-data Launcher3 clock)
        templateEntries["AndroidManifest.xml"]?.let { manifestBytes ->
            val withStrings = patchBinaryManifestStrings(
                manifestBytes,
                mapOf(
                    "com.javsta.generated.iconpack" to cleanPkg,
                    "CustomIconPackName" to displayPackName
                )
            )
            val withVersion = patchBinaryManifestVersion(
                axml = withStrings,
                newVersionCode = safeVersionCode,
                newVersionName = safeVersionName
            )
            val clockAdaptiveDrawableId = assignedDrawableIds[clockAdaptiveResName] ?: 0
            templateEntries["AndroidManifest.xml"] = if (clockAdaptiveDrawableId != 0) {
                injectLauncher3ClockMetadata(
                    axml = withVersion,
                    clockDrawableId = clockAdaptiveDrawableId,
                    integerIds = assignedIntIds
                )
            } else {
                withVersion
            }
        }

        // 6. Escribir appfilter.xml y drawable.xml
        val effectiveCalendar = if (activeCalendarDrawables.isNotEmpty()) {
            dynamicCalendar.copy(prefix = cleanCalendarPrefix, targets = validCalendarTargets)
        } else {
            DynamicCalendarConfig()
        }

        val effectiveClockTargets = if (clockBgResName.isNotEmpty()) validClockTargets else emptyList()
        val itemClockDrawable = if (clockAdaptiveResName.isNotEmpty()) clockAdaptiveResName else clockBgResName

        val appFilterText = generateAppFilterXml(
            mappings = activeMappings,
            dynamicCalendar = effectiveCalendar,
            clockTargets = effectiveClockTargets,
            clockItemDrawable = itemClockDrawable,
            clockBgRes = clockBgResName,
            clockHourRes = clockHourResName,
            clockMinuteRes = clockMinuteResName,
            clockSecondRes = clockSecondResName,
            clockCenterRes = clockCenterResName
        )
        val drawableText = generateDrawableXml(
            mappings = activeMappings,
            calendarDrawables = activeCalendarDrawables,
            clockDrawables = activeClockDrawables
        )

        templateEntries["assets/appfilter.xml"] = appFilterText.toByteArray(Charsets.UTF_8)
        templateEntries["assets/drawable.xml"] = drawableText.toByteArray(Charsets.UTF_8)
        templateEntries["res/xml/appfilter.xml"] = buildBinaryAppFilterXml(
            mappings = activeMappings,
            dynamicCalendar = effectiveCalendar,
            clockTargets = effectiveClockTargets,
            clockItemDrawable = itemClockDrawable,
            clockBgRes = clockBgResName,
            clockHourRes = clockHourResName,
            clockMinuteRes = clockMinuteResName,
            clockSecondRes = clockSecondResName,
            clockCenterRes = clockCenterResName
        )
        templateEntries["res/xml/drawable.xml"] = buildBinaryDrawableXml(
            mappings = activeMappings,
            calendarDrawables = activeCalendarDrawables,
            clockDrawables = activeClockDrawables
        )

        // 7. Escribir cada PNG real en res/drawable-nodpi/<drawableName>.png
        for (item in activeMappings) {
            val uri = item.imageUri ?: continue
            val pngBytes = decodeToStandardPngBytes(context, uri, 192) ?: continue
            templateEntries["res/drawable-nodpi/${item.drawableName}.png"] = pngBytes
        }

        // 8. Empaquetar APK sin firmar (resources.arsc, classes.dex y .png STORED sin compresión)
        ZipOutputStream(FileOutputStream(unsignedApk)).use { zos ->
            for ((name, data) in templateEntries) {
                val entry = ZipEntry(name)
                if (name == "resources.arsc" || name == "classes.dex" || name.endsWith(".png")) {
                    entry.method = ZipEntry.STORED
                    entry.size = data.size.toLong()
                    entry.compressedSize = data.size.toLong()
                    val crc = CRC32().apply { update(data) }
                    entry.crc = crc.value
                }
                zos.putNextEntry(entry)
                zos.write(data)
                zos.closeEntry()
            }
        }

        // 9. Firmar con Google apksig (v1 + v2 + v3)
        val signerConfig = createSelfSignedSignerConfig()
        val signer = ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedApk)
            .setOutputApk(signedCacheApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
        signer.sign()

        // 10. Guardar en Descargas/IconPackCreatorPlus
        saveToPublicDownloads(context, signedCacheApk, outputFileName)

        unsignedApk.delete()
        signedCacheApk.delete()
        return outputFileName
    }

    /**
     * Genera res/drawable/ic_clock_dynamic.xml (<adaptive-icon>) requerido por ClockDrawableWrapper en Launcher3 / One4Home
     */
    private fun buildBinaryAdaptiveIconXml(
        backgroundDrawableId: Int,
        foregroundDrawableId: Int
    ): ByteArray {
        val fullStringList = listOf(
            "drawable",
            "android",
            "http://schemas.android.com/apk/res/android",
            "adaptive-icon",
            "background",
            "foreground"
        )
        val fullResMap = intArrayOf(
            0x01010199,
            0,
            0,
            0,
            0,
            0
        )

        val spBytes = buildStringPoolChunk(fullStringList)
        val resMapBytes = buildResourceMapChunk(fullResMap)

        val body = ByteArrayOutputStream()
        var line = 2

        val nsStartBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsStartBuf.putShort(0x0100)
        nsStartBuf.putShort(16)
        nsStartBuf.putInt(24)
        nsStartBuf.putInt(line)
        nsStartBuf.putInt(-1)
        nsStartBuf.putInt(1) // "android"
        nsStartBuf.putInt(2) // uri
        body.write(nsStartBuf.array())

        // <adaptive-icon>
        writeStartTagFull(body, line++, -1, 3, emptyList())

        // <background android:drawable="@drawable/ic_clock_bg" />
        writeStartTagFull(
            body,
            line,
            -1,
            4,
            listOf(AxmlAttr(nsIdx = 2, nameIdx = 0, rawValIdx = -1, type = 0x01, data = backgroundDrawableId))
        )
        writeEndTagFull(body, line++, -1, 4)

        // <foreground android:drawable="@drawable/ic_clock_hands_layer" />
        writeStartTagFull(
            body,
            line,
            -1,
            5,
            listOf(AxmlAttr(nsIdx = 2, nameIdx = 0, rawValIdx = -1, type = 0x01, data = foregroundDrawableId))
        )
        writeEndTagFull(body, line++, -1, 5)

        // </adaptive-icon>
        writeEndTagFull(body, line++, -1, 3)

        val nsEndBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsEndBuf.putShort(0x0101)
        nsEndBuf.putShort(16)
        nsEndBuf.putInt(24)
        nsEndBuf.putInt(line)
        nsEndBuf.putInt(-1)
        nsEndBuf.putInt(1)
        nsEndBuf.putInt(2)
        body.write(nsEndBuf.array())

        return wrapXmlDocument(spBytes, resMapBytes, body.toByteArray())
    }

    /**
     * Genera un <rotate> binario de Android para que Launcher3 / One4Home rote la manecilla con setLevel(0..10000)
     */
    private fun buildBinaryRotateDrawableXml(targetDrawableId: Int): ByteArray {
        val fullStringList = listOf(
            "drawable",
            "fromDegrees",
            "toDegrees",
            "pivotX",
            "pivotY",
            "android",
            "http://schemas.android.com/apk/res/android",
            "rotate"
        )
        val fullResMap = intArrayOf(
            0x01010199,
            0x010101b3,
            0x010101b4,
            0x010101b5,
            0x010101b6,
            0,
            0,
            0
        )

        val spBytes = buildStringPoolChunk(fullStringList)
        val resMapBytes = buildResourceMapChunk(fullResMap)

        val body = ByteArrayOutputStream()
        var line = 2

        val nsStartBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsStartBuf.putShort(0x0100)
        nsStartBuf.putShort(16)
        nsStartBuf.putInt(24)
        nsStartBuf.putInt(line)
        nsStartBuf.putInt(-1)
        nsStartBuf.putInt(5) // "android"
        nsStartBuf.putInt(6) // uri
        body.write(nsStartBuf.array())

        // 50% en formato TYPE_FRACTION (0x06): 0x40000001
        val fiftyPercentFraction = 0x40000001

        val attrs = listOf(
            AxmlAttr(nsIdx = 6, nameIdx = 0, rawValIdx = -1, type = 0x01, data = targetDrawableId),
            AxmlAttr(nsIdx = 6, nameIdx = 1, rawValIdx = -1, type = 0x04, data = java.lang.Float.floatToRawIntBits(0f)),
            AxmlAttr(nsIdx = 6, nameIdx = 2, rawValIdx = -1, type = 0x04, data = java.lang.Float.floatToRawIntBits(360f)),
            AxmlAttr(nsIdx = 6, nameIdx = 3, rawValIdx = -1, type = 0x06, data = fiftyPercentFraction),
            AxmlAttr(nsIdx = 6, nameIdx = 4, rawValIdx = -1, type = 0x06, data = fiftyPercentFraction)
        )

        writeStartTagFull(body, line, -1, 7, attrs)
        writeEndTagFull(body, line++, -1, 7)

        val nsEndBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsEndBuf.putShort(0x0101)
        nsEndBuf.putShort(16)
        nsEndBuf.putInt(24)
        nsEndBuf.putInt(line)
        nsEndBuf.putInt(-1)
        nsEndBuf.putInt(5)
        nsEndBuf.putInt(6)
        body.write(nsEndBuf.array())

        return wrapXmlDocument(spBytes, resMapBytes, body.toByteArray())
    }

    /**
     * Genera res/drawable/ic_clock_hands_layer.xml (<layer-list>) binario para el foreground del reloj
     */
    private fun buildBinaryLayerListXml(layers: List<Pair<Int, Int?>>): ByteArray {
        val fullStringList = listOf("id", "drawable", "android", "http://schemas.android.com/apk/res/android", "layer-list", "item")
        val fullResMap = intArrayOf(0x010100d0, 0x01010199, 0, 0, 0, 0)
        val finalSpBytes = buildStringPoolChunk(fullStringList)
        val finalResMapBytes = buildResourceMapChunk(fullResMap)

        val body = ByteArrayOutputStream()
        var line = 2

        val nsStartBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsStartBuf.putShort(0x0100)
        nsStartBuf.putShort(16)
        nsStartBuf.putInt(24)
        nsStartBuf.putInt(line)
        nsStartBuf.putInt(-1)
        nsStartBuf.putInt(2) // "android"
        nsStartBuf.putInt(3) // uri
        body.write(nsStartBuf.array())

        // <layer-list>
        writeStartTagFull(body, line++, -1, 4, emptyList())

        for ((drawableId, itemId) in layers) {
            val attrs = mutableListOf<AxmlAttr>()
            if (itemId != null && itemId != 0) {
                attrs.add(AxmlAttr(nsIdx = 3, nameIdx = 0, rawValIdx = -1, type = 0x01, data = itemId))
            }
            attrs.add(AxmlAttr(nsIdx = 3, nameIdx = 1, rawValIdx = -1, type = 0x01, data = drawableId))
            writeStartTagFull(body, line, -1, 5, attrs)
            writeEndTagFull(body, line++, -1, 5)
        }

        // </layer-list>
        writeEndTagFull(body, line++, -1, 4)

        // Namespace end
        val nsEndBuf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        nsEndBuf.putShort(0x0101)
        nsEndBuf.putShort(16)
        nsEndBuf.putInt(24)
        nsEndBuf.putInt(line)
        nsEndBuf.putInt(-1)
        nsEndBuf.putInt(2)
        nsEndBuf.putInt(3)
        body.write(nsEndBuf.array())

        return wrapXmlDocument(finalSpBytes, finalResMapBytes, body.toByteArray())
    }

    /**
     * Inyecta los <meta-data> de reloj dinámico de Launcher3 / One4Home / Lawnchair dentro de <application>
     */
    private fun injectLauncher3ClockMetadata(
        axml: ByteArray,
        clockDrawableId: Int,
        integerIds: Map<String, Int>
    ): ByteArray {
        val buf = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getShort(0).toInt() != 0x0003) return axml
        val headerSize = buf.getShort(2).toInt()

        val spOffset = headerSize
        if (buf.getShort(spOffset).toInt() != 0x0001) return axml
        val spChunkSize = buf.getInt(spOffset + 4)
        val styleCount = buf.getInt(spOffset + 12)
        val flags = buf.getInt(spOffset + 16)
        val stylesStart = buf.getInt(spOffset + 24)
        if ((flags and (1 shl 8)) == 0) return axml

        val origStrings = readStringPool(axml, spOffset)
        val restOfFile = axml.copyOfRange(spOffset + spChunkSize, axml.size)
        val restBuf = ByteBuffer.wrap(restOfFile).order(ByteOrder.LITTLE_ENDIAN)

        var origResIds = IntArray(0)
        var cursor = 0
        while (cursor + 8 <= restOfFile.size) {
            val cType = restBuf.getShort(cursor).toInt() and 0xFFFF
            val cSize = restBuf.getInt(cursor + 4)
            if (cSize <= 0 || cursor + cSize > restOfFile.size) break
            if (cType == 0x0180) {
                val count = (cSize - 8) / 4
                origResIds = IntArray(count) { i -> restBuf.getInt(cursor + 8 + i * 4) }
                break
            }
            cursor += cSize
        }

        val strings = origStrings.toMutableList()
        val resIds = origResIds.toMutableList()

        fun ensureStr(s: String): Int {
            val existing = strings.indexOf(s)
            if (existing >= 0) return existing
            strings.add(s)
            return strings.size - 1
        }

        val androidNsIdx = ensureStr("http://schemas.android.com/apk/res/android")
        val metaDataTagIdx = ensureStr("meta-data")

        val metaEntries = mutableListOf<Pair<Int, Int>>()
        metaEntries.add(ensureStr("com.android.launcher3.LEVEL_PER_TICK_ICON_ROUND") to clockDrawableId)

        integerIds["hour_layer_index"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.HOUR_LAYER_INDEX") to resId)
        }
        integerIds["minute_layer_index"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.MINUTE_LAYER_INDEX") to resId)
        }
        integerIds["second_layer_index"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.SECOND_LAYER_INDEX") to resId)
        }
        integerIds["default_hour"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.DEFAULT_HOUR") to resId)
        }
        integerIds["default_minute"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.DEFAULT_MINUTE") to resId)
        }
        integerIds["default_second"]?.let { resId ->
            metaEntries.add(ensureStr("com.android.launcher3.DEFAULT_SECOND") to resId)
        }

        var nameAttrIdx = resIds.indexOf(0x01010003)
        var resourceAttrIdx = resIds.indexOf(0x01010025)

        if (nameAttrIdx < 0) {
            nameAttrIdx = strings.indexOf("name").takeIf { it >= 0 } ?: ensureStr("name")
            while (resIds.size <= nameAttrIdx) resIds.add(0)
            resIds[nameAttrIdx] = 0x01010003
        }
        if (resourceAttrIdx < 0) {
            resourceAttrIdx = strings.indexOf("resource").takeIf { it >= 0 } ?: ensureStr("resource")
            while (resIds.size <= resourceAttrIdx) resIds.add(0)
            resIds[resourceAttrIdx] = 0x01010025
        }

        val newBody = ByteArrayOutputStream()
        cursor = 0
        var injected = false
        while (cursor + 8 <= restOfFile.size) {
            val cType = restBuf.getShort(cursor).toInt() and 0xFFFF
            val cSize = restBuf.getInt(cursor + 4)
            if (cSize <= 0 || cursor + cSize > restOfFile.size) break

            if (cType == 0x0180) {
                newBody.write(buildResourceMapChunk(resIds.toIntArray()))
            } else if (cType == 0x0103 && !injected) {
                val tagNameIdx = restBuf.getInt(cursor + 20)
                if (tagNameIdx in strings.indices && strings[tagNameIdx] == "application") {
                    val line = restBuf.getInt(cursor + 8)
                    for ((keyIdx, resId) in metaEntries) {
                        val attrs = listOf(
                            AxmlAttr(
                                nsIdx = androidNsIdx,
                                nameIdx = nameAttrIdx,
                                rawValIdx = keyIdx,
                                type = 0x03,
                                data = keyIdx
                            ),
                            AxmlAttr(
                                nsIdx = androidNsIdx,
                                nameIdx = resourceAttrIdx,
                                rawValIdx = -1,
                                type = 0x01,
                                data = resId
                            )
                        ).sortedBy { resIds.getOrElse(it.nameIdx) { Int.MAX_VALUE } }

                        writeStartTagFull(newBody, line, -1, metaDataTagIdx, attrs)
                        writeEndTagFull(newBody, line, -1, metaDataTagIdx)
                    }
                    injected = true
                }
                newBody.write(restOfFile, cursor, cSize)
            } else {
                newBody.write(restOfFile, cursor, cSize)
            }
            cursor += cSize
        }

        val newOffsets = IntArray(strings.size)
        val newData = ByteArrayOutputStream()
        for (i in strings.indices) {
            newOffsets[i] = newData.size()
            val s = strings[i]
            val utf8Bytes = s.toByteArray(Charsets.UTF_8)
            writeVarLen(newData, s.length)
            writeVarLen(newData, utf8Bytes.size)
            newData.write(utf8Bytes)
            newData.write(0)
        }
        while (newData.size() % 4 != 0) newData.write(0)

        val stylesBytes = if (stylesStart > 0 && styleCount > 0) {
            val stylesLen = spChunkSize - stylesStart
            axml.copyOfRange(spOffset + stylesStart, spOffset + stylesStart + stylesLen)
        } else {
            ByteArray(0)
        }

        val newStringsStart = 28 + strings.size * 4 + styleCount * 4
        val newStylesStart = if (stylesBytes.isNotEmpty()) newStringsStart + newData.size() else 0
        val newSpChunkSize = newStringsStart + newData.size() + stylesBytes.size

        val bodyBytes = newBody.toByteArray()
        val newTotalSize = headerSize + newSpChunkSize + bodyBytes.size
        val out = ByteBuffer.allocate(newTotalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put(axml, 0, headerSize)
        out.putInt(4, newTotalSize)

        out.putShort(0x0001)
        out.putShort(28)
        out.putInt(newSpChunkSize)
        out.putInt(strings.size)
        out.putInt(styleCount)
        out.putInt(flags)
        out.putInt(newStringsStart)
        out.putInt(newStylesStart)

        for (off in newOffsets) out.putInt(off)
        if (styleCount > 0) {
            out.put(axml, spOffset + 28 + origStrings.size * 4, styleCount * 4)
        }
        out.put(newData.toByteArray())
        out.put(stylesBytes)
        out.put(bodyBytes)

        return out.array()
    }

    private data class AxmlAttr(
        val nsIdx: Int,
        val nameIdx: Int,
        val rawValIdx: Int,
        val type: Int,
        val data: Int
    )

    private fun writeStartTagFull(
        out: ByteArrayOutputStream,
        line: Int,
        nsIdx: Int,
        nameIdx: Int,
        attrs: List<AxmlAttr>
    ) {
        val size = 36 + attrs.size * 20
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0x0102)
        b.putShort(16)
        b.putInt(size)
        b.putInt(line)
        b.putInt(-1)
        b.putInt(nsIdx)
        b.putInt(nameIdx)
        b.putShort(20)
        b.putShort(20)
        b.putShort(attrs.size.toShort())
        b.putShort(0)
        b.putShort(0)
        b.putShort(0)
        for (a in attrs) {
            b.putInt(a.nsIdx)
            b.putInt(a.nameIdx)
            b.putInt(a.rawValIdx)
            b.putShort(8)
            b.put(0)
            b.put(a.type.toByte())
            b.putInt(a.data)
        }
        out.write(b.array())
    }

    private fun writeEndTagFull(out: ByteArrayOutputStream, line: Int, nsIdx: Int, nameIdx: Int) {
        val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0x0103)
        b.putShort(16)
        b.putInt(24)
        b.putInt(line)
        b.putInt(-1)
        b.putInt(nsIdx)
        b.putInt(nameIdx)
        out.write(b.array())
    }

    private fun patchBinaryManifestVersion(
        axml: ByteArray,
        newVersionCode: Int,
        newVersionName: String
    ): ByteArray {
        val buf = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getShort(0).toInt() != 0x0003) return axml
        val headerSize = buf.getShort(2).toInt()

        val spOffset = headerSize
        if (buf.getShort(spOffset).toInt() != 0x0001) return axml
        val spChunkSize = buf.getInt(spOffset + 4)
        val styleCount = buf.getInt(spOffset + 12)
        val flags = buf.getInt(spOffset + 16)
        val stylesStart = buf.getInt(spOffset + 24)
        if ((flags and (1 shl 8)) == 0) return axml

        val strings = readStringPool(axml, spOffset).toMutableList()
        val versionNameStrIdx = strings.size
        strings.add(newVersionName)

        val newOffsets = IntArray(strings.size)
        val newData = ByteArrayOutputStream()
        for (i in strings.indices) {
            newOffsets[i] = newData.size()
            val s = strings[i]
            val utf8Bytes = s.toByteArray(Charsets.UTF_8)
            writeVarLen(newData, s.length)
            writeVarLen(newData, utf8Bytes.size)
            newData.write(utf8Bytes)
            newData.write(0)
        }
        while (newData.size() % 4 != 0) newData.write(0)

        val stylesBytes = if (stylesStart > 0 && styleCount > 0) {
            val stylesLen = spChunkSize - stylesStart
            axml.copyOfRange(spOffset + stylesStart, spOffset + stylesStart + stylesLen)
        } else {
            ByteArray(0)
        }

        val newStringsStart = 28 + strings.size * 4 + styleCount * 4
        val newStylesStart = if (stylesBytes.isNotEmpty()) newStringsStart + newData.size() else 0
        val newSpChunkSize = newStringsStart + newData.size() + stylesBytes.size

        val restOfFile = axml.copyOfRange(spOffset + spChunkSize, axml.size)
        val restBuf = ByteBuffer.wrap(restOfFile).order(ByteOrder.LITTLE_ENDIAN)

        var resIdArray: IntArray? = null
        var cursor = 0
        while (cursor + 8 <= restOfFile.size) {
            val cType = restBuf.getShort(cursor).toInt() and 0xFFFF
            val cSize = restBuf.getInt(cursor + 4)
            if (cSize <= 0 || cursor + cSize > restOfFile.size) break

            if (cType == 0x0180) {
                val count = (cSize - 8) / 4
                resIdArray = IntArray(count) { i -> restBuf.getInt(cursor + 8 + i * 4) }
            } else if (cType == 0x0102) {
                val nameIdx = restBuf.getInt(cursor + 20)
                if (nameIdx in strings.indices && strings[nameIdx] == "manifest") {
                    val attrStart = restBuf.getShort(cursor + 24).toInt() and 0xFFFF
                    val attrSize = restBuf.getShort(cursor + 26).toInt() and 0xFFFF
                    val attrCount = restBuf.getShort(cursor + 28).toInt() and 0xFFFF
                    val attrsBase = cursor + 16 + attrStart

                    for (a in 0 until attrCount) {
                        val aOff = attrsBase + a * attrSize
                        val attrNameIdx = restBuf.getInt(aOff + 4)
                        val attrName = strings.getOrNull(attrNameIdx)
                        val attrResId = resIdArray?.getOrNull(attrNameIdx) ?: 0

                        if (attrResId == 0x0101021b || attrName == "versionCode") {
                            restBuf.putInt(aOff + 8, -1)
                            restBuf.putShort(aOff + 12, 8)
                            restBuf.put(aOff + 14, 0)
                            restBuf.put(aOff + 15, 0x10)
                            restBuf.putInt(aOff + 16, newVersionCode)
                        } else if (attrResId == 0x0101021c || attrName == "versionName") {
                            restBuf.putInt(aOff + 8, versionNameStrIdx)
                            restBuf.putShort(aOff + 12, 8)
                            restBuf.put(aOff + 14, 0)
                            restBuf.put(aOff + 15, 0x03)
                            restBuf.putInt(aOff + 16, versionNameStrIdx)
                        }
                    }
                    break
                }
            }
            cursor += cSize
        }

        val newTotalSize = headerSize + newSpChunkSize + restOfFile.size
        val out = ByteBuffer.allocate(newTotalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put(axml, 0, headerSize)
        out.putInt(4, newTotalSize)

        out.putShort(0x0001)
        out.putShort(28)
        out.putInt(newSpChunkSize)
        out.putInt(strings.size)
        out.putInt(styleCount)
        out.putInt(flags)
        out.putInt(newStringsStart)
        out.putInt(newStylesStart)

        val origOffsetsBase = spOffset + 28
        for (off in newOffsets) out.putInt(off)
        if (styleCount > 0) {
            out.put(axml, origOffsetsBase + (strings.size - 1) * 4, styleCount * 4)
        }
        out.put(newData.toByteArray())
        out.put(stylesBytes)
        out.put(restOfFile)

        return out.array()
    }

    private fun patchResourcesArsc(
        arsc: ByteArray,
        newDrawables: Map<String, String>,
        newIds: List<String>,
        newIntegers: Map<String, Int>,
        appLabelReplacement: String,
        outDrawableIds: MutableMap<String, Int>,
        outIdResourceIds: MutableMap<String, Int>,
        outIntegerIds: MutableMap<String, Int>
    ): ByteArray {
        val buf = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.getShort(0).toInt() != 0x0002) return arsc
        val tableHeaderSize = buf.getShort(2).toInt()
        val packageCount = buf.getInt(8)
        if (packageCount < 1) return arsc

        val globalSpOffset = tableHeaderSize
        if (buf.getShort(globalSpOffset).toInt() != 0x0001) return arsc
        val globalSpChunkSize = buf.getInt(globalSpOffset + 4)
        val globalStrings = readStringPool(arsc, globalSpOffset).toMutableList()

        for (i in globalStrings.indices) {
            if (globalStrings[i] == "CustomIconPackName") {
                globalStrings[i] = appLabelReplacement
            }
        }

        val filePathGlobalIndices = mutableMapOf<String, Int>()
        for ((resName, filePath) in newDrawables) {
            filePathGlobalIndices[resName] = globalStrings.size
            globalStrings.add(filePath)
        }
        val newGlobalSpBytes = buildStringPoolChunk(globalStrings)

        val pkgOffset = globalSpOffset + globalSpChunkSize
        if (buf.getShort(pkgOffset).toInt() != 0x0200) return arsc
        val pkgHeaderSize = buf.getShort(pkgOffset + 2).toInt()
        val pkgChunkSize = buf.getInt(pkgOffset + 4)
        val packageId = buf.getInt(pkgOffset + 8)
        val typeStringsRel = buf.getInt(pkgOffset + 268)
        val keyStringsRel = buf.getInt(pkgOffset + 276)

        val typeStringsOffset = pkgOffset + typeStringsRel
        val typeStringsChunkSize = buf.getInt(typeStringsOffset + 4)
        val origTypeStrings = readStringPool(arsc, typeStringsOffset).toMutableList()

        val drawableTypeId = origTypeStrings.indexOf("drawable") + 1
        if (drawableTypeId <= 0) return arsc

        var idTypeId = origTypeStrings.indexOf("id") + 1
        val needsNewIdType = newIds.isNotEmpty() && idTypeId <= 0
        if (needsNewIdType) {
            origTypeStrings.add("id")
            idTypeId = origTypeStrings.size
        }

        var integerTypeId = origTypeStrings.indexOf("integer") + 1
        val needsNewIntegerType = newIntegers.isNotEmpty() && integerTypeId <= 0
        if (needsNewIntegerType) {
            origTypeStrings.add("integer")
            integerTypeId = origTypeStrings.size
        }

        val newTypeSpBytes = buildStringPoolChunk(origTypeStrings)

        val keyStringsOffset = pkgOffset + keyStringsRel
        val keyStringsChunkSize = buf.getInt(keyStringsOffset + 4)
        val keyStrings = readStringPool(arsc, keyStringsOffset).toMutableList()

        val resNameKeyIndices = mutableMapOf<String, Int>()
        for (resName in newDrawables.keys) {
            resNameKeyIndices[resName] = keyStrings.size
            keyStrings.add(resName)
        }
        val idNameKeyIndices = mutableMapOf<String, Int>()
        for (idName in newIds) {
            idNameKeyIndices[idName] = keyStrings.size
            keyStrings.add(idName)
        }
        val intNameKeyIndices = mutableMapOf<String, Int>()
        for (intName in newIntegers.keys) {
            intNameKeyIndices[intName] = keyStrings.size
            keyStrings.add(intName)
        }
        val newKeySpBytes = buildStringPoolChunk(keyStrings)

        val pkgBodyStart = keyStringsOffset + keyStringsChunkSize
        val pkgEnd = pkgOffset + pkgChunkSize
        val newPkgBody = ByteArrayOutputStream()

        var cursor = pkgBodyStart
        while (cursor < pkgEnd) {
            val cType = buf.getShort(cursor).toInt() and 0xFFFF
            val cHeaderSize = buf.getShort(cursor + 2).toInt() and 0xFFFF
            val cSize = buf.getInt(cursor + 4)

            if (cType == 0x0202) {
                val id = arsc[cursor + 8].toInt() and 0xFF
                val entryCount = buf.getInt(cursor + 12)
                when {
                    id == drawableTypeId && newDrawables.isNotEmpty() -> {
                        val totalEntries = entryCount + newDrawables.size
                        val newSpecSize = cHeaderSize + totalEntries * 4
                        val sb = ByteBuffer.allocate(newSpecSize).order(ByteOrder.LITTLE_ENDIAN)
                        sb.put(arsc, cursor, cHeaderSize)
                        sb.putInt(4, newSpecSize)
                        sb.putInt(12, totalEntries)
                        sb.put(arsc, cursor + cHeaderSize, entryCount * 4)
                        repeat(newDrawables.size) { sb.putInt(0) }
                        newPkgBody.write(sb.array())
                    }
                    id == idTypeId && !needsNewIdType && newIds.isNotEmpty() -> {
                        val totalEntries = entryCount + newIds.size
                        val newSpecSize = cHeaderSize + totalEntries * 4
                        val sb = ByteBuffer.allocate(newSpecSize).order(ByteOrder.LITTLE_ENDIAN)
                        sb.put(arsc, cursor, cHeaderSize)
                        sb.putInt(4, newSpecSize)
                        sb.putInt(12, totalEntries)
                        sb.put(arsc, cursor + cHeaderSize, entryCount * 4)
                        repeat(newIds.size) { sb.putInt(0) }
                        newPkgBody.write(sb.array())
                    }
                    id == integerTypeId && !needsNewIntegerType && newIntegers.isNotEmpty() -> {
                        val totalEntries = entryCount + newIntegers.size
                        val newSpecSize = cHeaderSize + totalEntries * 4
                        val sb = ByteBuffer.allocate(newSpecSize).order(ByteOrder.LITTLE_ENDIAN)
                        sb.put(arsc, cursor, cHeaderSize)
                        sb.putInt(4, newSpecSize)
                        sb.putInt(12, totalEntries)
                        sb.put(arsc, cursor + cHeaderSize, entryCount * 4)
                        repeat(newIntegers.size) { sb.putInt(0) }
                        newPkgBody.write(sb.array())
                    }
                    else -> newPkgBody.write(arsc, cursor, cSize)
                }
            } else if (cType == 0x0201) {
                val id = arsc[cursor + 8].toInt() and 0xFF
                val entryCount = buf.getInt(cursor + 12)
                val entriesStart = buf.getInt(cursor + 16)
                when {
                    id == drawableTypeId && newDrawables.isNotEmpty() -> {
                        val totalEntries = entryCount + newDrawables.size
                        val origOffsetsBase = cursor + cHeaderSize
                        val origDataBase = cursor + entriesStart
                        val origDataLen = cSize - entriesStart

                        val newEntriesStart = cHeaderSize + totalEntries * 4
                        val newEntriesData = ByteArrayOutputStream()
                        newEntriesData.write(arsc, origDataBase, origDataLen)

                        val newOffsets = IntArray(totalEntries)
                        for (i in 0 until entryCount) {
                            newOffsets[i] = buf.getInt(origOffsetsBase + i * 4)
                        }

                        var idx = entryCount
                        for (resName in newDrawables.keys) {
                            val fullResId = ((packageId and 0xFF) shl 24) or ((drawableTypeId and 0xFF) shl 16) or (idx and 0xFFFF)
                            outDrawableIds[resName] = fullResId

                            newOffsets[idx++] = newEntriesData.size()
                            val entryBuf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                            entryBuf.putShort(8)
                            entryBuf.putShort(0)
                            entryBuf.putInt(resNameKeyIndices.getValue(resName))
                            entryBuf.putShort(8)
                            entryBuf.put(0)
                            entryBuf.put(0x03)
                            entryBuf.putInt(filePathGlobalIndices.getValue(resName))
                            newEntriesData.write(entryBuf.array())
                        }

                        val newTypeSize = newEntriesStart + newEntriesData.size()
                        val tb = ByteBuffer.allocate(newTypeSize).order(ByteOrder.LITTLE_ENDIAN)
                        tb.put(arsc, cursor, cHeaderSize)
                        tb.putInt(4, newTypeSize)
                        tb.putInt(12, totalEntries)
                        tb.putInt(16, newEntriesStart)
                        for (off in newOffsets) tb.putInt(off)
                        tb.put(newEntriesData.toByteArray())
                        newPkgBody.write(tb.array())
                    }
                    id == idTypeId && !needsNewIdType && newIds.isNotEmpty() -> {
                        val totalEntries = entryCount + newIds.size
                        val origOffsetsBase = cursor + cHeaderSize
                        val origDataBase = cursor + entriesStart
                        val origDataLen = cSize - entriesStart

                        val newEntriesStart = cHeaderSize + totalEntries * 4
                        val newEntriesData = ByteArrayOutputStream()
                        newEntriesData.write(arsc, origDataBase, origDataLen)

                        val newOffsets = IntArray(totalEntries)
                        for (i in 0 until entryCount) {
                            newOffsets[i] = buf.getInt(origOffsetsBase + i * 4)
                        }

                        var idx = entryCount
                        for (idName in newIds) {
                            val fullResId = ((packageId and 0xFF) shl 24) or ((idTypeId and 0xFF) shl 16) or (idx and 0xFFFF)
                            outIdResourceIds[idName] = fullResId

                            newOffsets[idx++] = newEntriesData.size()
                            val entryBuf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                            entryBuf.putShort(8)
                            entryBuf.putShort(0)
                            entryBuf.putInt(idNameKeyIndices.getValue(idName))
                            entryBuf.putShort(8)
                            entryBuf.put(0)
                            entryBuf.put(0x12)
                            entryBuf.putInt(0)
                            newEntriesData.write(entryBuf.array())
                        }

                        val newTypeSize = newEntriesStart + newEntriesData.size()
                        val tb = ByteBuffer.allocate(newTypeSize).order(ByteOrder.LITTLE_ENDIAN)
                        tb.put(arsc, cursor, cHeaderSize)
                        tb.putInt(4, newTypeSize)
                        tb.putInt(12, totalEntries)
                        tb.putInt(16, newEntriesStart)
                        for (off in newOffsets) tb.putInt(off)
                        tb.put(newEntriesData.toByteArray())
                        newPkgBody.write(tb.array())
                    }
                    id == integerTypeId && !needsNewIntegerType && newIntegers.isNotEmpty() -> {
                        val totalEntries = entryCount + newIntegers.size
                        val origOffsetsBase = cursor + cHeaderSize
                        val origDataBase = cursor + entriesStart
                        val origDataLen = cSize - entriesStart

                        val newEntriesStart = cHeaderSize + totalEntries * 4
                        val newEntriesData = ByteArrayOutputStream()
                        newEntriesData.write(arsc, origDataBase, origDataLen)

                        val newOffsets = IntArray(totalEntries)
                        for (i in 0 until entryCount) {
                            newOffsets[i] = buf.getInt(origOffsetsBase + i * 4)
                        }

                        var idx = entryCount
                        for ((intName, intVal) in newIntegers) {
                            val fullResId = ((packageId and 0xFF) shl 24) or ((integerTypeId and 0xFF) shl 16) or (idx and 0xFFFF)
                            outIntegerIds[intName] = fullResId

                            newOffsets[idx++] = newEntriesData.size()
                            val entryBuf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                            entryBuf.putShort(8)
                            entryBuf.putShort(0)
                            entryBuf.putInt(intNameKeyIndices.getValue(intName))
                            entryBuf.putShort(8)
                            entryBuf.put(0)
                            entryBuf.put(0x10)
                            entryBuf.putInt(intVal)
                            newEntriesData.write(entryBuf.array())
                        }

                        val newTypeSize = newEntriesStart + newEntriesData.size()
                        val tb = ByteBuffer.allocate(newTypeSize).order(ByteOrder.LITTLE_ENDIAN)
                        tb.put(arsc, cursor, cHeaderSize)
                        tb.putInt(4, newTypeSize)
                        tb.putInt(12, totalEntries)
                        tb.putInt(16, newEntriesStart)
                        for (off in newOffsets) tb.putInt(off)
                        tb.put(newEntriesData.toByteArray())
                        newPkgBody.write(tb.array())
                    }
                    else -> newPkgBody.write(arsc, cursor, cSize)
                }
            } else {
                newPkgBody.write(arsc, cursor, cSize)
            }
            cursor += cSize
        }

        if (needsNewIdType && newIds.isNotEmpty()) {
            writeNewSimpleTypeChunks(
                out = newPkgBody,
                packageId = packageId,
                typeId = idTypeId,
                entries = newIds.map { idName ->
                    val idx = newIds.indexOf(idName)
                    outIdResourceIds[idName] = ((packageId and 0xFF) shl 24) or ((idTypeId and 0xFF) shl 16) or idx
                    Triple(idNameKeyIndices.getValue(idName), 0x12, 0)
                }
            )
        }

        if (needsNewIntegerType && newIntegers.isNotEmpty()) {
            val intList = newIntegers.entries.toList()
            writeNewSimpleTypeChunks(
                out = newPkgBody,
                packageId = packageId,
                typeId = integerTypeId,
                entries = intList.mapIndexed { idx, (intName, intVal) ->
                    outIntegerIds[intName] = ((packageId and 0xFF) shl 24) or ((integerTypeId and 0xFF) shl 16) or idx
                    Triple(intNameKeyIndices.getValue(intName), 0x10, intVal)
                }
            )
        }

        val newTypeStringsRel = pkgHeaderSize
        val newKeyStringsRel = newTypeStringsRel + newTypeSpBytes.size
        val pkgBodyBytes = newPkgBody.toByteArray()
        val newPkgChunkSize = newKeyStringsRel + newKeySpBytes.size + pkgBodyBytes.size

        val pkgBuf = ByteBuffer.allocate(newPkgChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        pkgBuf.put(arsc, pkgOffset, pkgHeaderSize)
        pkgBuf.putInt(4, newPkgChunkSize)
        pkgBuf.putInt(268, newTypeStringsRel)
        pkgBuf.putInt(276, newKeyStringsRel)
        pkgBuf.put(newTypeSpBytes)
        pkgBuf.put(newKeySpBytes)
        pkgBuf.put(pkgBodyBytes)

        val restAfterPkg = if (pkgEnd < arsc.size) arsc.copyOfRange(pkgEnd, arsc.size) else ByteArray(0)
        val totalArscSize = tableHeaderSize + newGlobalSpBytes.size + newPkgChunkSize + restAfterPkg.size
        val out = ByteBuffer.allocate(totalArscSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put(arsc, 0, tableHeaderSize)
        out.putInt(4, totalArscSize)
        out.put(newGlobalSpBytes)
        out.put(pkgBuf.array())
        out.put(restAfterPkg)

        return out.array()
    }

    private fun writeNewSimpleTypeChunks(
        out: ByteArrayOutputStream,
        packageId: Int,
        typeId: Int,
        entries: List<Triple<Int, Int, Int>>
    ) {
        val count = entries.size
        val specHeaderSize = 16
        val specSize = specHeaderSize + count * 4
        val sb = ByteBuffer.allocate(specSize).order(ByteOrder.LITTLE_ENDIAN)
        sb.putShort(0x0202)
        sb.putShort(specHeaderSize.toShort())
        sb.putInt(specSize)
        sb.put(typeId.toByte())
        sb.put(0)
        sb.putShort(0)
        sb.putInt(count)
        repeat(count) { sb.putInt(0) }
        out.write(sb.array())

        val typeHeaderSize = 20 + 48
        val entriesStart = typeHeaderSize + count * 4
        val entriesDataSize = count * 16
        val typeSize = entriesStart + entriesDataSize
        val tb = ByteBuffer.allocate(typeSize).order(ByteOrder.LITTLE_ENDIAN)
        tb.putShort(0x0201)
        tb.putShort(typeHeaderSize.toShort())
        tb.putInt(typeSize)
        tb.put(typeId.toByte())
        tb.put(0)
        tb.putShort(0)
        tb.putInt(count)
        tb.putInt(entriesStart)
        tb.putInt(48)
        tb.position(typeHeaderSize)

        for (i in 0 until count) {
            tb.putInt(i * 16)
        }
        for ((keyIdx, dataType, dataVal) in entries) {
            tb.putShort(8)
            tb.putShort(0)
            tb.putInt(keyIdx)
            tb.putShort(8)
            tb.put(0)
            tb.put(dataType.toByte())
            tb.putInt(dataVal)
        }
        out.write(tb.array())
    }

    private fun readStringPool(data: ByteArray, spOffset: Int): List<String> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val stringCount = buf.getInt(spOffset + 8)
        val flags = buf.getInt(spOffset + 16)
        val stringsStart = buf.getInt(spOffset + 20)
        val isUtf8 = (flags and (1 shl 8)) != 0

        val offsetsBase = spOffset + 28
        val dataBase = spOffset + stringsStart
        return List(stringCount) { i ->
            val rel = buf.getInt(offsetsBase + i * 4)
            var pos = dataBase + rel
            if (isUtf8) {
                var u16Len = data[pos].toInt() and 0xFF
                pos++
                if ((u16Len and 0x80) != 0) {
                    u16Len = ((u16Len and 0x7F) shl 8) or (data[pos].toInt() and 0xFF)
                    pos++
                }
                var u8Len = data[pos].toInt() and 0xFF
                pos++
                if ((u8Len and 0x80) != 0) {
                    u8Len = ((u8Len and 0x7F) shl 8) or (data[pos].toInt() and 0xFF)
                    pos++
                }
                String(data, pos, u8Len, Charsets.UTF_8)
            } else {
                var len = buf.getShort(pos).toInt() and 0xFFFF
                pos += 2
                if ((len and 0x8000) != 0) {
                    len = ((len and 0x7FFF) shl 16) or (buf.getShort(pos).toInt() and 0xFFFF)
                    pos += 2
                }
                String(data, pos, len * 2, Charsets.UTF_16LE)
            }
        }
    }

    private fun decodeToStandardPngBytes(context: Context, uri: Uri, targetSize: Int): ByteArray? {
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val original = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val argbBitmap = if (original.config != Bitmap.Config.ARGB_8888) {
                original.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                original
            }

            val scaled = if (argbBitmap.width != targetSize || argbBitmap.height != targetSize) {
                Bitmap.createScaledBitmap(argbBitmap, targetSize, targetSize, true)
            } else {
                argbBitmap
            }

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
            if (scaled !== argbBitmap) scaled.recycle()
            if (argbBitmap !== original) argbBitmap.recycle()
            original.recycle()
            out.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    private fun generateAppFilterXml(
        mappings: List<IconMapping>,
        dynamicCalendar: DynamicCalendarConfig,
        clockTargets: List<ComponentTarget>,
        clockItemDrawable: String,
        clockBgRes: String,
        clockHourRes: String,
        clockMinuteRes: String,
        clockSecondRes: String,
        clockCenterRes: String
    ): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<resources>\n")
        sb.append("    <scale factor=\"1.0\" />\n\n")

        if (dynamicCalendar.targets.isNotEmpty()) {
            sb.append("    <!-- Calendario Dinámico -->\n")
            for (target in dynamicCalendar.targets) {
                if (target.packageName.isNotBlank() && target.activityName.isNotBlank()) {
                    sb.append("    <calendar component=\"${target.toComponentInfo()}\" prefix=\"${dynamicCalendar.prefix}\" />\n")
                }
            }
            sb.append("\n")
        }

        if (clockItemDrawable.isNotEmpty() && clockTargets.isNotEmpty()) {
            sb.append("    <!-- Reloj Dinámico -->\n")
            for (target in clockTargets) {
                if (target.packageName.isNotBlank() && target.activityName.isNotBlank()) {
                    sb.append("    <item component=\"${target.toComponentInfo()}\" drawable=\"$clockItemDrawable\" />\n")
                }
            }
            sb.append("    <dynamic-clock drawable=\"$clockItemDrawable\"")
            if (clockHourRes.isNotEmpty()) sb.append(" hour=\"$clockHourRes\"")
            if (clockMinuteRes.isNotEmpty()) sb.append(" minute=\"$clockMinuteRes\"")
            if (clockSecondRes.isNotEmpty()) sb.append(" second=\"$clockSecondRes\"")
            if (clockCenterRes.isNotEmpty()) sb.append(" center=\"$clockCenterRes\"")
            sb.append(" defaultHour=\"0\" defaultMinute=\"0\" defaultSecond=\"0\" />\n\n")
        }

        for (item in mappings) {
            sb.append("    <!-- ${item.appName} -->\n")
            for (target in item.targets) {
                if (target.packageName.isNotBlank() && target.activityName.isNotBlank()) {
                    sb.append("    <item component=\"${target.toComponentInfo()}\" drawable=\"${item.drawableName}\" />\n")
                }
            }
        }
        sb.append("</resources>")
        return sb.toString()
    }

    private fun generateDrawableXml(
        mappings: List<IconMapping>,
        calendarDrawables: List<String>,
        clockDrawables: List<String>
    ): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<resources>\n")
        sb.append("    <version>1</version>\n")
        if (calendarDrawables.isNotEmpty()) {
            sb.append("    <category title=\"Calendario Dinámico\" />\n")
            for (calDrawable in calendarDrawables) {
                sb.append("    <item drawable=\"$calDrawable\" />\n")
            }
        }
        if (clockDrawables.isNotEmpty()) {
            sb.append("    <category title=\"Reloj Dinámico\" />\n")
            for (clkDrawable in clockDrawables) {
                sb.append("    <item drawable=\"$clkDrawable\" />\n")
            }
        }
        sb.append("    <category title=\"Personalizados\" />\n")
        for (item in mappings) {
            sb.append("    <item drawable=\"${item.drawableName}\" />\n")
        }
        sb.append("</resources>")
        return sb.toString()
    }

    private fun buildBinaryAppFilterXml(
        mappings: List<IconMapping>,
        dynamicCalendar: DynamicCalendarConfig,
        clockTargets: List<ComponentTarget>,
        clockItemDrawable: String,
        clockBgRes: String,
        clockHourRes: String,
        clockMinuteRes: String,
        clockSecondRes: String,
        clockCenterRes: String
    ): ByteArray {
        val stringList = mutableListOf<String>()
        val stringMap = mutableMapOf<String, Int>()
        fun idxOf(s: String): Int = stringMap.getOrPut(s) {
            stringList.add(s)
            stringList.size - 1
        }

        val idxFactor = idxOf("factor")
        val idxComponent = idxOf("component")
        val idxDrawable = idxOf("drawable")
        val idxPrefix = idxOf("prefix")
        val idxHour = idxOf("hour")
        val idxMinute = idxOf("minute")
        val idxSecond = idxOf("second")
        val idxCenter = idxOf("center")
        val idxDefaultHour = idxOf("defaultHour")
        val idxDefaultMinute = idxOf("defaultMinute")
        val idxDefaultSecond = idxOf("defaultSecond")

        val idxResources = idxOf("resources")
        val idxScale = idxOf("scale")
        val idxFactorVal = idxOf("1.0")
        val idxCalendar = idxOf("calendar")
        val idxDynamicClock = idxOf("dynamic-clock")
        val idxItem = idxOf("item")
        val idxZero = idxOf("0")

        data class CalendarEntry(val compIdx: Int, val prefixIdx: Int)
        val calendarEntries = mutableListOf<CalendarEntry>()
        if (dynamicCalendar.targets.isNotEmpty()) {
            val prefIdx = idxOf(dynamicCalendar.prefix)
            for (t in dynamicCalendar.targets) {
                if (t.packageName.isNotBlank() && t.activityName.isNotBlank()) {
                    calendarEntries.add(CalendarEntry(idxOf(t.toComponentInfo()), prefIdx))
                }
            }
        }

        data class ItemEntry(val compIdx: Int, val drawIdx: Int)
        val items = mutableListOf<ItemEntry>()

        val clockItemStrIdx = if (clockItemDrawable.isNotEmpty()) idxOf(clockItemDrawable) else -1
        val clockBgStrIdx = if (clockBgRes.isNotEmpty()) idxOf(clockBgRes) else -1
        val clockHourStrIdx = if (clockHourRes.isNotEmpty()) idxOf(clockHourRes) else -1
        val clockMinuteStrIdx = if (clockMinuteRes.isNotEmpty()) idxOf(clockMinuteRes) else -1
        val clockSecondStrIdx = if (clockSecondRes.isNotEmpty()) idxOf(clockSecondRes) else -1
        val clockCenterStrIdx = if (clockCenterRes.isNotEmpty()) idxOf(clockCenterRes) else -1

        val clockCompIndices = mutableListOf<Int>()
        val hasClock = clockItemStrIdx >= 0 && clockTargets.isNotEmpty()
        if (hasClock) {
            for (t in clockTargets) {
                if (t.packageName.isNotBlank() && t.activityName.isNotBlank()) {
                    val compIdx = idxOf(t.toComponentInfo())
                    clockCompIndices.add(compIdx)
                    items.add(ItemEntry(compIdx, clockItemStrIdx))
                }
            }
        }

        for (m in mappings) {
            val dIdx = idxOf(m.drawableName)
            for (t in m.targets) {
                if (t.packageName.isNotBlank() && t.activityName.isNotBlank()) {
                    items.add(ItemEntry(idxOf(t.toComponentInfo()), dIdx))
                }
            }
        }

        val spBytes = buildStringPoolChunk(stringList)
        val resMapBytes = buildResourceMapChunk(IntArray(11) { 0 })

        val xmlBody = ByteArrayOutputStream()
        var line = 2
        writeStartTag(xmlBody, line++, idxResources, emptyList())
        writeStartTag(xmlBody, line, idxScale, listOf(idxFactor to idxFactorVal))
        writeEndTag(xmlBody, line++, idxScale)

        for (cal in calendarEntries) {
            writeStartTag(xmlBody, line, idxCalendar, listOf(idxComponent to cal.compIdx, idxPrefix to cal.prefixIdx))
            writeEndTag(xmlBody, line++, idxCalendar)
        }

        for (item in items) {
            writeStartTag(xmlBody, line, idxItem, listOf(idxComponent to item.compIdx, idxDrawable to item.drawIdx))
            writeEndTag(xmlBody, line++, idxItem)
        }

        if (hasClock) {
            val globalAttrs = mutableListOf(
                idxDrawable to clockItemStrIdx
            )
            if (clockHourStrIdx >= 0) globalAttrs.add(idxHour to clockHourStrIdx)
            if (clockMinuteStrIdx >= 0) globalAttrs.add(idxMinute to clockMinuteStrIdx)
            if (clockSecondStrIdx >= 0) globalAttrs.add(idxSecond to clockSecondStrIdx)
            if (clockCenterStrIdx >= 0) globalAttrs.add(idxCenter to clockCenterStrIdx)
            globalAttrs.add(idxDefaultHour to idxZero)
            globalAttrs.add(idxDefaultMinute to idxZero)
            globalAttrs.add(idxDefaultSecond to idxZero)

            writeStartTag(xmlBody, line, idxDynamicClock, globalAttrs)
            writeEndTag(xmlBody, line++, idxDynamicClock)

            for (compIdx in clockCompIndices) {
                val compAttrs = mutableListOf(
                    idxComponent to compIdx,
                    idxDrawable to (if (clockBgStrIdx >= 0) clockBgStrIdx else clockItemStrIdx)
                )
                if (clockHourStrIdx >= 0) compAttrs.add(idxHour to clockHourStrIdx)
                if (clockMinuteStrIdx >= 0) compAttrs.add(idxMinute to clockMinuteStrIdx)
                if (clockSecondStrIdx >= 0) compAttrs.add(idxSecond to clockSecondStrIdx)
                if (clockCenterStrIdx >= 0) compAttrs.add(idxCenter to clockCenterStrIdx)
                compAttrs.add(idxDefaultHour to idxZero)
                compAttrs.add(idxDefaultMinute to idxZero)
                compAttrs.add(idxDefaultSecond to idxZero)

                writeStartTag(xmlBody, line, idxDynamicClock, compAttrs)
                writeEndTag(xmlBody, line++, idxDynamicClock)
            }
        }

        writeEndTag(xmlBody, line, idxResources)

        return wrapXmlDocument(spBytes, resMapBytes, xmlBody.toByteArray())
    }

    private fun buildBinaryDrawableXml(
        mappings: List<IconMapping>,
        calendarDrawables: List<String>,
        clockDrawables: List<String>
    ): ByteArray {
        val stringList = mutableListOf<String>()
        val stringMap = mutableMapOf<String, Int>()
        fun idxOf(s: String): Int = stringMap.getOrPut(s) {
            stringList.add(s)
            stringList.size - 1
        }

        val idxTitle = idxOf("title")
        val idxDrawable = idxOf("drawable")

        val idxResources = idxOf("resources")
        val idxCategory = idxOf("category")
        val idxCalTitleVal = idxOf("Calendario Dinámico")
        val idxClockTitleVal = idxOf("Reloj Dinámico")
        val idxTitleVal = idxOf("Personalizados")
        val idxItem = idxOf("item")

        val calIndices = calendarDrawables.map { idxOf(it) }
        val clockIndices = clockDrawables.map { idxOf(it) }
        val drawIndices = mappings.map { idxOf(it.drawableName) }
        val spBytes = buildStringPoolChunk(stringList)
        val resMapBytes = buildResourceMapChunk(intArrayOf(0, 0))

        val xmlBody = ByteArrayOutputStream()
        var line = 2
        writeStartTag(xmlBody, line++, idxResources, emptyList())

        if (calIndices.isNotEmpty()) {
            writeStartTag(xmlBody, line, idxCategory, listOf(idxTitle to idxCalTitleVal))
            writeEndTag(xmlBody, line++, idxCategory)
            for (cIdx in calIndices) {
                writeStartTag(xmlBody, line, idxItem, listOf(idxDrawable to cIdx))
                writeEndTag(xmlBody, line++, idxItem)
            }
        }

        if (clockIndices.isNotEmpty()) {
            writeStartTag(xmlBody, line, idxCategory, listOf(idxTitle to idxClockTitleVal))
            writeEndTag(xmlBody, line++, idxCategory)
            for (clkIdx in clockIndices) {
                writeStartTag(xmlBody, line, idxItem, listOf(idxDrawable to clkIdx))
                writeEndTag(xmlBody, line++, idxItem)
            }
        }

        writeStartTag(xmlBody, line, idxCategory, listOf(idxTitle to idxTitleVal))
        writeEndTag(xmlBody, line++, idxCategory)

        for (dIdx in drawIndices) {
            writeStartTag(xmlBody, line, idxItem, listOf(idxDrawable to dIdx))
            writeEndTag(xmlBody, line++, idxItem)
        }
        writeEndTag(xmlBody, line, idxResources)

        return wrapXmlDocument(spBytes, resMapBytes, xmlBody.toByteArray())
    }

    private fun buildResourceMapChunk(resIds: IntArray): ByteArray {
        val chunkSize = 8 + resIds.size * 4
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0180)
        buf.putShort(8)
        buf.putInt(chunkSize)
        for (id in resIds) buf.putInt(id)
        return buf.array()
    }

    private fun buildStringPoolChunk(stringList: List<String>): ByteArray {
        val offsets = IntArray(stringList.size)
        val strData = ByteArrayOutputStream()
        for (i in stringList.indices) {
            offsets[i] = strData.size()
            val s = stringList[i]
            val u8 = s.toByteArray(Charsets.UTF_8)
            writeVarLen(strData, s.length)
            writeVarLen(strData, u8.size)
            strData.write(u8)
            strData.write(0)
        }
        while (strData.size() % 4 != 0) strData.write(0)

        val spStringsStart = 28 + stringList.size * 4
        val spChunkSize = spStringsStart + strData.size()
        val spBuf = ByteBuffer.allocate(spChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        spBuf.putShort(0x0001)
        spBuf.putShort(28)
        spBuf.putInt(spChunkSize)
        spBuf.putInt(stringList.size)
        spBuf.putInt(0)
        spBuf.putInt(1 shl 8)
        spBuf.putInt(spStringsStart)
        spBuf.putInt(0)
        for (off in offsets) spBuf.putInt(off)
        spBuf.put(strData.toByteArray())
        return spBuf.array()
    }

    private fun writeStartTag(out: ByteArrayOutputStream, line: Int, nameIdx: Int, attrs: List<Pair<Int, Int>>) {
        val size = 36 + attrs.size * 20
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0x0102)
        b.putShort(16)
        b.putInt(size)
        b.putInt(line)
        b.putInt(-1)
        b.putInt(-1)
        b.putInt(nameIdx)
        b.putShort(20)
        b.putShort(20)
        b.putShort(attrs.size.toShort())
        b.putShort(0)
        b.putShort(0)
        b.putShort(0)
        for ((attrNameIdx, attrValIdx) in attrs) {
            b.putInt(-1)
            b.putInt(attrNameIdx)
            b.putInt(attrValIdx)
            b.putShort(8)
            b.put(0)
            b.put(0x03)
            b.putInt(attrValIdx)
        }
        out.write(b.array())
    }

    private fun writeEndTag(out: ByteArrayOutputStream, line: Int, nameIdx: Int) {
        val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0x0103)
        b.putShort(16)
        b.putInt(24)
        b.putInt(line)
        b.putInt(-1)
        b.putInt(-1)
        b.putInt(nameIdx)
        out.write(b.array())
    }

    private fun wrapXmlDocument(spBytes: ByteArray, resMapBytes: ByteArray, bodyBytes: ByteArray): ByteArray {
        val totalSize = 8 + spBytes.size + resMapBytes.size + bodyBytes.size
        val fullBuf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        fullBuf.putShort(0x0003)
        fullBuf.putShort(8)
        fullBuf.putInt(totalSize)
        fullBuf.put(spBytes)
        fullBuf.put(resMapBytes)
        fullBuf.put(bodyBytes)
        return fullBuf.array()
    }

    private fun patchBinaryManifestStrings(axml: ByteArray, replacements: Map<String, String>): ByteArray {
        val buf = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.getShort(0).toInt()
        val headerSize = buf.getShort(2).toInt()
        if (fileType != 0x0003) return axml

        val spOffset = headerSize
        val spType = buf.getShort(spOffset).toInt()
        if (spType != 0x0001) return axml

        val spChunkSize = buf.getInt(spOffset + 4)
        val stringCount = buf.getInt(spOffset + 8)
        val styleCount = buf.getInt(spOffset + 12)
        val flags = buf.getInt(spOffset + 16)
        val stringsStart = buf.getInt(spOffset + 20)
        val stylesStart = buf.getInt(spOffset + 24)
        val isUtf8 = (flags and (1 shl 8)) != 0
        if (!isUtf8) return axml

        val offsetsBase = spOffset + 28
        val dataBase = spOffset + stringsStart
        val strings = MutableList(stringCount) { i ->
            val strRel = buf.getInt(offsetsBase + i * 4)
            var pos = dataBase + strRel
            var u16Len = axml[pos].toInt() and 0xFF
            pos++
            if ((u16Len and 0x80) != 0) {
                u16Len = ((u16Len and 0x7F) shl 8) or (axml[pos].toInt() and 0xFF)
                pos++
            }
            var u8Len = axml[pos].toInt() and 0xFF
            pos++
            if ((u8Len and 0x80) != 0) {
                u8Len = ((u8Len and 0x7F) shl 8) or (axml[pos].toInt() and 0xFF)
                pos++
            }
            String(axml, pos, u8Len, Charsets.UTF_8)
        }

        for (i in strings.indices) {
            replacements[strings[i]]?.let { strings[i] = it }
        }

        val newOffsets = IntArray(stringCount)
        val newData = ByteArrayOutputStream()
        for (i in strings.indices) {
            newOffsets[i] = newData.size()
            val s = strings[i]
            val utf8Bytes = s.toByteArray(Charsets.UTF_8)
            writeVarLen(newData, s.length)
            writeVarLen(newData, utf8Bytes.size)
            newData.write(utf8Bytes)
            newData.write(0)
        }
        while (newData.size() % 4 != 0) {
            newData.write(0)
        }

        val stylesBytes = if (stylesStart > 0 && styleCount > 0) {
            val stylesLen = spChunkSize - stylesStart
            axml.copyOfRange(spOffset + stylesStart, spOffset + stylesStart + stylesLen)
        } else {
            ByteArray(0)
        }

        val newStringsStart = 28 + stringCount * 4 + styleCount * 4
        val newStylesStart = if (stylesBytes.isNotEmpty()) newStringsStart + newData.size() else 0
        val newSpChunkSize = newStringsStart + newData.size() + stylesBytes.size
        val restOfFile = axml.copyOfRange(spOffset + spChunkSize, axml.size)
        val newTotalSize = headerSize + newSpChunkSize + restOfFile.size

        val out = ByteBuffer.allocate(newTotalSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put(axml, 0, headerSize)
        out.putInt(4, newTotalSize)

        out.putShort(0x0001)
        out.putShort(28)
        out.putInt(newSpChunkSize)
        out.putInt(stringCount)
        out.putInt(styleCount)
        out.putInt(flags)
        out.putInt(newStringsStart)
        out.putInt(newStylesStart)

        for (off in newOffsets) out.putInt(off)
        if (styleCount > 0) {
            out.put(axml, offsetsBase + stringCount * 4, styleCount * 4)
        }
        out.put(newData.toByteArray())
        out.put(stylesBytes)
        out.put(restOfFile)

        return out.array()
    }

    private fun writeVarLen(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len shr 8) and 0x7F) or 0x80)
        }
        out.write(len and 0xFF)
    }

    private fun createSelfSignedSignerConfig(): ApkSigner.SignerConfig {
        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val keyPair = keyGen.generateKeyPair()

        val owner = X500Name("CN=Icon Pack Creator Plus, O=Javsta, C=MX")
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60 * 60 * 1000)
        val notAfter = Date(now + 25L * 365 * 24 * 60 * 60 * 1000)
        val serial = BigInteger(64, SecureRandom())

        val certBuilder = JcaX509v3CertificateBuilder(
            owner, serial, notBefore, notAfter, owner, keyPair.public
        )
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(certBuilder.build(contentSigner))

        return ApkSigner.SignerConfig.Builder("javsta_key", keyPair.private, listOf(cert)).build()
    }

    private fun saveToPublicDownloads(context: Context, sourceFile: File, displayName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/IconPackCreatorPlus")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "IconPackCreatorPlus"
            )
            if (!dir.exists()) dir.mkdirs()
            sourceFile.copyTo(File(dir, displayName), overwrite = true)
        }
    }
}
