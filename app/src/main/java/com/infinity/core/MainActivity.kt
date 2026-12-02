package com.infinity.core

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val InfinityInk = Color(0xFF101827)
private val InfinityMuted = Color(0xFFB7C7D9)
private val InfinityPanel = Color(0xF0182A42)

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        InfinityNotificationStore.refreshAccess(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(13, 22, 37)
        window.navigationBarColor = android.graphics.Color.rgb(13, 22, 37)
        setContent { Infinity08App() }
    }
}

private data class DeskItem(val id: String, val label: String, val glyph: String, val packageName: String? = null)

@Composable
private fun InfinityAppBadge(item: DeskItem, size: androidx.compose.ui.unit.Dp, accent: Color, iconPack: String = "infinity") {
    val context = LocalContext.current
    val androidIcon = remember(item.packageName) {
        item.packageName?.let { packageName ->
            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, 128, 128)
                drawable.draw(canvas)
                bitmap.asImageBitmap()
            }.getOrNull()
        }
    }
    val identity = when (item.id) {
        "files" -> Color(0xFF48B5FF)
        "notes" -> Color(0xFFFFC66D)
        "apps" -> Color(0xFFB69CFF)
        "connect" -> Color(0xFF55D6A4)
        "settings" -> Color(0xFFFF8E78)
        "orbit" -> Color(0xFFB69CFF)
        else -> Color(0xFF56D6C9)
    }
    val appIcon = when (item.id) {
        "files" -> Icons.Filled.FolderOpen
        "notes" -> Icons.Filled.EditNote
        "apps" -> Icons.Filled.Apps
        "connect" -> Icons.Filled.Computer
        "settings" -> Icons.Filled.Palette
        "orbit" -> Icons.Filled.Apps
        else -> Icons.Filled.Info
    }
    Box(
        Modifier.size(size).shadow(14.dp, RoundedCornerShape(size * if (iconPack == "windows11") .22f else .25f))
            .background(
                Brush.linearGradient(
                    when (iconPack) {
                        "windows11" -> listOf(Color(0xFFB9E4FF), Color(0xFF1687D9), Color(0xFF07549B))
                        else -> listOf(identity.copy(.36f), Color(0xFF142A43), Color(0xFF101827))
                    }
                ), RoundedCornerShape(size * if (iconPack == "windows11") .22f else .25f)
            )
            .border(1.4.dp, if (iconPack == "windows11") Color(0xFFBDEBFF) else identity.copy(.82f), RoundedCornerShape(size * .25f)),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.fillMaxSize().padding(size * .12f).border(1.dp, Color.White.copy(.08f), RoundedCornerShape(size * .2f)))
        if (androidIcon != null) {
            Image(bitmap = androidIcon, contentDescription = item.label,
                modifier = Modifier.fillMaxSize().padding(size * .12f), contentScale = ContentScale.Fit)
        } else {
            Icon(imageVector = appIcon, contentDescription = item.label,
                tint = if (iconPack == "windows11") Color(0xFFF4FAFF) else identity,
                modifier = Modifier.size(size * .53f))
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(size * .10f).size(size * .10f).background(accent, CircleShape))
    }
}

private data class DeskWindow(
    val id: String,
    val title: String,
    val kind: String,
    val x: Float,
    val y: Float,
    val width: Float = 370f,
    val height: Float = 330f,
    val minimized: Boolean = false,
    val workspace: Int = 1,
    val maximized: Boolean = false
)
private data class InstalledApp(val label: String, val packageName: String, val activityName: String)
private data class ExplorerEntry(
    val documentId: String,
    val name: String,
    val mimeType: String?,
    val size: Long,
    val lastModified: Long = 0L
) {
    val isDirectory: Boolean
        get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}

@Composable
private fun Infinity08App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("infinity_desktop", 0) }

    val initialPinnedWorkspace = infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))
    val desktopItems = remember {
        mutableStateListOf(
            DeskItem("files", "Este Equipo", "▣"),
            DeskItem("notes", "Mis Archivos", "✎"),
            DeskItem("apps", "Papelera de Reciclaje", "◈"),
            DeskItem("about", "INFINITY START", "∞"),
            DeskItem("settings", "System Guard", "⚙"),
            DeskItem("orbit", "ORBIT", "∞"),
            DeskItem("connect", "CONNECT", "◉")
        ).apply {
            runCatching {
                val workspaceKey = infinityWorkspacePinnedAppsPreferenceKey(initialPinnedWorkspace)
                val legacyKey = infinityLegacyPinnedAppsPreferenceKey(initialPinnedWorkspace)
                val savedJson = prefs.getString(workspaceKey, null)
                    ?: legacyKey?.let { prefs.getString(it, null) }
                    ?: "[]"
                val saved = JSONArray(savedJson)
                for (index in 0 until saved.length()) {
                    val item = saved.optJSONObject(index) ?: continue
                    val packageName = item.optString("packageName").takeIf { it.isNotBlank() } ?: continue
                    val label = item.optString("label").takeIf { it.isNotBlank() } ?: packageName
                    val id = infinityPinnedAndroidAppId(packageName)
                    if (none { it.id == id }) add(DeskItem(id, label, "A", packageName))
                }
            }
        }
    }

    var workspace by remember { mutableIntStateOf(infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))) }
    var dashboardOpen by remember { mutableStateOf(false) }
    var startOpen by remember { mutableStateOf(false) }
    var orbitOpen by remember { mutableStateOf(false) }
    var controlOpen by remember { mutableStateOf(false) }
    var dockScrollEnabled by remember { mutableStateOf(prefs.getBoolean("dock_scroll_enabled", true)) }
    var dockIndicatorsEnabled by remember { mutableStateOf(prefs.getBoolean("dock_indicators_enabled", true)) }
    var controlMode by remember { mutableStateOf("personalization") }
    var controlSnapshot by remember { mutableStateOf(InfinityControlCenterSnapshot.unavailable()) }
    var advancedOpen by remember { mutableStateOf(false) }
    var contextMenuExpanded by remember { mutableStateOf(false) }
    var desktopIconsVisible by remember { mutableStateOf(prefs.getBoolean("desktop_icons_visible", true)) }
    var desktopContextState by remember {
        mutableStateOf(
            InfinityDesktopContextState(
                arrangement = runCatching {
                    InfinityIconArrangement.valueOf(prefs.getString("desktop_icon_arrangement", "MANUAL") ?: "MANUAL")
                }.getOrDefault(InfinityIconArrangement.MANUAL),
                iconsVisible = prefs.getBoolean("desktop_icons_visible", true),
                iconSizePx = prefs.getFloat(
                    "workspace_icon_size_${prefs.getInt("active_workspace", 1)}",
                    prefs.getFloat("icon_size", 48f)
                )
            )
        )
    }
    var search by remember { mutableStateOf("") }
    var selectedFolder by remember {
        mutableStateOf(prefs.getString("selected_folder_uri", null)?.let(Uri::parse))
    }
    var wallpaperUri by remember {
        val initialWorkspace = infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))
        val savedUri = prefs.getString("workspace_wallpaper_uri_$initialWorkspace", null)
            ?: if (initialWorkspace == 1) prefs.getString("wallpaper_uri", null) else null
        mutableStateOf(savedUri?.let(Uri::parse))
    }
    var iconSize by remember {
        val initialWorkspace = infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))
        mutableFloatStateOf(infinityNormalizeIconSize(
            prefs.getFloat("workspace_icon_size_$initialWorkspace", prefs.getFloat("icon_size", 48f))
        ))
    }
    var themeChoice by remember {
        val initialWorkspace = infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))
        val defaultTheme = when (initialWorkspace) {
            2 -> "emerald"
            3 -> "violet"
            else -> prefs.getString("theme_choice", "midnight") ?: "midnight"
        }
        mutableStateOf(infinityNormalizeThemeChoice(
            prefs.getString("workspace_theme_choice_$initialWorkspace", defaultTheme)
        ))
    }
    var iconPack by remember { mutableStateOf(infinityNormalizeDesktopTheme(prefs.getString("icon_pack", "infinity"))) }
    var backgroundPreset by remember {
        val initialWorkspace = infinityNormalizeWorkspace(prefs.getInt("active_workspace", 1))
        val legacyPreset = if (initialWorkspace == 1) prefs.getString("background_preset", "workspace_default") else "workspace_default"
        mutableStateOf(prefs.getString("workspace_background_preset_$initialWorkspace", legacyPreset) ?: "workspace_default")
    }
    var desktopPreset by remember { mutableStateOf(infinityNormalizeWallpaperPreset(prefs.getString("desktop_wallpaper_preset", "futuristic"))) }
    val futuristicDesktop = desktopPreset == InfinityDesktopWallpaperPreset.FUTURISTIC
    var appearance by remember {
        mutableStateOf(infinityNormalizeAppearance(prefs.getString("appearance", "dark")))
    }
    val lightMode = appearance == "light"
    val accent = when (themeChoice) {
        "ocean" -> Color(0xFF45B7FF)
        "violet" -> Color(0xFFB69CFF)
        "emerald" -> Color(0xFF55D6A4)
        "sunset" -> Color(0xFFFFA66B)
        else -> Color(0xFF56D6C9)
    }
    val foreground = if (lightMode) Color(0xFF203149) else Color.White

    var clockText by remember { mutableStateOf("--:--") }
    var dateText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            val now = Date()
            clockText = SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
            dateText = SimpleDateFormat("EEE, dd MMMM", Locale.getDefault()).format(now)
            delay(30_000)
        }
    }

    var wallpaperBitmap by remember {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(wallpaperUri) {
        val uri = wallpaperUri
        wallpaperBitmap = null
        val decoded = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    val maxDimension = maxOf(bounds.outWidth, bounds.outHeight)
                    var sampleSize = 1
                    while (maxDimension > 0 && maxDimension / sampleSize > 2048) {
                        sampleSize *= 2
                    }
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                    }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)?.asImageBitmap()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
        wallpaperBitmap = decoded
        if (uri != null && decoded == null && wallpaperUri == uri) {
            if (prefs.getString("wallpaper_uri", null) == uri.toString()) {
                prefs.edit().remove("wallpaper_uri").apply()
            }
            wallpaperUri = null
            Toast.makeText(
                context,
                "No se pudo acceder al fondo guardado. Selecciona otra imagen.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val wallpaperPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val persisted = try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            }
            // Use the selected image for this session, but only persist a URI
            // when Android confirms that its read grant survives process restarts.
            wallpaperUri = uri
            if (persisted) {
                prefs.edit().putString("workspace_wallpaper_uri_$workspace", uri.toString())
                    .also { if (workspace == 1) it.putString("wallpaper_uri", uri.toString()) }
                    .apply()
            } else {
                prefs.edit().remove("workspace_wallpaper_uri_$workspace")
                    .also { if (workspace == 1) it.remove("wallpaper_uri") }
                    .apply()
                Toast.makeText(
                    context,
                    "Fondo temporal: Android no permitió conservar el permiso. Selecciona la imagen de nuevo al reiniciar.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val persisted = try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            }
            // Keep the grant usable for this session, but never store a URI
            // that Android did not allow the app to persist across restarts.
            selectedFolder = uri
            if (persisted) {
                prefs.edit().putString("selected_folder_uri", uri.toString()).apply()
            } else {
                prefs.edit().remove("selected_folder_uri").apply()
                Toast.makeText(
                    context,
                    "Acceso temporal: Android no permitió guardar el permiso. Selecciona la carpeta de nuevo al reiniciar.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val windows = remember {
        mutableStateListOf<DeskWindow>().apply {
            val saved = infinityRecoverWindowSnapshot(prefs).json
            try {
                val array = JSONArray(saved ?: "[]")
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val kind = item.optString("kind")
                    if (kind !in setOf("files", "notes", "apps", "connect", "settings", "about")) continue
                    val restoredWorkspace = infinityNormalizeWorkspace(item.optInt("workspace", 1))
                    // Canonical IDs keep restored windows addressable by openInfinityWindow().
                    // Legacy or mismatched IDs previously made focus point to a nonexistent task ID.
                    val restoredId = infinityNormalizeRestoredWindowId(
                        item.optString("id"), kind, restoredWorkspace
                    )
                    // Ignore duplicate kind/workspace records instead of restoring duplicate tasks.
                    if (any { it.id == restoredId }) continue
                    add(
                        DeskWindow(
                            id = restoredId,
                            title = item.optString("title", kind).trim().take(80).ifBlank { kind },
                            kind = kind,
                            x = infinityNormalizeWindowCoordinate(item.optDouble("x", 24.0).toFloat(), 24f),
                            y = infinityNormalizeWindowCoordinate(item.optDouble("y", 100.0).toFloat(), 100f),
                            width = infinityNormalizeWindowDimension(item.optDouble("width", 370.0).toFloat(), 370f, 240f, 900f),
                            height = infinityNormalizeWindowDimension(item.optDouble("height", 330.0).toFloat(), 330f, 180f, 900f),
                            minimized = item.optBoolean("minimized", false),
                            workspace = restoredWorkspace,
                            maximized = item.optBoolean("maximized", false)
                        )
                    )
                }
            } catch (_: Exception) {
                clear()
            }
        }
    }

    val windowSnapshot = windows.joinToString("|") {
        "${it.id},${it.x},${it.y},${it.width},${it.height},${it.minimized},${it.workspace},${it.maximized}"
    }
    LaunchedEffect(windowSnapshot) {
        val array = JSONArray()
        windows.forEach { win ->
            array.put(
                JSONObject().put("id", win.id).put("title", win.title).put("kind", win.kind)
                    .put("x", win.x).put("y", win.y).put("width", win.width).put("height", win.height)
                    .put("minimized", win.minimized).put("workspace", win.workspace)
                    .put("maximized", win.maximized)
            )
        }
        infinityCommitWindowSnapshot(prefs, array.toString())
    }

    var focusedWindowId by remember {
        mutableStateOf(
            infinityResolveRestoredWindowFocus(
                prefs.getString("focused_window_id", null),
                windows.map { it.id },
                windows.associate { it.id to it.workspace },
                windows.filter { it.minimized }.map { it.id }.toSet(),
                workspace
            )
        )
    }
    LaunchedEffect(focusedWindowId) {
        val id = focusedWindowId
        if (id == null) prefs.edit().remove("focused_window_id").apply()
        else prefs.edit().putString("focused_window_id", id).apply()
    }

    fun switchWorkspace(target: Int) {
        val normalizedTarget = infinityNormalizeWorkspace(target)
        workspace = normalizedTarget
        val defaultWorkspaceTheme = when (normalizedTarget) {
            2 -> "emerald"
            3 -> "violet"
            else -> prefs.getString("theme_choice", "midnight") ?: "midnight"
        }
        themeChoice = infinityNormalizeThemeChoice(
            prefs.getString("workspace_theme_choice_$normalizedTarget", defaultWorkspaceTheme)
        )
        iconSize = infinityNormalizeIconSize(
            prefs.getFloat("workspace_icon_size_$normalizedTarget", prefs.getFloat("icon_size", 48f))
        )
        desktopContextState = desktopContextState.copy(iconSizePx = iconSize)
        val fallbackPreset = if (normalizedTarget == 1) prefs.getString("background_preset", "workspace_default") else "workspace_default"
        backgroundPreset = prefs.getString("workspace_background_preset_$normalizedTarget", fallbackPreset) ?: "workspace_default"
        wallpaperUri = prefs.getString("workspace_wallpaper_uri_$normalizedTarget", null)
            ?.let(Uri::parse)
            ?: if (normalizedTarget == 1) prefs.getString("wallpaper_uri", null)?.let(Uri::parse) else null
        prefs.edit().putInt("active_workspace", normalizedTarget).apply()
        focusedWindowId = infinityResolveWorkspaceSwitchFocus(
            focusedWindowId, windows.map { it.id },
            windows.associate { it.id to it.workspace },
            windows.filter { it.minimized }.map { it.id }.toSet(), normalizedTarget
        )
        startOpen = false
        orbitOpen = false
        controlOpen = false
        advancedOpen = false
    }

val iconOffsets = remember {
    mutableStateMapOf<String, Offset>().apply {
        desktopItems.forEachIndexed { index, item ->
            val defaultPosition = infinityDesktopIconGridOffset(
                index, context.resources.displayMetrics.widthPixels.toFloat(),
                116f * context.resources.displayMetrics.density, 150f * context.resources.displayMetrics.density,
                horizontalGap = 12f * context.resources.displayMetrics.density,
                verticalGap = 14f * context.resources.displayMetrics.density,
                topInset = 118f * context.resources.displayMetrics.density
            )
            val fallbackX = if (workspace == 1) prefs.getFloat("${item.id}_x", defaultPosition.x) else defaultPosition.x
            val fallbackY = if (workspace == 1) prefs.getFloat("${item.id}_y", defaultPosition.y) else defaultPosition.y
            put(
                item.id,
                Offset(
                    prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "x"), fallbackX),
                    prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "y"), fallbackY)
                )
            )
        }
    }
}

