package com.javsta.iconpackcreatorplus

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppThemeMode(val label: String) {
    AUTO("Automático"),
    LIGHT("Claro"),
    DARK("Oscuro")
}

data class InstalledAppInfo(
    val id: String,
    val name: String,
    val defaultPackageName: String,
    val defaultActivityName: String,
    val isCustom: Boolean = false
)

private fun drawableToImageBitmap(drawable: Drawable, size: Int = 96): ImageBitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, size, size)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx) ?: ""
                }
            }
        } catch (_: Exception) {
        }
    }
    return uri.lastPathSegment ?: ""
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = remember { getSharedPreferences("iconpack_ui_prefs", Context.MODE_PRIVATE) }
            var themeMode by remember {
                val saved = prefs.getString("theme_mode", AppThemeMode.AUTO.name)
                mutableStateOf(
                    runCatching { AppThemeMode.valueOf(saved ?: AppThemeMode.AUTO.name) }
                        .getOrDefault(AppThemeMode.AUTO)
                )
            }

            val isDark = when (themeMode) {
                AppThemeMode.AUTO -> isSystemInDarkTheme()
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
            }

            SideEffect {
                val barColor = if (isDark) {
                    AndroidColor.parseColor("#121316")
                } else {
                    AndroidColor.parseColor("#F2F3F5")
                }
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(barColor)
                    } else {
                        SystemBarStyle.light(barColor, barColor)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(barColor)
                    } else {
                        SystemBarStyle.light(barColor, barColor)
                    }
                )
            }

            MaterialTheme(
                colorScheme = if (isDark) darkColorScheme() else lightColorScheme()
            ) {
                IconPackCreatorPlusApp(
                    isDarkTheme = isDark,
                    themeMode = themeMode,
                    onSelectTheme = { selected ->
                        themeMode = selected
                        prefs.edit().putString("theme_mode", selected.name).apply()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconPackCreatorPlusApp(
    isDarkTheme: Boolean = false,
    themeMode: AppThemeMode = AppThemeMode.AUTO,
    onSelectTheme: (AppThemeMode) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val savedProject = remember { ProjectStorage.loadProject(context) }

    var packName by remember { mutableStateOf(savedProject.packName) }
    var generatedPackageName by remember { mutableStateOf(savedProject.generatedPackageName) }
    var generatedActivityName by remember { mutableStateOf(savedProject.generatedActivityName) }
    var generatedVersionCode by remember { mutableStateOf(savedProject.versionCode.toString()) }
    var generatedVersionName by remember { mutableStateOf(savedProject.versionName) }
    var packLauncherIconUri by remember { mutableStateOf(savedProject.packLauncherIconUri) }
    var dynamicCalendar by remember { mutableStateOf(savedProject.dynamicCalendar) }
    var dynamicClock by remember { mutableStateOf(savedProject.dynamicClock) }

    var showApkBottomSheet by remember { mutableStateOf(false) }
    var showDeleteProjectConfirm by remember { mutableStateOf(false) }
    var isBackingUpOrRestoring by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var searchQuery by remember { mutableStateOf("") }
    var editingApp by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var editingCalendar by remember { mutableStateOf(false) }
    var editingClock by remember { mutableStateOf(false) }
    var isBuilding by remember { mutableStateOf(false) }
    var generatedApkSuccessName by remember { mutableStateOf<String?>(null) }

    val mappings = remember {
        mutableStateMapOf<String, IconMapping>().apply {
            putAll(savedProject.mappings)
        }
    }

    fun persistAll() {
        ProjectStorage.saveProject(
            context = context,
            packName = packName,
            generatedPackageName = generatedPackageName,
            generatedActivityName = generatedActivityName,
            versionCode = generatedVersionCode.toIntOrNull()?.coerceAtLeast(1) ?: 1,
            versionName = generatedVersionName.ifBlank { "1.0" },
            packLauncherIconUri = packLauncherIconUri,
            mappings = mappings.toMap(),
            dynamicCalendar = dynamicCalendar,
            dynamicClock = dynamicClock
        )
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { destUri: Uri? ->
        if (destUri != null) {
            isBackingUpOrRestoring = true
            scope.launch {
                try {
                    persistAll()
                    withContext(Dispatchers.IO) {
                        ProjectStorage.exportProjectBackupZip(context, destUri)
                    }
                    Toast.makeText(
                        context,
                        "Copia de seguridad guardada con éxito",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        "Error al guardar respaldo: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    isBackingUpOrRestoring = false
                }
            }
        }
    }

    val backupRestoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { sourceUri: Uri? ->
        if (sourceUri != null) {
            isBackingUpOrRestoring = true
            scope.launch {
                try {
                    val restored = withContext(Dispatchers.IO) {
                        ProjectStorage.restoreProjectBackupZip(context, sourceUri)
                    }
                    packName = restored.packName
                    generatedPackageName = restored.generatedPackageName
                    generatedActivityName = restored.generatedActivityName
                    generatedVersionCode = restored.versionCode.toString()
                    generatedVersionName = restored.versionName
                    packLauncherIconUri = restored.packLauncherIconUri
                    dynamicCalendar = restored.dynamicCalendar
                    dynamicClock = restored.dynamicClock
                    mappings.clear()
                    mappings.putAll(restored.mappings)
                    searchQuery = ""
                    showApkBottomSheet = false
                    Toast.makeText(
                        context,
                        "Proyecto restaurado (${restored.mappings.size} iconos)",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        "Error al restaurar respaldo: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                } finally {
                    isBackingUpOrRestoring = false
                }
            }
        }
    }

    val packIconPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val savedUri = ProjectStorage.copyIconToInternalStorage(context, uri, "pack_launcher_icon")
            packLauncherIconUri = savedUri
            persistAll()
            Toast.makeText(context, "Icono de la APK actualizado", Toast.LENGTH_SHORT).show()
        }
    }

    val installedApps = remember {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            .map { resolveInfo ->
                val appName = resolveInfo.loadLabel(pm).toString()
                val pkg = resolveInfo.activityInfo.packageName
                val cls = resolveInfo.activityInfo.name
                InstalledAppInfo(
                    id = "$pkg/$cls",
                    name = appName,
                    defaultPackageName = pkg,
                    defaultActivityName = cls
                )
            }
            .distinctBy { it.id }
            .sortedBy { it.name.lowercase() }
    }

    if (editingCalendar) {
        DynamicCalendarEditorScreen(
            installedApps = installedApps,
            initialCalendar = dynamicCalendar,
            onSaveCalendar = { updatedCalendar ->
                dynamicCalendar = updatedCalendar
                persistAll()
            },
            onClose = {
                editingCalendar = false
            }
        )
        return
    }

    if (editingClock) {
        DynamicClockEditorScreen(
            installedApps = installedApps,
            initialClock = dynamicClock,
            onSaveClock = { updatedClock ->
                dynamicClock = updatedClock
                persistAll()
            },
            onClose = {
                editingClock = false
            }
        )
        return
    }

    val currentEditing = editingApp
    if (currentEditing != null) {
        val existing = mappings[currentEditing.id] ?: IconMapping(
            appId = currentEditing.id,
            appName = if (currentEditing.isCustom) "" else currentEditing.name,
            drawableName = if (currentEditing.isCustom) {
                "ic_" + currentEditing.id.replace(Regex("[^a-zA-Z0-9_]"), "_")
            } else {
                "ic_" + currentEditing.defaultPackageName.replace(Regex("[^a-zA-Z0-9_]"), "_")
            },
            imageUri = null,
            targets = if (currentEditing.isCustom) {
                emptyList()
            } else {
                listOf(
                    ComponentTarget(
                        packageName = currentEditing.defaultPackageName,
                        activityName = currentEditing.defaultActivityName
                    )
                )
            }
        )

        AppIconEditorScreen(
            appInfo = currentEditing,
            installedApps = installedApps,
            initialMapping = existing,
            onAutoSave = { updatedMapping ->
                val persistedUri = updatedMapping.imageUri?.let { uri ->
                    ProjectStorage.copyIconToInternalStorage(context, uri, updatedMapping.drawableName)
                }

                if (currentEditing.isCustom) {
                    if (persistedUri == null && updatedMapping.targets.isEmpty() && updatedMapping.appName.isBlank()) {
                        mappings.remove(currentEditing.id)
                    } else {
                        mappings[currentEditing.id] = updatedMapping.copy(imageUri = persistedUri)
                    }
                } else {
                    if (persistedUri == null && updatedMapping.targets.size <= 1) {
                        mappings.remove(currentEditing.id)
                    } else {
                        mappings[currentEditing.id] = updatedMapping.copy(imageUri = persistedUri)
                    }
                }
                persistAll()
            },
            onDeleteCustomIcon = if (currentEditing.isCustom) {
                {
                    mappings.remove(currentEditing.id)
                    persistAll()
                    editingApp = null
                    Toast.makeText(context, "Icono personalizado eliminado", Toast.LENGTH_SHORT).show()
                }
            } else null,
            onClose = {
                editingApp = null
            }
        )
        return
    }

    val calendarReady = dynamicCalendar.dayUris.isNotEmpty() && dynamicCalendar.targets.isNotEmpty()
    val clockReady = dynamicClock.backgroundUri != null && dynamicClock.targets.isNotEmpty()
    val readyCount = mappings.values.count { it.imageUri != null && it.targets.isNotEmpty() } +
        (if (calendarReady) 1 else 0) +
        (if (clockReady) 1 else 0)

    val successName = generatedApkSuccessName
    if (successName != null) {
        AlertDialog(
            onDismissRequest = { generatedApkSuccessName = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            },
            title = {
                Text("APK generado con éxito")
            },
            text = {
                Text(
                    "El archivo \"$successName\" se guardó en tu carpeta:\n\nDescargas / IconPackCreatorPlus / $successName"
                )
            },
            confirmButton = {
                Button(onClick = { generatedApkSuccessName = null }) {
                    Text("Aceptar")
                }
            }
        )
    }

    if (showDeleteProjectConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteProjectConfirm = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text("¿Borrar proyecto actual?")
            },
            text = {
                Text("Se eliminarán todos los iconos asignados, los iconos personalizados, el calendario dinámico, el reloj dinámico y la configuración guardada del proyecto.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    onClick = {
                        ProjectStorage.clearProject(context)
                        mappings.clear()
                        dynamicCalendar = DynamicCalendarConfig()
                        dynamicClock = DynamicClockConfig()
                        packName = "Mi Paquete Plus"
                        generatedPackageName = "com.javsta.mipaqueteplus"
                        generatedActivityName = ".MainActivity"
                        generatedVersionCode = "1"
                        generatedVersionName = "1.0"
                        packLauncherIconUri = null
                        searchQuery = ""
                        showDeleteProjectConfirm = false
                        showApkBottomSheet = false
                        Toast.makeText(context, "Proyecto borrado", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Borrar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteProjectConfirm = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showApkBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = { showApkBottomSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "Tema de la aplicación",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val themeOptions = listOf(
                        Triple(AppThemeMode.AUTO, "Automático", Icons.Default.BrightnessAuto),
                        Triple(AppThemeMode.DARK, "Oscuro", Icons.Default.DarkMode),
                        Triple(AppThemeMode.LIGHT, "Claro", Icons.Default.LightMode)
                    )
                    themeOptions.forEach { (mode, title, icon) ->
                        val isSelected = themeMode == mode
                        if (isSelected) {
                            Button(
                                onClick = { onSelectTheme(mode) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onSelectTheme(mode) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Configuración del APK a generar",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { packIconPicker.launch(arrayOf("image/png", "image/*")) }
                        .padding(vertical = 6.dp)
                ) {
                    if (packLauncherIconUri != null) {
                        AsyncImage(
                            model = packLauncherIconUri,
                            contentDescription = "Icono APK",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(52.dp)
                        )
                    } else {
                        Surface(
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.AddPhotoAlternate,
                                    contentDescription = "Elegir icono APK",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Icono de la APK",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (packLauncherIconUri != null) "Toca para cambiar el PNG" else "Toca para agregar un PNG",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = generatedPackageName,
                    onValueChange = {
                        generatedPackageName = it
                        persistAll()
                    },
                    label = { Text("Package Name") },
                    placeholder = { Text("com.javsta.mipaquete") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = generatedActivityName,
                    onValueChange = {
                        generatedActivityName = it
                        persistAll()
                    },
                    label = { Text("Activity Name") },
                    placeholder = { Text(".MainActivity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = generatedVersionCode,
                        onValueChange = { input ->
                            val digitsOnly = input.filter { it.isDigit() }
                            generatedVersionCode = digitsOnly
                            persistAll()
                        },
                        label = { Text("Version Code") },
                        placeholder = { Text("1") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )

                    OutlinedTextField(
                        value = generatedVersionName,
                        onValueChange = {
                            generatedVersionName = it
                            persistAll()
                        },
                        label = { Text("Version Name") },
                        placeholder = { Text("1.0") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        persistAll()
                        showApkBottomSheet = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Listo")
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Copia de seguridad del proyecto",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilledTonalButton(
                        enabled = !isBackingUpOrRestoring,
                        onClick = {
                            val safeZipName = packName.trim()
                                .ifEmpty { "IconPackBackup" }
                                .replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".zip"
                            backupExportLauncher.launch(safeZipName)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderZip,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Crear ZIP", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    OutlinedButton(
                        enabled = !isBackingUpOrRestoring,
                        onClick = {
                            backupRestoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Restaurar ZIP", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    enabled = !isBackingUpOrRestoring,
                    onClick = { showDeleteProjectConfirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Borrar proyecto")
                }
            }
        }
    }

    val screenBg = if (isDarkTheme) Color(0xFF121316) else Color(0xFFF2F3F5)
    val cardSurfaceBg = if (isDarkTheme) Color(0xFF1E2025) else Color.White
    val inputCornerShape = RoundedCornerShape(14.dp)

    val customEntries = mappings.values
        .filter { it.appId.startsWith("custom_") }
        .map { mapping ->
            val firstTarget = mapping.targets.firstOrNull()
            val displayLabel = mapping.appName.trim().ifEmpty {
                firstTarget?.packageName?.takeIf { it.isNotBlank() } ?: "Icono personalizado"
            }
            InstalledAppInfo(
                id = mapping.appId,
                name = displayLabel,
                defaultPackageName = firstTarget?.packageName.orEmpty(),
                defaultActivityName = firstTarget?.activityName.orEmpty(),
                isCustom = true
            )
        }

    val allDisplayItems = customEntries + installedApps

    Scaffold(
        containerColor = screenBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = screenBg
                ),
                title = { Text("Icon Pack Plus") },
                actions = {
                    IconButton(onClick = { editingCalendar = true }) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = "Configurar calendario dinámico"
                        )
                    }
                    IconButton(onClick = { editingClock = true }) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = "Configurar reloj dinámico"
                        )
                    }
                    IconButton(onClick = { showApkBottomSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurar Package y Activity Name del APK"
                        )
                    }
                    Button(
                        enabled = !isBuilding,
                        onClick = {
                            if (readyCount == 0) {
                                Toast.makeText(context, "Elige al menos un icono PNG", Toast.LENGTH_SHORT).show()
                            } else {
                                isBuilding = true
                                scope.launch {
                                    try {
                                        val savedFileName = withContext(Dispatchers.IO) {
                                            ApkBuilder.buildAndSignIconPackApk(
                                                context = context,
                                                packName = packName,
                                                targetPackageName = generatedPackageName,
                                                targetActivityName = generatedActivityName,
                                                versionCode = generatedVersionCode.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                                                versionName = generatedVersionName.ifBlank { "1.0" },
                                                packLauncherIconUri = packLauncherIconUri,
                                                mappings = mappings.values.toList(),
                                                dynamicCalendar = dynamicCalendar,
                                                dynamicClock = dynamicClock
                                            )
                                        }
                                        Toast.makeText(
                                            context,
                                            "APK generado con éxito y guardado en Descargas",
                                            Toast.LENGTH_LONG
                                        ).show()
                                        generatedApkSuccessName = savedFileName
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            context,
                                            "Error: ${e.message}",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } finally {
                                        isBuilding = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text(if (isBuilding) "Creando..." else "Crear APK")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    val customId = "custom_${System.currentTimeMillis()}"
                    editingApp = InstalledAppInfo(
                        id = customId,
                        name = "",
                        defaultPackageName = "",
                        defaultActivityName = "",
                        isCustom = true
                    )
                },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Agregar icono personalizado"
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg)
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(inputCornerShape)
                        .background(cardSurfaceBg)
                        .clickable { packIconPicker.launch(arrayOf("image/png", "image/*")) }
                ) {
                    if (packLauncherIconUri != null) {
                        AsyncImage(
                            model = packLauncherIconUri,
                            contentDescription = "Icono del paquete APK",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AddPhotoAlternate,
                            contentDescription = "Agregar icono para APK",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                TextField(
                    value = packName,
                    onValueChange = {
                        packName = it
                        persistAll()
                    },
                    placeholder = { Text("Nombre del paquete de iconos") },
                    singleLine = true,
                    shape = inputCornerShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = cardSurfaceBg,
                        unfocusedContainerColor = cardSurfaceBg,
                        disabledContainerColor = cardSurfaceBg,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Buscar aplicación...") },
                singleLine = true,
                shape = inputCornerShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = cardSurfaceBg,
                    unfocusedContainerColor = cardSurfaceBg,
                    disabledContainerColor = cardSurfaceBg,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            val filtered = allDisplayItems.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                it.defaultPackageName.contains(searchQuery, ignoreCase = true)
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 80.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.id }) { app ->
                    val mapping = mappings[app.id]
                    val iconUri = mapping?.imageUri

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { editingApp = app }
                            .padding(4.dp)
                    ) {
                        if (iconUri != null) {
                            AsyncImage(
                                model = iconUri,
                                contentDescription = app.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(58.dp)
                            )
                        } else {
                            Surface(
                                modifier = Modifier.size(58.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = cardSurfaceBg,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(cardSurfaceBg)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = app.name,
                            color = if (isDarkTheme) Color(0xFFF4F5F7) else Color(0xFF14151A),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DynamicCalendarEditorScreen(
    installedApps: List<InstalledAppInfo>,
    initialCalendar: DynamicCalendarConfig,
    onSaveCalendar: (DynamicCalendarConfig) -> Unit,
    onClose: () -> Unit
) {
    BackHandler { onClose() }

    val context = LocalContext.current
    val dayUris = remember {
        mutableStateMapOf<Int, Uri>().apply {
            putAll(initialCalendar.dayUris)
        }
    }

    val defaultCalendarTargets = remember(installedApps) {
        val detected = installedApps
            .filter {
                it.defaultPackageName.contains("calendar", ignoreCase = true) ||
                it.name.contains("calendario", ignoreCase = true) ||
                it.name.contains("calendar", ignoreCase = true)
            }
            .map { ComponentTarget(it.defaultPackageName, it.defaultActivityName) }

        if (detected.isNotEmpty()) {
            detected
        } else {
            listOf(
                ComponentTarget(
                    packageName = "com.google.android.calendar",
                    activityName = "com.android.calendar.AllInOneActivity"
                )
            )
        }
    }

    val targets = remember {
        mutableStateListOf<ComponentTarget>().apply {
            if (initialCalendar.targets.isNotEmpty()) {
                addAll(initialCalendar.targets)
            } else {
                addAll(defaultCalendarTargets)
            }
        }
    }

    var activeDayForPicker by remember { mutableStateOf<Int?>(null) }
    var editingTargetIndex by remember { mutableStateOf<Int?>(null) }
    var draftPackageName by remember { mutableStateOf("") }
    var draftActivityName by remember { mutableStateOf("") }
    var showInstalledAppPicker by remember { mutableStateOf(false) }
    var appPickerSearch by remember { mutableStateOf("") }
    val targetSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun persistCalendar() {
        val validTargets = targets.filter {
            it.packageName.isNotBlank() && it.activityName.isNotBlank()
        }
