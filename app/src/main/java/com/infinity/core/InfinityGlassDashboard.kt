package com.infinity.core

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import kotlinx.coroutines.delay
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

/**
 * Inicio principal aprobado: panel de cristal cósmico, curva luminosa y accesos
 * conectados a los módulos existentes. Las métricas no se inventan aquí.
 */
@Composable
internal fun InfinityGlassDashboard(
    workspace: Int,
    onWorkspaceChange: (Int) -> Unit,
    onOpenWindow: (String) -> Unit,
    onOpenOrbit: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenControl: () -> Unit,
    onShowDesktop: () -> Unit
) {
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(0xFF071326), Color(0xFF10264A), Color(0xFF160F35))))
    ) {
        // Keep the dashboard breakpoints aligned with the desktop shell:
        // landscape phones must remain compact even when their width exceeds 760dp.
        val displayMetrics = infinityDesktopAdaptiveMetrics(maxWidth.value, maxHeight.value)
        val compact = displayMetrics.isCompactPhone
        val wide = maxWidth >= 760.dp && !compact
        val large = displayMetrics.isLargeDesktop
        // Capa de estrellas determinista y ligera: añade profundidad al fondo
        // sin cargar bitmaps grandes ni penalizar dispositivos Android modestos.
        Canvas(Modifier.fillMaxSize()) {
            repeat(58) { index ->
                val x = ((index * 73 + 19) % 997) / 997f * size.width
                val y = ((index * 137 + 41) % 991) / 991f * size.height
                val radius = if (index % 9 == 0) 1.8.dp.toPx() else 0.9.dp.toPx()
                val alpha = if (index % 4 == 0) 0.72f else 0.34f
                drawCircle(
                    color = Color(0xFFD9EDFF).copy(alpha = alpha),
                    radius = radius,
                    center = Offset(x, y)
                )
            }
            val glowCenter = Offset(size.width * 0.78f, size.height * 0.18f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x334A8DFF), Color.Transparent),
                    center = glowCenter,
                    radius = size.width * 0.42f
                ),
                radius = size.width * 0.42f,
                center = glowCenter
            )
        }
        var selectedSection by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("Inicio") }
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                GlassSidebar(
                    sidebarWidth = if (large) 224.dp else 194.dp,
                    selectedSection = selectedSection,
                    onHome = { selectedSection = "Inicio"; onShowDesktop() },
                    onWork = { selectedSection = "Trabajo"; onOpenWindow("files") },
                    onCreate = { selectedSection = "Creación"; onOpenWindow("notes") },
                    onGames = { selectedSection = "Juegos"; onOpenWindow("apps") },
                    onAllApps = { selectedSection = "Todas las Apps"; onOpenWindow("apps") },
                    onSettings = { selectedSection = "Configuración"; onOpenControl() },
                    onAbout = { selectedSection = "Acerca de"; onOpenWindow("about") },
                    onPower = { selectedSection = "Inicio"; onShowDesktop() }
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
                        GlassNavChip("⌂", "Inicio", selectedSection == "Inicio") { selectedSection = "Inicio"; onShowDesktop() }
                        GlassNavChip("▣", "Trabajo", selectedSection == "Trabajo") { selectedSection = "Trabajo"; onOpenWindow("files") }
                        GlassNavChip("✎", "Creación", selectedSection == "Creación") { selectedSection = "Creación"; onOpenWindow("notes") }
                        GlassNavChip("🎮", "Juegos", selectedSection == "Juegos") { selectedSection = "Juegos"; onOpenWindow("apps") }
                        GlassNavChip("▦", "Todas las Apps", selectedSection == "Todas las Apps") { selectedSection = "Todas las Apps"; onOpenWindow("apps") }
                        GlassNavChip("⚙", "Configuración", selectedSection == "Configuración") { selectedSection = "Configuración"; onOpenControl() }
                        GlassNavChip("ⓘ", "Acerca de", selectedSection == "Acerca de") { selectedSection = "Acerca de"; onOpenWindow("about") }
                    }
                }
                if (large) {
                    // Composición de escritorio: área de trabajo central y columna de widgets
                    // a la derecha, siguiendo la distribución de la referencia aprobada.
                    Row(
                        Modifier.fillMaxSize().padding(start = 28.dp, top = 22.dp, end = 22.dp, bottom = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            GlassTopHeader(workspace, onWorkspaceChange, compact = false)
                            GlassHero(compact = false, onOpenDesktop = onShowDesktop, expanded = true)
                            GlassActivityGraph(Modifier.fillMaxWidth(), expanded = true)
                            Text("MÓDULOS PRINCIPALES", color = GlassCyan, fontSize = 10.sp,
                                fontWeight = FontWeight.Black, letterSpacing = 1.6.sp)
                            val desktopModules = listOf(
                                Triple("ESCRITORIO INFINITY", "Tu entorno de trabajo", "▣") to GlassBlue,
                                Triple("INFINITY ORBIT", "Rendimiento y diagnósticos", "◉") to GlassViolet,
                                Triple("INFINITY CONNECT", "Conexión segura de dispositivos", "⌁") to GlassGold,
                                Triple("INFINITY ADVANCED", "Privacidad y controles", "⬡") to GlassPink
                            )
                            desktopModules.chunked(2).forEach { moduleRow ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    moduleRow.forEach { entry ->
                                        GlassModuleCard(
                                            entry.first.first, entry.first.second, entry.first.third, entry.second,
                                            Modifier.weight(1f), expanded = true
                                        ) {
                                            when (entry.first.first) {
                                                "ESCRITORIO INFINITY" -> onShowDesktop()
                                                "INFINITY ORBIT" -> onOpenOrbit()
                                                "INFINITY CONNECT" -> onOpenWindow("connect")
                                                else -> onOpenAdvanced()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Column(
                            Modifier.width(292.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            GlassSystemCard(Modifier.fillMaxWidth(), onOpenOrbit)
                            GlassNoticePanel(Modifier.fillMaxWidth(), onOpenAdvanced)
                            GlassQuickPanel(Modifier.fillMaxWidth(), onOpenWindow)
                            Card(
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(17.dp),
                                colors = CardDefaults.cardColors(containerColor = GlassPanel)
                            ) {
                                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Text("ESPACIOS DE TRABAJO", color = GlassCyan, fontSize = 10.sp,
                                        fontWeight = FontWeight.Black)
                                    listOf("PRINCIPAL", "TRABAJO", "PERSONAL").forEachIndexed { index, label ->
                                        GlassWorkspaceChip(label, workspace == index + 1) {
                                            onWorkspaceChange(index + 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(horizontal = if (compact) 12.dp else 20.dp)
                            .padding(top = if (wide) 16.dp else 10.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(13.dp)
                    ) {
                        GlassTopHeader(workspace, onWorkspaceChange, compact)
                        GlassHero(compact, onShowDesktop)
                        if (wide) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                GlassActivityGraph(Modifier.weight(1.45f))
                                GlassSystemCard(Modifier.weight(1f), onOpenOrbit)
                            }
                        } else {
                            GlassActivityGraph(Modifier.fillMaxWidth())
                            GlassSystemCard(Modifier.fillMaxWidth(), onOpenOrbit)
                        }
                        Text("MÓDULOS PRINCIPALES", color = GlassCyan, fontSize = 10.sp,
                            fontWeight = FontWeight.Black, letterSpacing = 1.6.sp)
                        val modules = listOf(
                            Triple("ESCRITORIO INFINITY", "Tu entorno de trabajo", "▣") to GlassBlue,
                            Triple("INFINITY ORBIT", "Rendimiento y diagnósticos", "◉") to GlassViolet,
                            Triple("INFINITY CONNECT", "Conexión segura de dispositivos", "⌁") to GlassGold,
                            Triple("INFINITY ADVANCED", "Privacidad y controles", "⬡") to GlassPink
                        )
                        if (compact) {
                            modules.forEachIndexed { index, entry ->
                                GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                    Modifier.fillMaxWidth()) {
                                    when (index) {
                                        0 -> onShowDesktop()
                                        1 -> onOpenOrbit()
                                        2 -> onOpenWindow("connect")
                                        else -> onOpenAdvanced()
                                    }
                                }
                            }
                        } else {
                            modules.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { entry ->
                                        val index = modules.indexOf(entry)
                                        GlassModuleCard(entry.first.first, entry.first.second, entry.first.third, entry.second,
                                            Modifier.weight(1f)) {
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
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassWorkspaceChip("PRINCIPAL", workspace == 1) { onWorkspaceChange(1) }
                            GlassWorkspaceChip("TRABAJO", workspace == 2) { onWorkspaceChange(2) }
                            GlassWorkspaceChip("PERSONAL", workspace == 3) { onWorkspaceChange(3) }
                        }
                        if (wide) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                GlassQuickPanel(Modifier.weight(1f), onOpenWindow)
                                GlassNoticePanel(Modifier.weight(1f), onOpenAdvanced)
                            }
                        } else {
                            GlassQuickPanel(Modifier.fillMaxWidth(), onOpenWindow)
                            GlassNoticePanel(Modifier.fillMaxWidth(), onOpenAdvanced)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSidebar(
    sidebarWidth: androidx.compose.ui.unit.Dp,
    selectedSection: String,
    onHome: () -> Unit, onWork: () -> Unit, onCreate: () -> Unit,
    onGames: () -> Unit, onAllApps: () -> Unit,
    onSettings: () -> Unit, onAbout: () -> Unit, onPower: () -> Unit
) {
    Column(
        Modifier.width(sidebarWidth).fillMaxHeight().background(Color(0xD9081830))
            .border(1.dp, Color(0x553CAFFF)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Image(
            painter = painterResource(id = R.drawable.infinity_launcher_foreground),
            contentDescription = "Logotipo de PROJECT INFINITY",
            modifier = Modifier.size(46.dp),
            contentScale = ContentScale.Fit
        )
        Text("PROJECT", color = GlassMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text("INFINITY", color = GlassText, fontSize = 21.sp, fontWeight = FontWeight.Black)
        Text("BEYOND LIMITS", color = GlassCyan, fontSize = 8.sp, letterSpacing = 1.3.sp)
        Spacer(Modifier.height(16.dp))
        GlassSideItem("⌂", "Inicio", selectedSection == "Inicio", onHome)
        GlassSideItem("▣", "Trabajo", selectedSection == "Trabajo", onWork)
        GlassSideItem("✎", "Creación", selectedSection == "Creación", onCreate)
        GlassSideItem("🎮", "Juegos", selectedSection == "Juegos", onGames)
        Spacer(Modifier.height(8.dp))
        GlassSideItem("▦", "Todas las Apps", selectedSection == "Todas las Apps", onAllApps)
        GlassSideItem("⚙", "Configuración", selectedSection == "Configuración", onSettings)
        GlassSideItem("ⓘ", "Acerca de", selectedSection == "Acerca de", onAbout)
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Color(0x442A76B8)).border(1.dp, GlassLine, RoundedCornerShape(14.dp)).padding(10.dp)) {
            Text("PROJECT INFINITY", color = GlassText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Entorno activo", color = GlassGreen, fontSize = 9.sp)
        }
        GlassSideItem("⚙", "Centro de control", selectedSection == "Configuración", onSettings)
    }
}

@Composable
private fun GlassSideItem(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
            .background(if (selected) Brush.horizontalGradient(listOf(Color(0xCC1269C8), Color(0x6654BFFF))) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
            .border(if (selected) 1.dp else 0.dp, if (selected) GlassCyan else Color.Transparent, RoundedCornerShape(11.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, color = if (selected) Color.White else GlassMuted, fontSize = 18.sp)
        Text(label, color = if (selected) Color.White else GlassMuted, fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GlassNavChip(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp))
        .background(if (selected) Color(0xFF1265B7) else Color(0x44233D5F))
        .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(icon, color = GlassCyan, fontSize = 14.sp)
        Text(label, color = GlassText, fontSize = 9.sp, modifier = Modifier.padding(start = 5.dp), maxLines = 1)
    }
}

@Composable
private fun GlassTopHeader(workspace: Int, onWorkspaceChange: (Int) -> Unit, compact: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("PROJECT INFINITY  /  AURORA", color = GlassCyan, fontSize = if (compact) 9.sp else 11.sp,
                fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            Text("Tu centro de operaciones", color = GlassText, fontSize = if (compact) 17.sp else 22.sp,
                fontWeight = FontWeight.Bold)
            Text("Un entorno. Todos tus dispositivos.", color = GlassMuted, fontSize = 9.sp)
        }
        val clockNow = produceState(initialValue = Date()) {
            while (true) {
                value = Date()
                delay(1_000)
            }
        }.value
        Column(horizontalAlignment = Alignment.End) {
            Text(
                SimpleDateFormat("HH:mm:ss", Locale("es", "DO")).format(clockNow),
                color = GlassText,
                fontSize = if (compact) 17.sp else 21.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                SimpleDateFormat("EEEE, d 'de' MMMM", Locale("es", "DO"))
                    .format(clockNow).replaceFirstChar { it.uppercase(Locale("es", "DO")) },
                color = GlassMuted,
                fontSize = 8.sp,
                maxLines = 1
            )
            Text(
                when (workspace) { 2 -> "TRABAJO"; 3 -> "PERSONAL"; else -> "PRINCIPAL" },
                color = GlassCyan,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun GlassHero(compact: Boolean, onOpenDesktop: () -> Unit, expanded: Boolean = false) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Box(Modifier.fillMaxWidth().background(
            Brush.linearGradient(listOf(Color(0xEE173F6C), Color(0xCC24204E), Color(0xDD111B35)))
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
private fun GlassActivityGraph(modifier: Modifier, expanded: Boolean = false) {
    Card(modifier, shape = RoundedCornerShape(18.dp),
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
                        GlassPink.copy(alpha = .16f),
                        GlassViolet.copy(alpha = .16f),
                        GlassCyan.copy(alpha = .16f)
                    )),
                    style = Stroke(width = 14.dp.toPx())
                )
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(
                        GlassPink.copy(alpha = .34f),
                        GlassViolet.copy(alpha = .34f),
                        GlassCyan.copy(alpha = .34f)
                    )),
                    style = Stroke(width = 8.dp.toPx())
                )
                drawPath(
                    path,
                    Brush.horizontalGradient(listOf(GlassPink, GlassViolet, GlassCyan)),
                    style = Stroke(width = 3.5.dp.toPx())
                )
                drawLine(Color.White.copy(.10f), Offset(0f, size.height * .5f),
                    Offset(size.width, size.height * .5f), strokeWidth = 1.dp.toPx())
            }
        }
    }
}

@Composable
private fun GlassSystemCard(modifier: Modifier, onOpenOrbit: () -> Unit) {
    Card(modifier.clickable(role = Role.Button, onClick = onOpenOrbit)
        .semantics { contentDescription = "Estado del sistema. Abrir ORBIT para consultar métricas reales" }, shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ESTADO DEL SISTEMA", color = GlassCyan, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Consulta el estado real", color = GlassText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("CPU • RAM • almacenamiento • batería", color = GlassMuted, fontSize = 9.sp)
            Text("ABRIR ORBIT  →", color = GlassGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
            Box(Modifier.size(if (expanded) 54.dp else 42.dp).clip(RoundedCornerShape(13.dp))
                .background(tint.copy(alpha = .16f)).border(1.dp, tint.copy(alpha = .6f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center) {
                Text(icon, color = tint, fontSize = if (expanded) 27.sp else 22.sp, fontWeight = FontWeight.Bold)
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
private fun GlassWorkspaceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(12.dp))
        .background(if (selected) Color(0x5533BDEB) else Color(0x4420304A))
        .border(1.dp, if (selected) GlassCyan else GlassLine, RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "$label, ${if (selected) "seleccionado" else "no seleccionado"}" }
        .padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(label, color = if (selected) GlassCyan else GlassMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun GlassQuickPanel(modifier: Modifier, onOpenWindow: (String) -> Unit) {
    Card(modifier, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("ACCESO RÁPIDO", color = GlassCyan, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("Archivos" to "files", "Notas" to "notes", "Apps" to "apps", "Ajustes" to "settings").forEach { (name, id) ->
                    OutlinedButton(onClick = { onOpenWindow(id) }, modifier = Modifier.widthIn(min = 76.dp)) {
                        Text(name, fontSize = 8.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassNoticePanel(modifier: Modifier, onOpenSupport: () -> Unit) {
    Card(modifier.clickable(role = Role.Button, onClick = onOpenSupport)
        .semantics { contentDescription = "Centro de ayuda. Abrir soporte y diagnóstico" }, shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = GlassPanel)) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("CENTRO DE AYUDA", color = GlassCyan, fontSize = 10.sp, fontWeight = FontWeight.Black)
            Text("Soporte y diagnóstico", color = GlassText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Abre las herramientas de diagnóstico y soporte integradas.", color = GlassMuted, fontSize = 9.sp)
        }
    }
}