LaunchedEffect(workspace) {
    // Reload only the pinned Android shortcuts for the selected workspace.
    // Installed applications themselves remain shared in the app catalogue.
    val workspaceKey = infinityWorkspacePinnedAppsPreferenceKey(workspace)
    val legacyKey = infinityLegacyPinnedAppsPreferenceKey(workspace)
    val savedJson = prefs.getString(workspaceKey, null)
        ?: legacyKey?.let { prefs.getString(it, null) }
        ?: "[]"
    if (prefs.getString(workspaceKey, null) == null && legacyKey != null) {
        prefs.edit().putString(workspaceKey, savedJson).apply()
    }
    val restoredPinnedApps = runCatching {
        val saved = JSONArray(savedJson)
        buildList {
            for (index in 0 until saved.length()) {
                val item = saved.optJSONObject(index) ?: continue
                val packageName = item.optString("packageName").takeIf { it.isNotBlank() } ?: continue
                val label = item.optString("label").takeIf { it.isNotBlank() } ?: packageName
                add(DeskItem(infinityPinnedAndroidAppId(packageName), label, "A", packageName))
            }
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())
    desktopItems.removeAll { it.packageName != null }
    desktopItems.addAll(restoredPinnedApps)

    desktopItems.forEachIndexed { index, item ->
        val default = infinityDesktopIconGridOffset(
            index, context.resources.displayMetrics.widthPixels.toFloat(),
            116f * context.resources.displayMetrics.density, 150f * context.resources.displayMetrics.density,
            horizontalGap = 12f * context.resources.displayMetrics.density,
            verticalGap = 14f * context.resources.displayMetrics.density,
            topInset = 118f * context.resources.displayMetrics.density
        )
        val legacyX = if (workspace == 1) prefs.getFloat("${item.id}_x", default.x) else default.x
        val legacyY = if (workspace == 1) prefs.getFloat("${item.id}_y", default.y) else default.y
        val x = prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "x"), legacyX)
        val y = prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "y"), legacyY)
        iconOffsets[item.id] = Offset(x, y)
    }
}

    val installedApps = remember {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        context.packageManager.queryIntentActivities(launcherIntent, 0)
            .map {
                InstalledApp(
                    label = it.loadLabel(context.packageManager).toString(),
                    packageName = it.activityInfo.packageName,
                    activityName = it.activityInfo.name
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    fun launchApp(packageName: String) {
        try {
            context.packageManager.getLaunchIntentForPackage(packageName)?.let {
                context.startActivity(it)
            }
        } catch (_: Exception) { }
    }

    // Solicita una ventana flotante al gestor Android; el sistema conserva la decisión final.
    fun launchAppInSystemWindow(packageName: String) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent == null) {
            Toast.makeText(context, "No se encontró una actividad de inicio para esta app.", Toast.LENGTH_SHORT).show()
            return
        }
        val metrics = context.resources.displayMetrics
        val isTabletLayout = metrics.widthPixels / metrics.density >= 600f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isTabletLayout) {
            try {
                val windowWidth = (metrics.widthPixels * 0.72f).toInt()
                val windowHeight = (metrics.heightPixels * 0.72f).toInt()
                val left = (metrics.widthPixels - windowWidth) / 2
                val top = (metrics.heightPixels - windowHeight) / 2
                val options = ActivityOptions.makeBasic().setLaunchBounds(
                    Rect(left, top, left + windowWidth, top + windowHeight)
                )
                context.startActivity(launchIntent, options.toBundle())
                return
            } catch (_: Exception) {
                // El fabricante puede ignorar o rechazar los límites: conservar el acceso normal.
            }
        }
        launchApp(packageName)
        if (!isTabletLayout) {
            Toast.makeText(
                context,
                "Esta pantalla abrirá la app normalmente. Las ventanas flotantes dependen del soporte de Android.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    MaterialTheme(
        colorScheme = if (lightMode) lightColorScheme(primary = accent)
        else darkColorScheme(primary = accent)
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                // Respeta cámaras, barras del sistema y navegación por gestos.
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .background(
                Brush.linearGradient(
                    when {
                        backgroundPreset == "workspace_default" -> when (workspace) {
                            1 -> listOf(Color(0xFF04152B), Color(0xFF07506B), Color(0xFF182B58), Color(0xFF071321))
                            2 -> listOf(Color(0xFF061D1A), Color(0xFF08765C), Color(0xFF153F4C), Color(0xFF061522))
                            else -> listOf(Color(0xFF100B2D), Color(0xFF38246F), Color(0xFF702E78), Color(0xFF090F28))
                        }
                        backgroundPreset == "punk" -> listOf(Color(0xFF24051F), Color(0xFF631B43), Color(0xFF102338))
                        backgroundPreset == "interstellar" -> listOf(Color(0xFF030713), Color(0xFF17265D), Color(0xFF46246A))
                        backgroundPreset == "aurora" -> listOf(Color(0xFF062E36), Color(0xFF174E60), Color(0xFF102238))
                        iconPack == "windows11" -> if (lightMode)
                            listOf(Color(0xFFEAF4FF), Color(0xFFB7D8F7), Color(0xFF6FA9DE))
                            else listOf(Color(0xFF020B1A), Color(0xFF073A70), Color(0xFF06152B))
                        else -> if (lightMode) listOf(Color(0xFFEAF1FA), Color(0xFFD4E2F2), Color(0xFFB9CDE2)) else listOf(Color(0xFF030A17), Color(0xFF102A49), Color(0xFF08111F))
                    }
                )
            )
        ) {
            val maxW = maxWidth
            val maxH = maxHeight
            val density = LocalDensity.current
            val desktopMetrics = infinityDesktopAdaptiveMetrics(maxW.value, maxH.value)
            // Gestures starting on empty desktop space move between workspaces; icon/window drags remain independent.
            Box(
                Modifier.fillMaxSize().pointerInput(workspace) {
                    var totalDrag = 0f
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            totalDrag += dragAmount
                            change.consume()
                        },
                        onDragEnd = {
                            if (totalDrag < -90f && workspace < 3) switchWorkspace(workspace + 1)
                            else if (totalDrag > 90f && workspace > 1) switchWorkspace(workspace - 1)
                            totalDrag = 0f
                        },
                        onDragCancel = { totalDrag = 0f }
                    )
                }
            )
            // On compact phones and short landscape viewports, keep only icons that
            // have a distinct visible grid cell. Every tool remains available in START.
            val desktopViewportPlacement = infinityDesktopViewportPlacement(
                ids = desktopItems.map { it.id },
                viewportWidth = with(density) { maxW.toPx() },
                viewportHeight = with(density) { maxH.toPx() },
                itemWidth = with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                itemHeight = with(density) { desktopMetrics.itemHeightDp.dp.toPx() },
                leftInset = with(density) { desktopMetrics.leftInsetDp.dp.toPx() },
                topInset = with(density) { desktopMetrics.topInsetDp.dp.toPx() },
                rightInset = with(density) { desktopMetrics.rightInsetDp.dp.toPx() },
                bottomInset = with(density) { desktopMetrics.bottomInsetDp.dp.toPx() },
                horizontalGap = with(density) { desktopMetrics.horizontalGapDp.dp.toPx() },
                verticalGap = with(density) { desktopMetrics.verticalGapDp.dp.toPx() }
            )
            val visibleDesktopItemIds = desktopViewportPlacement.positions.keys

            // Reubica iconos guardados cuando cambia el tamaño/orientación del dispositivo.
            LaunchedEffect(maxW, maxH) {
                if (desktopMetrics.isCompactPhone) return@LaunchedEffect
                val viewportWidth = with(density) { maxW.toPx() }
                val viewportHeight = with(density) { maxH.toPx() }
                desktopItems.forEach { item ->
                    val current = iconOffsets[item.id] ?: Offset(22f, 90f)
                    val bounded = infinityBoundIconOffset(
                        current, Offset.Zero, viewportWidth, infinityDesktopHeightAboveDock(viewportHeight, dockHeight = with(density) { 88.dp.toPx() }, dockBottomInset = with(density) { 24.dp.toPx() }, safetyGap = with(density) { 56.dp.toPx() }),
                        itemWidth = with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                        itemHeight = with(density) { desktopMetrics.itemHeightDp.dp.toPx() }
                    )
                    if (bounded != current) {
                        iconOffsets[item.id] = bounded
                        prefs.edit()
                            .putFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "x"), bounded.x)
                            .putFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "y"), bounded.y)
                            .apply()
                    }
                }
            }

            // Automatically displace overlapping saved icons while preserving valid placements.
            LaunchedEffect(maxW, maxH, iconOffsets.keys.toList()) {
                if (desktopMetrics.isCompactPhone) return@LaunchedEffect
                val viewportWidth = with(density) { maxW.toPx() }
                val viewportHeight = with(density) { infinityDesktopHeightAboveDock(maxH.toPx(), 88f * density.density, 24f * density.density, 56f * density.density) }
                val ordered = desktopItems.map { iconOffsets[it.id] ?: Offset.Zero }
                val resolved = infinityResolveIconOverlaps(
                    ordered, viewportWidth, viewportHeight,
                    itemWidth = with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                    itemHeight = with(density) { desktopMetrics.itemHeightDp.dp.toPx() },
                    horizontalGap = with(density) { desktopMetrics.horizontalGapDp.dp.toPx() },
                    verticalGap = with(density) { desktopMetrics.verticalGapDp.dp.toPx() },
                    topInset = with(density) { desktopMetrics.topInsetDp.dp.toPx() }
                )
                desktopItems.forEachIndexed { index, item ->
                    val next = resolved[index]
                    if (iconOffsets[item.id] != next) {
                        iconOffsets[item.id] = next
                        prefs.edit().putFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "x"), next.x).putFloat(infinityWorkspaceIconPositionKey(workspace, item.id, "y"), next.y).apply()
                    }
                }
            }

            // Normalize persisted windows after screen size, orientation, or density changes.
            LaunchedEffect(maxW, maxH) {
                windows.indices.forEach { index ->
                    val current = windows[index]
                    val bounds = infinityNormalizeWindowBounds(
                        current.x, current.y, current.width, current.height,
                        maxW.value, maxH.value
                    )
                    if (bounds.x != current.x || bounds.y != current.y ||
                        bounds.width != current.width || bounds.height != current.height
                    ) {
                        windows[index] = current.copy(
                            x = bounds.x, y = bounds.y,
                            width = bounds.width, height = bounds.height
                        )
                    }
                }
            }

            // The selected desktop theme is rendered by the root background above.
            val currentWallpaperBitmap = wallpaperBitmap
            if (currentWallpaperBitmap != null) {
                Image(
                    currentWallpaperBitmap,
                    contentDescription = "Fondo de escritorio",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(Modifier.fillMaxSize().background(Color(0x66081729)))
            } else if (backgroundPreset == "workspace_default") {
                InfinityWorkspaceScene(workspace)
            }
            // The selected theme also tints the scene, not just buttons and icon borders.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = .16f), Color.Transparent)
                    )
                )
            )

            // Controles laterales persistentes para cambiar de espacio.
            // La navegación directa reemplaza la indicación central de deslizamiento.
            if (!dashboardOpen && maxH >= 420.dp) {
                WorkspaceEdgeArrow(
                    direction = "left",
                    enabled = workspace > 1,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 5.dp)
                ) { if (workspace > 1) switchWorkspace(workspace - 1) }
                WorkspaceEdgeArrow(
                    direction = "right",
                    enabled = workspace < 3,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 5.dp)
                ) { if (workspace < 3) switchWorkspace(workspace + 1) }
            }
            // Cabecera de marca para tablet; no sustituye los accesos ni el fondo elegido.
            if (maxW >= 600.dp && !dashboardOpen && futuristicDesktop) {
                InfinityDesktopMasthead(
                    modifier = Modifier.align(Alignment.Center)
                        .offset(y = maxH * 0.035f)
                )
            }

            // INFINITY AURORA DESKTOP — profundidad ambiental y anillos orbitales.
            Box(
                Modifier.offset(x = maxW * .57f, y = maxH * .12f)
                    .size(280.dp)
                    .background(
                        Brush.radialGradient(listOf(accent.copy(.24f), Color(0x222B6B91), Color.Transparent)),
                        CircleShape
                    )
            )
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .offset(x = 104.dp, y = (-34).dp)
                    .size(260.dp)
                    .border(1.dp, accent.copy(alpha = .13f), CircleShape)
            )
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .offset(x = 70.dp, y = (-34).dp)
                    .size(190.dp)
                    .border(1.dp, Color.White.copy(alpha = .07f), CircleShape)
            )

            // Compact workspace branding is suppressed on the reference desktop to preserve its clean composition.
            if (!(maxW >= 600.dp && futuristicDesktop && !dashboardOpen)) {
            Column(Modifier.align(Alignment.TopStart).padding(
                start = 22.dp,
                top = 18.dp
            )) {
                Text(
                    when (iconPack) {
                        "windows11" -> "Windows 11"
                        else -> "INFINITY"
                    },
                    color = foreground.copy(alpha = .94f),
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 5.sp
                )
                Text(
                    when (iconPack) {
                        "windows11" -> "DESKTOP  •  ${when (workspace) { 1 -> "AURORA"; 2 -> "NEXUS"; else -> "ORBIT" }}"
                        else -> "A U R O R A  NEXT  •  ${when (workspace) { 1 -> "AURORA"; 2 -> "NEXUS"; else -> "ORBIT" }}"
                    },
                    color = accent,
                    fontSize = 10.sp,
                    letterSpacing = 1.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    when (iconPack) {
                        "windows11" -> "PERSONAL COMPUTER ENVIRONMENT"
                        else -> "DESKTOP ENVIRONMENT  /  ANDROID"
                    },
                    color = InfinityMuted.copy(alpha = .78f),
                    fontSize = 8.sp,
                    letterSpacing = 1.2.sp
                )
                Spacer(Modifier.height(9.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    (1..3).forEach { targetWorkspace ->
                        val selected = workspace == targetWorkspace
                        Box(
                            Modifier
                                .widthIn(min = 48.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) accent.copy(alpha = .20f)
                                    else Color(0x55101D30)
                                )
                                .border(
                                    1.dp,
                                    if (selected) accent.copy(alpha = .72f)
                                    else Color.White.copy(alpha = .14f),
                                    RoundedCornerShape(12.dp)
                                )
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    switchWorkspace(targetWorkspace)
                                }
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(
                                when (targetWorkspace) { 1 -> "AURORA"; 2 -> "NEXUS"; else -> "ORBIT" },
                                color = if (selected) accent else Color.White.copy(alpha = .76f),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            }
            if (maxW >= 600.dp && !dashboardOpen && futuristicDesktop) {
                InfinityReferenceClockPanel(
                    clock = clockText,
                    date = dateText,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 28.dp)
                )
            } else {
                Column(
                    Modifier.align(Alignment.TopEnd).padding(18.dp)
                        .clip(RoundedCornerShape(if (maxW >= 600.dp) 24.dp else 20.dp))
                        .background(if (iconPack == "windows11") Color(0xCC173653) else Color(0xAA101D30))
                        .border(1.dp, if (iconPack == "windows11") Color(0xFF8BCBFA).copy(.55f) else accent.copy(alpha = .24f), RoundedCornerShape(if (maxW >= 600.dp) 24.dp else 20.dp))
                        .padding(horizontal = if (maxW >= 600.dp) 22.dp else 16.dp, vertical = if (maxW >= 600.dp) 16.dp else 12.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(clockText, color = Color.White, fontSize = if (maxW >= 600.dp) 42.sp else 24.sp, fontWeight = FontWeight.Light)
                    Text(dateText, color = InfinityMuted, fontSize = if (maxW >= 600.dp) 14.sp else 10.sp)
                }
            }

            // Marca del escritorio en tablet, situada sobre el Dock y sin tapar accesos.
            if (maxW >= 600.dp && futuristicDesktop) {
                InfinityDesktopBrandBadge(
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 104.dp)
                )
            }

            Box(Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 18.dp)) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xCC173653))
                        .border(1.dp, accent.copy(alpha = .55f), RoundedCornerShape(14.dp))
                        .clickable { contextMenuExpanded = true }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("⋮", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                }
                InfinityDesktopContextMenu(
                    expanded = contextMenuExpanded,
                    iconsVisible = desktopIconsVisible,
                    onDismiss = { contextMenuExpanded = false },
                    onAction = { action ->
                        val densityValue = density.density
                        val records = desktopItems.mapIndexed { index, item ->
                            InfinityDesktopIconRecord(
                                id = item.id,
                                label = item.label,
                                type = when (item.id) {
                                    "files" -> "folder"
                                    "apps", "connect" -> "app"
                                    else -> "system"
                                },
                                order = index
                            )
                        }
                        val plan = infinityPlanDesktopContextCommand(
                            state = desktopContextState,
                            action = action,
                            icons = records,
                            viewportWidth = with(density) { maxW.toPx() },
                            itemWidth = desktopMetrics.itemWidthDp * densityValue,
                            itemHeight = desktopMetrics.itemHeightDp * densityValue,
                            leftInset = desktopMetrics.leftInsetDp * densityValue,
                            topInset = desktopMetrics.topInsetDp * densityValue
                        )
                        desktopContextState = plan.nextState
                        prefs.edit()
                            .putString("desktop_icon_arrangement", plan.nextState.arrangement.name)
                            .putBoolean("desktop_icons_visible", plan.nextState.iconsVisible)
                            .putFloat("icon_size", plan.nextState.iconSizePx)
                            .apply()
                        desktopIconsVisible = plan.nextState.iconsVisible
                        iconSize = infinityNormalizeIconSize(plan.nextState.iconSizePx)
                        plan.placements?.forEach { (id, position) ->
                            iconOffsets[id] = position
                            prefs.edit().putFloat(infinityWorkspaceIconPositionKey(workspace, id, "x"), position.x).putFloat(infinityWorkspaceIconPositionKey(workspace, id, "y"), position.y).apply()
                        }
                        if (plan.requestWallpaperPicker) wallpaperPicker.launch(arrayOf("image/*"))
                        if (plan.requestAppearancePanel) {
                            focusedWindowId = openInfinityWindow("settings", windows, workspace, maxW.value, maxH.value)
                        }
                        if (plan.requestWorkspacePanel) dashboardOpen = true
                    }
                )
            }

            if (dashboardOpen) {
                InfinityGlassDashboard(
                    workspace = workspace,
                    onWorkspaceChange = { target -> switchWorkspace(target); dashboardOpen = true },
                    onOpenWindow = { id ->
                        focusedWindowId = openInfinityWindow(id, windows, workspace, maxW.value, maxH.value)
                        dashboardOpen = false
                        startOpen = false
                        orbitOpen = false
                        controlOpen = false
                        advancedOpen = false
                    },
                    onOpenOrbit = {
                        orbitOpen = true
                        startOpen = false
                        controlOpen = false
                        advancedOpen = false
                    },
                    onOpenAdvanced = {
                        advancedOpen = true
                        startOpen = false
                        orbitOpen = false
                        controlOpen = false
                    },
                    onOpenControl = {
                        controlOpen = true
                        startOpen = false
                        orbitOpen = false
                        advancedOpen = false
                    },
                    onShowDesktop = { dashboardOpen = false }
                )
            } else if (desktopIconsVisible) {
                desktopItems.filter { it.id in visibleDesktopItemIds }.forEach { item ->
                    val offset = if (desktopMetrics.isCompactPhone) {
                        desktopViewportPlacement.positions[item.id] ?: Offset.Zero
                    } else {
                        iconOffsets[item.id] ?: Offset(22f, 90f)
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                            .width(desktopMetrics.tileWidthDp.dp)
                            .clip(RoundedCornerShape(if (iconPack == "windows11") 12.dp else 18.dp))
                            .background(
                                if (maxW >= 600.dp && futuristicDesktop) Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                                else if (iconPack == "windows11") Brush.verticalGradient(
                                    listOf(Color(0x552D5A82), Color(0x552D5A82))
                                ) else Brush.verticalGradient(
                                    listOf(Color(0x88366A91), Color(0x66304770), Color(0x88202A49))
                                )
                            )
                            .border(
                                if (maxW >= 600.dp && futuristicDesktop) 0.dp else 1.dp,
                                if (maxW >= 600.dp && futuristicDesktop) Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                                else if (iconPack == "windows11") Brush.linearGradient(
                                    listOf(Color(0x668BCBFA), Color(0x668BCBFA))
                                ) else Brush.linearGradient(
                                    listOf(Color(0xAA78D9FF), accent.copy(alpha = 0.42f), Color(0x667D78FF))
                                ),
                                RoundedCornerShape(if (iconPack == "windows11") 12.dp else 18.dp)
                            )
                            .padding(desktopMetrics.tilePaddingDp.dp)
                            .pointerInput(item.id, workspace, desktopMetrics.isCompactPhone) {
                                if (desktopMetrics.isCompactPhone) return@pointerInput
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    val viewportWidth = with(density) { maxW.toPx() }
                                    val safeDesktopHeight = with(density) {
                                        infinityDesktopHeightAboveDock(
                                            maxH.toPx(),
                                            dockHeight = 88.dp.toPx(),
                                            dockBottomInset = 24.dp.toPx(),
                                            safetyGap = 56.dp.toPx()
                                        )
                                    }
                                    val dragged = infinityBoundIconOffset(
                                        iconOffsets[item.id] ?: Offset(22f, 90f),
                                        Offset(drag.x, drag.y),
                                        viewportWidth,
                                        safeDesktopHeight,
                                        itemWidth = with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                                        itemHeight = with(density) { desktopMetrics.itemHeightDp.dp.toPx() }
                                    )
                                    iconOffsets[item.id] = dragged
                                    // Resolve collisions immediately after a drop, not only on screen rotation.
                                    val orderedOffsets = desktopItems.map { iconOffsets[it.id] ?: Offset.Zero }
                                    val resolvedOffsets = infinityResolveIconOverlaps(
                                        orderedOffsets,
                                        viewportWidth,
                                        safeDesktopHeight,
                                        itemWidth = with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                                        itemHeight = with(density) { desktopMetrics.itemHeightDp.dp.toPx() },
                                        horizontalGap = with(density) { desktopMetrics.horizontalGapDp.dp.toPx() },
                                        verticalGap = with(density) { desktopMetrics.verticalGapDp.dp.toPx() },
                                        topInset = with(density) { desktopMetrics.topInsetDp.dp.toPx() }
                                    )
                                    desktopItems.forEachIndexed { index, desktopItem ->
                                        val position = resolvedOffsets[index]
                                        iconOffsets[desktopItem.id] = position
                                        prefs.edit()
                                            .putFloat(infinityWorkspaceIconPositionKey(workspace, desktopItem.id, "x"), position.x)
                                            .putFloat(infinityWorkspaceIconPositionKey(workspace, desktopItem.id, "y"), position.y)
                                            .apply()
                                    }
                                }
                            }
                            .clickable {
                                if (item.packageName != null) {
                                    launchApp(item.packageName)
                                } else if (item.id == "orbit") {
                                    orbitOpen = !orbitOpen
                                    startOpen = false
                                    controlOpen = false
                                    advancedOpen = false
                                } else {
                                    focusedWindowId = openInfinityWindow(item.id, windows, workspace, maxW.value, maxH.value)
                                }
                            }
                            .padding(6.dp)
                    ) {
                        val badgeSize = if (desktopMetrics.isCompactPhone || desktopMetrics.isLargeDesktop) desktopMetrics.badgeSizeDp.dp else (iconSize + 14f).dp
                        InfinityAppBadge(item, badgeSize, accent, iconPack)
                        Spacer(Modifier.height(if (desktopMetrics.isCompactPhone) 4.dp else 7.dp))
                        Text(
                            item.label,
                            modifier = Modifier
                                .shadow(10.dp, RoundedCornerShape(12.dp))
                                .background(if (iconPack == "windows11") Color(0xCC173653) else Color(0xDD101D30), RoundedCornerShape(if (iconPack == "windows11") 8.dp else 12.dp))
                                .border(1.dp, if (iconPack == "windows11") Color(0xFF8BCBFA).copy(alpha = 0.38f) else accent.copy(alpha = 0.38f), RoundedCornerShape(if (iconPack == "windows11") 8.dp else 12.dp))
                                .padding(
                                    horizontal = if (desktopMetrics.isCompactPhone) 5.dp else 9.dp,
                                    vertical = if (desktopMetrics.isCompactPhone) 4.dp else 6.dp
                                ),
                            color = Color.White,
                            fontSize = if (desktopMetrics.isCompactPhone) 9.sp else 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (desktopIconsVisible && desktopViewportPlacement.overflowIds.isNotEmpty() &&
                !dashboardOpen && !startOpen && !desktopMetrics.isCompactPhone
            ) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = 90.dp, end = 18.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xCC101D30))
                        .border(1.dp, accent.copy(alpha = .42f), RoundedCornerShape(10.dp))
                        .clickable { search = ""; startOpen = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        "+${desktopViewportPlacement.overflowIds.size} accesos en INFINITY START",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            windows.filter { !it.minimized && it.workspace == workspace }.forEach { win ->
                key(win.id) {
                    val shown = if (win.maximized || maxW < 600.dp) {
                        // Maximized windows reserve the masthead/safe top and the full Dock area.
                        // Compact phones keep their established geometry; large desktop gets
                        // a little more breathing room for the persistent desktop chrome.
                        val compactPhone = maxW < 600.dp
                        val largeDesktop = maxW >= 1200.dp
                        win.copy(
                            x = if (compactPhone) 8f else if (largeDesktop) 12f else 8f,
                            y = if (compactPhone) 62f else if (largeDesktop) 12f else 8f,
                            width = (maxW.value - if (compactPhone) 16f else 24f).coerceAtLeast(1f),
                            height = (maxH.value - when {
                                compactPhone -> 132f
                                largeDesktop -> 124f
                                else -> 108f
                            }).coerceAtLeast(180f)
                        )
                    } else win

                    Infinity08Window(
                        win = shown,
                        isFocused = focusedWindowId == win.id,
                        installedApps = installedApps,
                        accent = accent,
                        lightMode = lightMode,
                        desktopTheme = iconPack,
                        onDesktopThemeChange = {
                            val normalizedPack = infinityNormalizeDesktopTheme(it)
                            iconPack = normalizedPack
                            prefs.edit().putString("icon_pack", normalizedPack).apply()
                        },
                        themeChoice = themeChoice,
                        onThemeChange = {
                            val normalized = infinityNormalizeThemeChoice(it)
                            themeChoice = normalized
                            prefs.edit().putString("theme_choice", normalized)
                                .putString("workspace_theme_choice_$workspace", normalized).apply()
                        },
                        appearance = appearance,
                        onAppearanceChange = {
                            val normalized = infinityNormalizeAppearance(it)
                            appearance = normalized
                            prefs.edit().putString("appearance", normalized).apply()
                        },
                        iconSize = iconSize,
                        onIconSizeChange = {
                            val normalized = infinityNormalizeIconSize(it)
                            iconSize = normalized
                            desktopContextState = desktopContextState.copy(iconSizePx = normalized)
                            prefs.edit().putFloat("icon_size", normalized)
                                .putFloat("workspace_icon_size_$workspace", normalized).apply()
                        },
                        onChooseWallpaper = { wallpaperPicker.launch(arrayOf("image/*")) },
                        selectedFolder = selectedFolder,
                        onChooseFolder = { folderPicker.launch(null) },
                        onLaunchApp = ::launchApp,
                        onClose = {
                            windows.removeAll { item -> item.id == win.id }
                            focusedWindowId = infinityResolveFocusAfterWindowDeactivation(
                                win.id,
                                focusedWindowId,
                                windows.map { it.id },
                                windows.associate { it.id to it.workspace },
                                windows.filter { it.minimized }.map { it.id }.toSet(),
                                workspace
                            )
                        },
                        onMinimize = {
                            val index = windows.indexOfFirst { it.id == win.id }
                            if (index >= 0) windows[index] = windows[index].copy(minimized = true)
                            focusedWindowId = infinityResolveFocusAfterWindowDeactivation(
                                win.id,
                                focusedWindowId,
                                windows.map { it.id },
                                windows.associate { it.id to it.workspace },
                                windows.filter { it.minimized }.map { it.id }.toSet(),
                                workspace
                            )
                        },
                        onMaximize = {
                            val index = windows.indexOfFirst { it.id == win.id }
                            if (index >= 0) {
                                windows[index] = windows[index].copy(maximized = !windows[index].maximized)
                                focusedWindowId = win.id
                            }
                        },
                        
                        // INFINITY 0.11 — MOVIMIENTO CON LÍMITES
                        onMove = { dx, dy ->
                            val index = windows.indexOfFirst { it.id == win.id }
                            if (index >= 0 && infinityWindowCanManipulateGeometry(windows[index].maximized, maxW.value)) {
                                val current = windows[index]
                                // Compose drag deltas are pixels; persisted window geometry is dp.
                                val deltaXdp = infinityGestureDeltaToDp(dx, density.density)
                                val deltaYdp = infinityGestureDeltaToDp(dy, density.density)
                                val boundedPosition = infinityClampWindowPosition(
                                    current.x + deltaXdp,
                                    current.y + deltaYdp,
                                    current.width,
                                    current.height,
                                    maxW.value,
                                    maxH.value
                                )
                                windows[index] = current.copy(
                                    x = boundedPosition.first,
                                    y = boundedPosition.second
                                )
                            }
                        },
                        // INFINITY 0.11 — REDIMENSIONAMIENTO ADAPTABLE
                        onResize = { dx, dy ->
                            val index = windows.indexOfFirst { it.id == win.id }
                            if (index >= 0 && infinityWindowCanManipulateGeometry(windows[index].maximized, maxW.value)) {
                                val current = windows[index]
                                // Resize gestures also report pixels; dimensions and viewport are dp.
                                val deltaWidthDp = infinityGestureDeltaToDp(dx, density.density)
                                val deltaHeightDp = infinityGestureDeltaToDp(dy, density.density)

                                val largeDesktop = maxW.value >= 1200f
                                val dockReservation = when {
                                    maxW.value < 600f -> 132f
                                    largeDesktop -> 124f
                                    else -> 108f
                                }
                                val (availableWidth, availableHeight) =
                                    infinityAvailableWindowResizeBounds(
                                        current.x, current.y, maxW.value, maxH.value, dockReservation
                                    )
                                windows[index] = current.copy(
                                    width = infinityResizeDimension(
                                        current.width, deltaWidthDp, availableWidth,
                                        if (largeDesktop) 420f else 280f
                                    ),
                                    height = infinityResizeDimension(
                                        current.height, deltaHeightDp, availableHeight,
                                        if (largeDesktop) 280f else 190f
                                    )
                                )
                            }
                        },
                     onFocus = { focusedWindowId = win.id },
                        showGeometryControls = infinityWindowGeometryControlsVisible(maxW.value)
                    )
                }
            }

          
            // DOCK INFINITY 0.10 — DISEÑO MEJORADO
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(20f)
                    .widthIn(max = maxW)
                    .then(if (iconPack == "windows11" || (maxW >= 600.dp && futuristicDesktop)) Modifier.fillMaxWidth() else Modifier)
                    .padding(
                        horizontal = if (iconPack == "windows11" || (maxW >= 600.dp && futuristicDesktop)) 0.dp else if (desktopMetrics.isCompactPhone) 4.dp else 12.dp,
                        vertical = if (iconPack == "windows11" || (maxW >= 600.dp && futuristicDesktop)) 0.dp else if (desktopMetrics.isCompactPhone) 6.dp else 12.dp
                    )
                    .shadow(
                        if (iconPack == "windows11") 0.dp else 26.dp,
                        RoundedCornerShape(if (iconPack == "windows11") 0.dp else 20.dp)
                    )
                    .background(
                        when {
                            maxW >= 600.dp && futuristicDesktop -> Color(0xF208142A)
                            iconPack == "windows11" -> Color(0xF20B1829)
                            else -> Color(0xF016263D)
                        },
                        if (maxW >= 600.dp && futuristicDesktop) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp) else RoundedCornerShape(20.dp)
                    )
                    .border(
                        if (maxW >= 600.dp && futuristicDesktop) 1.dp else if (iconPack == "windows11") 0.dp else 1.dp,
                        if (maxW >= 600.dp && futuristicDesktop) Color(0xAA29CFFF)
                        else if (iconPack == "windows11") Color.Transparent else Color(0xFF6686B5),
                        if (maxW >= 600.dp && futuristicDesktop) RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp) else RoundedCornerShape(20.dp)
                    )
                    .padding(
                        horizontal = if (iconPack == "windows11") 12.dp else if (maxW < 600.dp) 6.dp else 18.dp,
                        vertical = if (maxW >= 600.dp && futuristicDesktop) 8.dp else if (iconPack == "windows11") 7.dp else 10.dp
                    )
                    // Phones must always be able to reach every dock action, even when the
                    // optional scrolling preference is disabled for larger displays.
                    .then(
                        if (infinityDockRequiresHorizontalScroll(maxW.value, dockScrollEnabled)) {
                            Modifier.horizontalScroll(rememberScrollState())
                        } else Modifier
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (iconPack == "windows11") Arrangement.Center else Arrangement.spacedBy(
                    when {
                        maxW < 380.dp -> 5.dp
                        maxW < 600.dp -> 8.dp
                        else -> 10.dp
                    }
                )
            ) {
                DockAction(if (futuristicDesktop && maxW >= 600.dp) "▦" else "⌂", "HOME", accent, iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
                    dashboardOpen = true
                    startOpen = false
                    orbitOpen = false
                    controlOpen = false
                    advancedOpen = false
                }

                DockAction(if (futuristicDesktop && maxW >= 600.dp) "⌕" else "✦", "START", accent, iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
                    startOpen = !startOpen
                    orbitOpen = false
                    controlOpen = false
                    advancedOpen = false
                }
                if (maxW >= 600.dp && futuristicDesktop) {
                    Row(
                        Modifier.widthIn(
                            min = if (desktopMetrics.isLargeDesktop) 220.dp else 150.dp,
                            max = if (desktopMetrics.isLargeDesktop) 340.dp else 260.dp
                        ).height(if (desktopMetrics.isLargeDesktop) 48.dp else 42.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF122640))
                            .border(1.dp, Color(0xFF38C8FF).copy(.55f), RoundedCornerShape(14.dp))
                            .clickable {
                                startOpen = true
                                orbitOpen = false
                                controlOpen = false
                                advancedOpen = false
                            }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Buscar", tint = Color(0xFF62D8FF), modifier = Modifier.size(19.dp))
                        Text("Buscar en INFINITY...", color = Color(0xFFB8D5EF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                    }
                }

                DockAction(if (futuristicDesktop && maxW >= 600.dp) "∞" else "◎", "ORBIT", Color(0xFFB69CFF), iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
                    orbitOpen = !orbitOpen
                    startOpen = false
                    controlOpen = false
                    advancedOpen = false
                }

                DockAction(if (futuristicDesktop && maxW >= 600.dp) "⬡" else "☷", "CONTROL", Color(0xFFFFC27A), iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
                    controlOpen = !controlOpen
                    startOpen = false
                    orbitOpen = false
                    advancedOpen = false
                }
DockAction(if (futuristicDesktop && maxW >= 600.dp) "⚙" else "▤", "ADVANCED", accent, iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
    advancedOpen = !advancedOpen
    startOpen = false
    orbitOpen = false
    controlOpen = false
}
                Box(
                    Modifier
                        .width(1.dp)
                        .height(38.dp)
                        .background(Color.White.copy(alpha = 0.30f))
                )

                infinityWorkspaceWindowIds(windows.map { it.id }, windows.associate { it.id to it.workspace }, workspace).mapNotNull { id -> windows.firstOrNull { it.id == id } }.let { workspaceWindows ->
                    val allTaskIds = infinityDockWindowIds(
                        workspaceWindows.map { it.id },
                        workspaceWindows.associate { it.id to it.minimized }
                    )
                    val visibleTaskLimit = infinityDockVisibleTaskLimit(maxW.value)
                    val visibleTaskIds = if (dockScrollEnabled) allTaskIds else allTaskIds.takeLast(visibleTaskLimit)
                    visibleTaskIds.forEach { taskId ->
                        val task = workspaceWindows.firstOrNull { it.id == taskId } ?: return@forEach
                        DockAction(
                            if (task.minimized) "□" else "▣",
                            infinityDockLabel(task.title),
                            accent,
                            iconPack,
                            compact = maxW < 390.dp,
                            indicatorVisible = dockIndicatorsEnabled,
                            indicatorActive = focusedWindowId == task.id
                        ) {
                            val idx = windows.indexOfFirst { it.id == task.id }
                            if (idx >= 0) {
                                val tappedTask = windows[idx]
                                val activation = infinityDockResolveActivation(
                                    tappedTask.id, focusedWindowId, tappedTask.minimized
                                )
                                val minimizeTask = activation == null
                                windows[idx] = tappedTask.copy(minimized = minimizeTask)
                                focusedWindowId = if (minimizeTask) {
                                    infinityResolveWorkspaceFocus(
                                        null, windows.map { it.id },
                                        windows.associate { it.id to it.workspace },
                                        windows.filter { it.minimized }.map { it.id }.toSet(), workspace
                                    )
                                } else activation
                            }
                            dashboardOpen = false
                            startOpen = false
                            orbitOpen = false
                            controlOpen = false
                            advancedOpen = false
                        }
                    }
                    val hiddenTaskCount = infinityDockHiddenTaskCount(allTaskIds.size, visibleTaskIds.size)
                    if (hiddenTaskCount > 0) {
                        DockAction("⋯", "MÁS VENTANAS: $hiddenTaskCount", accent, iconPack, compact = maxW < 390.dp, referenceStyle = futuristicDesktop && maxW >= 600.dp) {
                            orbitOpen = true
                            dashboardOpen = false
                            startOpen = false
                            controlOpen = false
                            advancedOpen = false
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) {
                            controlOpen = !controlOpen
                            startOpen = false
                            orbitOpen = false
                            advancedOpen = false
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Hora y fecha. Abrir centro de control"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        clockText,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        dateText,
                        color = Color(0xFFB7CBE7),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }


            // INFINITY START: búsqueda y catálogo de aplicaciones.
            if (startOpen) {
                Card(
                    Modifier.then(
                        if (iconPack == "windows11" || desktopMetrics.isCompactPhone) {
                            Modifier.align(Alignment.BottomCenter)
                        } else {
                            Modifier.align(Alignment.BottomStart)
                        }
                    )
                        .zIndex(15f)
                        .fillMaxWidth(
                            when {
                                desktopMetrics.isCompactPhone -> 0.98f
                                desktopMetrics.isLargeDesktop -> 0.76f
                                else -> 0.96f
                            }
                        )
                        .widthIn(
                            max = when {
                                desktopMetrics.isCompactPhone -> 440.dp
                                desktopMetrics.isLargeDesktop -> 760.dp
                                else -> 520.dp
                            }
                        )
                        .fillMaxHeight(
                            if (desktopMetrics.isCompactPhone) .76f
                            else if (maxW >= 600.dp) .82f else .84f
                        )
                        .padding(bottom = if (desktopMetrics.isCompactPhone) 76.dp else 84.dp)
                        .heightIn(
                            max = (maxH - if (desktopMetrics.isCompactPhone) 132.dp else 116.dp)
                                .coerceAtLeast(220.dp)
                        )
                        .shadow(28.dp, RoundedCornerShape(28.dp)),
                    shape = RoundedCornerShape(if (iconPack == "windows11") 16.dp else 28.dp),
                    colors = CardDefaults.cardColors(containerColor = when (iconPack) {
                        "windows11" -> Color(0xF0254563)
                        else -> Color(0xF0142036)
                    }),
                    border = androidx.compose.foundation.BorderStroke(1.dp, when (iconPack) {
                        "windows11" -> Color(0xFF8BCBFA).copy(alpha = .58f)
                        else -> accent.copy(alpha = .28f)
                    })
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(if (desktopMetrics.isCompactPhone) 10.dp else 14.dp)
                    ) {
                        Text(
                            if (iconPack == "windows11") "INICIO" else "INFINITY START",
                            color = Color.White,
                            fontSize = if (desktopMetrics.isCompactPhone) 18.sp else 20.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text(if (iconPack == "windows11") "Aplicaciones ancladas y recomendadas" else "Tus herramientas y aplicaciones", color = InfinityMuted, fontSize = 10.sp)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Buscar aplicaciones…") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                        )
                        Text("ACCESOS INFINITY", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 7.dp, bottom = 4.dp))
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            desktopItems.filter { it.label.contains(search, ignoreCase = true) }.forEach { item ->
                                Column(Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).clickable {
                                    if (item.packageName != null) launchApp(item.packageName)
                                    else if (item.id == "orbit") orbitOpen = true
                                    else focusedWindowId = openInfinityWindow(item.id, windows, workspace, maxW.value, maxH.value)
                                    startOpen = false
                                }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    InfinityAppBadge(item, 32.dp, accent, iconPack)
                                    Text(item.label, color = Color.White, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        val matchingAndroidApps = installedApps.filter {
                            it.label.contains(search, true) || it.packageName.contains(search, true)
                        }
                        Text(
                            "APLICACIONES ANDROID · ${matchingAndroidApps.size}",
                            color = accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )
                        Text(
                            "Abre las apps instaladas en Android o fija sus iconos al escritorio de este espacio.",
                            color = InfinityMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                        if (matchingAndroidApps.isEmpty()) {
                            Text(
                                if (search.isBlank()) "No se encontraron aplicaciones instaladas."
                                else "No hay aplicaciones que coincidan con «$search».",
                                color = InfinityMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                            items(
                                matchingAndroidApps,
                                key = { it.packageName }
                            ) { app ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f).padding(vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                    val appIcon = remember(app.packageName, app.activityName) {
                                        runCatching {
                                            val component = ComponentName(app.packageName, app.activityName)
                                            val drawable = runCatching {
                                                context.packageManager.getActivityIcon(component)
                                            }.getOrElse {
                                                context.packageManager.getApplicationIcon(app.packageName)
                                            }
                                            val iconSize = 128
                                            val bitmap = Bitmap.createBitmap(iconSize, iconSize, Bitmap.Config.ARGB_8888)
                                            val canvas = Canvas(bitmap)
                                            drawable.setBounds(0, 0, iconSize, iconSize)
                                            drawable.draw(canvas)
                                            bitmap.asImageBitmap()
                                        }.getOrNull()
                                    }
                                    Box(
                                        Modifier.size(42.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(Color(0xFF22364F)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (appIcon != null) {
                                            Image(
                                                bitmap = appIcon,
                                                contentDescription = "Icono de ${app.label}",
                                                modifier = Modifier.fillMaxSize().padding(2.dp),
                                                contentScale = ContentScale.Fit
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Filled.Apps,
                                                contentDescription = "Icono genérico de aplicación",
                                                tint = accent,
                                                modifier = Modifier.size(25.dp)
                                            )
                                        }
                                    }
                                        Text(app.label, color = Color.White, fontSize = 12.sp,
                                            modifier = Modifier.padding(start = 9.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    TextButton(
                                        onClick = {
                                            launchApp(app.packageName)
                                            startOpen = false
                                        },
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp)
                                    ) {
                                        Text("Abrir", color = accent, fontSize = 10.sp)
                                    }
                                    TextButton(
                                        onClick = {
                                            launchAppInSystemWindow(app.packageName)
                                            startOpen = false
                                        },
                                        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                        modifier = Modifier.semantics {
                                            contentDescription = "Intentar abrir ${app.label} en una ventana flotante de Android"
                                        }
                                    ) {
                                        Text("Ventana", color = accent, fontSize = 10.sp)
                                    }
                                    TextButton(onClick = {
                                        val shortcutId = infinityPinnedAndroidAppId(app.packageName)
                                        if (desktopItems.none { it.id == shortcutId }) {
                                            desktopItems.add(DeskItem(shortcutId, app.label, "A", app.packageName))
                                            val newPosition = infinityDesktopIconGridOffset(
                                                desktopItems.lastIndex,
                                                with(density) { maxW.toPx() },
                                                with(density) { desktopMetrics.itemWidthDp.dp.toPx() },
                                                with(density) { desktopMetrics.itemHeightDp.dp.toPx() },
                                                horizontalGap = with(density) { desktopMetrics.horizontalGapDp.dp.toPx() },
                                                verticalGap = with(density) { desktopMetrics.verticalGapDp.dp.toPx() },
                                                topInset = with(density) { desktopMetrics.topInsetDp.dp.toPx() }
                                            )
                                            iconOffsets[shortcutId] = newPosition
                                            prefs.edit()
                                                .putFloat(infinityWorkspaceIconPositionKey(workspace, shortcutId, "x"), newPosition.x)
                                                .putFloat(infinityWorkspaceIconPositionKey(workspace, shortcutId, "y"), newPosition.y)
                                                .apply()
                                            val saved = JSONArray()
                                            desktopItems.filter { it.packageName != null }.forEach { shortcut ->
                                                saved.put(JSONObject().put("packageName", shortcut.packageName).put("label", shortcut.label))
                                            }
                                            prefs.edit()
                                                .putString(infinityWorkspacePinnedAppsPreferenceKey(workspace), saved.toString())
                                                .also {
                                                    // Keep the legacy Principal key synchronized for downgrade compatibility.
                                                    if (workspace == 1) it.putString("desktop_android_apps", saved.toString())
                                                }
                                                .apply()
                                            Toast.makeText(context, "${app.label} añadida al escritorio", Toast.LENGTH_SHORT).show()
                                        } else Toast.makeText(context, "${app.label} ya está en el escritorio", Toast.LENGTH_SHORT).show()
                                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.semantics {
                                            contentDescription = "Fijar ${app.label} al escritorio del espacio actual"
                                        }) {
                                        Text("＋", color = accent, fontSize = 19.sp)
                                    }
                                }
                                HorizontalDivider(color = Color.White.copy(.07f))
                            }
                        }
                    }
                }
            }

           
            // INFINITY ORBIT 0.9: centro de mando futurista.
            if (orbitOpen) {
                val orbitRadius = if (iconPack == "windows11") 16.dp else 24.dp
                val orbitSurface = when (iconPack) {
                    "windows11" -> Color(0xF0273D58)
                    else -> Color(0xF2101D30)
                }
                val orbitBorder = when (iconPack) {
                    "windows11" -> Color(0xFF8BCBFA).copy(alpha = .62f)
                    else -> accent.copy(alpha = .30f)
                }
                val orbitTile = when (iconPack) {
                    "windows11" -> Color(0xFF345574)
                    else -> Color(0xFF192D47)
                }
                Card(
                 Modifier.align(Alignment.TopCenter)
    .zIndex(15f)
    .padding(start = 12.dp, end = 12.dp, top = 72.dp)
    .widthIn(max = 430.dp)
    // Reserve a fixed safe zone for the Dock; constrain the card itself,
    // not only its padding, so the scrollable panel cannot extend over it.
    .heightIn(max = (maxH - 260.dp).coerceAtLeast(160.dp))
    .shadow(30.dp, RoundedCornerShape(orbitRadius)),
                    shape = RoundedCornerShape(orbitRadius),
                    colors = CardDefaults.cardColors(
                        containerColor = orbitSurface
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, orbitBorder)
                ) {
                    Column(
    Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally
) {
                        // CABECERA Y NUCLEO ORBITAL
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(66.dp)
                                    .border(2.dp, accent, CircleShape)
                                    .padding(7.dp)
                                    .border(1.dp, Color.White.copy(.35f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "∞",
                                    color = accent,
                                    fontSize = 37.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }

                            Column(Modifier.padding(start = 12.dp)) {
                                Text(
                                    "INFINITY ORBIT",
                                    color = Color.White,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 2.sp
                                )
                                Text(
                                    "COMMAND CENTER • 0.10",
                                    color = accent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    "Sistema de control del escritorio",
                                    color = InfinityMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))         
    
OrbitSystemMonitor(
    accent = accent,
    activeWindows = windows.count {
        it.workspace == workspace && !it.minimized
    },
    totalWindows = windows.count {
        it.workspace == workspace
    }
)
// INFINITY ORBIT 0.11 — CONTROL DE NOTIFICACIONES
Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(
        containerColor = Color(0xFF192D47)
    )
) {
    Column(
        modifier = Modifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "CENTRO DE NOTIFICACIONES",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (InfinityNotificationStore.accessEnabled.value)
                        "● SERVICIO CONECTADO"
                    else
                        "● SERVICIO DESCONECTADO",
                    color = if (InfinityNotificationStore.accessEnabled.value)
                        Color(0xFF55D6A4)
                    else
                        Color(0xFFFFA66B),
                    fontSize = 9.sp
                )
            }

            Text(
                "${InfinityNotificationStore.notifications.size}",
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Black
            )
        }

        Text(
            "Notificaciones recibidas",
            color = InfinityMuted,
            fontSize = 10.sp
        )

        Button(
            onClick = { advancedOpen = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent
            )
        ) {
            Text(
                "ABRIR CENTRO DE NOTIFICACIONES",
                color = Color(0xFF101827),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        if (!InfinityNotificationStore.accessGranted.value) {
            OutlinedButton(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        )
                    } catch (_: Exception) {
                        Toast.makeText(
                            context,
                            "No se pudo abrir la configuración de notificaciones",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("CONFIGURAR ACCESO A NOTIFICACIONES")
            }
        }
    }
}
Spacer(Modifier.height(14.dp))

                        // INDICADORES DEL SISTEMA
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "WORKSPACE" to when (workspace) { 1 -> "AURORA"; 2 -> "NEXUS"; else -> "ORBIT" },
                                "VENTANAS" to "${windows.count { it.workspace == workspace && !it.minimized }}",
                                "ESTADO" to "ACTIVO"
                            ).forEach { (label, value) ->
                                Column(
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(Color(0xFF192D47))
                                        .border(
                                            1.dp,
                                            accent.copy(.25f),
                                            RoundedCornerShape(13.dp)
                                        )
                                        .padding(9.dp)
                                ) {
                                    Text(
                                        label,
                                        color = InfinityMuted,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        value,
                                        color = accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        

// SELECTOR ORBIT 0.10 — ESPACIOS DE TRABAJO
Text(
    "◈  ESPACIOS DE TRABAJO",
    color = accent,
    fontSize = 11.sp,
    fontWeight = FontWeight.Bold,
    modifier = Modifier.align(Alignment.Start)
)

Spacer(Modifier.height(10.dp))

Row(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    (1..3).forEach { number ->
        val selected = workspace == number
        val buttonShape = RoundedCornerShape(14.dp)

        Button(
            onClick = {
                switchWorkspace(number)
            },
            modifier = Modifier
                .weight(1f)
                .height(58.dp)
                .border(
                    1.5.dp,
                    if (selected) accent else Color(0xFF52789C),
                    buttonShape
                ),
            shape = buttonShape,
            contentPadding = PaddingValues(3.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (selected)
                    accent.copy(alpha = 0.24f)
                else
                    Color(0xFF13263D)
            ),
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = if (selected) 5.dp else 1.dp
            )
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    "ORBIT $number",
                    color = if (selected) accent else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    if (selected) "EN USO" else "DISPONIBLE",
                    color = if (selected) accent else InfinityMuted,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}


                        Spacer(Modifier.height(14.dp))

                       
                        // ORBIT 0.10 — ACCIONES RÁPIDAS
                        Text(
                            "◈  ACCIONES RÁPIDAS",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Start)
                        )

                        Spacer(Modifier.height(9.dp))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Button(
                                onClick = {
                                    focusedWindowId = openInfinityWindow("connect", windows, workspace, maxW.value, maxH.value)
                                    orbitOpen = false
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                                shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = Color(0xFF071C2B)
                                )
                            ) {
                                Text(
                                    "◉ CONNECT",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    windows.indices.forEach { index ->
                                        windows[index] =
                                            windows[index].copy(minimized = true)
                                    }
                                    orbitOpen = false
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                                shape = RoundedCornerShape(13.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    Color(0xFFFFB86B)
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color(0xFFFFC27A)
                                )
                            ) {
                                Text(
                                    "▱ MINIMIZAR",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))


                        
                        // ORBIT 0.10 — ADMINISTRADOR DE VENTANAS
                        Text(
                            "◈  ADMINISTRADOR DE VENTANAS",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Start)
                        )

                        Spacer(Modifier.height(8.dp))

                        val orbitWindows = windows.filter {
                            it.workspace == workspace
                        }

                        if (orbitWindows.isEmpty()) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(if (iconPack == "windows11") 9.dp else 14.dp))
                                    .background(orbitTile)
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("▱", color = accent, fontSize = 25.sp)
                                Text(
                                    "ESCRITORIO DESPEJADO",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "No hay ventanas en este espacio.",
                                    color = InfinityMuted,
                                    fontSize = 10.sp
                                )
                            }
                        } else {
                            Column(
                                Modifier.fillMaxWidth()
                                    .heightIn(max = 190.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                orbitWindows.forEach { win ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(if (iconPack == "windows11") 8.dp else 12.dp))
                                            .background(orbitTile)
                                            .border(
                                                1.dp,
                                                accent.copy(alpha = 0.20f),
                                                RoundedCornerShape(if (iconPack == "infinity") 18.dp else if (iconPack == "windows11") 8.dp else 12.dp)
                                            )
                                            .padding(
                                                horizontal = 9.dp,
                                                vertical = 5.dp
                                            ),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            if (win.minimized) "○" else "●",
                                            color = if (win.minimized)
                                                InfinityMuted else accent
                                        )

                                        Column(
                                            Modifier.weight(1f)
                                                .clickable {
                                                    val index = windows.indexOfFirst {
                                                        it.id == win.id
                                                    }
                                                    if (index >= 0) {
                                                        windows[index] =
                                                            windows[index].copy(minimized = false)
                                                        focusedWindowId = win.id
                                                    }
                                                    orbitOpen = false
                                                }
                                                .padding(start = 8.dp)
                                        ) {
                                            Text(
                                                win.title,
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                if (win.minimized) "MINIMIZADA" else "ACTIVA",
                                                color = if (win.minimized)
                                                    InfinityMuted else accent,
                                                fontSize = 8.sp
                                            )
                                        }

                                        TextButton(
                                            onClick = {
                                                val index = windows.indexOfFirst {
                                                    it.id == win.id
                                                }
                                                if (index >= 0) {
                                                    if (win.minimized) {
                                                        windows[index] = windows[index].copy(minimized = false)
                                                        focusedWindowId = win.id
                                                        orbitOpen = false
                                                    } else {
                                                        windows[index] = windows[index].copy(minimized = true)
                                                        focusedWindowId = infinityResolveFocusAfterWindowDeactivation(
                                                            win.id,
                                                            focusedWindowId,
                                                            windows.map { it.id },
                                                            windows.associate { it.id to it.workspace },
                                                            windows.filter { it.minimized }.map { it.id }.toSet(),
                                                            workspace
                                                        )
                                                    }
                                                }
                                            }
                                        ) {
                                            Text(
                                                if (win.minimized) "ABRIR" else "MIN",
                                                fontSize = 9.sp
                                            )
                                        }

                                        TextButton(
                                            onClick = {
                                                windows.removeAll {
                                                    it.id == win.id
                                                }
                                                focusedWindowId = infinityResolveFocusAfterWindowDeactivation(
                                                    win.id,
                                                    focusedWindowId,
                                                    windows.map { it.id },
                                                    windows.associate { it.id to it.workspace },
                                                    windows.filter { it.minimized }.map { it.id }.toSet(),
                                                    workspace
                                                )
                                            }
                                        ) {
                                            Text(
                                                "×",
                                                color = Color(0xFFFF8294),
                                                fontSize = 18.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))


                        TextButton(onClick = { orbitOpen = false }) {
                            Text("CERRAR ORBIT", color = accent, fontSize = 10.sp)
                        }
                    }
                }
            }
 

            // CONTROL CENTER: personalización y controles Android reales.
            if (controlOpen && controlMode == "personalization") {
                val controlRadius = if (iconPack == "windows11") 16.dp else 24.dp
                val controlSurface = when (iconPack) {
                    "windows11" -> Color(0xF0273D58)
                    else -> Color(0xF0142036)
                }
                val controlBorder = when (iconPack) {
                    "windows11" -> Color(0xFF8BCBFA).copy(alpha = .65f)
                    else -> Color(0xFFFFC27A).copy(alpha = .30f)
                }
                Card(
                    Modifier.align(Alignment.TopEnd)
                        .zIndex(25f)
                        .padding(end = 14.dp, top = 76.dp, bottom = 112.dp)
                        .widthIn(max = 350.dp)
                        .heightIn(max = (maxH - 200.dp).coerceAtLeast(220.dp))
                        .shadow(24.dp, RoundedCornerShape(controlRadius)),
                    shape = RoundedCornerShape(controlRadius),
                    colors = CardDefaults.cardColors(containerColor = controlSurface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, controlBorder)
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        Text("CONTROL CENTER", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black)
                        Text("Personaliza tu espacio", color = InfinityMuted, fontSize = 10.sp)
                        OutlinedButton(
                            onClick = { controlMode = "device" },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Controles del dispositivo") }
                        Spacer(Modifier.height(12.dp))
                        Text("TEMAS", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            listOf(
                                "midnight" to Color(0xFF56D6C9),
                                "ocean" to Color(0xFF45B7FF),
                                "violet" to Color(0xFFB69CFF),
                                "emerald" to Color(0xFF55D6A4),
                                "sunset" to Color(0xFFFFA66B)
                            ).forEach { (id, color) ->
                                Box(
                                    Modifier.size(48.dp)
                                        .selectable(
                                            selected = themeChoice == id,
                                            role = Role.RadioButton,
                                            onClick = {
                                                themeChoice = id
                                                prefs.edit().putString("theme_choice", id)
                                                    .putString("workspace_theme_choice_$workspace", id).apply()
                                            }
                                        )
                                        .semantics { contentDescription = "Tema $id" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        Modifier.size(30.dp)
                                            .background(color, CircleShape)
                                            .border(
                                                if (themeChoice == id) 3.dp else 1.dp,
                                                Color.White,
                                                CircleShape
                                            )
                                    )
                                }
                            }
                        }
                        Text("ESTILO DE ESCRITORIO", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("infinity" to "INFINITY", "windows11" to "WINDOWS 11").forEach { (pack, label) ->
                                FilterChip(selected = iconPack == pack, onClick = { val normalizedPack = infinityNormalizeDesktopTheme(pack); iconPack = normalizedPack; prefs.edit().putString("icon_pack", normalizedPack).apply() }, label = { Text(label) })
                            }
                        }
                        Text("ESTILO DEL ESCRITORIO", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                InfinityDesktopWallpaperPreset.LEGACY,
                                InfinityDesktopWallpaperPreset.FUTURISTIC
                            ).forEach { preset ->
                                FilterChip(
                                    selected = desktopPreset == preset,
                                    onClick = {
                                        desktopPreset = preset
                                        prefs.edit().putString("desktop_wallpaper_preset", preset.id).apply()
                                    },
                                    label = { Text(if (preset == InfinityDesktopWallpaperPreset.FUTURISTIC) "INFINITY Futurista" else "INFINITY clásico") }
                                )
                            }
                        }
                        Text("FONDOS", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("workspace_default" to "Escenario propio", "nebula" to "Nebula", "interstellar" to "Interestelar", "punk" to "Punk", "aurora" to "Aurora").forEach { (preset, label) ->
                                FilterChip(selected = backgroundPreset == preset, onClick = {
                                    backgroundPreset = preset
                                    wallpaperUri = null
                                    prefs.edit().putString("background_preset", preset)
                                        .putString("workspace_background_preset_$workspace", preset)
                                        .remove("workspace_wallpaper_uri_$workspace")
                                        .also { if (workspace == 1) it.remove("wallpaper_uri") }
                                        .apply()
                                }, label = { Text(label) })
                            }
                        }
                        Text("APARIENCIA", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !lightMode,
                                onClick = {
                                    appearance = "dark"
                                    prefs.edit().putString("appearance", appearance).apply()
                                },
                                label = { Text("Oscura") }
                            )
                            FilterChip(
                                selected = lightMode,
                                onClick = {
                                    appearance = "light"
                                    prefs.edit().putString("appearance", appearance).apply()
                                },
                                label = { Text("Clara") }
                            )
                        }
                        Text("Tamaño de iconos: ${iconSize.toInt()} dp", color = InfinityMuted, fontSize = 10.sp)
                        Slider(
                            value = iconSize,
                            onValueChange = {
                                iconSize = infinityNormalizeIconSize(it)
                                desktopContextState = desktopContextState.copy(iconSizePx = iconSize)
                                prefs.edit().putFloat("icon_size", iconSize)
                                    .putFloat("workspace_icon_size_$workspace", iconSize).apply()
                            },
                            valueRange = 40f..72f
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Desplazar favoritos y ventanas",
                                color = InfinityMuted,
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = dockScrollEnabled,
                                onCheckedChange = {
                                    dockScrollEnabled = it
                                    prefs.edit().putBoolean("dock_scroll_enabled", it).apply()
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Indicadores de ventanas",
                                color = InfinityMuted,
                                fontSize = 10.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = dockIndicatorsEnabled,
                                onCheckedChange = {
                                    dockIndicatorsEnabled = it
                                    prefs.edit().putBoolean("dock_indicators_enabled", it).apply()
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = { wallpaperPicker.launch(arrayOf("image/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Cambiar fondo") }
                        OutlinedButton(
                            onClick = {
                                switchWorkspace(if (workspace == 3) 1 else workspace + 1)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Siguiente espacio") }
                    }
                }
            }
            if (controlOpen && controlMode == "device") {
                LaunchedEffect(controlOpen, controlMode) {
                    controlSnapshot = InfinityControlCenterSnapshot.read(context)
                }
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .zIndex(16f)
                        .padding(end = 14.dp, top = 76.dp, bottom = 112.dp)
                        .widthIn(max = infinityControlDevicePanelMaxWidthDp(maxW.value).dp)
                        .fillMaxWidth()
                        .heightIn(max = (maxH - 188.dp).coerceAtLeast(220.dp))
                ) {
                    InfinityControlCenterPanel(
                        snapshot = controlSnapshot,
                        onDestinationClick = { destination ->
                            if (destination == InfinityControlDestination.PERSONALIZATION) {
                                controlMode = "personalization"
                            } else {
                                val opened = InfinityControlCenterActions.openSettings(context, destination)
                                if (opened) {
                                    controlOpen = false
                                } else {
                                    Toast.makeText(
                                        context,
                                        "No se pudieron abrir los ajustes de Android.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        onBrightnessChange = { value ->
                            if (InfinityControlCenterActions.setBrightness(context, value)) {
                                controlSnapshot = InfinityControlCenterSnapshot.read(context)
                            } else {
                                Toast.makeText(
                                    context,
                                    "Android no permitió cambiar el brillo.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onRequestBrightnessAccess = {
                            if (!InfinityControlCenterActions.requestBrightnessAccess(context)) {
                                Toast.makeText(
                                    context,
                                    "No se pudo abrir el permiso de brillo de Android.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        onVolumeChange = { value ->
                            if (InfinityControlCenterActions.setMediaVolumePercent(context, value)) {
                                controlSnapshot = InfinityControlCenterSnapshot.read(context)
                            } else {
                                Toast.makeText(
                                    context,
                                    "Android no permitió cambiar el volumen multimedia.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onClose = { controlOpen = false },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

              // INFINITY ADVANCED — CENTRO DE NOTIFICACIONES Y ACCIONES RÁPIDAS.
            if (advancedOpen) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .zIndex(25f)
                        .padding(top = 68.dp, end = 10.dp, bottom = 104.dp)
                        .widthIn(max = 430.dp)
                        .fillMaxWidth()
                        .heightIn(max = (maxH - 200.dp).coerceAtLeast(220.dp))
                ) {
                    InfinityAdvancedPanel(
                        onClose = { advancedOpen = false },
                        desktopTheme = iconPack,
                        themeId = themeChoice
                    )
                }
            }
        }
    }
}

@Composable
private fun DockAction(
    glyph: String,
    description: String,
    tint: Color,
    desktopTheme: String = "infinity",
    compact: Boolean = false,
    referenceStyle: Boolean = false,
    indicatorVisible: Boolean = false,
    indicatorActive: Boolean = false,
    onClick: () -> Unit
) {
    val actionRadius = if (desktopTheme == "windows11") 9.dp else 14.dp
    val actionSurface = if (referenceStyle) Color.Transparent else if (desktopTheme == "windows11") Color(0xFF345574).copy(alpha = .48f) else Color.White.copy(alpha = .045f)
    Column(
        Modifier
            // Tablet reference dock keeps every primary action comfortably touchable.
            .widthIn(min = if (referenceStyle) 48.dp else if (compact) 40.dp else 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }
            .clip(RoundedCornerShape(actionRadius))
            .background(actionSurface, RoundedCornerShape(actionRadius))
            .then(if (referenceStyle) Modifier else Modifier.border(1.dp, tint.copy(alpha = .22f), RoundedCornerShape(actionRadius)))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (referenceStyle) 4.dp else if (compact) 2.dp else 5.dp, vertical = if (referenceStyle) 4.dp else if (compact) 4.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            Modifier.size(if (referenceStyle) 40.dp else if (compact) 30.dp else 36.dp)
                .background(
                    Brush.linearGradient(listOf(tint.copy(alpha = .24f), tint.copy(alpha = .08f))),
                    RoundedCornerShape(if (desktopTheme == "windows11") 8.dp else 12.dp)
                )
                .border(1.dp, tint.copy(alpha = .58f), RoundedCornerShape(if (desktopTheme == "windows11") 8.dp else 12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(glyph, color = tint, fontSize = if (referenceStyle) 29.sp else 22.sp, fontWeight = FontWeight.Bold)
        }
        if (!compact && !referenceStyle) {
            Text(
                description,
                color = Color.White.copy(.94f),
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = .35.sp,
                maxLines = 1
            )
        }
        if (indicatorVisible) {
            Box(
                Modifier.size(if (indicatorActive) 6.dp else 4.dp)
                    .background(
                        if (indicatorActive) tint else Color.White.copy(alpha = .38f),
                        CircleShape
                    )
            )
        } else if (!referenceStyle) {
            Box(Modifier.width(if (compact) 12.dp else 18.dp).height(2.dp).background(tint.copy(alpha = .65f), RoundedCornerShape(2.dp)))
        }
    }
}

private fun openInfinityWindow(
    id: String,
    windows: MutableList<DeskWindow>,
    workspace: Int,
    viewportWidth: Float,
    viewportHeight: Float
): String {
    val titles = mapOf(
        "files" to "Explorador de archivos",
        "notes" to "Notas rápidas",
        "apps" to "Aplicaciones instaladas",
        "connect" to "INFINITY CONNECT",
        "settings" to "Preferencias",
        "about" to "Acerca de INFINITY"
    )
    val existing = windows.indexOfFirst { it.kind == id && it.workspace == workspace }
    val windowId = infinityWindowIdentity(id, workspace)
    if (existing >= 0) {
        windows[existing] = windows[existing].copy(minimized = false)
    } else {
        val (windowWidth, windowHeight) = infinityAdaptiveInitialWindowSize(
            viewportWidth,
            viewportHeight
        )
        val (windowX, windowY) = infinityInitialWindowPosition(
            windows.size,
            viewportWidth,
            viewportHeight,
            windowWidth,
            windowHeight
        )
        windows.add(
            DeskWindow(
                id = windowId,
                title = titles[id] ?: "INFINITY",
                kind = id,
                x = windowX,
                y = windowY,
                width = windowWidth,
                height = windowHeight,
                workspace = workspace
            )
        )
    }
    return windowId
}

@Composable
private fun FileExplorer08(
    rootUri: Uri?,
    accent: Color,
    onChooseFolder: () -> Unit,
    onOpenFile: (Uri, String?) -> Unit
) {
    val context = LocalContext.current
    var currentDocumentId by remember(rootUri) {
        mutableStateOf(rootUri?.let { DocumentsContract.getTreeDocumentId(it) })
    }
    var folderPath by remember(rootUri) {
        mutableStateOf(
            rootUri?.let {
                listOf(DocumentsContract.getTreeDocumentId(it) to "Inicio")
            } ?: emptyList()
        )
    }
    var refreshVersion by remember(rootUri) { mutableIntStateOf(0) }
    var entries by remember(rootUri, currentDocumentId) { mutableStateOf<List<ExplorerEntry>>(emptyList()) }
    var loading by remember(rootUri, currentDocumentId) { mutableStateOf(false) }
    var error by remember(rootUri, currentDocumentId) { mutableStateOf<String?>(null) }
    var fileSearch by remember(rootUri, currentDocumentId) { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(InfinityFilesSortMode.NAME) }
    var typeFilter by remember { mutableStateOf(InfinityFilesTypeFilter.ALL) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var createFolderRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var operationMessage by remember { mutableStateOf<String?>(null) }
    var actionEntry by remember { mutableStateOf<ExplorerEntry?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameName by remember { mutableStateOf("") }
    var renameDocumentId by remember { mutableStateOf<String?>(null) }
    var renameRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteRequest by remember { mutableStateOf<String?>(null) }
    var deleteCandidate by remember { mutableStateOf<ExplorerEntry?>(null) }
    val sortedEntries = infinitySortFiles(
        entries.map { entry ->
            InfinityFileSortEntry(entry.documentId, entry.name, entry.mimeType, entry.size, entry.lastModified)
        },
        sortMode
    )
    val filteredEntries = infinityFilterFiles(sortedEntries, typeFilter)
        .filter { it.name.contains(fileSearch.trim(), ignoreCase = true) }

    LaunchedEffect(rootUri, currentDocumentId, refreshVersion) {
        val tree = rootUri
        val documentId = currentDocumentId
        if (tree != null && documentId != null) {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                try {
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                        DocumentsContract.Document.COLUMN_SIZE,
                        DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    )
                    val found = mutableListOf<ExplorerEntry>()
                    val cursor = context.contentResolver.query(
                        childrenUri, projection, null, null, null
                    ) ?: throw IllegalStateException(
                        "El proveedor de documentos no pudo consultar esta carpeta."
                    )
                    cursor.use {
                        val idColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                        val nameColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        if (idColumn < 0 || nameColumn < 0) {
                            throw IllegalStateException(
                                "El proveedor no ofrece identificadores o nombres de archivos."
                            )
                        }
                        // MIME type and size are optional across SAF providers.
                        val mimeColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                        val sizeColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                        val modifiedColumn = it.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        while (it.moveToNext()) {
                            found.add(
                                ExplorerEntry(
                                    it.getString(idColumn),
                                    it.getString(nameColumn) ?: "Sin nombre",
                                    if (mimeColumn < 0 || it.isNull(mimeColumn)) null
                                        else it.getString(mimeColumn),
                                    if (sizeColumn < 0 || it.isNull(sizeColumn)) -1L
                                        else it.getLong(sizeColumn),
                                    if (modifiedColumn < 0 || it.isNull(modifiedColumn)) 0L
                                        else it.getLong(modifiedColumn)
                                )
                            )
                        }
                    }
                    Result.success(found)
                } catch (exception: Exception) {
                    Result.failure(exception)
                }
            }
            entries = result.getOrDefault(emptyList())
            error = result.exceptionOrNull()?.let { failure ->
                infinityGuardReport("Leer carpeta", failure as? Exception ?: Exception()).userMessage
            }
            loading = false
        } else {
            entries = emptyList()
        }
    }

    LaunchedEffect(createFolderRequest, rootUri) {
        val request = createFolderRequest
        val tree = rootUri
        if (request != null && tree != null) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, request.second)
                    DocumentsContract.createDocument(
                        context.contentResolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        request.first
                    ) ?: throw IllegalStateException("El proveedor no pudo crear la carpeta.")
                }
            }
            createFolderRequest = null
            if (result.isSuccess) {
                operationMessage = "Carpeta creada correctamente."
                refreshVersion++
            } else {
                operationMessage = result.exceptionOrNull()?.let { failure ->
                    infinityGuardReport("Crear carpeta", failure as? Exception ?: Exception()).userMessage
                } ?: "No se pudo crear la carpeta."
            }
        }
    }

    LaunchedEffect(renameRequest, rootUri) {
        val request = renameRequest
        val tree = rootUri
        if (request != null && tree != null) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, request.second)
                    DocumentsContract.renameDocument(context.contentResolver, uri, request.first)
                        ?: throw IllegalStateException("El proveedor no pudo renombrar el elemento.")
                }
            }
            renameRequest = null
            operationMessage = if (result.isSuccess) "Elemento renombrado correctamente."
                else result.exceptionOrNull()?.let { failure ->
                    infinityGuardReport("Renombrar elemento", failure as? Exception ?: Exception()).userMessage
                } ?: "No se pudo renombrar el elemento."
            if (result.isSuccess) refreshVersion++
        }
    }

    LaunchedEffect(deleteRequest, rootUri) {
        val documentId = deleteRequest
        val tree = rootUri
        if (documentId != null && tree != null) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                    if (!DocumentsContract.deleteDocument(context.contentResolver, uri)) {
                        throw IllegalStateException("El proveedor no pudo eliminar el elemento.")
                    }
                }
            }
            deleteRequest = null
            operationMessage = if (result.isSuccess) "Elemento eliminado correctamente."
                else result.exceptionOrNull()?.let { failure ->
                    infinityGuardReport("Eliminar elemento", failure as? Exception ?: Exception()).userMessage
                } ?: "No se pudo eliminar el elemento."
            if (result.isSuccess) refreshVersion++
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("INFINITY FILE EXPLORER", color = accent, fontWeight = FontWeight.Bold)
        Text("Navega por carpetas y abre archivos con aplicaciones Android.", color = InfinityMuted, fontSize = 10.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InfinityFilesSortMode.entries.forEach { mode ->
                FilterChip(
                    selected = sortMode == mode,
                    onClick = { sortMode = mode },
                    label = { Text(mode.label, fontSize = 10.sp) }
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InfinityFilesTypeFilter.entries.forEach { filter ->
                FilterChip(
                    selected = typeFilter == filter,
                    onClick = { typeFilter = filter },
                    label = { Text(filter.label, fontSize = 10.sp) }
                )
            }
        }
        OutlinedTextField(
            value = fileSearch,
            onValueChange = { fileSearch = it },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true,
            placeholder = { Text("Buscar en esta carpeta…") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Buscar") },
            trailingIcon = { if (fileSearch.isNotEmpty()) IconButton(onClick = { fileSearch = "" }) { Icon(Icons.Default.Close, contentDescription = "Limpiar") } }
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = onChooseFolder) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(5.dp))
                Text(if (rootUri == null) "Elegir carpeta" else "Cambiar carpeta")
            }
            if (rootUri != null) {
                OutlinedButton(
                    onClick = { showCreateFolder = true },
                    enabled = !loading
                ) { Text("+ Carpeta") }
                OutlinedButton(
                    onClick = { refreshVersion++ },
                    enabled = !loading
                ) { Text(if (loading) "Actualizando…" else "Actualizar") }
            }
            if (rootUri != null && folderPath.size > 1) {
                OutlinedButton(
                    onClick = {
                        folderPath = folderPath.dropLast(1)
                        currentDocumentId = folderPath.last().first
                    }
                ) { Text("‹ Atrás") }
            }
        }
        if (rootUri != null && folderPath.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                folderPath.forEachIndexed { index, level ->
                    Text(
                        level.second,
                        color = if (index == folderPath.lastIndex) accent else InfinityMuted,
                        fontSize = 10.sp,
                        fontWeight = if (index == folderPath.lastIndex) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clickable {
                            folderPath = folderPath.take(index + 1)
                            currentDocumentId = level.first
                        }
                    )
                    if (index < folderPath.lastIndex) Text("›", color = InfinityMuted, fontSize = 10.sp)
                }
            }
        }
        operationMessage?.let { message ->
            Text(message, color = accent, fontSize = 10.sp)
        }
        when {
            rootUri == null -> Text("Selecciona una carpeta para comenzar.", color = Color.White, fontSize = 12.sp)
            loading -> CircularProgressIndicator(color = accent, modifier = Modifier.size(26.dp))
            error != null -> Text("Error: $error", color = Color(0xFFFF9999), fontSize = 11.sp)
            entries.isEmpty() -> Text("Esta carpeta está vacía o no contiene elementos accesibles.", color = InfinityMuted, fontSize = 11.sp)
            else -> Column(Modifier.fillMaxSize()) {
                Text("${filteredEntries.size} elementos", color = accent, fontSize = 10.sp, modifier = Modifier.padding(vertical = 5.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(filteredEntries, key = { it.documentId }) { entry ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (entry.isDirectory) {
                                    currentDocumentId = entry.documentId
                                    folderPath = folderPath + (entry.documentId to entry.name)
                                    fileSearch = ""
                                } else {
                                    onOpenFile(
                                        DocumentsContract.buildDocumentUriUsingTree(rootUri, entry.documentId),
                                        entry.mimeType
                                    )
                                }
                            }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (entry.isDirectory) "📁" else "📄", fontSize = 20.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (entry.isDirectory) "Carpeta"
                                    else if (entry.size > 0) "${(entry.size / 1024).coerceAtLeast(1)} KB"
                                    else (entry.mimeType ?: "Archivo"),
                                    color = InfinityMuted,
                                    fontSize = 9.sp
                                )
                            }
                            Box {
                                Text(
                                    "⋮",
                                    color = accent,
                                    fontSize = 22.sp,
                                    modifier = Modifier
                                        .clickable { actionEntry = entries.firstOrNull { it.documentId == entry.documentId } }
                                        .padding(horizontal = 10.dp, vertical = 2.dp)
                                        .semantics { contentDescription = "Más opciones para ${entry.name}" }
                                )
                            }
                            if (entry.isDirectory) Text("›", color = accent, fontSize = 22.sp)
                        }
                        HorizontalDivider(color = Color.White.copy(.08f))
                    }
                }
            }
        }
    }

    actionEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { actionEntry = null },
            title = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(if (entry.isDirectory) "Administrar carpeta" else "Administrar archivo") },
            confirmButton = {
                TextButton(onClick = {
                    renameName = entry.name
                    renameDocumentId = entry.documentId
                    showRenameDialog = true
                    actionEntry = null
                }) { Text("Renombrar") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        deleteCandidate = entry
                        actionEntry = null
                    }) { Text("Eliminar") }
                    TextButton(onClick = { actionEntry = null }) { Text("Cerrar") }
                }
            }
        )
    }

    deleteCandidate?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("¿Eliminar elemento?") },
            text = {
                Text("Se eliminará “${entry.name}”. Esta acción depende del proveedor de archivos y puede no tener deshacer.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteRequest = entry.documentId
                    operationMessage = "Eliminando elemento…"
                    deleteCandidate = null
                }) { Text("Eliminar") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Cancelar") }
            }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Renombrar elemento") },
            text = {
                OutlinedTextField(
                    value = renameName,
                    onValueChange = { renameName = it },
                    singleLine = true,
                    label = { Text("Nuevo nombre") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameName.isNotBlank(),
                    onClick = {
                        val name = renameName.trim()
                        val documentId = renameDocumentId
                        if (name.isNotEmpty() && documentId != null) {
                            renameRequest = name to documentId
                            operationMessage = "Renombrando elemento…"
                        }
                        showRenameDialog = false
                        renameDocumentId = null
                    }
                ) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancelar") }
            }
        )
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("Crear carpeta") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    label = { Text("Nombre") },
                    placeholder = { Text("Ej. Proyectos") }
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newFolderName.isNotBlank() && currentDocumentId != null,
                    onClick = {
                        val name = newFolderName.trim()
                        val parent = currentDocumentId
                        if (name.isNotEmpty() && parent != null) {
                            createFolderRequest = name to parent
                            newFolderName = ""
                            showCreateFolder = false
                            operationMessage = "Creando carpeta…"
                        }
                    }
                ) { Text("Crear") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text("Cancelar") }
            }
        )
    }
}

