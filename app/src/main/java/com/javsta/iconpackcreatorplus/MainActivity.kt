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
        onSaveCalendar(
            DynamicCalendarConfig(
                prefix = initialCalendar.prefix.ifBlank { "ic_calendar_" },
                dayUris = dayUris.toSortedMap(),
                targets = validTargets
            )
        )
    }

    val singleDayPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val day = activeDayForPicker
        if (uri != null && day != null && day in 1..31) {
            val savedUri = ProjectStorage.copyIconToInternalStorage(context, uri, "ic_calendar_day_$day")
            dayUris[day] = savedUri
            persistCalendar()
        }
        activeDayForPicker = null
    }

    val batchDaysPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val named = uris.map { uri -> uri to queryDisplayName(context, uri) }
            val numberRegex = Regex("(\\d{1,2})")
            val unassigned = mutableListOf<Uri>()
            var assignedCount = 0

            for ((uri, name) in named) {
                val baseName = name.substringBeforeLast('.')
                val matches = numberRegex.findAll(baseName).toList()
                val dayCandidate = matches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
                if (dayCandidate != null && dayCandidate in 1..31 && !dayUris.containsKey(dayCandidate)) {
                    val saved = ProjectStorage.copyIconToInternalStorage(context, uri, "ic_calendar_day_$dayCandidate")
                    dayUris[dayCandidate] = saved
                    assignedCount++
                } else {
                    unassigned.add(uri)
                }
            }

            if (unassigned.isNotEmpty()) {
                val sortedFallback = unassigned.sortedBy { queryDisplayName(context, it).lowercase() }
                var nextSlot = 1
                for (uri in sortedFallback) {
                    while (nextSlot <= 31 && dayUris.containsKey(nextSlot)) {
                        nextSlot++
                    }
                    if (nextSlot > 31) break
                    val saved = ProjectStorage.copyIconToInternalStorage(context, uri, "ic_calendar_day_$nextSlot")
                    dayUris[nextSlot] = saved
                    assignedCount++
                    nextSlot++
                }
            }

            persistCalendar()
            Toast.makeText(
                context,
                "$assignedCount iconos asignados al calendario",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    if (showInstalledAppPicker) {
        val filteredApps = installedApps.filter {
            it.name.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultPackageName.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultActivityName.contains(appPickerSearch, ignoreCase = true)
        }

        AlertDialog(
            onDismissRequest = { showInstalledAppPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.84f),
            title = {
                Text(
                    text = "Seleccionar aplicación instalada",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = appPickerSearch,
                        onValueChange = { appPickerSearch = it },
                        placeholder = { Text("Buscar app o paquete...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(filteredApps, key = { it.id }) { app ->
                            val appIconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.id) {
                                value = withContext(Dispatchers.IO) {
                                    try {
                                        val drawable = context.packageManager.getApplicationIcon(app.defaultPackageName)
                                        drawableToImageBitmap(drawable, 96)
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        draftPackageName = app.defaultPackageName
                                        draftActivityName = app.defaultActivityName
                                        showInstalledAppPicker = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                val bmp = appIconBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.name,
                                        modifier = Modifier.size(38.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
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
                                        text = "${app.defaultPackageName} / ${app.defaultActivityName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInstalledAppPicker = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    val activeSheetIndex = editingTargetIndex
    if (activeSheetIndex != null) {
        ModalBottomSheet(
            onDismissRequest = { editingTargetIndex = null },
            sheetState = targetSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = if (activeSheetIndex == -1) "Agregar componente de calendario" else "Editar componente",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(12.dp))

                FilledTonalButton(
                    onClick = {
                        appPickerSearch = ""
                        showInstalledAppPicker = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Seleccionar de apps instaladas")
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = draftPackageName,
                    onValueChange = { draftPackageName = it },
                    label = { Text("Package Name") },
                    placeholder = { Text("com.google.android.calendar") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = draftActivityName,
                    onValueChange = { draftActivityName = it },
                    label = { Text("Activity Name") },
                    placeholder = { Text("com.android.calendar.AllInOneActivity") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val cleanPkg = draftPackageName.trim()
                        val cleanAct = draftActivityName.trim()
                        if (cleanPkg.isNotEmpty() && cleanAct.isNotEmpty()) {
                            if (activeSheetIndex == -1) {
                                targets.add(ComponentTarget(cleanPkg, cleanAct))
                            } else if (activeSheetIndex in targets.indices) {
                                targets[activeSheetIndex] = ComponentTarget(cleanPkg, cleanAct)
                            }
                            persistCalendar()
                            editingTargetIndex = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (activeSheetIndex == -1) "Agregar" else "Guardar cambios")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Calendario dinámico (${dayUris.size}/31)",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    if (dayUris.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                dayUris.clear()
                                persistCalendar()
                                Toast.makeText(context, "Días del calendario limpiados", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Limpiar días",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .verticalScroll(rememberScrollState())
        ) {
            FilledTonalButton(
                onClick = { batchDaysPicker.launch(arrayOf("image/png", "image/*")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Seleccionar varios PNG (1 al 31)")
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Nombra tus archivos con el día (ej. 1.png ... 31.png) para asignarlos automáticamente, o toca cualquier cuadro abajo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(14.dp))

            val days = (1..31).toList()
            days.chunked(7).forEach { weekRow ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    weekRow.forEach { day ->
                        val uri = dayUris[day]
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(0.85f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    activeDayForPicker = day
                                    singleDayPicker.launch(arrayOf("image/png", "image/*"))
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (uri != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                }
                            )
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(3.dp)
                            ) {
                                Text(
                                    text = day.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (uri != null) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                if (uri != null) {
                                    AsyncImage(
                                        model = uri,
                                        contentDescription = "Día $day",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(32.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Agregar día $day",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    repeat(7 - weekRow.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Apps de calendario asociadas",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        draftPackageName = "com.google.android.calendar"
                        draftActivityName = ""
                        editingTargetIndex = -1
                    }
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Agregar")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            targets.forEachIndexed { index, target ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Package Name / Activity Name",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${target.packageName} / ${target.activityName}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        IconButton(
                            onClick = {
                                draftPackageName = target.packageName
                                draftActivityName = target.activityName
                                editingTargetIndex = index
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Editar componente",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                targets.removeAt(index)
                                persistCalendar()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar componente",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (index < targets.lastIndex) {
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DynamicClockEditorScreen(
    installedApps: List<InstalledAppInfo>,
    initialClock: DynamicClockConfig,
    onSaveClock: (DynamicClockConfig) -> Unit,
    onClose: () -> Unit
) {
    BackHandler { onClose() }

    val context = LocalContext.current
    var backgroundUri by remember { mutableStateOf(initialClock.backgroundUri) }
    var hourUri by remember { mutableStateOf(initialClock.hourUri) }
    var minuteUri by remember { mutableStateOf(initialClock.minuteUri) }
    var secondUri by remember { mutableStateOf(initialClock.secondUri) }
    var centerUri by remember { mutableStateOf(initialClock.centerUri) }

    val defaultClockTargets = remember(installedApps) {
        val detected = installedApps
            .filter {
                it.defaultPackageName.contains("deskclock", ignoreCase = true) ||
                it.defaultPackageName.contains("clock", ignoreCase = true) ||
                it.name.contains("reloj", ignoreCase = true) ||
                it.name.contains("clock", ignoreCase = true)
            }
            .map { ComponentTarget(it.defaultPackageName, it.defaultActivityName) }

        if (detected.isNotEmpty()) {
            detected
        } else {
            listOf(
                ComponentTarget(
                    packageName = "com.google.android.deskclock",
                    activityName = "com.android.deskclock.DeskClock"
                )
            )
        }
    }

    val targets = remember {
        mutableStateListOf<ComponentTarget>().apply {
            if (initialClock.targets.isNotEmpty()) {
                addAll(initialClock.targets)
            } else {
                addAll(defaultClockTargets)
            }
        }
    }

    var activeLayer by remember { mutableStateOf<String?>(null) }
    var editingTargetIndex by remember { mutableStateOf<Int?>(null) }
    var draftPackageName by remember { mutableStateOf("") }
    var draftActivityName by remember { mutableStateOf("") }
    var showInstalledAppPicker by remember { mutableStateOf(false) }
    var appPickerSearch by remember { mutableStateOf("") }
    val targetSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun persistClock(
        bg: Uri? = backgroundUri,
        hr: Uri? = hourUri,
        min: Uri? = minuteUri,
        sec: Uri? = secondUri,
        ctr: Uri? = centerUri
    ) {
        val validTargets = targets.filter {
            it.packageName.isNotBlank() && it.activityName.isNotBlank()
        }
        onSaveClock(
            DynamicClockConfig(
                backgroundUri = bg,
                hourUri = hr,
                minuteUri = min,
                secondUri = sec,
                centerUri = ctr,
                targets = validTargets
            )
        )
    }

    val layerPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val layer = activeLayer
        if (uri != null && layer != null) {
            val saved = ProjectStorage.copyIconToInternalStorage(context, uri, "ic_clock_$layer")
            when (layer) {
                "bg" -> {
                    backgroundUri = saved
                    persistClock(bg = saved)
                }
                "hour" -> {
                    hourUri = saved
                    persistClock(hr = saved)
                }
                "minute" -> {
                    minuteUri = saved
                    persistClock(min = saved)
                }
                "second" -> {
                    secondUri = saved
                    persistClock(sec = saved)
                }
                "center" -> {
                    centerUri = saved
                    persistClock(ctr = saved)
                }
            }
        }
        activeLayer = null
    }

    if (showInstalledAppPicker) {
        val filteredApps = installedApps.filter {
            it.name.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultPackageName.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultActivityName.contains(appPickerSearch, ignoreCase = true)
        }

        AlertDialog(
            onDismissRequest = { showInstalledAppPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.84f),
            title = {
                Text(
                    text = "Seleccionar aplicación instalada",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = appPickerSearch,
                        onValueChange = { appPickerSearch = it },
                        placeholder = { Text("Buscar app o paquete...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(filteredApps, key = { it.id }) { app ->
                            val appIconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.id) {
                                value = withContext(Dispatchers.IO) {
                                    try {
                                        val drawable = context.packageManager.getApplicationIcon(app.defaultPackageName)
                                        drawableToImageBitmap(drawable, 96)
                                    } catch (_: Exception) {
                                        null
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        draftPackageName = app.defaultPackageName
                                        draftActivityName = app.defaultActivityName
                                        showInstalledAppPicker = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                val bmp = appIconBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.name,
                                        modifier = Modifier.size(38.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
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
                                        text = "${app.defaultPackageName} / ${app.defaultActivityName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInstalledAppPicker = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    val activeSheetIndex = editingTargetIndex
    if (activeSheetIndex != null) {
        ModalBottomSheet(
            onDismissRequest = { editingTargetIndex = null },
            sheetState = targetSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = if (activeSheetIndex == -1) "Agregar componente de reloj" else "Editar componente",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(12.dp))

                FilledTonalButton(
                    onClick = {
                        appPickerSearch = ""
                        showInstalledAppPicker = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Seleccionar de apps instaladas")
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = draftPackageName,
                    onValueChange = { draftPackageName = it },
                    label = { Text("Package Name") },
                    placeholder = { Text("com.google.android.deskclock") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = draftActivityName,
                    onValueChange = { draftActivityName = it },
                    label = { Text("Activity Name") },
                    placeholder = { Text("com.android.deskclock.DeskClock") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val cleanPkg = draftPackageName.trim()
                        val cleanAct = draftActivityName.trim()
                        if (cleanPkg.isNotEmpty() && cleanAct.isNotEmpty()) {
                            if (activeSheetIndex == -1) {
                                targets.add(ComponentTarget(cleanPkg, cleanAct))
                            } else if (activeSheetIndex in targets.indices) {
                                targets[activeSheetIndex] = ComponentTarget(cleanPkg, cleanAct)
                            }
                            persistClock()
                            editingTargetIndex = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (activeSheetIndex == -1) "Agregar" else "Guardar cambios")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Reloj dinámico",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    if (backgroundUri != null || hourUri != null || minuteUri != null || secondUri != null || centerUri != null) {
                        IconButton(
                            onClick = {
                                backgroundUri = null
                                hourUri = null
                                minuteUri = null
                                secondUri = null
                                centerUri = null
                                persistClock(bg = null, hr = null, min = null, sec = null, ctr = null)
                                Toast.makeText(context, "Capas del reloj limpiadas", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Limpiar reloj",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(16.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(110.dp)
                    ) {
                        if (backgroundUri != null) {
                            AsyncImage(
                                model = backgroundUri,
                                contentDescription = "Esfera",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                modifier = Modifier.size(48.dp)
                            )
                        }
                        if (hourUri != null) {
                            AsyncImage(
                                model = hourUri,
                                contentDescription = "Hora",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .rotate(305f)
                            )
                        }
                        if (minuteUri != null) {
                            AsyncImage(
                                model = minuteUri,
                                contentDescription = "Minuto",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .rotate(60f)
                            )
                        }
                        if (secondUri != null) {
                            AsyncImage(
                                model = secondUri,
                                contentDescription = "Segundo",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .rotate(180f)
                            )
                        }
                        if (centerUri != null) {
                            AsyncImage(
                                model = centerUri,
                                contentDescription = "Centro",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Vista previa (10:10). Dibuja las manecillas apuntando a las 12:00.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val layers = listOf(
                Triple("bg", "1. Fondo / Esfera del reloj (Obligatorio)", backgroundUri),
                Triple("hour", "2. Manecilla de hora", hourUri),
                Triple("minute", "3. Manecilla de minuto", minuteUri),
                Triple("second", "4. Manecilla de segundo (Opcional)", secondUri),
                Triple("center", "5. Centro del reloj (Opcional)", centerUri)
            )

            layers.forEach { (key, title, uri) ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (uri != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            activeLayer = key
                            layerPicker.launch(arrayOf("image/png", "image/*"))
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        if (uri != null) {
                            AsyncImage(
                                model = uri,
                                contentDescription = title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(44.dp)
                            )
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddPhotoAlternate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (uri != null) "PNG cargado · Toca para cambiar" else "Toca para elegir PNG",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (uri != null) {
                            IconButton(
                                onClick = {
                                    when (key) {
                                        "bg" -> {
                                            backgroundUri = null
                                            persistClock(bg = null)
                                        }
                                        "hour" -> {
                                            hourUri = null
                                            persistClock(hr = null)
                                        }
                                        "minute" -> {
                                            minuteUri = null
                                            persistClock(min = null)
                                        }
                                        "second" -> {
                                            secondUri = null
                                            persistClock(sec = null)
                                        }
                                        "center" -> {
                                            centerUri = null
                                            persistClock(ctr = null)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Quitar capa",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Apps de reloj asociadas",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        draftPackageName = "com.google.android.deskclock"
                        draftActivityName = ""
                        editingTargetIndex = -1
                    }
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Agregar")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            targets.forEachIndexed { index, target ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Package Name / Activity Name",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${target.packageName} / ${target.activityName}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        IconButton(
                            onClick = {
                                draftPackageName = target.packageName
                                draftActivityName = target.activityName
                                editingTargetIndex = index
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Editar componente",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                targets.removeAt(index)
                                persistClock()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar componente",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (index < targets.lastIndex) {
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppIconEditorScreen(
    appInfo: InstalledAppInfo,
    installedApps: List<InstalledAppInfo>,
    initialMapping: IconMapping,
    onAutoSave: (IconMapping) -> Unit,
    onDeleteCustomIcon: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    BackHandler { onClose() }

    val context = LocalContext.current
    var customName by remember { mutableStateOf(initialMapping.appName) }
    var selectedUri by remember { mutableStateOf(initialMapping.imageUri) }
    val targets = remember {
        mutableStateListOf<ComponentTarget>().apply {
            addAll(initialMapping.targets)
        }
    }

    var editingTargetIndex by remember { mutableStateOf<Int?>(null) }
    var draftPackageName by remember { mutableStateOf("") }
    var draftActivityName by remember { mutableStateOf("") }
    var showInstalledAppPicker by remember { mutableStateOf(false) }
    var appPickerSearch by remember { mutableStateOf("") }
    val targetSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun triggerAutoSave(
        uriToSave: Uri? = selectedUri,
        nameToSave: String = customName
    ) {
        val validTargets = targets.filter {
            it.packageName.isNotBlank() && it.activityName.isNotBlank()
        }.let { list ->
            if (list.isEmpty() && !appInfo.isCustom &&
                appInfo.defaultPackageName.isNotBlank() && appInfo.defaultActivityName.isNotBlank()
            ) {
                listOf(
                    ComponentTarget(
                        packageName = appInfo.defaultPackageName,
                        activityName = appInfo.defaultActivityName
                    )
                )
            } else {
                list
            }
        }
        onAutoSave(
            initialMapping.copy(
                appName = if (appInfo.isCustom) nameToSave else initialMapping.appName,
                imageUri = uriToSave,
                targets = validTargets
            )
        )
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedUri = uri
            triggerAutoSave(uriToSave = uri)
        }
    }

    val fileExplorerPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedUri = uri
            triggerAutoSave(uriToSave = uri)
        }
    }

    if (showInstalledAppPicker) {
        val filteredApps = installedApps.filter {
            it.name.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultPackageName.contains(appPickerSearch, ignoreCase = true) ||
            it.defaultActivityName.contains(appPickerSearch, ignoreCase = true)
        }

        AlertDialog(
            onDismissRequest = { showInstalledAppPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.84f),
            title = {
                Text(
                    text = "Seleccionar aplicación instalada",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = appPickerSearch,
                        onValueChange = { appPickerSearch = it },
                        placeholder = { Text("Buscar app o paquete...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null)
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(filteredApps, key = { it.id }) { app ->
                            val appIconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.id) {
                                value = withContext(Dispatchers.IO) {
                                    try {
                                        val drawable = context.packageManager.getApplicationIcon(app.defaultPackageName)
                                        drawableToImageBitmap(drawable, 96)
                                    } catch (e: Exception) {
                                        null
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        draftPackageName = app.defaultPackageName
                                        draftActivityName = app.defaultActivityName
                                        if (appInfo.isCustom && customName.isBlank()) {
                                            customName = app.name
                                            triggerAutoSave(nameToSave = app.name)
                                        }
                                        showInstalledAppPicker = false
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                            ) {
                                val bmp = appIconBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = app.name,
                                        modifier = Modifier.size(38.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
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
                                        text = "${app.defaultPackageName} / ${app.defaultActivityName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInstalledAppPicker = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    val activeSheetIndex = editingTargetIndex
    if (activeSheetIndex != null) {
        ModalBottomSheet(
            onDismissRequest = { editingTargetIndex = null },
            sheetState = targetSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = if (activeSheetIndex == -1) "Agregar componente" else "Editar componente",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(12.dp))

                FilledTonalButton(
                    onClick = {
                        appPickerSearch = ""
                        showInstalledAppPicker = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Seleccionar de apps instaladas")
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = draftPackageName,
                    onValueChange = { draftPackageName = it },
                    label = { Text("Package Name") },
                    placeholder = { Text(appInfo.defaultPackageName.ifEmpty { "com.ejemplo.app" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = draftActivityName,
                    onValueChange = { draftActivityName = it },
                    label = { Text("Activity Name") },
                    placeholder = { Text(appInfo.defaultActivityName.ifEmpty { "com.ejemplo.app.MainActivity" }) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        val cleanPkg = draftPackageName.trim()
                        val cleanAct = draftActivityName.trim()
                        if (cleanPkg.isNotEmpty() && cleanAct.isNotEmpty()) {
                            if (activeSheetIndex == -1) {
                                targets.add(ComponentTarget(cleanPkg, cleanAct))
                            } else if (activeSheetIndex in targets.indices) {
                                targets[activeSheetIndex] = ComponentTarget(cleanPkg, cleanAct)
                            }
                            triggerAutoSave()
                            editingTargetIndex = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (activeSheetIndex == -1) "Agregar" else "Guardar cambios")
                }
            }
        }
    }

    val topBarTitle = if (appInfo.isCustom) {
        customName.trim().ifEmpty { "Icono personalizado" }
    } else {
        appInfo.name
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        topBarTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    if (appInfo.isCustom && onDeleteCustomIcon != null) {
                        IconButton(onClick = onDeleteCustomIcon) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar icono personalizado",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { galleryPicker.launch("image/png") },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                )
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp, horizontal = 12.dp)
                ) {
                    if (selectedUri != null) {
                        AsyncImage(
                            model = selectedUri,
                            contentDescription = topBarTitle,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(110.dp)
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(110.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddPhotoAlternate,
                                contentDescription = "Elegir imagen",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Toca en la imagen para cambiarla",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { fileExplorerPicker.launch(arrayOf("image/png", "image/*")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Seleccionar desde explorador de archivos")
            }

            if (appInfo.isCustom) {
                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = customName,
                    onValueChange = {
                        customName = it
                        triggerAutoSave(nameToSave = it)
                    },
                    label = { Text("Nombre del icono") },
                    placeholder = { Text("Ej. Calculadora, Ajustes, Carpeta...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Componentes asociados",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        draftPackageName = appInfo.defaultPackageName
                        draftActivityName = ""
                        editingTargetIndex = -1
                    }
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Agregar")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            targets.forEachIndexed { index, target ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Package Name / Activity Name",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${target.packageName} / ${target.activityName}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }

                        IconButton(
                            onClick = {
                                draftPackageName = target.packageName
                                draftActivityName = target.activityName
                                editingTargetIndex = index
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Editar Package y Activity Name",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                targets.removeAt(index)
                                if (targets.isEmpty() && !appInfo.isCustom) {
                                    targets.add(
                                        ComponentTarget(
                                            packageName = appInfo.defaultPackageName,
                                            activityName = appInfo.defaultActivityName
                                        )
                                    )
                                }
                                triggerAutoSave()
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar componente",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    if (index < targets.lastIndex) {
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}
