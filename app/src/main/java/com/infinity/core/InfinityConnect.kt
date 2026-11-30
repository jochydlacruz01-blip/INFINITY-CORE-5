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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch

private data class InfinityConnectionProfile(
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

private fun loadInfinityProfiles(
    context: Context
): List<InfinityConnectionProfile> {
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

        // Invalid and duplicate legacy rows do not consume the 100-profile allowance.
        for (index in 0 until json.length()) {
            if (validProfiles.size >= INFINITY_CONNECT_MAX_PROFILES) break

            val profile = try {
                val item = json.optJSONObject(index) ?: continue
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
            seenEndpoints.add(profile.host to profile.port)
        }

        validProfiles
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveInfinityProfiles(
    context: Context,
    profiles: List<InfinityConnectionProfile>
): Boolean {
    val json = JSONArray()

    profiles.take(INFINITY_CONNECT_MAX_PROFILES).forEach { profile ->
        json.put(
            JSONObject().apply {
                put("name", profile.name)
                put("host", profile.host)
                put("port", profile.port)
                put("username", profile.username)
            }
        )
    }

    return try {
        context.getSharedPreferences(
            INFINITY_CONNECT_PREFS,
            Context.MODE_PRIVATE
        ).edit()
            .putString(INFINITY_CONNECT_KEY, json.toString())
            .commit()
    } catch (_: Exception) {
        false
    }
}

@Composable
fun InfinityConnectPanel() {
    val context = LocalContext.current

    val profiles = remember(context) {
        mutableStateListOf<InfinityConnectionProfile>().apply {
            addAll(loadInfinityProfiles(context))
        }
    }

    val probeResults = remember { mutableStateMapOf<String, InfinityProbeStatus>() }
    val probeScope = rememberCoroutineScope()
    val deviceNetwork = remember(context) {
        mutableStateOf(inspectInfinityConnectDeviceNetwork(context))
    }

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
    val editingIndex = remember { mutableStateOf(-1) }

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
            onClick = {
                if (profiles.size >= INFINITY_CONNECT_MAX_PROFILES) {
                    notifyUser("Límite alcanzado: máximo 100 computadoras")
                    return@Button
                }
                editingIndex.value = -1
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

        if (profiles.isEmpty()) {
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
                                            editingIndex.value = profiles.indexOf(profile)
                                            editingName.value = profile.name
                                            editingHost.value = profile.host
                                            editingPort.value = profile.port
                                            editingUsername.value = profile.username
                                            editingPassword.value = credentialVault.retrieve(profile.address) ?: ""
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
                                        val updatedProfiles = profiles.filterNot { it.address == profile.address }
                                        if (!saveInfinityProfiles(context, updatedProfiles)) {
                                            notifyUser("No se pudo guardar la eliminación del perfil.")
                                        } else {
                                            profiles.clear()
                                            profiles.addAll(updatedProfiles)
                                            val credentialRemoved = credentialVault.delete(profile.address)
                                            notifyUser(
                                                if (credentialRemoved) "Perfil eliminado"
                                                else "Perfil eliminado; no se pudo confirmar el borrado de su credencial."
                                            )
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
                                        editingIndex.value = profiles.indexOf(profile)
                                        editingName.value = profile.name
                                        editingHost.value = profile.host
                                        editingPort.value = profile.port
                                        editingUsername.value = profile.username
                                        editingPassword.value = credentialVault.retrieve(profile.address) ?: ""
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
                                        val updatedProfiles = profiles.filterNot { it.address == profile.address }
                                        if (!saveInfinityProfiles(context, updatedProfiles)) {
                                            notifyUser("No se pudo guardar la eliminación del perfil.")
                                        } else {
                                            profiles.clear()
                                            profiles.addAll(updatedProfiles)
                                            val credentialRemoved = credentialVault.delete(profile.address)
                                            notifyUser(
                                                if (credentialRemoved) "Perfil eliminado"
                                                else "Perfil eliminado; no se pudo confirmar el borrado de su credencial."
                                            )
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
                            probeResults[endpoint] = InfinityProbeStatus.CHECKING
                            probeScope.launch {
                                val vpnRoute = infinityActiveVpnRoute(context)
                                probeResults[endpoint] = probeInfinityTcpEndpoint(
                                    profile.host,
                                    profile.port,
                                    vpnRoute = vpnRoute
                                )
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
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "DIAGNÓSTICO DE LA TABLET",
            style = MaterialTheme.typography.titleMedium
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(deviceNetwork.value.summary)
                Text(
                    text = if (deviceNetwork.value.vpnActive) {
                        "VPN del sistema detectada. La ruta hacia cada PC se comprueba por separado."
                    } else {
                        "No se detectó una VPN activa. Los destinos públicos permanecen bloqueados."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        deviceNetwork.value = inspectInfinityConnectDeviceNetwork(context)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Actualizar diagnóstico de red")
                }
            }
        }

        Text(
            text = "SEGURIDAD",
            style = MaterialTheme.typography.titleMedium
        )

        Text(
            text = "Las contraseñas opcionales se guardan cifradas con AES-GCM y una clave de Android Keystore. " +
                "Evita exponer el puerto 3389 directamente a Internet; utiliza VPN para conexiones externas."
        )

        Text(
            text = "La conexión RDP real se integrará en una siguiente " +
                "etapa mediante un cliente remoto compatible."
        )
    }

    if (showEditor.value) {
        AlertDialog(
            onDismissRequest = {
                editingPassword.value = ""
                showEditor.value = false
            },
            title = {
                Text(if (editingIndex.value >= 0) "Editar computadora" else "Agregar computadora")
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
                            excludedIndex = editingIndex.value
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
                            val profile = InfinityConnectionProfile(
                                name = editingName.value.trim(),
                                host = host,
                                port = portNumber.toString(),
                                username = editingUsername.value.trim()
                            )

                            // Persist profile and encrypted secret safely before removing an old secret.
                            val previousProfile = profiles.getOrNull(editingIndex.value)
                            val previousProfiles = profiles.toList()
                            val updatedProfiles = previousProfiles.toMutableList().apply {
                                if (editingIndex.value in indices) this[editingIndex.value] = profile
                                else add(profile)
                            }
                            if (!saveInfinityProfiles(context, updatedProfiles)) {
                                notifyUser("No se pudo guardar el perfil. No se modificaron las credenciales.")
                                return@TextButton
                            }
                            if (!credentialVault.save(profile.address, editingPassword.value)) {
                                saveInfinityProfiles(context, previousProfiles)
                                notifyUser("No se pudo proteger la contraseña. El perfil anterior se conservó.")
                                return@TextButton
                            }
                            profiles.clear()
                            profiles.addAll(updatedProfiles)
                            val oldCredentialRemoved = previousProfile == null ||
                                previousProfile.address == profile.address ||
                                credentialVault.delete(previousProfile.address)

                            editingPassword.value = ""
                            showEditor.value = false
                            editingIndex.value = -1
                            notifyUser(
                                if (oldCredentialRemoved) "Computadora guardada"
                                else "Perfil guardado, pero no se pudo confirmar el borrado de la credencial anterior."
                            )
                        }
                    }
                ) {
                    Text(if (editingIndex.value >= 0) "Guardar cambios" else "Guardar")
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