@Composable
private fun InfinityWorkspaceScene(workspace: Int) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        when (infinityNormalizeWorkspace(workspace)) {
            1 -> {
                // AURORA: flowing atmospheric light bands and distant stars.
                val upperRibbon = androidx.compose.ui.graphics.Path().apply {
                    moveTo(-w * .08f, h * .34f)
                    cubicTo(w * .18f, h * .04f, w * .48f, h * .62f, w * 1.08f, h * .16f)
                    lineTo(w * 1.08f, h * .34f)
                    cubicTo(w * .58f, h * .80f, w * .25f, h * .24f, -w * .08f, h * .57f)
                    close()
                }
                drawPath(
                    upperRibbon,
                    Brush.linearGradient(
                        listOf(Color(0xFF4BE7D1).copy(alpha = .20f), Color(0xFF4A9BFF).copy(alpha = .08f), Color.Transparent),
                        start = Offset(0f, h * .12f), end = Offset(w, h * .60f)
                    )
                )
                val lowerRibbon = androidx.compose.ui.graphics.Path().apply {
                    moveTo(-w * .1f, h * .68f)
                    cubicTo(w * .24f, h * .42f, w * .55f, h * .96f, w * 1.1f, h * .55f)
                    lineTo(w * 1.1f, h * .72f)
                    cubicTo(w * .58f, h * 1.04f, w * .22f, h * .65f, -w * .1f, h * .86f)
                    close()
                }
                drawPath(lowerRibbon, Brush.linearGradient(listOf(Color(0xFF28BFD2).copy(alpha = .10f), Color(0xFF6D83FF).copy(alpha = .06f), Color.Transparent)))
                for (i in 0..26) {
                    val x = (i * 83f % w)
                    val y = (i * 47f % (h * .78f))
                    drawCircle(Color(0xFFB9F9FF).copy(alpha = .18f + (i % 3) * .08f), radius = if (i % 5 == 0) 2.4f else 1.1f, center = Offset(x, y))
                }
            }
            2 -> {
                // NEXUS: architectural data grid, circuit traces and illuminated nodes.
                val grid = Color(0xFF69F5C1).copy(alpha = .075f)
                val stepX = (w / 16f).coerceAtLeast(28f)
                val stepY = (h / 12f).coerceAtLeast(28f)
                var x = 0f
                while (x <= w) {
                    drawLine(grid, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                    x += stepX
                }
                var y = 0f
                while (y <= h) {
                    drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    y += stepY
                }
                val trace = Color(0xFF4DE2AD).copy(alpha = .22f)
                val routes = listOf(
                    listOf(Offset(w * .06f, h * .26f), Offset(w * .28f, h * .26f), Offset(w * .28f, h * .12f), Offset(w * .46f, h * .12f)),
                    listOf(Offset(w * .58f, h * .78f), Offset(w * .78f, h * .78f), Offset(w * .78f, h * .60f), Offset(w * .96f, h * .60f)),
                    listOf(Offset(w * .08f, h * .82f), Offset(w * .22f, h * .82f), Offset(w * .22f, h * .66f), Offset(w * .40f, h * .66f))
                )
                routes.forEach { points ->
                    points.zipWithNext().forEach { (start, end) -> drawLine(trace, start, end, strokeWidth = 3f) }
                    points.forEach { point -> drawCircle(Color(0xFF83FFD0).copy(alpha = .38f), radius = 4f, center = point) }
                }
                drawRoundRect(
                    Brush.radialGradient(listOf(Color(0xFF29DFA5).copy(alpha = .13f), Color.Transparent), center = Offset(w * .78f, h * .30f), radius = w * .30f),
                    topLeft = Offset(w * .50f, h * .05f), size = androidx.compose.ui.geometry.Size(w * .48f, h * .48f)
                )
            }
            else -> {
                // ORBIT: planetary body, tilted orbital ellipses and satellite lights.
                val planetCenter = Offset(w * .76f, h * .34f)
                val planetRadius = (w * .16f).coerceAtLeast(58f)
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color(0xFFE7B8FF).copy(alpha = .82f), Color(0xFF8C54D8).copy(alpha = .55f), Color(0xFF291D62).copy(alpha = .12f)),
                        center = Offset(planetCenter.x - planetRadius * .32f, planetCenter.y - planetRadius * .35f),
                        radius = planetRadius * 1.65f
                    ),
                    radius = planetRadius, center = planetCenter
                )
                drawOval(
                    Color(0xFFBCA3FF).copy(alpha = .30f),
                    topLeft = Offset(planetCenter.x - planetRadius * 2.15f, planetCenter.y - planetRadius * .48f),
                    size = androidx.compose.ui.geometry.Size(planetRadius * 4.3f, planetRadius * 1.55f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f)
                )
                drawOval(
                    Color(0xFF79C9FF).copy(alpha = .18f),
                    topLeft = Offset(planetCenter.x - planetRadius * 2.55f, planetCenter.y - planetRadius * .78f),
                    size = androidx.compose.ui.geometry.Size(planetRadius * 5.1f, planetRadius * 2.1f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.3f)
                )
                drawCircle(Color(0xFFFFD8A8).copy(alpha = .85f), radius = 5f, center = Offset(w * .39f, h * .22f))
                drawCircle(Color(0xFF9CCBFF).copy(alpha = .75f), radius = 3f, center = Offset(w * .18f, h * .63f))
                drawCircle(Color(0xFFE7C5FF).copy(alpha = .70f), radius = 2.5f, center = Offset(w * .58f, h * .78f))
                for (i in 0..22) {
                    val sx = (i * 97f % w)
                    val sy = (i * 59f % h)
                    drawCircle(Color.White.copy(alpha = .16f + (i % 4) * .05f), radius = 1.2f, center = Offset(sx, sy))
                }
            }
        }
    }
}

