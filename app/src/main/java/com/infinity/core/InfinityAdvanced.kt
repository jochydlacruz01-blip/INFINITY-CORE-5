package com.infinity.core

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.testTag
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.infinity.core.advanced.data.capabilities.createInfinityAdvancedCapabilityRegistry
import com.infinity.core.advanced.domain.usecases.ObserveInfinityAdvancedOverview
import com.infinity.core.advanced.presentation.InfinityAdvancedOverviewPresenter
import com.infinity.core.advanced.presentation.InfinityAdvancedOverviewUiState
import com.infinity.core.advanced.presentation.InfinityAdvancedAutomationCard
import com.infinity.core.advanced.presentation.InfinityAdvancedSystemReportCard
import com.infinity.core.advanced.presentation.InfinityAdvancedThemeCard
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun infinityAdvancedThemeBackgroundStops(themeId: String): List<Color> =
    when (themeId.lowercase(Locale.ROOT)) {
        "ocean" -> listOf(Color(0xFF082F49), Color(0xFF0C4A6E), Color(0xFF155E75))
        "violet" -> listOf(Color(0xFF24113E), Color(0xFF3B1F5D), Color(0xFF563477))
        "emerald" -> listOf(Color(0xFF0C3028), Color(0xFF164B3C), Color(0xFF20634E))
        "sunset" -> listOf(Color(0xFF3D1F27), Color(0xFF63313B), Color(0xFF854B46))
        else -> listOf(Color(0xFF0D1B2A), Color(0xFF162A42), Color(0xFF203A57))
    }

private fun infinityAdvancedThemeAccentColor(themeId: String): Color =
    when (themeId.lowercase(Locale.ROOT)) {
        "ocean" -> Color(0xFF45B7FF)
        "violet" -> Color(0xFFB69CFF)
        "emerald" -> Color(0xFF55D6A4)
        "sunset" -> Color(0xFFFFA66B)
        else -> Color(0xFF56D6C9)
    }

