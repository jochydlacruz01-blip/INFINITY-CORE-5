package com.infinity.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch
import java.util.UUID

private data class InfinityConnectionProfile(
    val profileId: String,
    val name: String,
    val host: String,
    val port: String,
    val username: String
) {
    val address: String
        get() = formatInfinityEndpointAddress(host, port)
}

private const val INFINITY_CONNECT_PREFS = "infinity_connect_profiles"
private const val INFINITY_CONNECT_KEY = "saved_profiles"
private const val INFINITY_CONNECT_MAX_PROFILES = 100

private data class InfinityProfilesLoadResult(
    val profiles: List<InfinityConnectionProfile>,
    val sourceReadable: Boolean
)

private fun loadInfinityProfiles(
    context: Context
): InfinityProfilesLoadResult {
    return try {
        val prefs = context.getSharedPreferences(
            INFINITY_CONNECT_PREFS,
            Context.MODE_PRIVATE
        )

        val json = JSONArray(
            prefs.getString(INFINITY_CONNECT_KEY, "[]")
        )

        val validProfiles = mutableListOf<InfinityConnectionProfile>()
        val seenEndpoints = mutableListOf<Pair<String, String>>()
        val seenProfileIds = mutableSetOf<String>()

        // Invalid and duplicate legacy rows do not consume the 100-profile allowance.
        for (index in 0 until json.length()) {
            if (validProfiles.size >= INFINITY_CONNECT_MAX_PROFILES) break

            val profile = try {
                val item = json.optJSONObject(index) ?: continue
                val storedProfileId = item.optString("profileId", "").trim()
                // Keep the first row for a duplicated stable ID. Re-keying a second
                // row could silently detach it from the credential authenticated by that ID.
                if (isValidInfinityProfileId(storedProfileId) && storedProfileId in seenProfileIds) {
                    continue
                }
                var profileId = if (isValidInfinityProfileId(storedProfileId)) {
                    storedProfileId
                } else {
                    UUID.randomUUID().toString()
                }
                while (profileId in seenProfileIds) {
                    profileId = UUID.randomUUID().toString()
                }
                val name = item.optString("name", "").trim()
                val host = item.optString("host", "").trim()
                val port = parseInfinityPort(item.optString("port", "3389"))
                    ?: continue
                val username = item.optString("username", "").trim()

                if (!isValidInfinityProfileRecord(name, host, port.toString(), username)) {
                    continue
                }
                if (hasDuplicateInfinityEndpoint(host, port.toString(), seenEndpoints)) {
                    continue
                }

                InfinityConnectionProfile(
                    profileId = profileId,
                    name = name,
                    host = host,
                    port = port.toString(),
                    username = username
                )
            } catch (_: Exception) {
                // Skip only the unreadable row and continue with the remaining profiles.
                null
            } ?: continue

            validProfiles.add(profile)
            seenProfileIds.add(profile.profileId)
            seenEndpoints.add(profile.host to profile.port)
        }

        InfinityProfilesLoadResult(validProfiles, sourceReadable = true)
    } catch (_: Exception) {
        // Preserve the stored value when its JSON cannot be parsed; never overwrite it with [].
        InfinityProfilesLoadResult(emptyList(), sourceReadable = false)
    }
}

private fun saveInfinityProfiles(
    context: Context,
    profiles: List<InfinityConnectionProfile>
): Boolean {
    if (profiles.size > INFINITY_CONNECT_MAX_PROFILES) return false
    val seenIds = mutableSetOf<String>()
    val seenEndpoints = mutableListOf<Pair<String, String>>()
    for (profile in profiles) {
        if (!isValidInfinityProfileId(profile.profileId) ||
            !isValidInfinityProfileRecord(profile.name, profile.host, profile.port, profile.username) ||
            !seenIds.add(profile.profileId) ||
            hasDuplicateInfinityEndpoint(profile.host, profile.port, seenEndpoints)
        ) return false
        seenEndpoints.add(profile.host to profile.port)
    }

    val json = JSONArray()

    profiles.take(INFINITY_CONNECT_MAX_PROFILES).forEach { profile ->
        json.put(
            JSONObject().apply {
                put("profileId", profile.profileId)
                put("name", profile.name)
                put("host", profile.host)
                put("port", profile.port)
                put("username", profile.username)
            }
        )
    }

    return context.getSharedPreferences(
        INFINITY_CONNECT_PREFS,
        Context.MODE_PRIVATE
    ).edit()
        .putString(INFINITY_CONNECT_KEY, json.toString())
        .commit()
}

