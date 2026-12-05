package com.infinity.core

import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val GlassBg = Color(0xFF071326)
private val GlassPanel = Color(0xD9162B49)
private val GlassLine = Color(0x6656BFFF)
private val GlassText = Color(0xFFF4F8FF)
private val GlassMuted = Color(0xFFB5C8DF)
private val GlassCyan = Color(0xFF56DDF5)
private val GlassBlue = Color(0xFF4D9FFF)
private val GlassPink = Color(0xFFEF79D8)
private val GlassViolet = Color(0xFF9D83FF)
private val GlassGreen = Color(0xFF58D9A5)
private val GlassGold = Color(0xFFFFC875)

private fun infinityDashboardActionIcon(action: String) = when (action) {
    "tools" -> Icons.Filled.Calculate
    "calendar" -> Icons.Filled.CalendarMonth
    "mail" -> Icons.Filled.Mail
    "browser" -> Icons.Filled.Language
    "photos" -> Icons.Filled.Photo
    "music" -> Icons.Filled.MusicNote
    "video" -> Icons.Filled.Movie
    "advanced" -> Icons.Filled.Security
    "control" -> Icons.Filled.Tune
    "playstore" -> Icons.Filled.ShoppingCart
    "games" -> Icons.Filled.SportsEsports
    else -> null
}

/**
 * Inicio principal aprobado: panel de cristal cósmico, curva luminosa y accesos
 * conectados a los módulos existentes. Las métricas no se inventan aquí.
 */
@Composable
internal fun InfinityGlassDashboard(
    workspace: Int,
    scenePreset: String,
    is24HourClock: Boolean,
    themeChoice: String,
    onThemeChange: (String) -> Unit,
    onWorkspaceChange: (Int) -> Unit,
    onOpenWindow: (String) -> Unit,
    onOpenOrbit: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenControl: () -> Unit,
    onShowDesktop: () -> Unit
) {
    val systemSnapshot = rememberOrbitSystemSnapshot()
    val aiAuthorization = InfinityConnectAiAuthorizationStore.authorization.value
    val themeAccent = when (themeChoice) {
        "ocean" -> Color(0xFF38BDF8)
        "violet" -> Color(0xFFA78BFA)
        "emerald" -> Color(0xFF34D399)
        "sunset" -> Color(0xFFFB923C)
        else -> Color(0xFF56DDF5)
    }
    val themeBackdrop = when (themeChoice) {
        "ocean" -> listOf(Color(0xFF061A2B), Color(0xFF0B3A5B), Color(0xFF102B50))
        "violet" -> listOf(Color(0xFF160D2B), Color(0xFF35205D), Color(0xFF17132F))
        "emerald" -> listOf(Color(0xFF071F1C), Color(0xFF10483C), Color(0xFF102A35))
        "sunset" -> listOf(Color(0xFF29130F), Color(0xFF63301F), Color(0xFF28152D))
        else -> listOf(Color(0xFF071326), Color(0xFF10264A), Color(0xFF160F35))
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Brush.linearGradient(themeBackdrop))
    ) {
        // Keep the dashboard breakpoints aligned with the desktop shell:
        // landscape phones must remain compact even when their width exceeds 760dp.
        val displayMetrics = infinityDesktopAdaptiveMetrics(maxWidth.value, maxHeight.value)
        val dashboardLayout = infinityDashboardLayoutClass(maxWidth.value, maxHeight.value)
        val compact = dashboardLayout == InfinityDashboardLayoutClass.COMPACT_PHONE
        val dashboardScrollState = rememberScrollState()
        val dashboardScope = rememberCoroutineScope()
        // Match the dashboard's tested 1200dp desktop breakpoint: tablets
        // keep compact navigation until there is room for the desktop sidebar.
        val wide = dashboardLayout == InfinityDashboardLayoutClass.DESKTOP
        val large = displayMetrics.isLargeDesktop
        // Usa el preset persistido del espacio activo; el wallpaper personal
        // continúa siendo independiente y no se reemplaza desde el dashboard.
        InfinityFuturisticScene(
            backgroundPreset = scenePreset,
            modifier = Modifier.fillMaxSize()
        )
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                GlassSidebar(
                    sidebarWidth = if (large) 224.dp else 194.dp,
                    accent = themeAccent,
                    onHome = { dashboardScope.launch { dashboardScrollState.animateScrollTo(0) } },
                    onWork = { onWorkspaceChange(2) },
                    onFiles = { onOpenWindow("files") },
                    onCreate = { onOpenWindow("notes") },
                    onGames = { onOpenWindow("apps") },
                    onAllApps = { onOpenWindow("apps") },
                    onSettings = { onOpenWindow("settings") },
                    onAbout = { onOpenWindow("about") },
                    onPower = onShowDesktop,
                    onConnect = { onOpenWindow("connect") },
                    onRemote = { onOpenWindow("connect") },
                    onSpaces = { onWorkspaceChange(if (workspace >= 3) 1 else workspace + 1) },
                    onSecurity = onOpenAdvanced,
                    onAi = { dashboardScope.launch { dashboardScrollState.animateScrollTo(dashboardScrollState.maxValue) } }
                )
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (!wide) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .background(Color(0xCC0B1C34)).padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlassNavChip("⌂", "Inicio", true, themeAccent) { dashboardScope.launch { dashboardScrollState.animateScrollTo(0) } }
                        GlassNavChip("▣", "Escritorios", false, themeAccent, onShowDesktop)
                        GlassNavChip("⌁", "Conectar", false, themeAccent) { onOpenWindow("connect") }
                        GlassNavChip("◉", "Remoto", false, themeAccent) { onOpenWindow("connect") }
                        GlassNavChip("▤", "Archivos", false, themeAccent) { onOpenWindow("files") }
                        GlassNavChip("▦", "Espacios", false, themeAccent) { onWorkspaceChange(if (workspace >= 3) 1 else workspace + 1) }
                        GlassNavChip("⬡", "Seguridad", false, themeAccent, onOpenAdvanced)
                        GlassNavChip("✧", "INFINITY AI", false, themeAccent) { dashboardScope.launch { dashboardScrollState.animateScrollTo(dashboardScrollState.maxValue) } }
                        GlassNavChip("▣", "Trabajo", false, themeAccent) { onWorkspaceChange(2) }
                        GlassNavChip("✎", "Creación", false, themeAccent) { onOpenWindow("notes") }
                        GlassNavChip("▣", "Juegos", false, themeAccent) { onOpenWindow("apps") }
                        GlassNavChip("▦", "Todas las Apps", false, themeAccent) { onOpenWindow("apps") }
                        GlassNavChip("⚙", "Configuración", false, themeAccent) { onOpenWindow("settings") }
                        GlassNavChip("ⓘ", "Acerca de", false, themeAccent) { onOpenWindow("about") }
                    }
                }
                Column(
                    Modifier.fillMaxSize().verticalScroll(dashboardScrollState)
                        .padding(horizontal = when { compact -> 12.dp; large -> 28.dp; else -> 20.dp })
                        .padding(top = when { large -> 22.dp; wide -> 16.dp; else -> 10.dp }, bottom = if (large) 112.dp else 104.dp),
                    verticalArrangement = Arrangement.spacedBy(if (large) 16.dp else 13.dp)
                ) {
                    GlassTopHeader(workspace, onWorkspaceChange, compact, is24HourClock, themeAccent, onOpenControl)
                    GlassWorkspaceSelector(workspace, onWorkspaceChange, themeAccent)
                    GlassThemePicker(themeChoice, themeAccent, onThemeChange, compact)
                    GlassHero(compact, onShowDesktop, themeAccent, expanded = large)
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassActivityGraph(Modifier.weight(1.25f), themeAccent, expanded = large)
                            GlassSystemCard(Modifier.weight(1f), onOpenOrbit, themeAccent, systemSnapshot)
                            GlassConnectionsPanel(Modifier.weight(1f), onOpenWindow, themeAccent)
                        }
                    } else {
                        GlassActivityGraph(Modifier.fillMaxWidth(), themeAccent, expanded = large)
                        GlassSystemCard(Modifier.fillMaxWidth(), onOpenOrbit, themeAccent, systemSnapshot)
                        GlassConnectionsPanel(Modifier.fillMaxWidth(), onOpenWindow, themeAccent)
                    }
                    Text("MÓDULOS PRINCIPALES", color = themeAccent, fontSize = 10.sp,
                        fontWeight = FontWeight.Black, letterSpacing = 1.6.sp)
                    val modules = listOf(
                        Triple("ESCRITORIO INFINITY", "Tu entorno de trabajo", "▣") to themeAccent,
                        Triple("INFINITY ORBIT", "Rendimiento y diagnósticos", "◉") to themeAccent,
                        Triple("INFINITY CONNECT", "Conexión segura de dispositivos", "⌁") to themeAccent,
                        Triple("INFINITY ADVANCED", "Privacidad y controles", "⬡") to themeAccent
                    )
                    if (compact) {
                        modules.forEachIndexed { index, entry ->
                            GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                Modifier.fillMaxWidth(), expanded = large) {
                                when (index) {
                                    0 -> onShowDesktop()
                                    1 -> onOpenOrbit()
                                    2 -> onOpenWindow("connect")
                                    else -> onOpenAdvanced()
                                }
                            }
                        }
                    } else if (large) {
                        // En escritorio amplio, los cuatro módulos principales ocupan una sola
                        // fila como en la composición de referencia; tablet conserva 2 columnas.
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            modules.forEachIndexed { index, entry ->
                                GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                    Modifier.weight(1f), expanded = large) {
                                    when (index) {
                                        0 -> onShowDesktop()
                                        1 -> onOpenOrbit()
                                        2 -> onOpenWindow("connect")
                                        else -> onOpenAdvanced()
                                    }
                                }
                            }
                        }
                    } else if (wide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            modules.forEachIndexed { index, entry ->
                                GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                    Modifier.weight(1f), expanded = large) {
                                    when (index) {
                                        0 -> onShowDesktop()
                                        1 -> onOpenOrbit()
                                        2 -> onOpenWindow("connect")
                                        else -> onOpenAdvanced()
                                    }
                                }
                            }
                        }
                    } else {
                        modules.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { entry ->
                                    val index = modules.indexOf(entry)
                                    GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                        Modifier.weight(1f), expanded = large) {
                                        when (index) {
                                            0 -> onShowDesktop()
                                            1 -> onOpenOrbit()
                                            2 -> onOpenWindow("connect")
                                            else -> onOpenAdvanced()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassWorkspaceChip("PRINCIPAL", workspace == 1, themeAccent) { onWorkspaceChange(1) }
                        GlassWorkspaceChip("TRABAJO", workspace == 2, themeAccent) { onWorkspaceChange(2) }
                        GlassWorkspaceChip("PERSONAL", workspace == 3, themeAccent) { onWorkspaceChange(3) }
                    }
                    if (wide) {
                        // Reference desktop: quick actions, notifications and INFINITY AI
                        // remain visible together as the right-side information rail.
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            GlassQuickPanel(Modifier.weight(1f), onOpenWindow, themeAccent)
                            GlassNoticePanel(Modifier.weight(1f), onOpenAdvanced, themeAccent)
                            GlassWeatherPanel(Modifier.weight(1f), themeAccent)
                            if (aiAuthorization != null) {
                                InfinityGeminiChatPanel(aiAuthorization, Modifier.weight(1f))
                            } else {
                                GlassInfinityAiPanel(
                                    Modifier.weight(1f), themeAccent,
                                    { onOpenWindow("connect") }, { onOpenWindow("apps") }
                                )
                            }
                        }
                    } else {
                        GlassQuickPanel(Modifier.fillMaxWidth(), onOpenWindow, themeAccent)
                        GlassNoticePanel(Modifier.fillMaxWidth(), onOpenAdvanced, themeAccent)
                        GlassWeatherPanel(Modifier.fillMaxWidth(), themeAccent)
                        if (aiAuthorization != null) {
                            InfinityGeminiChatPanel(aiAuthorization, Modifier.fillMaxWidth())
                        } else {
                            GlassInfinityAiPanel(Modifier.fillMaxWidth(), themeAccent,
                                { onOpenWindow("connect") }, { onOpenWindow("apps") })
                        }
                    }
                }
            }
        }
    }
}