@Composable
private fun Infinity08Window(
    win: DeskWindow,
    isFocused: Boolean,
    installedApps: List<InstalledApp>,
    accent: Color,
    lightMode: Boolean,
    desktopTheme: String,
    onDesktopThemeChange: (String) -> Unit,
    themeChoice: String,
    onThemeChange: (String) -> Unit,
    appearance: String,
    onAppearanceChange: (String) -> Unit,
    iconSize: Float,
    onIconSizeChange: (Float) -> Unit,
    onChooseWallpaper: () -> Unit,
    selectedFolder: Uri?,
    onChooseFolder: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onMaximize: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onResize: (Float, Float) -> Unit,
    onFocus: () -> Unit,
    showGeometryControls: Boolean
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("infinity_desktop", 0) }
    var noteText by remember(win.id) {
        mutableStateOf(prefs.getString("note_${win.id}", "") ?: "")
    }
    val foreground = if (lightMode) Color(0xFF203149) else Color.White

    val windowRadius = if (desktopTheme == "windows11") 12.dp else 20.dp
    val windowSurface = if (desktopTheme == "windows11") {
        if (lightMode) Color(0xF2F3F8FC) else Color(0xF21A3652)
    } else if (lightMode) Color(0xF2F5F8FC) else Color(0xF21B2B40)
    val titleBarSurface = if (desktopTheme == "windows11") {
        if (lightMode) Color(0xFFE2EDF8) else Color(0xFF24496B)
    } else if (lightMode) Color(0xFFE0EAF5) else Color(0xFF263D57)
    val windowBorder = if (desktopTheme == "windows11") Color(0xFF8BCBFA).copy(.58f) else accent.copy(.38f)
    val controlRadius = if (desktopTheme == "windows11") 8.dp else 14.dp

 
    Column(
     
        Modifier.offset { IntOffset(win.x.roundToInt(), win.y.roundToInt()) }
            .zIndex(if (isFocused) 10f else 0f)
            .width(win.width.dp)
            .height(win.height.dp)
             .shadow(26.dp, RoundedCornerShape(windowRadius))
            .background(windowSurface, RoundedCornerShape(windowRadius))
            .border(1.dp, windowBorder, RoundedCornerShape(windowRadius)) 
            .clickable { onFocus() }
    ) {
        
        // INFINITY SMART WINDOWS 0.11 — BARRA DE CONTROLES
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    titleBarSurface,
                    RoundedCornerShape(
                        topStart = windowRadius,
                        topEnd = windowRadius
                    )
                ) 
                .clickable { onFocus() }
                .pointerInput(win.id) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onMove(drag.x, drag.y)
                    }
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            InfinityAppBadge(
                DeskItem(
                    win.kind,
                    win.title,
                    when (win.kind) {
                        "files" -> "▣"
                        "notes" -> "✎"
                        "apps" -> "◈"
                        "connect" -> "◉"
                        "settings" -> "⚙"
                        "about" -> "∞"
                        else -> "◇"
                    }
                ),
                34.dp,
                accent,
                desktopTheme
            )

            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 9.dp)
            ) {
                Text(
                    win.title,
                    color = foreground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "VENTANA ACTIVA",
                    color = accent,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            IconButton(
                onClick = onMinimize,
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .background(
                        Color(0xFF71849B).copy(alpha = 0.22f),
                        RoundedCornerShape(controlRadius)
                    )
            ) {
                Icon(
                    Icons.Default.Minimize,
                    contentDescription = "Minimizar",
                    tint = foreground
                )
            }

            Spacer(Modifier.width(3.dp))

            if (showGeometryControls) IconButton(
                onClick = onMaximize,
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        accent.copy(alpha = 0.20f),
                        RoundedCornerShape(controlRadius)
                    )
            ) {
                Icon(
                    if (win.maximized)
                        Icons.Default.FullscreenExit
                    else
                        Icons.Default.Fullscreen,
                    contentDescription = "Maximizar o restaurar",
                    tint = foreground
                )
            }

            Spacer(Modifier.width(3.dp))

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        Color(0xFFFF6262).copy(alpha = 0.20f),
                        RoundedCornerShape(controlRadius)
                    )
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Cerrar",
                    tint = Color(0xFFFF8B8B)
                )
            }
        }


        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (win.kind) {
                "notes" -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Text("Bloc de ideas", color = accent, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = {
                            noteText = it
                            prefs.edit().putString("note_${win.id}", it).apply()
                        },
                        modifier = Modifier.fillMaxSize().padding(top = 7.dp),
                        placeholder = { Text("Escribe tus ideas aquí…") },
                        textStyle = androidx.compose.ui.text.TextStyle(color = foreground)
                    )
                }

                "files" -> FileExplorer08(
                    rootUri = selectedFolder,
                    accent = accent,
                    onChooseFolder = onChooseFolder
                ) { uri, mime ->
                    try {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime ?: "*/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(viewIntent, "Abrir archivo con"))
                    } catch (_: Exception) { }
                }

                "apps" -> {
                    var appSearch by remember(win.id) { mutableStateOf("") }
                    val filteredApps = installedApps.filter {
                        it.label.contains(appSearch, true) || it.packageName.contains(appSearch, true)
                    }
                    Column(Modifier.fillMaxSize().padding(12.dp)) {
                        Text(
                            "${filteredApps.size} de ${installedApps.size} aplicaciones",
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            singleLine = true,
                            placeholder = { Text("Buscar aplicación…") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                        )
                        LazyColumn(Modifier.fillMaxSize().padding(top = 6.dp)) {
                            items(filteredApps, key = { it.packageName }) { app ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable(role = Role.Button) {
                                            onLaunchApp(app.packageName)
                                        }
                                        .semantics { contentDescription = "Abrir aplicación ${app.label}" }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("◈", color = accent, fontSize = 19.sp)
                                    Text(app.label, color = foreground, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp))
                                }
                                HorizontalDivider(color = Color.Gray.copy(.18f))
                            }
                        }
                    }
                }
                "connect" -> InfinityConnectPanel()
                "settings" -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Personalización del escritorio", color = accent, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("TEMAS Y COLORES", color = foreground, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(
                            "midnight" to "Aqua",
                            "ocean" to "Azul",
                            "violet" to "Violeta",
                            "emerald" to "Verde",
                            "sunset" to "Naranja"
                        ).forEach { (id, label) ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .widthIn(min = 52.dp)
                                    .heightIn(min = 52.dp)
                                    .selectable(
                                        selected = themeChoice == id,
                                        role = Role.RadioButton,
                                        onClick = { onThemeChange(id) }
                                    )
                                    .semantics { contentDescription = "Tema $label" }
                            ) {
                                val color = when (id) {
                                    "ocean" -> Color(0xFF45B7FF)
                                    "violet" -> Color(0xFFB69CFF)
                                    "emerald" -> Color(0xFF55D6A4)
                                    "sunset" -> Color(0xFFFFA66B)
                                    else -> Color(0xFF56D6C9)
                                }
                                Box(
                                    Modifier.size(30.dp).background(color, CircleShape)
                                        .border(if (themeChoice == id) 3.dp else 1.dp, Color.White, CircleShape)
                                )
                                Text(label, color = foreground, fontSize = 9.sp)
                            }
                        }
                    }
                    Text("PAQUETE DE ICONOS", color = foreground, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("infinity" to "INFINITY", "windows11" to "WINDOWS 11").forEach { (pack, label) ->
                            FilterChip(
                                selected = desktopTheme == pack,
                                onClick = { onDesktopThemeChange(pack) },
                                label = { Text(label) }
                            )
                        }
                    }
                    Text("APARIENCIA", color = foreground, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = appearance == "dark",
                            onClick = { onAppearanceChange("dark") },
                            label = { Text("Oscura") }
                        )
                        FilterChip(
                            selected = appearance == "light",
                            onClick = { onAppearanceChange("light") },
                            label = { Text("Clara") }
                        )
                    }
                    Text("Tamaño de iconos: ${iconSize.toInt()} dp", color = foreground, fontSize = 11.sp)
                    Slider(value = iconSize, onValueChange = onIconSizeChange, valueRange = 40f..72f)
                    Button(onClick = onChooseWallpaper) { Text("Elegir fondo de pantalla") }
                }

                else -> Column(Modifier.padding(14.dp)) {
                   Text("PROJECT INFINITY 0.10", color = accent, fontWeight = FontWeight.Bold)
                    Text(
                        "AURORA NEXT\nEscritorio Android nativo • Kotlin • Jetpack Compose\n" +
                            "Dock sin accesos duplicados • Orbit de acciones • Control Center\n" +
                            "Explorador SAF • Notas • Lanzador Android • Espacios de trabajo",
                        color = foreground,
                        fontSize = 12.sp
                    )
                }
            }
        }

         // En teléfono se usa ventana adaptada a pantalla completa; se ocultan controles inoperantes.
        if (showGeometryControls) {
        // INFINITY DESKTOP 0.11 — CONTROL DE REDIMENSIONAMIENTO
        Box(
            Modifier
                .align(Alignment.End)
                .padding(end = 8.dp, bottom = 8.dp)
                .size(38.dp)
                .background(
                    accent.copy(alpha = 0.18f),
                    RoundedCornerShape(14.dp)
                )
                .border(
                    1.dp,
                    accent.copy(alpha = 0.65f),
                    RoundedCornerShape(14.dp)
                )
                .pointerInput(win.id) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        onResize(drag.x, drag.y)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "⤡",
                color = accent,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
        }
        }
    }
}


@Composable
private fun WorkspaceEdgeArrow(
    direction: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val isLeft = direction == "left"
    Box(
        modifier.size(42.dp).clip(CircleShape)
            .background(Color(0xAA0B1B30))
            .border(1.dp, Color(0x6656DDF5), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (isLeft) {
                    "Espacio anterior" + if (enabled) "" else ", no disponible"
                } else {
                    "Espacio siguiente" + if (enabled) "" else ", no disponible"
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (isLeft) "‹" else "›",
            color = Color.White.copy(alpha = if (enabled) 1f else .32f),
            fontSize = 34.sp,
            fontWeight = FontWeight.Light
        )
    }
}