@Composable
fun InfinityConnectPanel() {
    val context = LocalContext.current
    var remoteAuthorization by remember { mutableStateOf<InfinityConnectRemoteAuthorization?>(null) }
    var enrollmentRevision by remember { mutableIntStateOf(0) }

    val initialProfilesLoad = remember(context) { loadInfinityProfiles(context) }
    // Never allow profile mutations unless the existing store was readable and its
    // sanitized representation was durably committed.
    val profilesStoreReady = remember(context) {
        initialProfilesLoad.sourceReadable &&
            saveInfinityProfiles(context, initialProfilesLoad.profiles)
    }
    val profiles = remember(context) {
        mutableStateListOf<InfinityConnectionProfile>().apply {
            addAll(initialProfilesLoad.profiles)
        }
    }

    val probeResults = remember { mutableStateMapOf<String, InfinityProbeStatus>() }
    val preflightResults = remember { mutableStateMapOf<String, List<InfinityPreflightItem>>() }
    val probeScope = rememberCoroutineScope()

    val showEditor = remember { mutableStateOf(false) }
    val editingName = remember { mutableStateOf("") }
    val editingHost = remember { mutableStateOf("") }
    val editingPort = remember { mutableStateOf("3389") }
    val editingUsername = remember { mutableStateOf("") }
    val editingPassword = remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        onDispose { editingPassword.value = "" }
    }
    val credentialVault = remember(context) { InfinityConnectCredentialVault(context) }
    val editingIndex = remember { mutableIntStateOf(-1) }

    fun notifyUser(message: String) {
        Toast.makeText(
            context,
            message,
            Toast.LENGTH_SHORT
        ).show()
    }

    fun copyAddress(profile: InfinityConnectionProfile) {
        val clipboard = context.getSystemService(
            Context.CLIPBOARD_SERVICE
        ) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText(
                "INFINITY CONNECT",
                profile.address
            )
        )

        notifyUser("Dirección copiada: ${profile.address}")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {

        Text(
            text = "INFINITY CONNECT",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Centro de conexiones remotas",
            style = MaterialTheme.typography.titleMedium
        )

        key(enrollmentRevision) {
            InfinityConnectEnrollmentPanel(
                onRemoteAuthorizationChanged = { remoteAuthorization = it }
            )
        }

        remoteAuthorization?.let { authorization ->
            InfinityConnectRemoteDesktopPanel(
                companionHost = authorization.companionHost,
                companionPort = authorization.companionPort,
                clientKeyAlias = authorization.clientKeyAlias,
                companionServerPin = authorization.companionServerPin,
                expectedWindowsDeviceId = authorization.expectedWindowsDeviceId,
                remoteSessionId = authorization.remoteSessionId,
                remoteSessionToken = authorization.remoteSessionToken,
                remoteSessionExpiry = authorization.remoteSessionExpiry,
                remoteDesktopEnabled = InfinityConnectFeatureGates.isRemoteDesktopEnabled(),
                onSessionRevoked = {
                    remoteAuthorization = null
                    enrollmentRevision++
                }
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "REMOTE DESKTOP",
                    style = MaterialTheme.typography.titleMedium
                )

                Text(
                    text = "Administra los perfiles de tus computadoras " +
                        "y prepara sus datos para conectarte mediante RDP."
                )

                Text(
                    text = "Puerto predeterminado: 3389"
                )

                Text(
                    text = "Perfiles guardados: ${profiles.size}"
                )
            }
        }

        Button(
            enabled = profilesStoreReady,
            onClick = {
                if (profiles.size >= INFINITY_CONNECT_MAX_PROFILES) {
                    notifyUser("Límite alcanzado: máximo 100 computadoras")
                    return@Button
                }
                editingIndex.intValue = -1
                editingName.value = ""
                editingHost.value = ""
                editingPort.value = "3389"
                editingUsername.value = ""
                editingPassword.value = ""
                showEditor.value = true
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("＋ Agregar computadora")
        }

        Text(
            text = "MIS COMPUTADORAS",
            style = MaterialTheme.typography.titleMedium
        )

        if (!profilesStoreReady) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "No se pudieron verificar los datos guardados de CONNECT. " +
                            "Por seguridad, la edición y el alta de perfiles están bloqueadas " +
                            "para evitar sobrescribir información recuperable."
                    )
                }
            }
        }

        if (profiles.isEmpty() && profilesStoreReady) {
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Todavía no hay computadoras guardadas.")

                    Text(
                        "Agrega tu primer perfil para comenzar."
                    )
                }
            }
        }

        profiles.forEach { profile ->
            Card(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleLarge
                    )

                    Text("Dirección: ${profile.address}")
                    Text("Usuario: ${profile.username}")

                    Text(
                        text = "Perfil guardado · Conexión no verificada",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val narrowLayout = maxWidth < 440.dp
                        if (narrowLayout) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            editingIndex.intValue = profiles.indexOf(profile)
                                            editingName.value = profile.name
                                            editingHost.value = profile.host
                                            editingPort.value = profile.port
                                            editingUsername.value = profile.username
                                            editingPassword.value = credentialVault.retrieve(profile.profileId, profile.address) ?: ""
                                            showEditor.value = true
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Editar") }
                                    OutlinedButton(
                                        onClick = { copyAddress(profile) },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Copiar dirección") }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val updatedProfiles = profiles.filterNot { it.profileId == profile.profileId }
                                        if (saveInfinityProfiles(context, updatedProfiles)) {
                                            if (credentialVault.delete(profile.profileId, profile.address)) {
                                                profiles.remove(profile)
                                                notifyUser("Perfil eliminado")
                                            } else {
                                                val rollbackSucceeded = saveInfinityProfiles(context, profiles.toList())
                                                notifyUser(
                                                    if (rollbackSucceeded) {
                                                        "No se pudo confirmar la eliminación de la credencial; el perfil se conservó."
                                                    } else {
                                                        "Falló la eliminación segura y la restauración del perfil. Revisa los datos antes de continuar."
                                                    }
                                                )
                                            }
                                        } else {
                                            notifyUser("No se pudo guardar el cambio; el perfil se conservó.")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Eliminar computadora") }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        editingIndex.intValue = profiles.indexOf(profile)
                                        editingName.value = profile.name
                                        editingHost.value = profile.host
                                        editingPort.value = profile.port
                                        editingUsername.value = profile.username
                                        editingPassword.value = credentialVault.retrieve(profile.profileId, profile.address) ?: ""
                                        showEditor.value = true
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Editar") }
                                OutlinedButton(
                                    onClick = { copyAddress(profile) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Copiar") }
                                OutlinedButton(
                                    onClick = {
                                        val updatedProfiles = profiles.filterNot { it.profileId == profile.profileId }
                                        if (saveInfinityProfiles(context, updatedProfiles)) {
                                            if (credentialVault.delete(profile.profileId, profile.address)) {
                                                profiles.remove(profile)
                                                notifyUser("Perfil eliminado")
                                            } else {
                                                val rollbackSucceeded = saveInfinityProfiles(context, profiles.toList())
                                                notifyUser(
                                                    if (rollbackSucceeded) {
                                                        "No se pudo confirmar la eliminación de la credencial; el perfil se conservó."
                                                    } else {
                                                        "Falló la eliminación segura y la restauración del perfil. Revisa los datos antes de continuar."
                                                    }
                                                )
                                            }
                                        } else {
                                            notifyUser("No se pudo guardar el cambio; el perfil se conservó.")
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Eliminar") }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val endpoint = profile.address
                            val preflight = runInfinityConnectPreflight(
                                profile.host,
                                profile.port,
                                profile.username
                            )
                            preflightResults[endpoint] = preflight
                            if (!isInfinityPreflightReady(preflight)) {
                                probeResults[endpoint] = InfinityProbeStatus.INVALID_ENDPOINT
                            } else {
                                probeResults[endpoint] = InfinityProbeStatus.CHECKING
                                probeScope.launch {
                                    probeResults[endpoint] = probeInfinityTcpEndpoint(
                                        profile.host,
                                        profile.port
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Comprobar puerto TCP")
                    }

                    probeResults[profile.address]?.let { status ->
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (status == InfinityProbeStatus.CONNECTED) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.secondary
                            }
                        )
                    }

                    preflightResults[profile.address]?.forEach { item ->
                        Text(
                            text = item.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = when (item.severity) {
                                InfinityPreflightSeverity.BLOCKED -> MaterialTheme.colorScheme.error
                                InfinityPreflightSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
                                InfinityPreflightSeverity.INFO -> MaterialTheme.colorScheme.secondary
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "SEGURIDAD",
            style = MaterialTheme.typography.titleMedium
        )

        Text(
            text = "Las contraseñas opcionales se guardan cifradas con AES-GCM y una clave de Android Keystore. " +
                "Evita exponer el puerto 3389 directamente a Internet; utiliza VPN para conexiones externas."
        )

        Text(
            text = "La comprobación TCP solo valida la accesibilidad del puerto; no inicia una sesión RDP. " +
                "El escritorio remoto seguro requiere el emparejamiento mTLS superior y permanece bloqueado hasta completar la validación física."
        )
    }

    if (showEditor.value) {
        AlertDialog(
            onDismissRequest = {
                editingPassword.value = ""
                showEditor.value = false
            },
            title = {
                Text(if (editingIndex.intValue >= 0) "Editar computadora" else "Agregar computadora")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = editingName.value,
                        onValueChange = {
                            editingName.value = it.take(80)
                        },
                        label = {
                            Text("Nombre de la PC")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = editingHost.value,
                        onValueChange = {
                            editingHost.value = it
                        },
                        label = {
                            Text("IP o nombre del equipo")
                        },
                        placeholder = {
                            Text("192.168.1.100")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = editingPort.value,
                        onValueChange = {
                            editingPort.value = it.filter { char ->
                                char.isDigit()
                            }.take(5)
                        },
                        label = {
                            Text("Puerto RDP")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = editingUsername.value,
                        onValueChange = {
                            editingUsername.value = it.take(128)
                        },
                        label = {
                            Text("Usuario de Windows")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    
                    OutlinedTextField(
                        value = editingPassword.value,
                        onValueChange = { editingPassword.value = it.take(256) },
                        label = { Text("Contraseña (opcional)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val portNumber = parseInfinityPort(editingPort.value)
                        val host = editingHost.value.trim()
                        val duplicate = hasDuplicateInfinityEndpoint(
                            host = host,
                            port = editingPort.value,
                            savedEndpoints = profiles.map { it.host to it.port },
                            excludedIndex = editingIndex.intValue
                        )

                        if (
                            !isValidInfinityProfileName(editingName.value) ||
                            !isValidInfinityHost(host) ||
                            !isValidInfinityUsername(editingUsername.value) ||
                            portNumber == null
                        ) {
                            notifyUser("Revisa los campos: nombre (1-80), equipo, usuario (1-128) y puerto")
                        } else if (duplicate) {
                            notifyUser("Ya existe un perfil con ese equipo y puerto")
                        } else {
                            val previousProfile = profiles.getOrNull(editingIndex.intValue)
                            if (previousProfile != null &&
                                previousProfile.address != formatInfinityEndpointAddress(host, portNumber.toString()) &&
                                !credentialVault.deleteLegacyEndpoint(previousProfile.address)
                            ) {
                                notifyUser("No se pudo limpiar de forma segura la credencial heredada del equipo anterior. No se aplicaron los cambios.")
                                return@TextButton
                            }
                            val profile = InfinityConnectionProfile(
                                profileId = previousProfile?.profileId ?: UUID.randomUUID().toString(),
                                name = editingName.value.trim(),
                                host = host,
                                port = portNumber.toString(),
                                username = editingUsername.value.trim()
                            )

                            val updatedProfiles = profiles.toMutableList()
                            if (editingIndex.intValue in updatedProfiles.indices) {
                                updatedProfiles[editingIndex.intValue] = profile
                            } else {
                                updatedProfiles.add(profile)
                            }

                            // Persist profile metadata first. If vault storage fails, restore the
                            // previous profile list while the previous encrypted credential remains intact.
                            if (!saveInfinityProfiles(context, updatedProfiles)) {
                                notifyUser("No se pudo guardar el perfil; los datos anteriores se conservaron.")
                                return@TextButton
                            }

                            val credentialSaved = credentialVault.save(
                                profile.profileId,
                                profile.address,
                                editingPassword.value
                            )
                            if (!credentialSaved) {
                                val rollbackSucceeded = saveInfinityProfiles(context, profiles.toList())
                                notifyUser(
                                    if (rollbackSucceeded) {
                                        "No se pudo proteger la contraseña; se restauró el perfil anterior."
                                    } else {
                                        "Falló el guardado seguro y también la restauración. No continúes editando hasta revisar los datos."
                                    }
                                )
                                return@TextButton
                            }

                            profiles.clear()
                            profiles.addAll(updatedProfiles)

                            editingPassword.value = ""
                            showEditor.value = false
                            editingIndex.intValue = -1
                            notifyUser("Computadora guardada correctamente")
                        }
                    }
                ) {
                    Text(if (editingIndex.intValue >= 0) "Guardar cambios" else "Guardar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        editingPassword.value = ""
                        showEditor.value = false
                    }
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}
