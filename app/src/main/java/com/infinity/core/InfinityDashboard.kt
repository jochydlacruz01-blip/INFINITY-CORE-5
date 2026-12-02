package com.infinity.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DashboardInk = Color(0xFF0C1728)
private val DashboardPanel = Color(0xE8172B43)
private val DashboardMuted = Color(0xFFB6C7DA)
private val DashboardCyan = Color(0xFF56D6D0)
private val DashboardBlue = Color(0xFF54AFFF)
private val DashboardViolet = Color(0xFFB69CFF)
private val DashboardGold = Color(0xFFFFC477)

@Composable
internal fun InfinityRealDashboard(
    workspace: Int,
    onWorkspaceChange: (Int) -> Unit,
    onOpenWindow: (String) -> Unit,
    onOpenOrbit: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onOpenControl: () -> Unit,
    onShowDesktop: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val layoutClass = infinityDashboardLayoutClass(maxWidth.value, maxHeight.value)
        val horizontalPadding = when (layoutClass) {
            InfinityDashboardLayoutClass.COMPACT_PHONE -> 12.dp
            InfinityDashboardLayoutClass.TABLET -> 20.dp
            InfinityDashboardLayoutClass.DESKTOP -> 28.dp
        }
        val topPadding = when (layoutClass) {
            InfinityDashboardLayoutClass.COMPACT_PHONE -> 88.dp
            InfinityDashboardLayoutClass.TABLET -> 96.dp
            InfinityDashboardLayoutClass.DESKTOP -> 104.dp
        }
        val bottomPadding = if (layoutClass == InfinityDashboardLayoutClass.COMPACT_PHONE) 104.dp else 92.dp
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
                start = horizontalPadding, end = horizontalPadding,
                top = topPadding, bottom = bottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        AuroraDashboardHeader(workspace)

        Text(
            "CENTRO DE CONTROL  •  ESPACIO DE TRABAJO $workspace",
            color = DashboardCyan,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.5.sp
        )

        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = DashboardPanel)
        ) {
            Box(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(Color(0xFF1D4564), Color(0xFF14253D), DashboardInk))
                ).padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("∞  PROJECT INFINITY", color = DashboardCyan, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("Tu espacio digital.\nTu centro de operaciones.", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 27.sp)
                    Text("Entorno Android nativo • Escritorio inteligente • Herramientas integradas", color = DashboardMuted, fontSize = 10.sp)

                    // En móviles estrechos, las acciones se apilan para evitar
                    // botones comprimidos o desbordados horizontalmente.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth < 440.dp) {
                            Column(
                                Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Button(onClick = onShowDesktop, modifier = Modifier.fillMaxWidth()) {
                                    Text("Abrir escritorio", fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = { onOpenWindow("apps") },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Aplicaciones", fontSize = 10.sp) }
                                OutlinedButton(onClick = onOpenOrbit, modifier = Modifier.fillMaxWidth()) {
                                    Text("Ver ORBIT", fontSize = 10.sp)
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onShowDesktop) { Text("Abrir escritorio", fontSize = 10.sp) }
                                OutlinedButton(onClick = { onOpenWindow("apps") }) { Text("Aplicaciones", fontSize = 10.sp) }
                                OutlinedButton(onClick = onOpenOrbit) { Text("Ver ORBIT", fontSize = 10.sp) }
                            }
                        }
                    }
                }
            }
        }

        AuroraFeatureStrip()

        AuroraWorkspaceSwitcher(workspace, onWorkspaceChange)

        Text("MÓDULOS PRINCIPALES", color = DashboardCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        if (layoutClass == InfinityDashboardLayoutClass.DESKTOP) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                DashboardModule("INFINITY", "Información del entorno", "∞", DashboardBlue, Modifier.weight(1f)) { onOpenWindow("about") }
                DashboardModule("ORBIT", "Estado del sistema", "◉", DashboardViolet, Modifier.weight(1f), onOpenOrbit)
                DashboardModule("CONNECT", "Perfiles y red TCP", "⌁", DashboardCyan, Modifier.weight(1f)) { onOpenWindow("connect") }
                DashboardModule("ADVANCED", "Privacidad y ajustes", "◇", DashboardGold, Modifier.weight(1f), onOpenAdvanced)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                DashboardModule("INFINITY", "Información del entorno", "∞", DashboardBlue, Modifier.weight(1f)) { onOpenWindow("about") }
                DashboardModule("ORBIT", "Estado del sistema", "◉", DashboardViolet, Modifier.weight(1f), onOpenOrbit)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                DashboardModule("CONNECT", "Perfiles y red TCP", "⌁", DashboardCyan, Modifier.weight(1f)) { onOpenWindow("connect") }
                DashboardModule("ADVANCED", "Privacidad y ajustes", "◇", DashboardGold, Modifier.weight(1f), onOpenAdvanced)
            }
        }

        Text("ACCESO RÁPIDO", color = DashboardCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { DashboardQuickAction("Archivos", "▤") { onOpenWindow("files") } }
            item { DashboardQuickAction("Notas", "✎") { onOpenWindow("notes") } }
            item { DashboardQuickAction("Aplicaciones", "◈") { onOpenWindow("apps") } }
            item { DashboardQuickAction("Personalizar", "⚙") { onOpenWindow("settings") } }
            item { DashboardQuickAction("Control Center", "☷", onOpenControl) }
        }

        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DashboardPanel)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ESTADO DE LA PLATAFORMA", color = DashboardCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                DashboardStatusRow("Entorno Android", "Activo", DashboardCyan)
                DashboardStatusRow("Escritorio y ventanas", "Disponible", DashboardBlue)
                DashboardStatusRow("INFINITY CONNECT", "Diagnóstico TCP disponible · RDP pendiente", DashboardGold)
                DashboardStatusRow("Seguridad y privacidad", "Controles integrados", DashboardViolet)
                Text("Los indicadores de hardware y conectividad se muestran en sus módulos reales; no se inventan métricas en el panel de inicio.", color = DashboardMuted, fontSize = 9.sp)
            }
        }
        }
    }
}

