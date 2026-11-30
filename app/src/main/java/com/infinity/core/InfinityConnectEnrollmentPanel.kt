package com.infinity.core

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CONNECT_ENROLLMENT_PREFS = "infinity_connect_enrollment"
private const val CONNECT_CLIENT_KEY_ALIAS = "infinity-connect-client-v1"

/** User-mediated CSR export, certificate-chain installation and real mTLS identity verification. */
@Composable
internal fun InfinityConnectEnrollmentPanel(
    onRemoteAuthorizationChanged: (InfinityConnectRemoteAuthorization?) -> Unit = {}
) {
    val context = LocalContext.current
    val credentialVault = remember(context) { InfinityConnectCredentialVault(context) }
    val prefs = remember(context) {
        context.getSharedPreferences(CONNECT_ENROLLMENT_PREFS, Context.MODE_PRIVATE)
    }
    val savedClientId = remember {
        prefs.getString("client_device_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("client_device_id", it).apply()
        }
    }
    var clientDeviceId by remember { mutableStateOf(savedClientId) }
    var companionHost by remember { mutableStateOf(prefs.getString("host", "") ?: "") }
    var companionPort by remember { mutableStateOf(prefs.getString("port", "7443") ?: "7443") }
    var caPin by remember { mutableStateOf(prefs.getString("ca_pin", "") ?: "") }
    var serverPin by remember { mutableStateOf(prefs.getString("server_pin", "") ?: "") }
    var expectedServerId by remember { mutableStateOf(prefs.getString("server_id", "") ?: "") }
    var scannedPairingQr by remember { mutableStateOf<InfinityConnectPairingQrV1.Envelope?>(null) }
    var pendingPairingRequest by remember { mutableStateOf<ByteArray?>(null) }
    var status by remember { mutableStateOf("Enrolamiento pendiente. Todavía no hay una identidad Windows verificada.") }
    var busy by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var confirmDeviceRevocation by remember { mutableStateOf(false) }
    var deviceStatus by remember { mutableStateOf<String?>(null) }
    var confirmSessionConsent by remember { mutableStateOf(false) }
    var identityVerified by remember { mutableStateOf(false) }
    var sessionActive by remember { mutableStateOf(false) }
    var activeSessionId by remember { mutableStateOf("") }
    var sessionExpiry by remember { mutableStateOf("") }
    var allowedCapabilities by remember { mutableStateOf(setOf("identity.read")) }
    var confirmRemoteConsent by remember { mutableStateOf(false) }
    var confirmFileConsent by remember { mutableStateOf(false) }
    var remoteSessionActive by remember { mutableStateOf(false) }
    var remoteSessionId by remember { mutableStateOf(prefs.getString("remote_session_id", "") ?: "") }
    var remoteSessionToken by remember { mutableStateOf("") }
    var remoteSessionExpiry by remember { mutableStateOf(prefs.getString("remote_session_expiry", "") ?: "") }
    var remoteRevocationPending by remember {
        mutableStateOf(prefs.getString("remote_revocation_pending_session_id", null) != null)
    }
    var fileSessionActive by remember { mutableStateOf(false) }
    var fileSessionId by remember { mutableStateOf("") }
    var fileSessionExpiry by remember { mutableStateOf("") }
    var fileSessionToken by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun invalidateRemoteIdentityBinding() {
        identityVerified = false
        remoteSessionActive = false
        remoteSessionToken = ""
        allowedCapabilities = setOf("identity.read")
        onRemoteAuthorizationChanged(null)
    }

    val createPairingRequestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.infinity.pairing-request")
    ) { uri: Uri? ->
        val request = pendingPairingRequest
        pendingPairingRequest = null
        if (uri == null || request == null) {
            request?.fill(0)
            status = "Exportación de la solicitud .infpair cancelada."
        } else {
            scope.launch {
                val saved = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(request) }
                            ?: error("No se pudo abrir el destino de la solicitud.")
                    }
                }
                status = if (saved.isSuccess) {
                    "Solicitud firmada .infpair exportada. Llévala al PC para su revisión y aprobación local."
                } else {
                    infinityConnectSafeFailure("Exportar solicitud", saved.exceptionOrNull())
                }
                request.fill(0)
            }
        }
    }

    val installChainLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            status = "Importación del certificado cancelada."
        } else {
            scope.launch {
                busy = true
                status = "Validando certificado, clave y autoridad..."
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(2048)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(output.size() + count <= 64 * 1024) {
                                    "La cadena de certificados supera 64 KiB."
                                }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: error("No se pudo abrir la cadena de certificados.")
                        try {
                            InfinityConnectClientCertificateInstaller().install(
                                CONNECT_CLIENT_KEY_ALIAS,
                                bytes,
                                caPin
                            )
                        } finally {
                            bytes.fill(0)
                        }
                    }
                }
                busy = false
                if (result.isSuccess) {
                    prefs.edit().putString("ca_pin", caPin).apply()
                    status = "Certificado cliente instalado y vinculado a la clave protegida de Android Keystore."
                } else {
                    status = infinityConnectSafeFailure("Instalar certificado", result.exceptionOrNull())
                }
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("EMPAREJAMIENTO SEGURO ANDROID–WINDOWS", style = MaterialTheme.typography.titleMedium)
            Text(
                "Este proceso crea una clave no exportable, genera un CSR firmado, instala el certificado emitido por el PC y verifica la identidad del Companion mediante TLS 1.3 con mTLS."
            )

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    status = "Escanea el QR firmado que muestra INFINITY Windows Companion. El código caduca en cinco minutos."
                    GmsBarcodeScanning.getClient(context).startScan()
                        .addOnSuccessListener { barcode ->
                            val payload = barcode.rawValue
                            val envelope = payload?.let(InfinityConnectPairingQrV1::parseQrPayload)
                            if (envelope == null) {
                                scannedPairingQr = null
                                status = "El QR no es un desafío INFINITY CONNECT v1/v2 válido o está vencido."
                            } else {
                                invalidateRemoteIdentityBinding()
                                scannedPairingQr = envelope
                                expectedServerId = envelope.challenge.companionDeviceId.toString()
                                caPin = envelope.challenge.caSha256.joinToString("") { "%02X".format(it) }
                                val locator = envelope.connectionDescriptor
                                if (locator != null) {
                                    companionHost = locator.host
                                    companionPort = locator.port.toString()
                                    serverPin = locator.serverCertificateSha256.joinToString("") { "%02X".format(it) }
                                    status = "QR V2 verificado: MagicDNS, puerto y pin TLS están firmados por la CA local. Compara la huella CA con Windows antes de continuar."
                                } else {
                                    status = "QR V1 leído. Comprueba la huella SHA-256 de la CA contra la que aparece en Windows."
                                }
                            }
                        }
                        .addOnFailureListener { error ->
                            status = infinityConnectSafeFailure("Escanear QR", error)
                        }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("1 · Escanear QR firmado de Windows") }
            scannedPairingQr?.let { envelope ->
                Text(
                    "PC verificado por el desafío: ${envelope.challenge.companionDeviceId}\n" +
                        "Huella CA que debes comparar físicamente con Windows:\n" +
                        InfinityConnectPairingQrV1.sha256Fingerprint(envelope.caCertificateDer),
                    style = MaterialTheme.typography.bodySmall
                )
                envelope.connectionDescriptor?.let { locator ->
                    Text(
                        "Localizador firmado: ${locator.host}:${locator.port}\n" +
                            "Huella TLS: ${locator.serverCertificateSha256.joinToString("") { "%02X".format(it) }}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            OutlinedTextField(
                value = clientDeviceId,
                onValueChange = { clientDeviceId = it.take(64) },
                label = { Text("ID de esta tablet (CN del certificado)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = caPin,
                onValueChange = { caPin = it.take(95) },
                label = { Text("SHA-256 de la CA de enrolamiento (Windows)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Button(
                enabled = !busy && scannedPairingQr != null &&
                    clientDeviceId.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) &&
                    caPin.replace(":", "").replace(" ", "").uppercase() ==
                        scannedPairingQr?.challenge?.caSha256?.joinToString("") { "%02X".format(it.toInt() and 0xFF) },
                onClick = {
                    val envelope = scannedPairingQr
                    if (envelope == null) {
                        status = "Escanea primero un QR firmado."
                    } else {
                        scope.launch {
                            busy = true
                            status = "Verificando firma Windows, caducidad y huella CA; generando CSR y prueba de posesión..."
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val companionId = envelope.challenge.companionDeviceId
                                    require(InfinityConnectPairingChallengeV1.verify(
                                        envelope.challenge,
                                        envelope.caCertificateDer,
                                        companionId,
                                        System.currentTimeMillis()
                                    )) { "El desafío firmado no es válido, no coincide con la CA o ya caducó." }
                                    val identity = InfinityConnectIdentityKeyStore()
                                    identity.getOrCreate(CONNECT_CLIENT_KEY_ALIAS)
                                    val csr = identity.createCertificateSigningRequest(
                                        CONNECT_CLIENT_KEY_ALIAS,
                                        clientDeviceId
                                    )
                                    val transcript = InfinityConnectEnrollmentProofV1.signatureInput(
                                        envelope.challenge,
                                        UUID.fromString(clientDeviceId),
                                        csr
                                    )
                                    val proof = try {
                                        identity.signEnrollmentProofTranscript(CONNECT_CLIENT_KEY_ALIAS, transcript)
                                    } finally {
                                        transcript.fill(0)
                                    }
                                    try {
                                        InfinityConnectPairingQrV1.createRequestPackage(
                                            envelope,
                                            clientDeviceId,
                                            csr,
                                            proof
                                        )
                                    } finally {
                                        csr.fill(0)
                                        proof.fill(0)
                                    }
                                }
                            }
                            busy = false
                            if (result.isSuccess) {
                                pendingPairingRequest = result.getOrThrow()
                                prefs.edit().putString("ca_pin", caPin).apply()
                                createPairingRequestLauncher.launch("infinity-${clientDeviceId}.infpair")
                            } else {
                                status = infinityConnectSafeFailure("Crear solicitud firmada", result.exceptionOrNull())
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("2 · Generar solicitud firmada .infpair") }
            OutlinedButton(
                enabled = !busy && caPin.replace(":", "").replace(" ", "").matches(Regex("[A-Fa-f0-9]{64}")),
                onClick = { installChainLauncher.launch(arrayOf("application/octet-stream", "application/pkix-cert")) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("3 · Instalar cadena de certificado emitida") }

            OutlinedTextField(
                value = companionHost,
                onValueChange = { companionHost = it.take(253); invalidateRemoteIdentityBinding() },
                label = { Text("IP o nombre privado/VPN del PC") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = companionPort,
                onValueChange = { companionPort = it.filter(Char::isDigit).take(5); invalidateRemoteIdentityBinding() },
                label = { Text("Puerto INFINITY Companion (predeterminado 7443)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = serverPin,
                onValueChange = { serverPin = it.take(95); invalidateRemoteIdentityBinding() },
                label = { Text("SHA-256 del certificado TLS del PC") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = expectedServerId,
                onValueChange = { expectedServerId = it.take(36); invalidateRemoteIdentityBinding() },
                label = { Text("Device ID del Companion (GUID)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Button(
                enabled = !busy &&
                    companionHost.isNotBlank() &&
                    companionPort.toIntOrNull()?.let { it in 1024..65535 } == true &&
                    serverPin.replace(":", "").replace(" ", "").matches(Regex("[A-Fa-f0-9]{64}")) &&
                    runCatching { UUID.fromString(expectedServerId) }.isSuccess,
                onClick = {
                    scope.launch {
                        busy = true
                        status = "Estableciendo TLS 1.3 con autenticación mutua..."
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                val host = companionHost.trim()
                                require(host.none { it.isWhitespace() || it == '/' || it == '@' }) {
                                    "La dirección del PC contiene caracteres no permitidos."
                                }
                                val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
                                InfinityConnectMtlsTransport().fetchWindowsIdentity(
                                    "https://$formattedHost:${companionPort}/",
                                    CONNECT_CLIENT_KEY_ALIAS,
                                    serverPin,
                                    expectedServerId
                                )
                            }
                        }
                        busy = false
                        if (result.isSuccess) {
                            val identity = result.getOrThrow()
                            prefs.edit()
                                .putString("host", companionHost.trim())
                                .putString("port", companionPort)
                                .putString("ca_pin", caPin)
                                .putString("server_pin", serverPin)
                                .putString("server_id", expectedServerId)
                                .apply()
                            identityVerified = true
                            allowedCapabilities = identity.allowedCapabilities
                            val restoredToken = InfinityConnectCredentialVault(context).retrieve(
                                "windows-device:$expectedServerId", "remote-session:$expectedServerId"
                            )
                            val pendingRevocationSessionId = prefs.getString("remote_revocation_pending_session_id", null)
                            val revocationPending = pendingRevocationSessionId == remoteSessionId
                            remoteRevocationPending = pendingRevocationSessionId != null
                            if (revocationPending && !restoredToken.isNullOrBlank()) {
                                runCatching {
                                    InfinityConnectSessionSupervisorRuntime.requestAuthenticatedRevocation(
                                        context.applicationContext,
                                        InfinityConnectSessionConfig(
                                            baseUrl = companionBaseUrl(companionHost, companionPort),
                                            clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS,
                                            serverPin = serverPin,
                                            expectedDeviceId = expectedServerId,
                                            sessionId = remoteSessionId,
                                            sessionToken = restoredToken
                                        )
                                    )
                                }
                            }
                            var grantActive = pendingRevocationSessionId == null &&
                                isInfinityConnectRemoteGrantActive(
                                    remoteSessionId, restoredToken.orEmpty(), remoteSessionExpiry,
                                    pendingRevocationSessionId = pendingRevocationSessionId
                                ) && identity.allowedCapabilities.containsAll(setOf("remote.display", "remote.input"))
                            var activeRemoteToken = if (grantActive) restoredToken.orEmpty() else ""
                            remoteSessionActive = grantActive
                            if (!grantActive && remoteSessionId.isNotBlank() && pendingRevocationSessionId == null) {
                                credentialVault.delete("windows-device:$expectedServerId", "remote-session:$expectedServerId")
                                remoteSessionId = ""
                                remoteSessionExpiry = ""
                                prefs.edit().remove("remote_session_id").remove("remote_session_expiry").apply()
                            }
                            if (!grantActive && InfinityConnectFeatureGates.isRemoteDesktopEnabled() &&
                                !remoteRevocationPending &&
                                identity.allowedCapabilities.containsAll(setOf("remote.display", "remote.input"))
                            ) {
                                val transport = InfinityConnectMtlsTransport()
                                val grant = transport.createRemoteSession(
                                    companionBaseUrl(companionHost, companionPort),
                                    CONNECT_CLIENT_KEY_ALIAS, serverPin, expectedServerId
                                )
                                val tokenSaved = credentialVault.save(
                                    "windows-device:$expectedServerId", "remote-session:$expectedServerId", grant.token
                                )
                                val metadataSaved = tokenSaved && prefs.edit()
                                    .putString("remote_session_id", grant.sessionId)
                                    .putString("remote_session_expiry", grant.expiresAtUtc)
                                    .commit()
                                if (!metadataSaved) {
                                    credentialVault.delete("windows-device:$expectedServerId", "remote-session:$expectedServerId")
                                    runCatching {
                                        transport.revokeIdentitySession(
                                            companionBaseUrl(companionHost, companionPort), CONNECT_CLIENT_KEY_ALIAS,
                                            serverPin, grant.sessionId, grant.token, expectedServerId
                                        )
                                    }
                                    error("No se pudo guardar de forma segura la autorización remota.")
                                }
                                remoteSessionId = grant.sessionId
                                remoteSessionExpiry = grant.expiresAtUtc
                                activeRemoteToken = grant.token
                                grantActive = true
                                remoteSessionActive = true
                            }