@Composable
fun InfinityAdvancedPanel(
    onClose: () -> Unit,
    desktopTheme: String = "infinity",
    themeId: String = "midnight"
) {
    val context = LocalContext.current
    // ADVANCED consumes capabilities already owned by the desktop. The
    // composition scope closes notification/network flows when this panel exits.
    val advancedScope = rememberCoroutineScope()
    val capabilityRegistry = remember(context) {
        createInfinityAdvancedCapabilityRegistry(context)
    }
    val observeOverview = remember(capabilityRegistry) {
        ObserveInfinityAdvancedOverview(capabilityRegistry)
    }
    val overviewPresenter = remember(observeOverview, advancedScope) {
        InfinityAdvancedOverviewPresenter(observeOverview, advancedScope)
    }
    val overviewState by overviewPresenter.state.collectAsState()
    val overview = (overviewState as? InfinityAdvancedOverviewUiState.Content)?.snapshot
    val themeBackgroundStops = infinityAdvancedThemeBackgroundStops(themeId, lightMode = false)
    val AdvancedBackground = when (desktopTheme) {
        "windows11" -> Color(0xF21B3554)
        else -> themeBackgroundStops.first().copy(alpha = .95f)
    }
    val AdvancedAccent = infinityAdvancedThemeAccentColor(themeId)
    val AdvancedMuted = Color(0xFFB7C7D9)
    val sectionSurface = when (desktopTheme) {
        "windows11" -> Color(0xFF203F5D)
        else -> themeBackgroundStops[1]
    }
    val notificationSurface = when (desktopTheme) {
        "windows11" -> Color(0xFF294D6D)
        else -> themeBackgroundStops[2]
    }
    val panelShape = when (desktopTheme) {
        "windows11" -> 18.dp
        else -> 26.dp
    }
    val sectionShape = when (desktopTheme) {
        "windows11" -> 12.dp
        else -> 17.dp
    }
    val notificationShape = when (desktopTheme) {
        "windows11" -> 9.dp
        else -> 13.dp
    }
    val privacyPrefs = remember {
        context.getSharedPreferences("infinity_privacy", Context.MODE_PRIVATE)
    }

    var hideNotificationContent by remember {
        mutableStateOf(
            privacyPrefs.getBoolean("hide_notification_content", true)
        )
    }

    // Restore the persisted privacy choice into the live notification store on
    // every panel entry; otherwise a saved "show content" choice silently resets.
    LaunchedEffect(hideNotificationContent) {
        InfinityNotificationStore.setHideContent(hideNotificationContent)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        shape = RoundedCornerShape(panelShape),
        colors = CardDefaults.cardColors(
            containerColor = AdvancedBackground
        )
    ) {
        Column(
            modifier = Modifier
                .padding(18.dp)
                .verticalScroll(rememberScrollState())
                .testTag("infinity-advanced-panel"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "INFINITY ADVANCED",
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        "Centro de notificaciones y acciones rápidas",
                        color = AdvancedMuted,
                        fontSize = 10.sp
                    )
                }

                TextButton(onClick = onClose) {
                    Text("CERRAR", color = AdvancedAccent)
                }
            }

            Text(
                "ESTADO DEL SISTEMA",
                color = AdvancedAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(sectionShape),
                colors = CardDefaults.cardColors(containerColor = sectionSurface)
            ) {
                Column(
                    modifier = Modifier.padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (overviewState) {
                        InfinityAdvancedOverviewUiState.Loading ->
                            Text("Conectando capacidades del sistema…", color = AdvancedMuted, fontSize = 11.sp)
                        InfinityAdvancedOverviewUiState.Unavailable ->
                            Text("Estado del sistema temporalmente no disponible.", color = AdvancedMuted, fontSize = 11.sp)
                        is InfinityAdvancedOverviewUiState.Content -> {
                            val metrics = overview?.deviceMetrics
                            val connection = overview?.connectionState
                            Text(
                                "Memoria: ${metrics?.memoryUsagePercent?.let { "%.0f%%".format(Locale.ROOT, it) } ?: "No disponible"}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                            Text(
                                "Almacenamiento del volumen de datos: ${metrics?.storageUsagePercent?.let { "%.0f%%".format(Locale.ROOT, it) } ?: "No disponible"}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                            Text(
                                "Batería: ${metrics?.batteryLevelPercent?.let { "%.0f%%".format(Locale.ROOT, it) } ?: "No disponible"}${when (metrics?.isCharging) { true -> " · cargando"; false -> " · en batería"; null -> "" }}",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                            Text(
                                "Temperatura de batería: ${metrics?.batteryTemperatureCelsius?.let { "%.1f °C".format(Locale.ROOT, it) } ?: "No disponible"} · Estado térmico: ${metrics?.thermalStatus ?: "No disponible"}",
                                color = AdvancedMuted,
                                fontSize = 11.sp
                            )
                            Text(
                                "CPU: ${metrics?.cpuUsagePercent?.let { "%.0f%%".format(Locale.ROOT, it) } ?: "No disponible"}",
                                color = AdvancedMuted,
                                fontSize = 11.sp
                            )
                            Text(
                                "Red: ${when {
                                    connection == null -> "No disponible"
                                    !connection.hasNetwork -> "Sin conexión"
                                    else -> "${connection.transport ?: "Conectada"}${if (connection.isMetered) " · medida" else " · no medida"}"
                                }}",
                                color = AdvancedMuted,
                                fontSize = 11.sp
                            )
                            Text(
                                "Notificaciones: ${overview?.notifications?.size ?: 0} · Tema: ${overview?.selectedThemeId ?: "midnight"}",
                                color = AdvancedMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            Text(
                "ACCIONES RÁPIDAS",
                color = AdvancedAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                AdvancedActionTile(
                    modifier = Modifier.weight(1f).testTag("advanced-action-wifi"),
                    glyph = "◉",
                    title = "Wi-Fi",
                    subtitle = "Redes e Internet",
                    accent = AdvancedAccent,
                    muted = AdvancedMuted,
                    tileSurface = when (desktopTheme) {
                        "windows11" -> Color(0xFF24496B)
                        else -> Color(0xFF203A57)
                    },
                    desktopTheme = desktopTheme
                ) {
                    openAdvancedSettings(context, Settings.ACTION_WIFI_SETTINGS)
                }

                AdvancedActionTile(
                    modifier = Modifier.weight(1f).testTag("advanced-action-bluetooth"),
                    glyph = "ᛒ",
                    title = "Bluetooth",
                    subtitle = "Dispositivos",
                    accent = AdvancedAccent,
                    muted = AdvancedMuted,
                    tileSurface = when (desktopTheme) {
                        "windows11" -> Color(0xFF24496B)
                        else -> Color(0xFF203A57)
                    },
                    desktopTheme = desktopTheme
                ) {
                    openAdvancedSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                AdvancedActionTile(
                    modifier = Modifier.weight(1f).testTag("advanced-action-display"),
                    glyph = "☼",
                    title = "Pantalla",
                    subtitle = "Brillo y visualización",
                    accent = AdvancedAccent,
                    muted = AdvancedMuted,
                    tileSurface = when (desktopTheme) {
                        "windows11" -> Color(0xFF24496B)
                        else -> Color(0xFF203A57)
                    },
                    desktopTheme = desktopTheme
                ) {
                    openAdvancedSettings(context, Settings.ACTION_DISPLAY_SETTINGS)
                }

                AdvancedActionTile(
                    modifier = Modifier.weight(1f).testTag("advanced-action-sound"),
                    glyph = "♫",
                    title = "Sonido",
                    subtitle = "Volumen y audio",
                    accent = AdvancedAccent,
                    muted = AdvancedMuted,
                    tileSurface = when (desktopTheme) {
                        "windows11" -> Color(0xFF24496B)
                        else -> Color(0xFF203A57)
                    },
                    desktopTheme = desktopTheme
                ) {
                    openAdvancedSettings(context, Settings.ACTION_SOUND_SETTINGS)
                }
            }

            InfinityAdvancedThemeCard(
                registry = capabilityRegistry,
                selectedThemeId = overview?.selectedThemeId ?: "midnight",
                accent = AdvancedAccent,
                muted = AdvancedMuted,
                surface = sectionSurface
            )

            InfinityAdvancedAutomationCard(
                registry = capabilityRegistry,
                accent = AdvancedAccent,
                muted = AdvancedMuted,
                surface = sectionSurface
            )

            InfinityAdvancedSystemReportCard(
                snapshot = overview,
                accent = AdvancedAccent,
                muted = AdvancedMuted,
                surface = sectionSurface
            )

            Text(
                "NOTIFICACIONES",
                color = AdvancedAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(sectionShape),
                colors = CardDefaults.cardColors(
                    containerColor = sectionSurface
                )
            ) {
                Column(
                    modifier = Modifier.padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Centro de notificaciones",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                when {
                                    !InfinityNotificationStore.accessGranted.value ->
                                        "Acceso pendiente de autorización"
                                    InfinityNotificationStore.accessEnabled.value ->
                                        "Acceso autorizado · servicio conectado"
                                    else ->
                                        "Acceso autorizado · esperando conexión"
                                },
                                color = if (InfinityNotificationStore.accessGranted.value)
                                    AdvancedAccent else AdvancedMuted,
                                fontSize = 10.sp
                            )
                        }
                    }

                    TextButton(
                        onClick = {
                            openAdvancedSettings(
                                context,
                                Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                            )
                        },
                        modifier = Modifier.testTag("advanced-notification-permission-settings")
                    ) {
                        Text(
                            "ABRIR AJUSTES DE NOTIFICACIONES",
                            color = AdvancedAccent,
                            fontSize = 10.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "OCULTAR CONTENIDO PRIVADO",
                                color = AdvancedMuted,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Evita guardar títulos y mensajes en el feed mientras esté activado",
                                color = AdvancedMuted,
                                fontSize = 9.sp
                            )
                        }

                        Switch(
                            modifier = Modifier.testTag("advanced-privacy-hide-content"),
                            checked = hideNotificationContent,
                            onCheckedChange = { enabled ->
                                hideNotificationContent = enabled
                                privacyPrefs.edit()
                                    .putBoolean("hide_notification_content", enabled)
                                    .apply()
                                InfinityNotificationStore.setHideContent(enabled)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "NOTIFICACIONES RECIBIDAS",
                            color = AdvancedAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )

                        TextButton(
                            onClick = {
                                InfinityNotificationStore.clearAll()
                            },
                            modifier = Modifier.testTag("infinity-notifications-clear"),
                            enabled = InfinityNotificationStore.notifications.isNotEmpty()
                        ) {
                            Text("LIMPIAR", color = AdvancedAccent, fontSize = 9.sp)
                        }
                    }

                    if (InfinityNotificationStore.notifications.isEmpty()) {
                        Text(
                            "Todavía no hay notificaciones disponibles.",
                            color = AdvancedMuted,
                            fontSize = 11.sp
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            items(
                                InfinityNotificationStore.notifications,
                                key = { it.key }
                            ) { notification ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(notificationShape),
                                    colors = CardDefaults.cardColors(
                                        containerColor = notificationSurface
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier.padding(11.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                if (hideNotificationContent) "Aplicación" else notification.appName,
                                                color = AdvancedAccent,
                                                fontSize = 10.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                SimpleDateFormat(
                                                    "HH:mm",
                                                    Locale.getDefault()
                                                ).format(Date(notification.timestamp)),
                                                color = AdvancedMuted,
                                                fontSize = 9.sp
                                            )
                                        }

                                        if (hideNotificationContent) {
                                            Text(
                                                "Contenido oculto por privacidad",
                                                color = AdvancedMuted,
                                                fontSize = 11.sp
                                            )
                                        } else {
                                            Text(
                                                notification.title.ifBlank { "Notificación" },
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                            Text(
                                                notification.message,
                                                color = AdvancedMuted,
                                                fontSize = 11.sp
                                            )
                                        }

                                        Row {
                                            TextButton(
                                                onClick = {
                                                    InfinityNotificationStore.open(notification)
                                                }
                                            ) {
                                                Text("ABRIR", color = AdvancedAccent)
                                            }

                                            TextButton(
                                                onClick = {
                                                    InfinityNotificationStore.dismiss(
                                                        notification.key
                                                    )
                                                },
                                                modifier = Modifier.testTag(
                                                    "infinity-notification-dismiss-${notification.key}"
                                                ),
                                                enabled = notification.clearable
                                            ) {
                                                Text("DESCARTAR", color = AdvancedMuted)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "INFINITY ADVANCED · MÓDULO 1",
                color = AdvancedMuted,
                fontSize = 9.sp
            )
        }
    }
}

@Composable
private fun AdvancedActionTile(
    modifier: Modifier = Modifier,
    glyph: String,
    title: String,
    subtitle: String,
    accent: Color,
    muted: Color,
    tileSurface: Color,
    desktopTheme: String,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(if (desktopTheme == "windows11") 12.dp else 17.dp),
        colors = CardDefaults.cardColors(
            containerColor = tileSurface
        )
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                glyph,
                color = accent,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            Text(
                subtitle,
                color = muted,
                fontSize = 9.sp
            )
        }
    }
}

private fun openAdvancedSettings(
    context: Context,
    action: String,
    extra: Pair<String, String>? = null
) {
    try {
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        extra?.let {
            intent.putExtra(it.first, it.second)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (fallbackException: Exception) {
            val report = infinityGuardReport("Apertura de ajustes", fallbackException)
            android.widget.Toast.makeText(
                context,
                report.userMessage,
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }
}