/**
 * Escritorio BEYOND LIMITS basado en la composición de referencia.
 * Las métricas proceden del monitor del dispositivo; no se simulan estados de VPN,
 * notificaciones ni capacidad total de almacenamiento.
 */
@Composable
internal fun BeyondLimitsReferenceDesktop(
    workspace: Int,
    scenePreset: String,
    is24HourClock: Boolean,
    themeChoice: String,
    onThemeChange: (String) -> Unit,
    onWorkspaceChange: (Int) -> Unit,
    onOpenWindow: (String) -> Unit,
    onOpenOrbit: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenControl: () -> Unit,
    onShowDesktop: () -> Unit
) {
    val accent = when (themeChoice) {
        "ocean" -> Color(0xFF38BDF8)
        "violet" -> Color(0xFFA78BFA)
        "emerald" -> Color(0xFF34D399)
        "sunset" -> Color(0xFFFB923C)
        else -> Color(0xFF36C9FF)
    }
    val panel = Color(0xD9091830)
    val line = Color(0x7750BFFF)
    val white = Color(0xFFF5F8FF)
    val muted = Color(0xFFB8C8E3)
    val telemetry = rememberOrbitSystemSnapshot()
    val aiAuthorization = InfinityConnectAiAuthorizationStore.authorization.value
    // The desktop reference opens with the Start panel visible on wide screens;
    // the user can close it, and compact layouts never get an obstructing overlay.
    val startMenuOpen = remember { mutableStateOf(true) }
    val closeStartMenu = { startMenuOpen.value = false }
    val now = produceState(initialValue = Date()) {
        while (true) {
            value = Date()
            delay(1_000)
        }
    }.value
    val clock = SimpleDateFormat(if (is24HourClock) "HH:mm" else "h:mm a", Locale("es", "DO")).format(now)
    val date = SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy", Locale("es", "DO"))
        .format(now).replaceFirstChar { it.uppercase(Locale("es", "DO")) }
    val searchText = remember { mutableStateOf("") }
    val selectedCategory = remember { mutableStateOf("Todas") }
    val desktopScrollState = rememberScrollState()
    val desktopScope = rememberCoroutineScope()
    // Cada acceso representa una función distinta. Las categorías y los espacios
    // se mantienen en navegación; no se duplican como iconos que abren la misma ventana.
    // Reference desktop app grid. Every tile has one distinct destination:
    // INFINITY windows stay internal; Android system apps open through their own intents.
    val apps = listOf(
        Triple("INFINITY Connect", "⌁", "connect"),
        Triple("Calculadora", "▦", "tools"),
        Triple("Calendario", "▣", "calendar"),
        Triple("Correo", "✉", "mail"),
        Triple("Navegador Web", "◎", "browser"),
        Triple("Fotos", "✿", "photos"),
        Triple("Archivos", "▰", "files"),
        Triple("Música", "♫", "music"),
        Triple("Vídeos", "▶", "video"),
        Triple("Notas", "▤", "notes"),
        Triple("Aplicaciones", "▦", "apps"),
        Triple("Orbit", "◉", "orbit"),
        Triple("Seguridad", "⬡", "advanced"),
        Triple("Control Center", "☷", "control"),
        Triple("Play Store", "▷", "playstore"),
        Triple("Configuración", "⚙", "settings"),
        Triple("Acerca de", "ⓘ", "about")
    )
    val categoryForAction: (String) -> String = { action ->
        when (action) {
            "connect" -> "Conexión"
            "tools", "calendar", "mail", "browser", "files", "notes" -> "Productividad"
            "photos", "music", "video", "playstore" -> "Multimedia"
            else -> "Sistema"
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF06142C))) {
        val desktopCanvasWidth = maxWidth
        val wide = desktopCanvasWidth >= 900.dp
        val tablet = desktopCanvasWidth >= 600.dp
        // Landscape phones have plenty of width but very limited vertical space.
        // Keep the reference desktop composition while compressing its vertical rhythm.
        val compactLandscape = desktopCanvasWidth >= 600.dp && maxHeight <= 480.dp
        InfinityFuturisticScene(backgroundPreset = scenePreset, modifier = Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().background(Color(0x55030B1B))) {
            Row(
                Modifier.fillMaxWidth().height(if (wide) 56.dp else 48.dp).background(Color(0xE9081429))
                    .border(1.dp, line).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(R.drawable.infinity_launcher_foreground_vector),
                    contentDescription = "Logo oficial de INFINITY",
                    modifier = Modifier.size(30.dp),
                    contentScale = ContentScale.Fit
                )
                Column(Modifier.padding(start = 8.dp)) {
                    Text("PROJECT INFINITY", color = white, fontSize = 13.sp, fontWeight = FontWeight.Black)
                    Text("BEYOND LIMITS · INFINITY-CORE-5", color = muted, fontSize = 8.sp)
                }
                Spacer(Modifier.weight(1f))
                Text("◉   ▣", color = white, fontSize = 15.sp)
                Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
                    Text(clock, color = white, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(SimpleDateFormat("dd MMM yyyy", Locale("es", "DO")).format(now), color = muted, fontSize = 8.sp)
                }
                Text("   —   □", color = white, fontSize = 12.sp)
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (wide) {
                    Column(
                        Modifier.width(if (desktopCanvasWidth >= 1200.dp) 174.dp else 154.dp).fillMaxHeight().padding(8.dp)
                            .clip(RoundedCornerShape(18.dp)).background(panel)
                            .border(1.dp, line, RoundedCornerShape(18.dp)).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.infinity_launcher_foreground_vector),
                            contentDescription = "Logo oficial de INFINITY",
                            modifier = Modifier.size(38.dp),
                            contentScale = ContentScale.Fit
                        )
                        Text("BEYOND LIMITS", color = muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        listOf(
                            "⌂  Inicio", "▣  Trabajo", "✎  Creación", "▣  Juegos",
                            "▦  Todas las Apps", "⌁  Connect", "⬡  Seguridad",
                            "⚙  Configuración", "ⓘ  Acerca de"
                        ).forEachIndexed { index, label ->
                            Box(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (index == 0) Brush.horizontalGradient(
                                            listOf(Color(0xFF7C20E9), Color(0xFF087BFF))
                                        ) else Brush.horizontalGradient(listOf(panel, panel))
                                    )
                                    .clickable {
                                        when (index) {
                                            0 -> desktopScope.launch { desktopScrollState.animateScrollTo(0) }
                                            1 -> onWorkspaceChange(2)
                                            2 -> onOpenWindow("notes")
                                            3, 4 -> onOpenWindow("apps")
                                            5 -> onOpenWindow("connect")
                                            6 -> onOpenAdvanced()
                                            7 -> onOpenWindow("settings")
                                            8 -> onOpenWindow("about")
                                        }
                                    }.padding(horizontal = 9.dp, vertical = 11.dp)
                            ) {
                                Text(label, color = white, fontSize = 9.sp,
                                    fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Medium)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text("RDP DESACTIVADO", color = Color(0xFFFFC875), fontSize = 8.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(desktopScrollState)
                        .padding(horizontal = if (wide && desktopCanvasWidth >= 1200.dp) 20.dp else if (wide) 14.dp else 9.dp)
                        .padding(
                            top = if (compactLandscape) 4.dp else 10.dp,
                            bottom = if (compactLandscape) 84.dp else 10.dp
                        )
                ) {
                    if (!wide) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 5.dp else 7.dp)
                        ) {
                            listOf("Inicio", "Trabajo", "Creación", "Juegos", "Apps", "Connect", "Ajustes").forEach { label ->
                                Text(
                                    label,
                                    Modifier.clip(RoundedCornerShape(12.dp)).background(panel).clickable {
                                        when (label) {
                                            "Trabajo" -> onWorkspaceChange(2)
                                            "Creación" -> onOpenWindow("notes")
                                            "Juegos", "Apps" -> onOpenWindow("apps")
                                            "Connect" -> onOpenWindow("connect")
                                            "Ajustes" -> onOpenWindow("settings")
                                        }
                                    }.padding(horizontal = if (compactLandscape) 8.dp else 10.dp, vertical = if (compactLandscape) 7.dp else 10.dp),
                                    color = white, fontSize = if (compactLandscape) 9.sp else 10.sp
                                )
                            }
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().padding(top = if (compactLandscape) 3.dp else 10.dp)
                            .clip(RoundedCornerShape(26.dp))
                            .background(Brush.linearGradient(listOf(
                                Color(0xF01A4775), Color(0xE0142C58), Color(0xE9081733)
                            )))
                            .border(1.dp, accent.copy(alpha = .62f), RoundedCornerShape(26.dp))
                            .padding(horizontal = if (wide) 20.dp else 14.dp,
                                vertical = if (compactLandscape) 8.dp else if (wide) 19.dp else 13.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(if (wide) 66.dp else if (compactLandscape) 38.dp else 48.dp)
                                    .shadow(if (wide) 16.dp else 8.dp, CircleShape)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(
                                        accent.copy(alpha = .42f), Color(0xFF263A78), Color(0xFF101A39)
                                    )))
                                    .border(1.dp, Color.White.copy(alpha = .38f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(Modifier.fillMaxSize(.82f).border(1.dp, Color.White.copy(alpha = .28f), CircleShape))
                                Text("∞", color = Color.White,
                                    fontSize = if (wide) 43.sp else if (compactLandscape) 25.sp else 32.sp,
                                    fontWeight = FontWeight.Light)
                            }
                            Column(
                                Modifier.weight(1f).padding(start = if (wide) 15.dp else 9.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("PROJECT INFINITY  /  BEYOND LIMITS", color = accent,
                                    fontSize = if (compactLandscape) 7.sp else 8.sp,
                                    fontWeight = FontWeight.Black, letterSpacing = 1.4.sp)
                                Text("Conecta. Trabaja. Disfruta.", color = white,
                                    fontSize = if (wide) 23.sp else if (compactLandscape) 13.sp else 17.sp,
                                    fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("Todo tu mundo digital en un solo lugar.", color = muted,
                                    fontSize = if (wide) 10.sp else 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(when (workspace) { 2 -> "ESPACIO DE TRABAJO"; 3 -> "ESPACIO PERSONAL"; else -> "ESCRITORIO PRINCIPAL" },
                                    color = accent, fontSize = 7.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 2.dp))
                            }
                            Column(horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(clock, color = white,
                                    fontSize = if (wide) 39.sp else if (compactLandscape) 19.sp else 25.sp,
                                    fontWeight = FontWeight.Black)
                                Text(date, color = muted, fontSize = if (wide) 9.sp else 7.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(6.dp).background(Color(0xFF68E7B0), CircleShape))
                                    Text("SISTEMA ACTIVO", color = Color(0xFF68E7B0),
                                        fontSize = 7.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = if (compactLandscape) 6.dp else 12.dp).clip(RoundedCornerShape(24.dp))
                            .background(panel).border(1.dp, line, RoundedCornerShape(24.dp))
                            .padding(horizontal = 12.dp, vertical = if (compactLandscape) 8.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("⌕", color = accent, fontSize = 20.sp)
                        Box(Modifier.padding(start = 10.dp).weight(1f)) {
                            if (searchText.value.isBlank()) {
                                Text("Buscar aplicaciones y herramientas...", color = muted, fontSize = 11.sp)
                            }
                            BasicTextField(
                                value = searchText.value,
                                onValueChange = { searchText.value = it },
                                singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(color = white, fontSize = 11.sp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchText.value.isNotEmpty()) {
                            Text("×", color = white, fontSize = 18.sp,
                                modifier = Modifier.clickable { searchText.value = "" }.padding(start = 8.dp))
                        } else {
                            Text("⌕", color = white)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = if (compactLandscape) 7.dp else 12.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf("Todas", "Productividad", "Multimedia", "Sistema", "Conexión").forEach { category ->
                            GlassWorkspaceChip(category.uppercase(Locale("es", "DO")),
                                selectedCategory.value == category, accent) {
                                selectedCategory.value = category
                            }
                        }
                    }
                    // En pantallas compactas, clima e INFINITY AI aparecen en la primera
                    // sección del escritorio; no quedan enterrados después del catálogo.
                    if (!wide) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            GlassWeatherPanel(Modifier.weight(1f), accent)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (aiAuthorization != null) {
                                    InfinityGeminiChatPanel(aiAuthorization, Modifier.fillMaxWidth())
                                } else {
                                    GlassInfinityAiPanel(
                                        Modifier.fillMaxWidth(), accent,
                                        { onOpenWindow("connect") }, { onOpenWindow("apps") }
                                    )
                                }
                            }
                        }
                    }
                    val visibleApps = apps.filter { app ->
                        val matchesSearch = app.first.contains(searchText.value.trim(), ignoreCase = true) ||
                            app.third.contains(searchText.value.trim(), ignoreCase = true)
                        val matchesCategory = selectedCategory.value == "Todas" ||
                            categoryForAction(app.third) == selectedCategory.value
                        matchesSearch && matchesCategory
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = if (compactLandscape) 7.dp else 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("APLICACIONES", color = accent, fontSize = 10.sp,
                            fontWeight = FontWeight.Black, letterSpacing = 1.7.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${visibleApps.size} elementos", color = muted, fontSize = 8.sp)
                    }
                    // Reserve six columns for genuinely wide desktop canvases.
                    // On narrow landscape/tablet widths, four columns keep labels readable
                    // instead of compressing each app tile between the side rails.
                    val columns = when {
                        wide && desktopCanvasWidth >= 1200.dp -> 6
                        wide -> 4
                        compactLandscape && desktopCanvasWidth >= 1050.dp -> 6
                        compactLandscape || tablet -> 4
                        else -> 3
                    }
                    if (visibleApps.isEmpty()) {
                        Text("No se encontraron aplicaciones.", color = muted, fontSize = 10.sp,
                            modifier = Modifier.fillMaxWidth().padding(top = 18.dp))
                    }
                    visibleApps.chunked(columns).forEach { group ->
                        Row(
                            Modifier.fillMaxWidth().padding(top = if (compactLandscape) 5.dp else 13.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val emptyCells = columns - group.size
                            val leadingSpace = if (group.size < columns) emptyCells / 2f else 0f
                            if (leadingSpace > 0f) Spacer(Modifier.weight(leadingSpace))
                            group.forEach { (name, glyph, action) ->
                                Column(
                                    Modifier.weight(1f)
                                        .heightIn(min = if (wide) 112.dp else if (compactLandscape) 76.dp else 94.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable(role = Role.Button) {
                                            when (action) {
                                                "files", "connect", "notes", "apps", "settings", "about", "tools",
                                                "calendar", "mail", "browser", "photos", "music", "video", "playstore" -> onOpenWindow(action)
                                                "orbit" -> onOpenOrbit()
                                                "advanced" -> onOpenAdvanced()
                                                "control" -> onOpenControl()
                                                "work" -> onWorkspaceChange(2)
                                                "spaces" -> onWorkspaceChange(if (workspace >= 3) 1 else workspace + 1)
                                                "desktop" -> onShowDesktop()
                                            }
                                        }.padding(vertical = if (compactLandscape) 4.dp else 8.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    val iconResource = when (action) {
                                        "files" -> R.drawable.archivos
                                        "connect" -> R.drawable.infinity_connect
                                        "orbit" -> R.drawable.estadisticas
                                        "advanced" -> 0
                                        "notes" -> R.drawable.notas
                                        "apps" -> R.drawable.aplicaciones
                                        "settings" -> R.drawable.configuracion
                                        "about" -> R.drawable.inicio
                                        else -> 0
                                    }
                                    val iconGradient = when (action) {
                                        "connect" -> listOf(Color(0xFF13BCEB), Color(0xFF6844D7))
                                        "files" -> listOf(Color(0xFF2A9BEA), Color(0xFF2452B6))
                                        "notes" -> listOf(Color(0xFF22B8A5), Color(0xFF176B9B))
                                        "apps" -> listOf(Color(0xFF9874FF), Color(0xFF5031A8))
                                        "orbit" -> listOf(Color(0xFF43B9F0), Color(0xFF3946B4))
                                        "settings" -> listOf(Color(0xFF8A76F4), Color(0xFF43338E))
                                        "about" -> listOf(Color(0xFF29C4D8), Color(0xFF3154AE))
                                        else -> listOf(Color(0xFF3B9FEA), Color(0xFF7048C8))
                                    }
                                    val actionIcon = infinityDashboardActionIcon(action)
                                    Box(
                                        Modifier.size(if (wide) 58.dp else if (compactLandscape) 34.dp else 46.dp)
                                            .shadow(if (wide) 13.dp else 7.dp, RoundedCornerShape(18.dp))
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Brush.linearGradient(iconGradient))
                                            .border(1.dp, Color.White.copy(alpha = .42f), RoundedCornerShape(18.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(Modifier.fillMaxWidth().fillMaxHeight(.35f)
                                            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .24f), Color.Transparent)))
                                            .align(Alignment.TopCenter))
                                        if (iconResource != 0) {
                                            Image(
                                                painter = painterResource(iconResource),
                                                contentDescription = name,
                                                modifier = Modifier.size(if (wide) 35.dp else if (compactLandscape) 22.dp else 29.dp)
                                            )
                                        } else if (actionIcon != null) {
                                            Icon(
                                                imageVector = actionIcon,
                                                contentDescription = name,
                                                tint = white,
                                                modifier = Modifier.size(if (compactLandscape) 20.dp else if (wide) 29.dp else 25.dp)
                                            )
                                        } else {
                                            Text(glyph, color = white,
                                                fontSize = if (compactLandscape) 18.sp else if (wide) 26.sp else 23.sp,
                                                fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(name, color = white, fontSize = if (wide) 10.sp else if (compactLandscape) 7.sp else 9.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }
                            }
                            val trailingSpace = emptyCells - leadingSpace
                            if (trailingSpace > 0f) Spacer(Modifier.weight(trailingSpace))
                        }
                    }
                    // El selector vive en el área principal para que también sea accesible
                    // en móvil y tablet; cada espacio conserva su identidad y estado propios.
                    if (!wide) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 14.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassWorkspaceChip("PRINCIPAL", workspace == 1, accent) { onWorkspaceChange(1) }
                            GlassWorkspaceChip("TRABAJO", workspace == 2, accent) { onWorkspaceChange(2) }
                            GlassWorkspaceChip("PERSONAL", workspace == 3, accent) { onWorkspaceChange(3) }
                        }
                    }
                    if (!wide) {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            BeyondLimitsRamHistoryPanel(
                                modifier = Modifier.fillMaxWidth(),
                                ramPercent = telemetry?.ramPercent,
                                accent = accent,
                                panel = panel,
                                line = line,
                                textColor = white,
                                mutedColor = muted
                            )
                            BeyondLimitsStoragePanel(
                                modifier = Modifier.fillMaxWidth(),
                                storagePercent = telemetry?.storagePercent,
                                storageDetail = telemetry?.storageDetail,
                                accent = accent,
                                panel = panel,
                                line = line,
                                textColor = white,
                                mutedColor = muted
                            )
                            BeyondLimitsBatteryPanel(
                                modifier = Modifier.fillMaxWidth(),
                                batteryPercent = telemetry?.batteryPercent,
                                temperature = telemetry?.batteryTemperature,
                                chargingState = telemetry?.chargingState,
                                thermalState = telemetry?.thermalState,
                                accent = accent,
                                panel = panel,
                                line = line,
                                textColor = white,
                                mutedColor = muted
                            )
                            BeyondLimitsNotificationsPanel(
                                modifier = Modifier.fillMaxWidth(),
                                accent = accent,
                                panel = panel,
                                line = line,
                                textColor = white,
                                mutedColor = muted,
                                onOpenControl = onOpenControl
                            )
                            GlassQuickPanel(Modifier.fillMaxWidth(), onOpenWindow, accent)
                            GlassConnectionsPanel(Modifier.fillMaxWidth(), onOpenWindow, accent)
                        }
                    }
                }
                if (wide) {
                    Column(
                        Modifier.width(if (desktopCanvasWidth >= 1200.dp) 252.dp else 228.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(panel)
                                .border(1.dp, line, RoundedCornerShape(17.dp)).padding(13.dp)
                        ) {
                            Text("▣  Estado del dispositivo", color = white, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth().padding(top = 13.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(telemetry?.ramPercent?.let { "$it%" } ?: "--", color = Color(0xFF53E6A6),
                                        fontSize = 23.sp, fontWeight = FontWeight.Black)
                                    Text("RAM", color = muted, fontSize = 9.sp)
                                    Text("Uso actual", color = muted, fontSize = 8.sp)
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(telemetry?.storagePercent?.let { "$it%" } ?: "--", color = accent,
                                        fontSize = 23.sp, fontWeight = FontWeight.Black)
                                    Text("Datos app", color = muted, fontSize = 9.sp)
                                    Text(telemetry?.storageDetail ?: "No disponible", color = muted, fontSize = 8.sp)
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 10.dp),
                                horizontalArrangement = Arrangement.Center) {
                                Text(
                                    "Batería  ${telemetry?.batteryPercent?.takeIf { it >= 0 }?.let { "$it%" } ?: "--"}",
                                    color = white, fontSize = 10.sp
                                )
                            }
                        }
                        GlassWeatherPanel(Modifier.fillMaxWidth(), accent)
                        if (aiAuthorization != null) {
                            InfinityGeminiChatPanel(aiAuthorization, Modifier.fillMaxWidth())
                        } else {
                            GlassInfinityAiPanel(
                                Modifier.fillMaxWidth(), accent,
                                { onOpenWindow("connect") }, { onOpenWindow("apps") }
                            )
                        }
                        BeyondLimitsBatteryPanel(
                            modifier = Modifier.fillMaxWidth(),
                            batteryPercent = telemetry?.batteryPercent,
                            temperature = telemetry?.batteryTemperature,
                            chargingState = telemetry?.chargingState,
                            thermalState = telemetry?.thermalState,
                            accent = accent,
                            panel = panel,
                            line = line,
                            textColor = white,
                            mutedColor = muted
                        )
                        BeyondLimitsRamHistoryPanel(
                            modifier = Modifier.fillMaxWidth(),
                            ramPercent = telemetry?.ramPercent,
                            accent = accent,
                            panel = panel,
                            line = line,
                            textColor = white,
                            mutedColor = muted
                        )
                        BeyondLimitsStoragePanel(
                            modifier = Modifier.fillMaxWidth(),
                            storagePercent = telemetry?.storagePercent,
                            storageDetail = telemetry?.storageDetail,
                            accent = accent,
                            panel = panel,
                            line = line,
                            textColor = white,
                            mutedColor = muted
                        )
                        BeyondLimitsNotificationsPanel(
                            modifier = Modifier.fillMaxWidth(),
                            accent = accent,
                            panel = panel,
                            line = line,
                            textColor = white,
                            mutedColor = muted,
                            onOpenControl = onOpenControl
                        )
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(panel)
                                .border(1.dp, line, RoundedCornerShape(17.dp)).padding(12.dp)
                        ) {
                            Text("⚡  Accesos rápidos", color = white, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            listOf("Conectar a Windows", "Cambiar tema", "Configuración", "Seguridad").forEachIndexed { i, label ->
                                Text(
                                    label,
                                    Modifier.fillMaxWidth().padding(top = 7.dp).clip(RoundedCornerShape(9.dp))
                                        .background(Color(0x332C65A5)).clickable {
                                            when (i) {
                                                0 -> onOpenWindow("connect")
                                                1 -> onThemeChange(if (themeChoice == "violet") "ocean" else "violet")
                                                2 -> onOpenWindow("settings")
                                                3 -> onOpenAdvanced()
                                            }
                                        }.padding(9.dp),
                                    color = white, fontSize = 9.sp
                                )
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(panel)
                                .border(1.dp, line, RoundedCornerShape(17.dp)).padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Espacios de trabajo", color = white, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    Triple(1, "PRINCIPAL", listOf(Color(0xFF1C75B9), Color(0xFF152B66))),
                                    Triple(2, "TRABAJO", listOf(Color(0xFF176F75), Color(0xFF142F48))),
                                    Triple(3, "PERSONAL", listOf(Color(0xFF6D3A9C), Color(0xFF29214F)))
                                ).forEach { (id, label, colors) ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                                            .background(Brush.verticalGradient(colors))
                                            .border(if (workspace == id) 1.5.dp else 1.dp,
                                                if (workspace == id) accent else Color(0x665B86B4), RoundedCornerShape(9.dp))
                                            .clickable { onWorkspaceChange(id) }.padding(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(Modifier.fillMaxWidth().height(35.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Brush.linearGradient(listOf(Color(0x553FE0FF), Color(0x222D1D76))))) {
                                            Text("∞", color = Color.White.copy(alpha = .85f), fontSize = 17.sp,
                                                modifier = Modifier.align(Alignment.Center))
                                        }
                                        Text(label, color = Color.White, fontSize = 6.sp, fontWeight = FontWeight.Bold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(panel)
                                .border(1.dp, line, RoundedCornerShape(17.dp)).padding(12.dp)
                        ) {
                            val network = rememberInfinityNetworkSnapshot()
                            Text("◉  CONEXIÓN PRIVADA", color = accent, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold)
                            Text("Estado de red del dispositivo", color = white, fontSize = 10.sp,
                                modifier = Modifier.padding(top = 7.dp))
                            Text(network.summary, color = muted, fontSize = 8.sp,
                                modifier = Modifier.padding(top = 5.dp))
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("Internet", color = muted, fontSize = 8.sp, modifier = Modifier.weight(1f))
                                Text(network.internetLabel, color = if (network.validated) GlassGreen else Color(0xFFFFC875),
                                    fontSize = 8.sp, fontWeight = FontWeight.Bold)
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 5.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("VPN del sistema", color = muted, fontSize = 8.sp, modifier = Modifier.weight(1f))
                                Text(network.vpnLabel, color = if (network.vpnActive) GlassGreen else muted,
                                    fontSize = 8.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("La VPN activa no confirma por sí sola un emparejamiento Tailscale/CONNECT.",
                                color = muted, fontSize = 7.sp, modifier = Modifier.padding(top = 6.dp))
                            Text("Escritorio remoto: DESACTIVADO", color = Color(0xFFFFC875),
                                fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 7.dp))
                        }
                    }
                }
            }

        }
        if (wide && startMenuOpen.value) {
            Column(
                Modifier.align(Alignment.BottomStart)
                    .padding(start = if (desktopCanvasWidth >= 1200.dp) 190.dp else 166.dp, bottom = 76.dp)
                    .width(if (desktopCanvasWidth >= 1200.dp) 354.dp else 318.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xF51A3557), Color(0xF509172D), Color(0xF5071225))))
                    .border(1.dp, accent.copy(alpha = .58f), RoundedCornerShape(24.dp))
                    .padding(15.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(accent.copy(alpha = .32f), Color(0x553E5D9B))))
                            .border(1.dp, accent.copy(alpha = .55f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.infinity_launcher_foreground_vector),
                            contentDescription = "Logo oficial de INFINITY",
                            modifier = Modifier.size(27.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    Column(Modifier.padding(start = 9.dp).weight(1f)) {
                        Text("PROJECT INFINITY", color = white, fontSize = 11.sp,
                            fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
                        Text("BEYOND LIMITS  ·  ESCRITORIO", color = accent, fontSize = 7.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                    }
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(0x442D496B))
                            .clickable(role = Role.Button, onClick = closeStartMenu)
                            .semantics { contentDescription = "Cerrar menú Inicio" },
                        contentAlignment = Alignment.Center
                    ) { Text("×", color = muted, fontSize = 17.sp) }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 13.dp).clip(RoundedCornerShape(15.dp))
                        .background(Color(0x552C5682)).border(1.dp, line.copy(alpha = .65f), RoundedCornerShape(15.dp))
                        .padding(11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(34.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(accent, Color(0xFF6454B8)))),
                        contentAlignment = Alignment.Center) {
                        Text("J", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
                    }
                    Column(Modifier.padding(start = 9.dp).weight(1f)) {
                        Text("José de la Cruz", color = white, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text("Administrador  ·  Sesión local", color = muted, fontSize = 8.sp)
                    }
                    Text("●", color = Color(0xFF58D9A5), fontSize = 9.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("ACCESO RÁPIDO", color = accent, fontSize = 8.sp,
                        fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                    Spacer(Modifier.weight(1f))
                    Text("APLICACIONES", color = muted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(
                        Triple("Mis archivos", "▤", "files"),
                        Triple("Notas", "✎", "notes")
                    ).forEach { item ->
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(Color(0x442A4668)).border(1.dp, line.copy(alpha = .45f), RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { closeStartMenu(); onOpenWindow(item.third) }
                                .padding(horizontal = 9.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.second, color = accent, fontSize = 17.sp)
                            Text(item.first, color = white, fontSize = 8.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 7.dp), maxLines = 1)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(
                        Triple("Rendimiento", "◉", 0),
                        Triple("Todas las apps", "▦", 1)
                    ).forEach { item ->
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(Color(0x442A4668)).border(1.dp, line.copy(alpha = .45f), RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) {
                                    closeStartMenu()
                                    if (item.third == 0) onOpenOrbit() else onOpenWindow("apps")
                                }
                                .padding(horizontal = 9.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(item.second, color = accent, fontSize = 17.sp)
                            Text(item.first, color = white, fontSize = 8.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 7.dp), maxLines = 1)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(13.dp))
                        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = .25f), Color(0x442B4C79))))
                        .border(1.dp, accent.copy(alpha = .45f), RoundedCornerShape(13.dp))
                        .clickable(role = Role.Button) { closeStartMenu(); onOpenWindow("apps") }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⌕", color = accent, fontSize = 19.sp)
                    Text("Buscar aplicaciones y herramientas", color = white, fontSize = 9.sp,
                        modifier = Modifier.weight(1f).padding(start = 8.dp))
                    Text("→", color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Tu espacio. Tus herramientas.", color = muted, fontSize = 7.sp)
                    Text("INFINITY  •  5", color = accent.copy(alpha = .9f), fontSize = 7.sp,
                        fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(
            Modifier.align(if (compactLandscape) Alignment.TopEnd else Alignment.BottomEnd)
                .padding(10.dp).clip(RoundedCornerShape(20.dp))
                .background(panel).border(1.dp, line, RoundedCornerShape(20.dp))
                .clickable { onOpenWindow("connect") }.padding(horizontal = 13.dp, vertical = 8.dp)
        ) {
            Text("INFINITY CONNECT · RDP DESACTIVADO", color = Color(0xFFFFC875),
                fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
    }
}


@Composable
private fun GlassThemePicker(
    selected: String,
    accent: Color,
    onSelect: (String) -> Unit,
    compact: Boolean
) {
    val themes = listOf(
        Triple("midnight", "MIDNIGHT", Color(0xFF56DDF5)),
        Triple("ocean", "OCEAN", Color(0xFF38BDF8)),
        Triple("violet", "VIOLET", Color(0xFFA78BFA)),
        Triple("emerald", "EMERALD", Color(0xFF34D399)),
        Triple("sunset", "SUNSET", Color(0xFFFB923C))
    )
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xC9162B49))) {
        Column(Modifier.fillMaxWidth().padding(if (compact) 10.dp else 13.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PERSONALIZA TU INFINITY", color = accent, fontSize = 10.sp,
                    fontWeight = FontWeight.Black, letterSpacing = 1.3.sp)
                Spacer(Modifier.weight(1f))
                Text(themes.firstOrNull { it.first == selected }?.second ?: "MIDNIGHT",
                    color = GlassMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                themes.forEach { theme ->
                    val active = selected == theme.first
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (active) theme.third.copy(alpha = .18f) else Color(0x33203350))
                            .border(if (active) 1.5.dp else 1.dp,
                                if (active) theme.third else Color(0x445A789A), RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { onSelect(theme.first) }
                            .semantics { contentDescription = "Seleccionar tema " + theme.second }
                            .padding(vertical = 8.dp, horizontal = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(Modifier.size(if (compact) 16.dp else 20.dp).clip(CircleShape)
                            .background(theme.third)
                            .border(if (active) 2.dp else 0.dp, Color.White, CircleShape))
                        Text(theme.second, color = if (active) Color.White else GlassMuted,
                            fontSize = if (compact) 7.sp else 8.sp,
                            fontWeight = if (active) FontWeight.Black else FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSidebar(
    sidebarWidth: androidx.compose.ui.unit.Dp,
    accent: Color,
    onHome: () -> Unit, onWork: () -> Unit, onFiles: () -> Unit, onCreate: () -> Unit,
    onGames: () -> Unit, onAllApps: () -> Unit,
    onSettings: () -> Unit, onAbout: () -> Unit, onPower: () -> Unit,
    onConnect: () -> Unit, onRemote: () -> Unit, onSpaces: () -> Unit,
    onSecurity: () -> Unit, onAi: () -> Unit
) {
    Column(
        Modifier.width(sidebarWidth).fillMaxHeight().verticalScroll(rememberScrollState())
            .background(Color(0xD9081830)).border(1.dp, accent.copy(alpha = .34f)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("∞", color = accent, fontSize = 38.sp, fontWeight = FontWeight.Black)
        Text("PROJECT", color = GlassMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text("INFINITY", color = GlassText, fontSize = 21.sp, fontWeight = FontWeight.Black)
        Text("BEYOND LIMITS", color = accent, fontSize = 8.sp, letterSpacing = 1.3.sp)
        Spacer(Modifier.height(16.dp))
        GlassSideAssetItem(R.drawable.inicio, "Inicio", true, accent, onHome)
        GlassSideAssetItem(R.drawable.archivos, "Trabajo", false, accent, onWork)
        GlassSideAssetItem(R.drawable.notas, "Creación", false, accent, onCreate)
        GlassSideItem("▣", "Escritorios", false, accent, onPower)
        GlassSideItem("⌁", "Conectar", false, accent, onConnect)
        GlassSideItem("◉", "Remoto · desactivado", false, accent, onRemote)
        GlassSideAssetItem(R.drawable.archivos, "Archivos", false, accent, onFiles)
        GlassSideItem("▦", "Espacios", false, accent, onSpaces)
        GlassSideItem("⬡", "Seguridad", false, accent, onSecurity)
        GlassSideItem("✧", "INFINITY AI", false, accent, onAi)
        GlassSideItem("▣", "Juegos", false, accent, onGames)
        Spacer(Modifier.height(8.dp))
        GlassSideAssetItem(R.drawable.aplicaciones, "Todas las Apps", false, accent, onAllApps)
        GlassSideAssetItem(R.drawable.configuracion, "Configuración", false, accent, onSettings)
        GlassSideItem("ⓘ", "Acerca de", false, accent, onAbout)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Color(0x442A76B8)).border(1.dp, GlassLine, RoundedCornerShape(14.dp)).padding(10.dp)) {
            Text("PROJECT INFINITY", color = GlassText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Entorno activo", color = GlassGreen, fontSize = 9.sp)
        }
        GlassSideItem("⌂", "Volver al escritorio", false, accent, onPower)
    }
}

@Composable
private fun GlassSideAssetItem(
    iconRes: Int,
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
            .background(if (selected) Brush.horizontalGradient(listOf(accent.copy(alpha = .82f), accent.copy(alpha = .28f))) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
            .border(if (selected) 1.dp else 0.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(11.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            contentScale = ContentScale.Fit
        )
        Text(label, color = if (selected) Color.White else GlassMuted, fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GlassSideItem(icon: String, label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
            .background(if (selected) Brush.horizontalGradient(listOf(accent.copy(alpha = .82f), accent.copy(alpha = .28f))) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
            .border(if (selected) 1.dp else 0.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(11.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, color = if (selected) Color.White else accent.copy(alpha = .82f), fontSize = 18.sp)
        Text(label, color = if (selected) Color.White else GlassMuted, fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GlassNavChip(icon: String, label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    val assetIcon = when (label) {
        "Inicio" -> R.drawable.inicio
        "Trabajo" -> R.drawable.archivos
        "Creación" -> R.drawable.notas
        "Todas las Apps" -> R.drawable.aplicaciones
        "Configuración" -> R.drawable.configuracion
        else -> null
    }
    Row(Modifier.clip(RoundedCornerShape(10.dp))
        .background(if (selected) accent.copy(alpha = .28f) else Color(0x44233D5F))
        .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (assetIcon != null) {
            Image(
                painter = painterResource(assetIcon),
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                contentScale = ContentScale.Fit
            )
        } else {
            Text(icon, color = accent, fontSize = 14.sp)
        }
        Text(label, color = GlassText, fontSize = 9.sp, modifier = Modifier.padding(start = 5.dp), maxLines = 1)
    }
}

@Composable
private fun GlassTopHeader(workspace: Int, onWorkspaceChange: (Int) -> Unit, compact: Boolean, is24HourClock: Boolean, accent: Color, onOpenControl: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("PROJECT INFINITY  /  BEYOND LIMITS", color = accent, fontSize = if (compact) 9.sp else 11.sp,
                fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Tu centro de operaciones", color = GlassText, fontSize = if (compact) 17.sp else 22.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Un entorno. Todos tus dispositivos.", color = GlassMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("SANTO DOMINGO  ·  REPÚBLICA DOMINICANA", color = GlassMuted, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val clockNow = produceState(initialValue = Date()) {
            while (true) {
                value = Date()
                delay(1_000)
            }
        }.value
        Column(
            modifier = Modifier.widthIn(max = if (compact) 148.dp else 320.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                SimpleDateFormat(if (is24HourClock) "HH:mm:ss" else "hh:mm:ss a", Locale("es", "DO")).format(clockNow),
                color = GlassText,
                fontSize = if (compact) 17.sp else 21.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                SimpleDateFormat("EEEE, d 'de' MMMM", Locale("es", "DO"))
                    .format(clockNow).replaceFirstChar { it.uppercase(Locale("es", "DO")) },
                color = GlassMuted,
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val workspaceLabel = when (workspace) {
                2 -> "TRABAJO"
                3 -> "PERSONAL"
                else -> "PRINCIPAL"
            }
            Row(
                Modifier.padding(top = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) {
                        onWorkspaceChange(if (workspace >= 3 || workspace < 1) 1 else workspace + 1)
                    }
                    .semantics {
                        contentDescription = "Espacio actual: $workspaceLabel. Tocar para cambiar al siguiente espacio de trabajo"
                    }
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    workspaceLabel,
                    color = accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("↻", color = GlassMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("Wi-Fi", "Bluetooth", "Sonido", "Pantalla").forEach { control ->
                    Box(Modifier.clip(RoundedCornerShape(7.dp))
                        .background(accent.copy(alpha = .12f))
                        .border(1.dp, accent.copy(alpha = .30f), RoundedCornerShape(7.dp))
                        .clickable(role = Role.Button, onClick = onOpenControl)
                        .semantics { contentDescription = "Abrir controles de $control" }
                        .padding(horizontal = 5.dp, vertical = 4.dp)) {
                        Text(control, color = accent, fontSize = 7.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassWorkspaceSelector(
    currentWorkspace: Int,
    onWorkspaceChange: (Int) -> Unit,
    accent: Color
) {
    val workspaces = listOf(
        Triple(1, "PRINCIPAL", "⌂"),
        Triple(2, "TRABAJO", "▣"),
        Triple(3, "PERSONAL", "◇")
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ESPACIOS DE TRABAJO", color = accent, fontSize = 9.sp,
                    fontWeight = FontWeight.Black, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
                Text("3 ESCRITORIOS", color = GlassMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                workspaces.forEach { (workspaceId, label, glyph) ->
                    val selected = currentWorkspace == workspaceId
                    Column(
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (selected) accent.copy(alpha = .18f) else Color(0x44203350))
                            .border(1.dp, if (selected) accent.copy(alpha = .85f) else GlassLine.copy(alpha = .35f), RoundedCornerShape(12.dp))
                            .clickable(role = Role.RadioButton) { if (!selected) onWorkspaceChange(workspaceId) }
                            .semantics { contentDescription = "Espacio $workspaceId: $label, ${if (selected) "activo" else "cambiar"}" }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(glyph, color = if (selected) accent else GlassMuted, fontSize = 17.sp, fontWeight = FontWeight.Black)
                        Text(label, color = if (selected) GlassText else GlassMuted, fontSize = 8.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (selected) "ACTIVO" else "CAMBIAR",
                            color = if (selected) accent else GlassMuted.copy(alpha = .8f),
                            fontSize = 7.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
        }
    }
}
@Composable
private fun GlassHero(compact: Boolean, onOpenDesktop: () -> Unit, accent: Color, expanded: Boolean = false) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Box(Modifier.fillMaxWidth().background(
            Brush.linearGradient(listOf(accent.copy(alpha = .34f), accent.copy(alpha = .13f), Color(0xDD111B35)))
        ).padding(when { compact -> 15.dp; expanded -> 27.dp; else -> 21.dp })) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("∞  INFINITY GLASS", color = GlassCyan, fontSize = 10.sp,
                    fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                Text("Tu mundo digital,\nsin límites.", color = GlassText,
                    fontSize = when { compact -> 22.sp; expanded -> 36.sp; else -> 30.sp }, fontWeight = FontWeight.Black, lineHeight = if (expanded) 40.sp else 34.sp)
                Text("Accede a tu escritorio, herramientas y conexiones desde un solo lugar.",
                    color = GlassMuted, fontSize = 10.sp)
                Button(onClick = onOpenDesktop) { Text("ABRIR ESCRITORIO  →", fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun BeyondLimitsRamHistoryPanel(
    modifier: Modifier,
    ramPercent: Int?,
    accent: Color,
    panel: Color,
    line: Color,
    textColor: Color,
    mutedColor: Color
) {
    // Each point is appended only when the underlying ORBIT reading changes.
    // No generated or interpolated values are presented as device telemetry.
    val samples = remember { mutableStateOf(emptyList<Int>()) }
    LaunchedEffect(ramPercent) {
        ramPercent?.takeIf { it in 0..100 }?.let { reading ->
            samples.value = (samples.value + reading).takeLast(24)
        }
    }
    Card(modifier, shape = RoundedCornerShape(17.dp), colors = CardDefaults.cardColors(containerColor = panel)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("ACTIVIDAD DEL SISTEMA", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Historial real de RAM", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("Muestras de ORBIT · actualización aproximada cada 15 s", color = mutedColor, fontSize = 8.sp)
            if (samples.value.size >= 2) {
                Canvas(Modifier.fillMaxWidth().height(78.dp).padding(top = 4.dp)) {
                    for (fraction in listOf(.25f, .5f, .75f)) {
                        val y = size.height * fraction
                        drawLine(color = line.copy(alpha = .55f), start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                    val points = samples.value.mapIndexed { index, value ->
                        Offset(x = size.width * index / (samples.value.size - 1).toFloat(), y = size.height * (1f - value.coerceIn(0, 100) / 100f))
                    }
                    val path = Path().apply { points.forEachIndexed { index, point -> if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
                    drawPath(path, accent.copy(alpha = .22f), style = Stroke(width = 9.dp.toPx()))
                    drawPath(path, accent, style = Stroke(width = 2.5.dp.toPx()))
                    points.forEach { point -> drawCircle(color = accent, radius = 2.8.dp.toPx(), center = point) }
                }
                Text("Última lectura: ${samples.value.last()}% · ${samples.value.size} muestras", color = mutedColor, fontSize = 8.sp)
            } else {
                Text(if (ramPercent == null) "Esperando una lectura real de memoria…" else "Recopilando muestras; el historial aparecerá tras la siguiente lectura.", color = mutedColor, fontSize = 8.sp)
                Text("RAM actual: ${ramPercent?.let { "$it%" } ?: "--"}", color = textColor, fontSize = 10.sp)
            }
        }
    }
}
@Composable
private fun GlassActivityGraph(modifier: Modifier, accent: Color, expanded: Boolean = false) {
    Card(modifier.border(1.dp, GlassLine.copy(alpha = .48f), RoundedCornerShape(18.dp)), shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.padding(13.dp)) {
            Text("DYNAMIC INSIGHTS", color = GlassCyan, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Actividad visual", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("Visualización decorativa; las métricas reales se consultan en ORBIT.",
                color = GlassMuted, fontSize = 9.sp)
            Canvas(Modifier.fillMaxWidth().height(if (expanded) 104.dp else 82.dp).padding(top = 8.dp)) {
                val path = Path().apply {
                    moveTo(0f, size.height * .72f)
                    cubicTo(size.width * .13f, size.height * .08f, size.width * .18f, size.height * .95f, size.width * .31f, size.height * .5f)
                    cubicTo(size.width * .45f, size.height * .05f, size.width * .49f, size.height * .92f, size.width * .63f, size.height * .42f)
                    cubicTo(size.width * .77f, size.height * .02f, size.width * .84f, size.height * .94f, size.width, size.height * .25f)
                }
                // Layered translucent strokes create a soft neon bloom without
                // allocating bitmaps or introducing blur effects on lower-end devices.
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(
                        accent.copy(alpha = .16f),
                        accent.copy(alpha = .10f),
                        Color.White.copy(alpha = .12f)
                    )),
                    style = Stroke(width = 14.dp.toPx())
                )
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(
                        accent.copy(alpha = .34f),
                        accent.copy(alpha = .22f),
                        Color.White.copy(alpha = .24f)
                    )),
                    style = Stroke(width = 8.dp.toPx())
                )
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(accent, accent.copy(alpha = .78f), Color.White.copy(alpha = .85f))),
                    style = Stroke(width = 3.5.dp.toPx())
                )
                drawLine(Color.White.copy(.10f), Offset(0f, size.height * .5f),
                    Offset(size.width, size.height * .5f), strokeWidth = 1.dp.toPx())
            }
        }
    }
}

@Composable
private fun GlassSystemCard(
    modifier: Modifier,
    onOpenOrbit: () -> Unit,
    accent: Color,
    snapshot: OrbitSystemSnapshot?
) {
    Card(modifier.border(1.dp, GlassLine.copy(alpha = .48f), RoundedCornerShape(18.dp))
        .clickable(role = Role.Button, onClick = onOpenOrbit)
        .semantics { contentDescription = "Estado real del sistema. Abrir ORBIT para más detalles" }, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ESTADO DEL SISTEMA", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Telemetría del dispositivo", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("BATERÍA", color = GlassMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(snapshot?.batteryPercent?.takeIf { it >= 0 }?.let { "$it%" } ?: "--",
                        color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text("RAM EN USO", color = GlassMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(snapshot?.ramPercent?.let { "$it%" } ?: "--",
                        color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text("FS DATOS APP", color = GlassMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    Text(snapshot?.storagePercent?.let { "$it%" } ?: "--",
                        color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                "Almacenamiento mostrado: filesystem de datos de la aplicación.",
                color = GlassMuted, fontSize = 8.sp
            )
            Text("ABRIR ORBIT PARA DETALLES  →", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun GlassModuleCard(title: String, subtitle: String, icon: String, tint: Color,
                            modifier: Modifier, expanded: Boolean = false, onClick: () -> Unit) {
    Card(modifier.clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "$title. $subtitle" }, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Row(Modifier.fillMaxWidth().padding(if (expanded) 17.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
            val iconResource = when (title) {
                "ESCRITORIO INFINITY" -> R.drawable.inicio
                "INFINITY ORBIT" -> R.drawable.estadisticas
                "INFINITY CONNECT" -> R.drawable.infinity_connect
                "INFINITY ADVANCED" -> R.drawable.configuracion
                else -> null
            }
            Box(Modifier.size(if (expanded) 54.dp else 42.dp).clip(RoundedCornerShape(13.dp))
                .background(tint.copy(alpha = .16f)).border(1.dp, tint.copy(alpha = .6f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center) {
                if (iconResource != null) {
                    Image(
                        painter = painterResource(iconResource),
                        contentDescription = null,
                        modifier = Modifier.size(if (expanded) 42.dp else 32.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text(icon, color = tint, fontSize = if (expanded) 27.sp else 22.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, color = GlassText, fontSize = if (expanded) 12.sp else 10.sp, fontWeight = FontWeight.Black)
                Text(subtitle, color = GlassMuted, fontSize = if (expanded) 10.sp else 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("→", color = tint, fontSize = 20.sp)
        }
    }
}

@Composable
private fun GlassWorkspaceChip(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Box(Modifier.shadow(if (selected) 7.dp else 0.dp, RoundedCornerShape(12.dp))
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) accent.copy(alpha = .24f) else Color(0x4420304A))
        .border(if (selected) 1.5.dp else 1.dp, if (selected) accent else GlassLine.copy(alpha = .58f), RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "$label, ${if (selected) "seleccionado" else "no seleccionado"}" }
        .padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(label, color = if (selected) accent else GlassMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun GlassQuickPanel(modifier: Modifier, onOpenWindow: (String) -> Unit, accent: Color) {
    Card(modifier, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ACCESO RÁPIDO", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    Triple("Archivos", "files", R.drawable.archivos),
                    Triple("Notas", "notes", R.drawable.notas),
                    Triple("Apps", "apps", R.drawable.aplicaciones),
                    Triple("Ajustes", "settings", R.drawable.configuracion)
                ).forEach { (name, id, iconRes) ->
                    OutlinedButton(onClick = { onOpenWindow(id) }, modifier = Modifier.widthIn(min = 76.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Image(
                                painter = painterResource(iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                contentScale = ContentScale.Fit
                            )
                            Text(name, fontSize = 8.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun GlassConnectionsPanel(modifier: Modifier, onOpenConnect: (String) -> Unit, accent: Color) {
    Card(modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("CONEXIONES Y TRANSFERENCIAS", color = accent, fontSize = 9.sp, fontWeight = FontWeight.Black)
            Text("Conexión privada", color = GlassText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            val network = rememberInfinityNetworkSnapshot()
            Text(network.summary, color = GlassMuted, fontSize = 8.sp)
            GlassConnectionStatusRow("Internet", network.internetLabel, if (network.validated) GlassGreen else GlassGold)
            GlassConnectionStatusRow("Wi-Fi", network.wifiLabel, if (network.wifiConnected) GlassGreen else GlassMuted)
            GlassConnectionStatusRow("VPN privada", network.vpnLabel, if (network.vpnActive) GlassGreen else GlassMuted)
            GlassConnectionStatusRow("Escritorio remoto", "DESACTIVADO", GlassGold)
            GlassConnectionStatusRow("Transferencias remotas", "DESACTIVADAS", GlassGold)
            Text("El estado remoto requiere sesión CONNECT validada; la red activa no implica emparejamiento.", color = GlassMuted, fontSize = 8.sp)
            OutlinedButton(onClick = { onOpenConnect("connect") }, modifier = Modifier.fillMaxWidth()) {
                Text("ABRIR INFINITY CONNECT →", fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun GlassConnectionStatusRow(label: String, state: String, stateColor: Color) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color(0x33203350))
        .padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = GlassMuted, fontSize = 8.sp, modifier = Modifier.weight(1f))
        Text(state, color = stateColor, fontSize = 7.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun GlassInfinityAiPanel(modifier: Modifier, accent: Color, onOpenNotes: () -> Unit, onOpenApps: () -> Unit) {
    Card(modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(
            listOf(accent.copy(alpha = .13f), Color(0x221D2850), Color.Transparent)
        )).padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("✧  INFINITY AI", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.4.sp)
            Text("Asistente Gemini protegido por INFINITY CONNECT", color = GlassText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Empareja y autoriza tu PC Windows para habilitar el chat. La clave API permanece en Windows y las consultas viajan por el canal mTLS.",
                color = GlassMuted, fontSize = 9.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenNotes, modifier = Modifier.weight(1f)) { Text("CONECTAR PC", fontSize = 8.sp) }
                OutlinedButton(onClick = onOpenApps, modifier = Modifier.weight(1f)) { Text("EXPLORAR APPS", fontSize = 8.sp) }
            }
        }
    }
}

@Composable
private fun GlassNoticePanel(modifier: Modifier, onOpenAdvanced: () -> Unit, accent: Color) {
    Card(modifier.border(1.dp, GlassLine.copy(alpha = .48f), RoundedCornerShape(18.dp))
        .clickable(role = Role.Button, onClick = onOpenAdvanced)
        .semantics { contentDescription = "INFINITY ADVANCED. Abrir privacidad y controles avanzados" }, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("INFINITY ADVANCED", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Privacidad y controles", color = GlassText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Abre los controles avanzados de privacidad y configuración.", color = GlassMuted, fontSize = 9.sp)
        }
    }
}




private data class InfinityWeatherSnapshot(
    val temperature: Int,
    val feelsLike: Int,
    val humidity: Int,
    val windKmh: Int,
    val condition: String,
    val observedAt: String
)

private val infinityWeatherHttp by lazy {
    OkHttpClient.Builder()
        .callTimeout(java.time.Duration.ofSeconds(9))
        .build()
}

private suspend fun loadInfinityWeather(): InfinityWeatherSnapshot = withContext(Dispatchers.IO) {
    val request = Request.Builder()
        .url("https://api.open-meteo.com/v1/forecast?latitude=18.4861&longitude=-69.9312&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m&timezone=America%2FSanto_Domingo")
        .header("Accept", "application/json")
        .build()
    infinityWeatherHttp.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "Servicio meteorológico HTTP ${response.code}" }
        val root = JSONObject(response.body?.string() ?: error("Respuesta meteorológica vacía"))
        val current = root.getJSONObject("current")
        val code = current.getInt("weather_code")
        InfinityWeatherSnapshot(
            temperature = current.getDouble("temperature_2m").toInt(),
            feelsLike = current.getDouble("apparent_temperature").toInt(),
            humidity = current.getInt("relative_humidity_2m"),
            windKmh = current.getDouble("wind_speed_10m").toInt(),
            condition = when (code) {
                0 -> "Despejado"
                1 -> "Mayormente despejado"
                2 -> "Parcialmente nublado"
                3 -> "Nublado"
                45, 48 -> "Neblina"
                51, 53, 55 -> "Llovizna"
                56, 57 -> "Llovizna helada"
                61, 63, 65 -> "Lluvia"
                66, 67 -> "Lluvia helada"
                71, 73, 75, 77 -> "Nieve"
                80, 81, 82 -> "Chubascos"
                85, 86 -> "Chubascos de nieve"
                95, 96, 99 -> "Tormenta"
                else -> "Condición no disponible"
            },
            observedAt = current.optString("time").replace('T', ' ')
        )
    }
}

@Composable
private fun GlassWeatherPanel(modifier: Modifier, accent: Color) {
    val weather = androidx.compose.runtime.produceState<Result<InfinityWeatherSnapshot>?>(initialValue = null) {
        while (true) {
            value = try {
                Result.success(loadInfinityWeather())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            delay(30 * 60 * 1000L)
        }
    }
    Card(modifier, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("EL TIEMPO", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("SANTO DOMINGO", color = GlassMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            val result = weather.value
            val current = result?.getOrNull()
            when {
                result == null -> Text("Consultando el servicio meteorológico…", color = GlassText, fontSize = 11.sp)
                current == null -> {
                    Text("Datos meteorológicos no disponibles", color = GlassText, fontSize = 10.sp)
                    Text("Se volverá a intentar automáticamente.", color = GlassMuted, fontSize = 8.sp)
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${current.temperature}°", color = GlassText, fontSize = 30.sp, fontWeight = FontWeight.Light)
                        Column {
                            Text(current.condition, color = GlassText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("Sensación ${current.feelsLike}°", color = GlassMuted, fontSize = 8.sp)
                        }
                    }
                    Text("Humedad ${current.humidity}%  •  Viento ${current.windKmh} km/h",
                        color = GlassMuted, fontSize = 8.sp)
                    Text("Actualizado: ${current.observedAt}", color = GlassMuted, fontSize = 7.sp)
                }
            }
            Text("Datos actuales · Open-Meteo", color = accent.copy(alpha = .85f), fontSize = 7.sp)
        }
    }
}


@Composable
private fun BeyondLimitsNotificationsPanel(
    modifier: Modifier,
    accent: Color,
    panel: Color,
    line: Color,
    textColor: Color,
    mutedColor: Color,
    onOpenControl: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(context) {
        InfinityNotificationStore.refreshAccess(context)
    }
    val feed = InfinityNotificationStore.notifications
    val granted = InfinityNotificationStore.accessGranted.value
    val connected = InfinityNotificationStore.accessEnabled.value
    Column(
        modifier.clip(RoundedCornerShape(17.dp)).background(panel)
            .border(1.dp, line, RoundedCornerShape(17.dp)).padding(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("♧  Notificaciones", color = textColor, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            Text(if (connected) "${feed.size}" else "—", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        when {
            !granted -> {
                Text("Permite a INFINITY acceder a las notificaciones para mostrarlas aquí.",
                    color = mutedColor, fontSize = 9.sp, modifier = Modifier.padding(top = 8.dp))
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) { Text("ACTIVAR ACCESO", fontSize = 8.sp) }
            }
            !connected -> {
                Text("Acceso concedido; esperando que Android conecte el servicio de notificaciones.",
                    color = mutedColor, fontSize = 9.sp, modifier = Modifier.padding(top = 8.dp))
            }
            feed.isEmpty() -> {
                Text("No hay notificaciones activas en este momento.",
                    color = mutedColor, fontSize = 9.sp, modifier = Modifier.padding(top = 8.dp))
            }
            else -> {
                feed.take(3).forEach { item ->
                    Column(
                        Modifier.fillMaxWidth().padding(top = 7.dp)
                            .clip(RoundedCornerShape(9.dp)).background(Color(0x332C65A5))
                            .clickable { InfinityNotificationStore.open(item) }.padding(9.dp)
                    ) {
                        Text(item.appName, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Text(item.title.ifBlank { "Contenido oculto por privacidad" },
                            color = textColor, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (item.message.isNotBlank()) {
                            Text(item.message, color = mutedColor, fontSize = 8.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                        }
                        if (item.clearable) {
                            Text("Descartar", color = accent, fontSize = 8.sp,
                                modifier = Modifier.align(Alignment.End).clickable {
                                    InfinityNotificationStore.dismiss(item.key)
                                }.padding(top = 3.dp))
                        }
                    }
                }
            }
        }
        Text("Centro de control  →", color = accent, fontSize = 9.sp,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenControl).padding(top = 9.dp))
    }
}


@Composable
private fun BeyondLimitsStoragePanel(
    modifier: Modifier,
    storagePercent: Int?,
    storageDetail: String?,
    accent: Color,
    panel: Color,
    line: Color,
    textColor: Color,
    mutedColor: Color
) {
    Card(modifier, shape = RoundedCornerShape(17.dp), colors = CardDefaults.cardColors(containerColor = panel)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ALMACENAMIENTO", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Datos privados de INFINITY", color = textColor, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(storagePercent?.let { "$it%" } ?: "--", color = accent, fontSize = 13.sp,
                    fontWeight = FontWeight.Black)
            }
            Box(
                Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp))
                    .background(line.copy(alpha = .35f))
            ) {
                if (storagePercent != null) {
                    Box(
                        Modifier.fillMaxWidth(storagePercent.coerceIn(0, 100) / 100f)
                            .height(8.dp).clip(RoundedCornerShape(8.dp)).background(accent)
                    )
                }
            }
            Text(storageDetail?.takeIf { it.isNotBlank() && it != "--" }
                ?: "Esperando lectura del almacenamiento de la aplicación…",
                color = mutedColor, fontSize = 8.sp)
            Text("Mide el espacio de la carpeta privada de la app, no todo el almacenamiento del dispositivo.",
                color = mutedColor, fontSize = 7.sp)
        }
    }
}


@Composable
private fun BeyondLimitsBatteryPanel(
    modifier: Modifier,
    batteryPercent: Int?,
    temperature: String?,
    chargingState: String?,
    thermalState: String?,
    accent: Color,
    panel: Color,
    line: Color,
    textColor: Color,
    mutedColor: Color
) {
    val level = batteryPercent?.takeIf { it in 0..100 }
    Card(modifier, shape = RoundedCornerShape(17.dp), colors = CardDefaults.cardColors(containerColor = panel)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ENERGÍA Y TEMPERATURA", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Batería del dispositivo", color = textColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(chargingState?.takeIf { it.isNotBlank() } ?: "Estado no disponible",
                        color = mutedColor, fontSize = 8.sp)
                }
                Text(level?.let { "$it%" } ?: "--", color = accent, fontSize = 20.sp,
                    fontWeight = FontWeight.Black)
            }
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(line.copy(alpha = .35f))) {
                if (level != null) {
                    Box(Modifier.fillMaxWidth(level / 100f).height(8.dp)
                        .clip(RoundedCornerShape(8.dp)).background(accent))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Temperatura: ${temperature?.takeIf { it.isNotBlank() } ?: "--"}",
                    color = mutedColor, fontSize = 8.sp)
                Text("Térmico: ${thermalState?.takeIf { it.isNotBlank() } ?: "--"}",
                    color = mutedColor, fontSize = 8.sp)
            }
            Text("Lecturas del sistema Android · ORBIT", color = mutedColor, fontSize = 7.sp)
        }
    }
}