@Composable
private fun DashboardModule(
    title: String,
    subtitle: String,
    glyph: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = DashboardPanel)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier.size(34.dp).background(tint.copy(alpha = .16f), RoundedCornerShape(11.dp))
                    .border(1.dp, tint.copy(alpha = .5f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) { Text(glyph, color = tint, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, color = DashboardMuted, fontSize = 9.sp, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DashboardQuickAction(label: String, glyph: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(14.dp)) {
        Text("$glyph  $label", fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun DashboardStatusRow(label: String, value: String, tint: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 3.dp).size(7.dp).background(tint, CircleShape))
        Column(
            Modifier.weight(1f).padding(start = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(label, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                value,
                color = DashboardMuted,
                fontSize = 9.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


@Composable
private fun AuroraDashboardHeader(workspace: Int) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xCC10243B))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier.size(54.dp)
                    .background(Brush.linearGradient(listOf(DashboardCyan.copy(.32f), DashboardBlue.copy(.18f))), CircleShape)
                    .border(1.dp, DashboardCyan.copy(.65f), CircleShape),
                contentAlignment = Alignment.Center
            ) { Text("∞", color = DashboardCyan, fontSize = 32.sp, fontWeight = FontWeight.Black) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("BEYOND LIMITS", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Workspace $workspace  •  MODO OPERATIVO", color = DashboardCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text("Un escritorio. Tres espacios. Tu ecosistema.", color = DashboardMuted, fontSize = 10.sp)
            }
            Box(
                Modifier.background(DashboardCyan.copy(.12f), RoundedCornerShape(12.dp))
                    .border(1.dp, DashboardCyan.copy(.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) { Text("CORE", color = DashboardCyan, fontSize = 9.sp, fontWeight = FontWeight.Black) }
        }
    }
}

@Composable
private fun AuroraFeatureStrip() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple("DESKTOP", "Entorno", DashboardBlue),
            Triple("ORBIT", "Monitor", DashboardViolet),
            Triple("CONNECT", "Enlace", DashboardCyan)
        ).forEach { (title, caption, tint) ->
            Column(
                Modifier.weight(1f).background(DashboardPanel, RoundedCornerShape(15.dp))
                    .border(1.dp, tint.copy(.28f), RoundedCornerShape(15.dp))
                    .padding(vertical = 11.dp, horizontal = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(Modifier.size(6.dp).background(tint, CircleShape))
                Text(title, color = tint, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = .7.sp)
                Text(caption, color = DashboardMuted, fontSize = 9.sp)
            }
        }
    }
}


@Composable
private fun AuroraWorkspaceSwitcher(current: Int, onSelect: (Int) -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DashboardPanel)
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("WORKSPACES", color = DashboardCyan, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.3.sp, modifier = Modifier.weight(1f))
                Text("3 ESPACIOS", color = DashboardMuted, fontSize = 8.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..3).forEach { target ->
                    val selected = current == target
                    Column(
                        Modifier.weight(1f)
                            .background(if (selected) DashboardCyan.copy(.13f) else DashboardInk.copy(.35f), RoundedCornerShape(14.dp))
                            .border(1.dp, if (selected) DashboardCyan.copy(.7f) else Color.White.copy(.1f), RoundedCornerShape(14.dp))
                            .selectable(selected = selected, role = Role.RadioButton) { onSelect(target) }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 11.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text("0$target", color = if (selected) DashboardCyan else Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                        Text(if (selected) "ACTIVO" else "CAMBIAR", color = if (selected) DashboardCyan else DashboardMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text("Cambia de espacio sin salir del centro de control.", color = DashboardMuted, fontSize = 9.sp)
        }
    }
}
