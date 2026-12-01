package com.infinity.core

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun InfinityConnectRemoteDesktopPanel(
    companionHost: String,
    companionPort: Int,
    clientKeyAlias: String,
    companionServerPin: String,
    expectedWindowsDeviceId: String,
    remoteSessionId: String,
    remoteSessionToken: String,
    remoteSessionExpiry: String,
    remoteDesktopEnabled: Boolean,
    onSessionRevoked: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialVault = remember(context) { InfinityConnectCredentialVault(context) }
    val rdpCredentialProfileId = "rdp-$expectedWindowsDeviceId".take(128)
    val rdpCredentialEndpoint = "rdp:$expectedWindowsDeviceId:${companionHost.trim()}:$companionPort".take(512)
    val savedRdpCredentials = remember(context, rdpCredentialProfileId, rdpCredentialEndpoint) {
        credentialVault.retrieve(rdpCredentialProfileId, rdpCredentialEndpoint)
            ?.let(InfinityConnectSavedRdpCredentialCodec::decode)
    }
    val focusRequester = remember { FocusRequester() }
    val lifecycle = remember { InfinityConnectSessionLifecycle() }
    var rdpServerPin by remember(savedRdpCredentials) { mutableStateOf(savedRdpCredentials?.serverPin.orEmpty()) }
    var rdpUsername by remember(savedRdpCredentials) { mutableStateOf(savedRdpCredentials?.username.orEmpty()) }
    var rdpDomain by remember(savedRdpCredentials) { mutableStateOf(savedRdpCredentials?.domain.orEmpty()) }
    var rdpPassword by remember(savedRdpCredentials) { mutableStateOf(savedRdpCredentials?.password.orEmpty()) }
    var rememberRdpCredentials by remember(savedRdpCredentials) { mutableStateOf(savedRdpCredentials != null) }
    var autoConnectAttemptedSession by remember { mutableStateOf("") }
    var textToSend by remember { mutableStateOf("") }
    var client by remember { mutableStateOf<InfinityFreeRdpClient?>(null) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("La sesión remota requiere autorización explícita y pin SHA-256 del certificado RDP.") }
    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var resolution by remember { mutableStateOf("") }
    val sessionConfig = remember(
        companionHost, companionPort, clientKeyAlias, companionServerPin,
        expectedWindowsDeviceId, remoteSessionId, remoteSessionToken
    ) {
        InfinityConnectSessionConfig(
            baseUrl = buildCompanionSessionBaseUrl(companionHost, companionPort),
            clientKeyAlias = clientKeyAlias,
            serverPin = companionServerPin,
            expectedDeviceId = expectedWindowsDeviceId,
            sessionId = remoteSessionId,
            sessionToken = remoteSessionToken
        )
    }

    fun requestRevocation() {
        runCatching {
            InfinityConnectSessionSupervisorRuntime.requestAuthenticatedRevocation(
                context.applicationContext, sessionConfig
            )
        }
    }

    val listener = remember(sessionConfig) {
        object : InfinityFreeRdpClient.Listener {
            override fun onConnected() {
                if (client == null) return
                lifecycle.transition(InfinityConnectSessionState.CONNECTED)
                connected = true
                try {
                    InfinityConnectSessionSupervisorRuntime.start(
                        context.applicationContext,
                        sessionConfig
                    )
                    status = "Escritorio Windows conectado mediante NLA y certificado fijado."
                } catch (_: RuntimeException) {
                    // Do not let Android foreground-service startup failures escape a
                    // FreeRDP callback. Fail closed and ask Windows to revoke the grant.
                    connected = false
                    lifecycle.transition(
                        InfinityConnectSessionState.FAILED,
                        "No se pudo iniciar la supervisión segura de la sesión."
                    )
                    status = "No se pudo iniciar la supervisión segura. Cerrando la sesión remota."
                    requestRevocation()
                    onSessionRevoked()
                    val failedClient = client
                    client = null
                    frame = null
                    if (failedClient != null) {
                        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                            runCatching { failedClient.closeSession() }
                        }
                    }
                }
            }

            override fun onAuthenticating() {
                if (client == null) return
                lifecycle.transition(InfinityConnectSessionState.AUTHENTICATING)
                status = "Autenticando la sesión RDP con Network Level Authentication..."
            }

            override fun onDisconnected() {
                connected = false
                requestRevocation()
                onSessionRevoked()
                val disconnectedClient = client
                if (disconnectedClient != null) {
                    client = null
                    frame = null
                    lifecycle.transition(InfinityConnectSessionState.DISCONNECTING)
                    lifecycle.transition(InfinityConnectSessionState.IDLE)
                    status = "RDP desconectado · esperando confirmación de revocación de Windows."
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        runCatching { disconnectedClient.closeSession() }
                    }
                }
            }

            override fun onReconnecting() {
                if (client == null) return
                lifecycle.transition(InfinityConnectSessionState.RECONNECTING)
                connected = false
                status = "Windows está intentando restablecer la sesión RDP."
            }

            override fun onError(message: String) {
                val failedClient = client
                if (failedClient == null) return
                val safeMessage = infinityConnectSafeFailure("Escritorio remoto", IllegalStateException("RDP failure"))
                lifecycle.transition(InfinityConnectSessionState.FAILED, safeMessage)
                requestRevocation()
                onSessionRevoked()
                client = null
                connected = false
                frame = null
                status = safeMessage
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runCatching { failedClient.closeSession() }
                }
            }

            override fun onFrame(frameBitmap: Bitmap) {
                if (client == null) {
                    frameBitmap.recycle()
                    return
                }
                frame = frameBitmap
            }

            override fun onResolutionChanged(width: Int, height: Int) {
                if (client == null) return
                resolution = "${width} × ${height}"
            }

            override fun onRdpCertificateRejected(host: String, observedFingerprint: String) {
                val rejectedClient = client
                if (rejectedClient == null) return
                connected = false
                frame = null
                client = null
                val message = "El certificado RDP no coincide con la identidad aprobada. Verifica el PIN SHA-256."
                lifecycle.transition(InfinityConnectSessionState.FAILED, message)
                requestRevocation()
                onSessionRevoked()
                status = message
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runCatching { rejectedClient.closeSession() }
                }
            }
        }
    }

    fun disconnect() {
        val current = client ?: return
        lifecycle.transition(InfinityConnectSessionState.DISCONNECTING)
        requestRevocation()
        onSessionRevoked()
        client = null
        connected = false
        frame = null
        scope.launch {
            busy = true
            runCatching { current.closeSession() }
            lifecycle.transition(InfinityConnectSessionState.IDLE)
            busy = false
            status = "RDP cerrado localmente · esperando confirmación de revocación de Windows."
        }
    }

    DisposableEffect(client, sessionConfig) {
        val activeClient = client
        onDispose {
            activeClient?.let { current ->
                // The composition scope is cancelled on disposal; cleanup must outlive it.
                requestRevocation()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runCatching { current.closeSession() }
                }
            }
        }
    }

    // Each delivered frame is an immutable snapshot owned by this composition.
    // Dispose the previous snapshot only after Compose has switched to the new one.
    DisposableEffect(frame) {
        val displayedFrame = frame
        onDispose {
            if (displayedFrame != null && !displayedFrame.isRecycled) displayedFrame.recycle()
        }
    }

    // The authenticated-session supervisor starts only after FreeRDP reports a
    // successfully connected, authorized desktop. Never start heartbeat work merely
    // because this panel was composed or a session identifier became available.

    fun startConnection() {
        if (client != null || busy) return
        val pin = rdpServerPin
        if (rememberRdpCredentials) {
            val payload = runCatching {
                InfinityConnectSavedRdpCredentialCodec.encode(
                    InfinityConnectSavedRdpCredentials(pin, rdpUsername.trim(), rdpDomain.trim(), rdpPassword)
                )
            }.getOrElse {
                status = "Revisa los datos antes de guardar las credenciales."
                return
            }
            if (!credentialVault.save(rdpCredentialProfileId, rdpCredentialEndpoint, payload)) {
                status = "No se pudieron guardar las credenciales cifradas. No se inició la conexión."
                return
            }
        } else if (!credentialVault.delete(rdpCredentialProfileId, rdpCredentialEndpoint)) {
            status = "No se pudo eliminar la credencial guardada. No se inició la conexión."
            return
        }
        val credentials = InfinityFreeRdpClient.RdpCredentials(
            rdpUsername.trim(), rdpDomain.trim(), rdpPassword.toCharArray()
        )
        rdpPassword = ""
        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
        scope.launch {
            busy = true
            lifecycle.transition(InfinityConnectSessionState.PREPARING)
            var tunnel: InfinityConnectRdpTunnel.Handle? = null
            var created: InfinityFreeRdpClient? = null
            val result = runCatching {
                require(isInfinityConnectRemoteGrantActive(remoteSessionId, remoteSessionToken, remoteSessionExpiry)) {
                    "La autorización remota venció o no es válida. Verifica de nuevo la identidad y solicita un permiso nuevo."
                }
                val config = InfinityConnectRdpTunnel.Config(
                    companionHost, companionPort, clientKeyAlias, companionServerPin, expectedWindowsDeviceId,
                    remoteSessionId, remoteSessionToken, setOf("identity.read", "remote.display", "remote.input")
                )
                withContext(Dispatchers.IO) { tunnel = InfinityConnectRdpTunnel().open(config) }
                lifecycle.transition(InfinityConnectSessionState.CONNECTING)
                val activeTunnel = tunnel ?: error("No se pudo establecer el túnel autenticado.")
                created = InfinityFreeRdpClient(context, activeTunnel, pin, credentials,
                    setOf("remote.display", "remote.input"), listener)
                client = created
                created!!.connect()
            }
            if (result.isFailure) {
                requestRevocation()
                onSessionRevoked()
                created?.let { failedClient ->
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { failedClient.closeSession() } }
                } ?: tunnel?.close()
                credentials.clear()
                client = null
                val message = "No se pudo abrir el escritorio. Verifica la autorización y la conectividad."
                lifecycle.transition(InfinityConnectSessionState.FAILED, message)
                status = message
            } else {
                status = "Negociando conexión segura con Windows..."
            }
            busy = false
        }
    }

    LaunchedEffect(remoteSessionId, remoteSessionToken, remoteDesktopEnabled, savedRdpCredentials, rememberRdpCredentials) {
        if (remoteDesktopEnabled && rememberRdpCredentials && savedRdpCredentials != null && remoteSessionId.isNotBlank() &&
            remoteSessionToken.isNotBlank() && autoConnectAttemptedSession != remoteSessionId
        ) {
            autoConnectAttemptedSession = remoteSessionId
            startConnection()
        }
    }
    // Keep hardware-keyboard focus stable; do not request focus on every RDP frame.
    LaunchedEffect(connected, frame != null) {
        if (connected && frame != null) runCatching { focusRequester.requestFocus() }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("ESCRITORIO WINDOWS · INFINITY CONNECT", style = MaterialTheme.typography.titleSmall)
            Text("Canal RDP sobre túnel mTLS · NLA · certificado SHA-256 fijado · portapapeles deshabilitado.")
            if (!remoteDesktopEnabled) {
                Text(
                    "Escritorio remoto bloqueado hasta completar y aceptar la validación física de seguridad. El emparejamiento y la autorización Windows se conservan.",
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (client == null) {
                OutlinedTextField(
                    value = rdpServerPin,
                    onValueChange = {
                        rdpServerPin = it.filter { ch -> ch in "0123456789abcdefABCDEF:" }.take(80)
                        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                    },
                    label = { Text("SHA-256 del certificado RDP de Windows") },
                    supportingText = { Text("64 caracteres hexadecimales. No se acepta confiar en cualquier certificado.") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = rdpUsername,
                    onValueChange = {
                        rdpUsername = it.take(128)
                        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                    },
                    label = { Text("Usuario de Windows") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = rdpDomain,
                    onValueChange = {
                        rdpDomain = it.take(128)
                        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                    },
                    label = { Text("Dominio (opcional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = rdpPassword,
                    onValueChange = {
                        rdpPassword = it.take(256)
                        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                    },
                    label = { Text("Contraseña de Windows") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (remoteDesktopEnabled) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = rememberRdpCredentials, onCheckedChange = { checked ->
                            if (checked) rememberRdpCredentials = true
                            else if (credentialVault.delete(rdpCredentialProfileId, rdpCredentialEndpoint)) rememberRdpCredentials = false
                            else status = "No se pudo borrar la credencial cifrada."
                        })
                        Text("Recordar credenciales cifradas para conectar con un toque")
                    }
                }
                Button(
                    enabled = remoteDesktopEnabled && !busy &&
                        rdpServerPin.filter { it != ':' }.matches(Regex("[0-9A-Fa-f]{64}")) &&
                        rdpUsername.isNotBlank() && rdpPassword.isNotEmpty(),
                    onClick = { startConnection() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Conectar al escritorio Windows") }
            } else {
                Text(if (connected) "Conectado · $resolution" else status)
                OutlinedButton(
                    enabled = !busy,
                    onClick = { disconnect() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Desconectar escritorio") }

                frame?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Pantalla remota de Windows",
                        contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat())
                            .clip(RoundedCornerShape(8.dp))
                            .focusRequester(focusRequester)
                            .focusable()
                            .onPreviewKeyEvent { event ->
                                event.nativeKeyEvent?.let {
                                    val accepted = client?.processAndroidKeyEvent(it) ?: false
                                    if (accepted && it.action == android.view.KeyEvent.ACTION_DOWN) {
                                        InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                                    }
                                    accepted
                                } ?: false
                            }
                            .pointerInput(client, bitmap.width, bitmap.height) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        val x = (offset.x / size.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                                        val y = (offset.y / size.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                                        val active = client ?: return@detectTapGestures
                                        val moved = active.sendMouseMove(x, y)
                                        val pressed = active.sendMouseButton(x, y, 1, true)
                                        val released = active.sendMouseButton(x, y, 1, false)
                                        if (moved && pressed && released) {
                                            InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                                        }
                                    },
                                    onLongPress = { offset ->
                                        val x = (offset.x / size.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                                        val y = (offset.y / size.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                                        val active = client ?: return@detectTapGestures
                                        val moved = active.sendMouseMove(x, y)
                                        val pressed = active.sendMouseButton(x, y, 3, true)
                                        val released = active.sendMouseButton(x, y, 3, false)
                                        if (moved && pressed && released) {
                                            InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                                        }
                                    }
                                )
                            }
                            .pointerInput(client, bitmap.width, bitmap.height) {
                                var lastX = 0
                                var lastY = 0
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        lastX = (offset.x / size.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                                        lastY = (offset.y / size.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                                        if (client?.sendMouseButton(lastX, lastY, 1, true) == true) {
                                            InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        lastX = (change.position.x / size.width * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
                                        lastY = (change.position.y / size.height * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
                                        if (client?.sendMouseMove(lastX, lastY) == true) {
                                            InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                                        }
                                    },
                                    onDragEnd = { client?.sendMouseButton(lastX, lastY, 1, false) },
                                    onDragCancel = { client?.sendMouseButton(lastX, lastY, 1, false) }
                                )
                            }
                    )
                } ?: Text("Esperando el primer fotograma de Windows...")

                OutlinedTextField(
                    value = textToSend,
                    onValueChange = {
                        textToSend = it.take(2048)
                        if (connected) InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                    },
                    label = { Text("Texto para enviar al PC") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    enabled = connected && textToSend.isNotEmpty(),
                    onClick = {
                        val active = client ?: return@OutlinedButton
                        var offset = 0
                        var anyCharacterAccepted = false
                        while (offset < textToSend.length) {
                            val codePoint = Character.codePointAt(textToSend, offset)
                            anyCharacterAccepted = active.sendUnicodeCharacter(codePoint) || anyCharacterAccepted
                            offset += Character.charCount(codePoint)
                        }
                        if (anyCharacterAccepted) {
                            InfinityConnectSessionSupervisorRuntime.recordUserActivity()
                        }
                        textToSend = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Enviar texto al PC") }
            }

            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}


/** Builds the HTTPS base URL while preserving IPv6 literal authority syntax. */
private fun buildCompanionSessionBaseUrl(hostValue: String, port: Int): String {
    val host = hostValue.trim().removePrefix("[").removeSuffix("]")
    require(host.isNotBlank() && host.none { it.isWhitespace() || it == '/' || it == '@' }) {
        "La dirección del Companion no es válida."
    }
    require(port in 1..65535) { "El puerto del Companion no es válido." }
    val authorityHost = if (host.contains(':')) "[$host]" else host
    return "https://$authorityHost:$port"
}
