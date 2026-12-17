package com.javsta.iconpackcreatorplus

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream

private fun renderDrawableToBitmap(drawable: Drawable, size: Int = 192): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    return bmp
}

private fun drawableToPreviewBitmap(drawable: Drawable, size: Int = 96): ImageBitmap {
    return renderDrawableToBitmap(drawable, size).asImageBitmap()
}

private fun saveExtractedBitmap(context: Context, bitmap: Bitmap, drawableName: String): Uri {
    val dir = File(context.filesDir, "saved_icons")
    if (!dir.exists()) dir.mkdirs()

    val destFile = File(dir, "${drawableName}_${System.currentTimeMillis()}.png")
    FileOutputStream(destFile).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }

    dir.listFiles()?.forEach { file ->
        if (file.name.startsWith("${drawableName}_") && file.absolutePath != destFile.absolutePath) {
            file.delete()
        }
    }

    return Uri.fromFile(destFile)
}

private data class CopyStats(
    val copied: Int = 0,
    val total: Int = 0,
    val sourceAppName: String = "",
    val isFinished: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CopyIconsScreen(
    installedApps: List<InstalledAppInfo>,
    currentMappings: Map<String, IconMapping>,
    onIconsCopied: (Map<String, IconMapping>) -> Unit,
    onClose: () -> Unit
) {
    BackHandler { onClose() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showAppPickerDialog by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var pickerSearch by remember { mutableStateOf("") }
    var isCopying by remember { mutableStateOf(false) }

    val initialAssignedCount = remember(installedApps, currentMappings) {
        installedApps.count { currentMappings[it.id]?.imageUri != null }
    }

    var stats by remember {
        mutableStateOf(
            CopyStats(
                copied = initialAssignedCount,
                total = installedApps.size,
                sourceAppName = "",
                isFinished = false
            )
        )
    }

    val targetFraction = if (stats.total > 0) {
        (stats.copied.toFloat() / stats.total.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 450),
        label = "copy_progress_arc"
    )
    val percentageInt = (animatedFraction * 100f).toInt().coerceIn(0, 100)

    if (showAppPickerDialog) {
        val uniqueSourceApps = remember(installedApps, pickerSearch) {
            val distinctByPkg = installedApps.distinctBy { it.defaultPackageName }
            if (pickerSearch.isBlank()) {
                distinctByPkg
            } else {
                distinctByPkg.filter {
                    it.name.contains(pickerSearch, ignoreCase = true) ||
                        it.defaultPackageName.contains(pickerSearch, ignoreCase = true)
                }
            }
        }

        Dialog(
            onDismissRequest = { if (!isCopying) showAppPickerDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.84f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                ) {
                    Text(
                        text = "Seleccionar aplicación",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = pickerSearch,
                        onValueChange = { pickerSearch = it },
                        placeholder = { Text("Buscar app o paquete...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(uniqueSourceApps, key = { it.defaultPackageName }) { app ->
                            val isSelected = selectedApp?.defaultPackageName == app.defaultPackageName
                            val previewBmp by produceState<ImageBitmap?>(
                                initialValue = null,
                                key1 = app.defaultPackageName
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    try {
                                        val drawable = context.packageManager.getApplicationIcon(app.defaultPackageName)
                                        drawableToPreviewBitmap(drawable, 96)
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                        } else {
                                            Color.Transparent
                                        }
                                    )
                                    .clickable { selectedApp = app }
                                    .padding(horizontal = 8.dp, vertical = 8.dp)
                            ) {
                                val bmp = previewBmp
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.name,
                                        modifier = Modifier.size(40.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.defaultPackageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Seleccionada",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Botones Cancelar y Copiar abajo a la derecha
                    Row(
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        TextButton(
                            onClick = { showAppPickerDialog = false }
                        ) {
                            Text("Cancelar")
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Button(
                            enabled = selectedApp != null && !isCopying,
                            onClick = {
                                val targetSource = selectedApp ?: return@Button
                                showAppPickerDialog = false
                                isCopying = true
                                stats = CopyStats(
                                    copied = 0,
                                    total = installedApps.size,
                                    sourceAppName = targetSource.name,
                                    isFinished = false
                                )

                                scope.launch {
                                    try {
                                        val resultMap = extractAndCopyIconsFromApk(
                                            context = context,
                                            sourcePackageName = targetSource.defaultPackageName,
                                            homeScreenApps = installedApps,
                                            existingMappings = currentMappings,
                                            onProgress = { copiedSoFar, totalTarget ->
                                                stats = stats.copy(
                                                    copied = copiedSoFar,
                                                    total = totalTarget
                                                )
                                            }
                                        )

                                        if (resultMap.isEmpty()) {
                                            Toast.makeText(
                                                context,
                                                "No se encontraron iconos compatibles (appfilter.xml) en ${targetSource.name}",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            stats = stats.copy(
                                                copied = initialAssignedCount,
                                                total = installedApps.size,
                                                isFinished = true
                                            )
                                        } else {
                                            onIconsCopied(resultMap)
                                            stats = stats.copy(
                                                copied = resultMap.size,
                                                total = installedApps.size,
                                                isFinished = true
                                            )
                                            Toast.makeText(
                                                context,
                                                "Se copiaron ${resultMap.size} iconos de ${targetSource.name}",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            context,
                                            "Error al extraer iconos: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } finally {
                                        isCopying = false
                                    }
                                }
                            }
                        ) {
                            Text("Copiar")
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Copiar iconos",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose, enabled = !isCopying) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Botón principal al inicio de la pantalla
            Button(
                enabled = !isCopying,
                onClick = {
                    pickerSearch = ""
                    showAppPickerDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isCopying) "Copiando iconos..." else "Copiar iconos",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Gráfica circular de porcentaje debajo del botón
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp, horizontal = 16.dp)
                ) {
                    Text(
                        text = "Porcentaje de copiado de iconos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)
                    val progressColor = MaterialTheme.colorScheme.primary

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(180.dp)
                    ) {
                        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                            val strokeWidth = 18.dp.toPx()
                            drawArc(
                                color = trackColor,
                                startAngle = 0f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = progressColor,
                                startAngle = -90f,
                                sweepAngle = animatedFraction * 360f,
                                useCenter = false,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        }

                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "$percentageInt%",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                color = progressColor
                            )
                            Text(
                                text = "${stats.copied} / ${stats.total}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    LinearProgressIndicator(
                        progress = { animatedFraction },
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    val statusMessage = when {
                        isCopying && stats.sourceAppName.isNotBlank() ->
                            "Extrayendo iconos desde ${stats.sourceAppName}..."
                        stats.isFinished && stats.sourceAppName.isNotBlank() ->
                            "Último copiado: ${stats.copied} de ${stats.total} apps (${stats.sourceAppName})"
                        else ->
                            "Iconos asignados actualmente en la pantalla de inicio: ${stats.copied} de ${stats.total}"
                    }

                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

private suspend fun extractAndCopyIconsFromApk(
    context: Context,
    sourcePackageName: String,
    homeScreenApps: List<InstalledAppInfo>,
    existingMappings: Map<String, IconMapping>,
    onProgress: suspend (copied: Int, total: Int) -> Unit
): Map<String, IconMapping> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val targetRes = pm.getResourcesForApplication(sourcePackageName)

    val byExactComponent = mutableMapOf<String, String>()
    val byPackageOnly = mutableMapOf<String, String>()

    fun parseAppFilter(parser: XmlPullParser) {
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")
                val drawable = parser.getAttributeValue(null, "drawable")
                if (!component.isNullOrBlank() && !drawable.isNullOrBlank()) {
                    val cleaned = component
                        .removePrefix("ComponentInfo{")
                        .removeSuffix("}")
                        .trim()
                    byExactComponent[cleaned] = drawable.trim()
                    val pkg = cleaned.substringBefore("/")
                    if (pkg.isNotBlank() && !byPackageOnly.containsKey(pkg)) {
                        byPackageOnly[pkg] = drawable.trim()
                    }
                }
            }
            event = parser.next()
        }
    }

    // 1. Intentar leer assets/appfilter.xml (XML en texto plano)
    var parsed = false
    try {
        targetRes.assets.open("appfilter.xml").use { input ->
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(input, "UTF-8")
            parseAppFilter(parser)
            parsed = byExactComponent.isNotEmpty()
        }
    } catch (_: Exception) {
    }

    // 2. Respaldo: leer res/xml/appfilter.xml (XML binario compilado)
    if (!parsed) {
        val xmlResId = targetRes.getIdentifier("appfilter", "xml", sourcePackageName)
        if (xmlResId != 0) {
            targetRes.getXml(xmlResId).use { parser ->
                parseAppFilter(parser)
            }
        }
    }

    if (byExactComponent.isEmpty()) {
        return@withContext emptyMap()
    }

    val updatedMappings = mutableMapOf<String, IconMapping>()
    val totalApps = homeScreenApps.size
    var copiedCount = 0

    for (app in homeScreenApps) {
        val exactKey = "${app.defaultPackageName}/${app.defaultActivityName}"
        val drawableName = byExactComponent[exactKey] ?: byPackageOnly[app.defaultPackageName] ?: continue

        var resId = targetRes.getIdentifier(drawableName, "drawable", sourcePackageName)
        if (resId == 0) {
            resId = targetRes.getIdentifier(drawableName, "mipmap", sourcePackageName)
        }
        if (resId == 0) continue

        try {
            val drawable = targetRes.getDrawable(resId, null) ?: continue
            val bitmap = renderDrawableToBitmap(drawable, 192)
            val safeDrawableName = "ic_" + app.defaultPackageName.replace(Regex("[^a-zA-Z0-9_]"), "_")
            val savedUri = saveExtractedBitmap(context, bitmap, safeDrawableName)
            bitmap.recycle()

            val existing = existingMappings[app.id]
            updatedMappings[app.id] = IconMapping(
                appId = app.id,
                appName = existing?.appName ?: app.name,
                drawableName = existing?.drawableName ?: safeDrawableName,
                imageUri = savedUri,
                targets = existing?.targets?.takeIf { it.isNotEmpty() } ?: listOf(
                    ComponentTarget(
                        packageName = app.defaultPackageName,
                        activityName = app.defaultActivityName
                    )
                )
            )

            copiedCount++
            withContext(Dispatchers.Main) {
                onProgress(copiedCount, totalApps)
            }
        } catch (_: Exception) {
        }
    }

    updatedMappings
}
