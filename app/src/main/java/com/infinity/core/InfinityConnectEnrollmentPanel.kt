package com.infinity.core

import android.annotation.SuppressLint
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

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
@SuppressLint("ApplySharedPref") // Revocation markers must be durable before reporting their state.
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
    val savedCaPin = prefs.getString("ca_pin", "") ?: ""
    var caPin by remember { mutableStateOf(savedCaPin) }
    var clientCaPin by remember { mutableStateOf(prefs.getString("client_ca_pin", savedCaPin) ?: savedCaPin) }
    var serverPin by remember { mutableStateOf(prefs.getString("server_pin", "") ?: "") }
    var expectedServerId by remember { mutableStateOf(prefs.getString("server_id", "") ?: "") }
    var scannedPairingQr by remember { mutableStateOf<InfinityConnectPairingQrV1.Envelope?>(null) }
    var pendingPairingRequest by remember { mutableStateOf<ByteArray?>(null) }
    var onlineEnrollmentRequest by remember { mutableStateOf<ByteArray?>(null) }
    var onlineEnrollmentRequestId by remember { mutableStateOf(prefs.getString("online_request_id", "") ?: "") }
    var onlineEnrollmentCsrSha256 by remember { mutableStateOf(prefs.getString("online_csr_sha256", "") ?: "") }
    var onlineEnrollmentChallengeSha256 by remember { mutableStateOf("") }
    var onlineEnrollmentDeviceId by remember { mutableStateOf(prefs.getString("online_device_id", "") ?: "") }
    var onlineEnrollmentState by remember { mutableStateOf(prefs.getString("online_state", "") ?: "") }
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
                            // The request is kept in memory only after the QR challenge was
                            // verified and the CSR was created. Bind this import to those exact
                            // challenge bytes; do not re-apply the QR's short expiry after approval.
                            val verifiedEnvelope = requireNotNull(scannedPairingQr) {
                                "Vuelve a escanear el QR firmado de Windows y genera una solicitud antes de importar."
                            }
                            val authenticatedClientCaPin = requireNotNull(
                                InfinityConnectManualCertificateImportPolicy.authenticatedClientCaPin(
                                    envelope = verifiedEnvelope,
                                    requestIsInMemory = onlineEnrollmentRequest != null,
                                    activeRequestId = onlineEnrollmentRequestId,
                                    activeRequestDeviceId = onlineEnrollmentDeviceId,
                                    currentDeviceId = clientDeviceId,
                                    activeChallengeSha256 = onlineEnrollmentChallengeSha256
                                )
                            ) {
                                "La solicitud activa no coincide con el QR verificado, la identidad o la CA autenticada."
                            }
                            require(clientCaPin.replace(":", "").replace(" ", "")
                                .equals(authenticatedClientCaPin, ignoreCase = true)) {
                                "La huella de CA editable no coincide con la autoridad autenticada por el QR."
                            }
                            InfinityConnectClientCertificateInstaller().install(
                                CONNECT_CLIENT_KEY_ALIAS,
                                bytes,
                                authenticatedClientCaPin
                            )
                        } finally {
                            bytes.fill(0)
                        }
                    }
                }
                busy = false
                if (result.isSuccess) {
                    prefs.edit().putString("ca_pin", caPin).putString("client_ca_pin", clientCaPin).apply()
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
                                caPin = envelope.challenge.caSha256.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                val locator = envelope.connectionDescriptor
                                clientCaPin = (locator?.clientAuthoritySha256 ?: envelope.challenge.caSha256)
                                    .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                prefs.edit().putString("client_ca_pin", clientCaPin).apply()
                                if (locator != null) {
                                    companionHost = locator.host
                                    companionPort = locator.port.toString()
                                    serverPin = locator.serverCertificateSha256.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                    status = if (locator.clientAuthoritySha256.contentEquals(locator.authoritySha256)) {
                                        "QR V2 verificado: la CA ECDSA firma el emparejamiento y la cadena cliente."
                                    } else {
                                        "QR V3 verificado: ECDSA autentica el emparejamiento y RSA autentica el certificado cliente."
                                    }
                                } else {
                                    clientCaPin = caPin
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
                onValueChange = {
                    caPin = it.take(95)
                    val locator = scannedPairingQr?.connectionDescriptor
                    if (locator == null || locator.clientAuthoritySha256.contentEquals(locator.authoritySha256)) {
                        clientCaPin = it.take(95)
                    }
                },
                label = { Text("SHA-256 de la CA de emparejamiento ECDSA (Windows)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Text("CA de certificados cliente SHA-256 (RSA en V3; ECDSA en V2): $clientCaPin", style = MaterialTheme.typography.bodySmall)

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
                                        val requestPackage = InfinityConnectPairingQrV1.createRequestPackage(
                                            envelope, clientDeviceId, csr, proof
                                        )
                                        val csrHash = java.security.MessageDigest.getInstance("SHA-256")
                                            .digest(csr).joinToString("") { "%02X".format(it) }
                                        requestPackage to csrHash
                                    } finally {
                                        csr.fill(0)
                                        proof.fill(0)
                                    }
                                }
                            }
                            busy = false
                            if (result.isSuccess) {
                                val generated = result.getOrThrow()
                                pendingPairingRequest = generated.first
                                onlineEnrollmentRequest = generated.first.copyOf()
                                onlineEnrollmentRequestId = envelope.challenge.requestId.toString()
                                onlineEnrollmentCsrSha256 = generated.second
                                onlineEnrollmentChallengeSha256 = InfinityConnectManualCertificateImportPolicy.sha256Hex(envelope.challengeJson)
                                onlineEnrollmentDeviceId = clientDeviceId
                                onlineEnrollmentState = "Solicitud creada; todavía no enviada."
                                caPin = envelope.challenge.caSha256.joinToString("") { "%02X".format(it) }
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
                enabled = !busy && scannedPairingQr != null && onlineEnrollmentRequest != null &&
                    clientCaPin.replace(":", "").replace(" ", "").matches(Regex("[A-Fa-f0-9]{64}")),
                onClick = { installChainLauncher.launch(arrayOf("application/octet-stream", "application/pkix-cert")) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("3 · Instalar cadena de certificado emitida") }
            OutlinedButton(
                enabled = !busy && onlineEnrollmentRequest != null &&
                    scannedPairingQr?.connectionDescriptor != null &&
                    companionPort.toIntOrNull()?.let { it in 1024..65534 } == true &&
                    companionHost.isNotBlank() && serverPin.replace(":", "").replace(" ", "").matches(Regex("[A-Fa-f0-9]{64}")),
                onClick = {
                    val requestBytes = onlineEnrollmentRequest
                    if (requestBytes == null || scannedPairingQr == null) {
                        status = "Genera primero la solicitud firmada y escanea el QR V2."
                    } else {
                        scope.launch {
                            busy = true
                            status = "Enviando solicitud por HTTPS aislado; Windows deberá aprobarla localmente..."
                            val descriptor = scannedPairingQr?.connectionDescriptor
                            val result = runCatching {
                                require(descriptor != null) { "El enrolamiento online requiere un QR V2 o V3 firmado." }
                                val descriptorPin = descriptor.serverCertificateSha256.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                require(companionHost.trim().equals(descriptor.host, ignoreCase = true) &&
                                    companionPort.toIntOrNull() == descriptor.port &&
                                    serverPin.replace(":", "").replace(" ", "").equals(descriptorPin, ignoreCase = true)) {
                                    "El host, puerto o pin TLS no coincide con el localizador firmado por Windows."
                                }
                                val metadataSaved = prefs.edit()
                                    .putString("online_request_id", onlineEnrollmentRequestId)
                                    .putString("online_csr_sha256", onlineEnrollmentCsrSha256)
                                    .putString("online_device_id", onlineEnrollmentDeviceId)
                                    .putString("online_state", "pending")
                                    .putString("host", descriptor.host)
                                    .putString("port", descriptor.port.toString())
                                    .putString("server_pin", descriptorPin)
                                    .putString("server_id", expectedServerId)
                                    .putString("ca_pin", caPin)
                                    .putString("client_ca_pin", clientCaPin)
                                    .commit()
                                require(metadataSaved) { "No se pudo guardar la identidad de la solicitud para recuperar el enrolamiento." }
                                val caFingerprint = descriptor.authoritySha256.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                val clientCaFingerprint = descriptor.clientAuthoritySha256.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                                require(caPin.replace(":", "").replace(" ", "").equals(caFingerprint, ignoreCase = true)) {
                                    "La autoridad ECDSA del QR firmado no coincide con el pin CA de emparejamiento."
                                }
                                require(clientCaPin.replace(":", "").replace(" ", "").equals(clientCaFingerprint, ignoreCase = true)) {
                                    "La autoridad RSA de certificados cliente no coincide con la huella autenticada en el QR V3."
                                }
                                val checkpointStore = InfinityConnectPendingEnrollmentStore(context.applicationContext)
                                val checkpoint = InfinityConnectPendingEnrollment(
                                    requestId = onlineEnrollmentRequestId,
                                    deviceId = onlineEnrollmentDeviceId,
                                    csrSha256 = onlineEnrollmentCsrSha256,
                                    companionDeviceId = descriptor.companionDeviceId.toString(),
                                    expiresAtEpochMillis = System.currentTimeMillis() + 24L * 60L * 60L * 1_000L,
                                    challengeExpiresAtEpochMillis = descriptor.expiresAtUnixMs,
                                    enrollmentBaseUrl = "https://${descriptor.host}:${descriptor.port + 1}/",
                                    serverCertificateSha256 = descriptorPin,
                                    caSha256 = caFingerprint,
                                    stage = InfinityConnectPendingEnrollment.Stage.SUBMITTING,
                                    clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS,
                                    clientCaSha256 = clientCaFingerprint,
                                    hasSeparateClientCa = !clientCaFingerprint.equals(caFingerprint, ignoreCase = true)
                                )
                                require(checkpointStore.save(checkpoint, requestBytes)) {
                                    "No se pudo guardar cifrada la solicitud exacta; no se enviará por red."
                                }
                                // The encrypted checkpoint is committed before POST. WorkManager
                                // is the fallback if Android is interrupted during certificate issuance.
                                InfinityConnectEnrollmentResumeWorker.scheduleIfPending(
                                    context.applicationContext,
                                    initialDelayMillis = 30L * 1_000L,
                                    replaceExisting = true
                                )
                                val accepted = withContext(Dispatchers.IO) {
                                    InfinityConnectOnlineEnrollmentTransport().submit(
                                        descriptor.host, descriptor.port + 1, descriptorPin,
                                        onlineEnrollmentRequestId, onlineEnrollmentDeviceId, requestBytes
                                    )
                                }
                                require(checkpointStore.updatePreservingEncryptedSubmission(
                                    checkpoint.copy(stage = InfinityConnectPendingEnrollment.Stage.PENDING)
                                )) { "Windows recibió la solicitud, pero no se pudo actualizar el checkpoint cifrado." }
                                accepted
                            }
                            busy = false
                            if (result.isSuccess) {
                                onlineEnrollmentRequest?.fill(0)
                                onlineEnrollmentRequest = null
                                onlineEnrollmentState = "Pendiente de aprobación local en Windows."
                                status = "Windows recibió la solicitud. La aprobación solo puede realizarse desde la consola local."
                            } else status = infinityConnectSafeFailure("Enviar enrolamiento online", result.exceptionOrNull())
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("3 · Enviar solicitud online a Windows") }
            if (onlineEnrollmentRequestId.isNotBlank()) {
                Text("Solicitud online: $onlineEnrollmentRequestId · $onlineEnrollmentState",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    enabled = !busy && onlineEnrollmentRequestId.isNotBlank() && onlineEnrollmentDeviceId.isNotBlank() && onlineEnrollmentCsrSha256.matches(Regex("[A-Fa-f0-9]{64}")),
                    onClick = {
                        scope.launch {
                            busy = true
                            status = "Consultando aprobación local en Windows..."
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val checkpointStore = InfinityConnectPendingEnrollmentStore(context.applicationContext)
                                    val checkpoint = checkpointStore.load()
                                        ?: error("No existe un checkpoint seguro para esta solicitud de enrolamiento.")
                                    require(
                                        checkpoint.requestId == onlineEnrollmentRequestId &&
                                            checkpoint.deviceId == onlineEnrollmentDeviceId &&
                                            checkpoint.companionDeviceId == expectedServerId &&
                                            checkpoint.csrSha256.equals(onlineEnrollmentCsrSha256, ignoreCase = true) &&
                                            checkpoint.serverCertificateSha256.equals(
                                                serverPin.replace(":", "").replace(" ", ""),
                                                ignoreCase = true
                                            )
                                    ) {
                                        "La solicitud activa no coincide con la identidad autenticada del checkpoint."
                                    }
                                    val authenticatedSubmission = checkpointStore.loadSubmission(checkpoint)
                                        ?: error("No se pudo autenticar el checkpoint cifrado de enrolamiento.")
                                    authenticatedSubmission.fill(0)

                                    val transport = InfinityConnectOnlineEnrollmentTransport()
                                    val current = transport.status(
                                        companionHost.trim(), companionPort.toInt() + 1, serverPin,
                                        onlineEnrollmentRequestId, onlineEnrollmentDeviceId
                                    )
                                    require(current.csrSha256.equals(checkpoint.csrSha256, ignoreCase = true)) {
                                        "El certificado consultado no corresponde al CSR del checkpoint autenticado."
                                    }
                                    if (current.state == "approved") {
                                        val chain = transport.downloadCertificateChain(
                                            companionHost.trim(), companionPort.toInt() + 1, serverPin,
                                            onlineEnrollmentRequestId, onlineEnrollmentDeviceId, current.csrSha256
                                        )
                                        try {
                                            // The AES-GCM-authenticated checkpoint, not mutable UI preferences,
                                            // is the authority for the client CA used to validate this chain.
                                            InfinityConnectClientCertificateInstaller().install(
                                                CONNECT_CLIENT_KEY_ALIAS, chain, checkpoint.clientCaSha256
                                            )
                                        } finally { chain.fill(0) }
                                    }
                                    if (current.state == "approved" || current.state == "rejected" ||
                                        current.state == "expired") {
                                        check(checkpointStore.clear()) {
                                            "No se pudo limpiar el checkpoint terminal de enrolamiento."
                                        }
                                    }
                                    current
                                }
                            }
                            busy = false
                            if (result.isSuccess) {
                                val current = result.getOrThrow()
                                onlineEnrollmentRequest?.fill(0)
                                onlineEnrollmentRequest = null
                                onlineEnrollmentState = current.state
                                prefs.edit().putString("online_state", current.state).apply()
                                status = when (current.state) {
                                    "approved" -> "Windows aprobó localmente la tablet. Certificado validado e instalado en Android Keystore."
                                    "rejected" -> "Windows rechazó la solicitud desde su consola local."
                                    "expired" -> "La solicitud expiró o Windows ya no conserva su registro. Escanea un QR nuevo para volver a solicitar el emparejamiento."
                                    else -> "La solicitud continúa pendiente. No se ha instalado ningún certificado."
                                }
                            } else status = infinityConnectSafeFailure("Consultar aprobación", result.exceptionOrNull())
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("4 · Consultar aprobación e instalar certificado") }
            }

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
                            // Restore a grant only after a fresh mTLS identity check. The token
                            // remains encrypted in the credential vault, never in preferences.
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

                            // The user tap is explicit consent for one short-lived remote session.
                            // Windows independently enforces its administrator capability policy.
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
                            remoteSessionToken = if (grantActive) activeRemoteToken else ""
                            onRemoteAuthorizationChanged(
                                if (grantActive) InfinityConnectRemoteAuthorization(
                                    companionHost = companionHost.trim(), companionPort = companionPort.toInt(),
                                    clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS, companionServerPin = serverPin,
                                    expectedWindowsDeviceId = expectedServerId, remoteSessionId = remoteSessionId,
                                    remoteSessionToken = remoteSessionToken, remoteSessionExpiry = remoteSessionExpiry
                                ) else null
                            )
                            status = if (grantActive) {
                                "PC verificada · autorización remota activa hasta $remoteSessionExpiry"
                            } else if (!InfinityConnectFeatureGates.isRemoteDesktopEnabled()) {
                                "PC verificada · escritorio remoto bloqueado hasta completar la validación física."
                            } else {
                                "IDENTIDAD VERIFICADA: ${identity.product} · ${identity.deviceId} · ${identity.transportSecurity}"
                            }
                        } else {
                            identityVerified = false
                            remoteSessionActive = false
                            remoteSessionToken = ""
                            onRemoteAuthorizationChanged(null)
                            allowedCapabilities = setOf("identity.read")
                            status = infinityConnectSafeFailure("Autenticación mTLS", result.exceptionOrNull())
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Conectar y verificar PC") }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            if (identityVerified) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    InfinityConnectMtlsTransport().fetchCurrentDeviceStatus(
                                        companionBaseUrl(companionHost, companionPort),
                                        CONNECT_CLIENT_KEY_ALIAS,
                                        serverPin,
                                        expectedServerId
                                    )
                                }
                            }
                            busy = false
                            deviceStatus = result.getOrNull()?.let { device ->
                                "Estado: ${device.status} · ID: ${device.deviceId} · Última conexión: ${device.lastSeenUtc ?: "sin registro"}"
                            }
                            if (result.isFailure) status = infinityConnectSafeFailure("Consultar dispositivo", result.exceptionOrNull())
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Consultar dispositivo autorizado") }
                deviceStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { confirmDeviceRevocation = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Revocar este dispositivo en Windows") }
            }
            if (identityVerified && !sessionActive) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { confirmSessionConsent = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("4 · Autorizar sesión protegida (solo identidad)") }
            }
            if (identityVerified) {
                Text(
                    "Capacidades habilitadas por Windows: ${allowedCapabilities.sorted().joinToString()}",
                    style = MaterialTheme.typography.bodySmall
                )
                if (remoteRevocationPending) {
                    Text(
                        "Revocación pendiente: Windows debe confirmar el cierre antes de autorizar otra sesión.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (InfinityConnectFeatureGates.isRemoteDesktopEnabled() && !remoteSessionActive &&
                    !remoteRevocationPending &&
                    allowedCapabilities.containsAll(setOf("remote.display", "remote.input"))) {
                    OutlinedButton(
                        enabled = !busy && !remoteRevocationPending,
                        onClick = { confirmRemoteConsent = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Solicitar autorización de escritorio remoto") }
                }
                if (remoteSessionActive) {
                    Text("Permisos de escritorio concedidos · vence: $remoteSessionExpiry")
                    Text(
                        if (InfinityConnectFeatureGates.isRemoteDesktopEnabled())
                            "Autorización vinculada a la consola remota principal de INFINITY CONNECT."
                        else
                            "Conexión RDP bloqueada hasta aceptar la validación física de seguridad.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                val vault = InfinityConnectCredentialVault(context)
                                val token = vault.retrieve("windows-device:$expectedServerId", "remote-session:$expectedServerId")
                                val revoked = runCatching {
                                    withContext(Dispatchers.IO) {
                                        token != null && InfinityConnectMtlsTransport().revokeIdentitySession(
                                            companionBaseUrl(companionHost, companionPort),
                                            CONNECT_CLIENT_KEY_ALIAS, serverPin, remoteSessionId, token, expectedServerId
                                        )
                                    }
                                }.getOrDefault(false)
                                busy = false
                                if (revoked) {
                                    vault.delete(
                                        "windows-device:$expectedServerId",
                                        "remote-session:$expectedServerId"
                                    )
                                    val metadataDeleted = prefs.edit()
                                        .remove("remote_session_id")
                                        .remove("remote_session_expiry")
                                        .remove("remote_revocation_pending_session_id")
                                        .commit()
                                    remoteSessionActive = false
                                    remoteSessionToken = ""
                                    onRemoteAuthorizationChanged(null)
                                    if (metadataDeleted) {
                                        remoteRevocationPending = false
                                        remoteSessionId = ""
                                        remoteSessionExpiry = ""
                                        status = "Permisos de escritorio revocados en Windows y credenciales locales eliminadas."
                                    } else {
                                        // Keep the session reference so a later mTLS check can retry
                                        // cleanup/revocation; never report local deletion as complete.
                                        prefs.edit()
                                            .putString("remote_revocation_pending_session_id", remoteSessionId)
                                            .commit()
                                        remoteRevocationPending = true
                                        status = "Windows confirmó la revocación, pero la limpieza local quedó pendiente. No autorices otra sesión hasta resolverla."
                                    }
                                } else if (token != null) {
                                    val queued = runCatching {
                                        InfinityConnectSessionSupervisorRuntime.requestAuthenticatedRevocation(
                                            context.applicationContext,
                                            InfinityConnectSessionConfig(
                                                baseUrl = companionBaseUrl(companionHost, companionPort),
                                                clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS,
                                                serverPin = serverPin,
                                                expectedDeviceId = expectedServerId,
                                                sessionId = remoteSessionId,
                                                sessionToken = token
                                            )
                                        )
                                    }.isSuccess
                                    if (queued) {
                                        remoteRevocationPending = true
                                        remoteSessionActive = false
                                        remoteSessionToken = ""
                                        onRemoteAuthorizationChanged(null)
                                        status = "Revocación pendiente: se seguirá intentando hasta recibir confirmación de Windows."
                                    } else {
                                        status = "No se pudo confirmar ni programar la revocación. Conserva la identidad para reintentar."
                                    }
                                } else status = "No se encontró el token cifrado para revocar la sesión."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Revocar permisos de escritorio") }
                }
                if (InfinityConnectFeatureGates.FILE_TRANSFER_VALIDATED && !fileSessionActive &&
                    allowedCapabilities.contains("file.transfer")) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { confirmFileConsent = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Solicitar transferencia segura de archivos") }
                }
                if (fileSessionActive) {
                    Text("Sesión de archivos autorizada · vence: $fileSessionExpiry")
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                val vault = InfinityConnectCredentialVault(context)
                                val token = vault.retrieve("windows-device:$expectedServerId", "file-session:$expectedServerId")
                                val revoked = runCatching {
                                    withContext(Dispatchers.IO) {
                                        token != null && InfinityConnectMtlsTransport().revokeIdentitySession(
                                            companionBaseUrl(companionHost, companionPort),
                                            CONNECT_CLIENT_KEY_ALIAS, serverPin, fileSessionId, token, expectedServerId
                                        )
                                    }
                                }.getOrDefault(false)
                                busy = false
                                if (revoked) {
                                    vault.delete("windows-device:$expectedServerId", "file-session:$expectedServerId")
                                    fileSessionActive = false
                                    fileSessionId = ""
                                    fileSessionToken = ""
                                    status = "Sesión de transferencia revocada en Windows."
                                } else status = "No se pudo confirmar la revocación de archivos."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Revocar sesión de archivos") }
                    if (InfinityConnectFeatureGates.FILE_TRANSFER_VALIDATED && fileSessionToken.isNotBlank()) {
                        InfinityConnectFileTransferPanel(
                            baseUrl = companionBaseUrl(companionHost, companionPort),
                            clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS,
                            serverPin = serverPin,
                            expectedServerId = expectedServerId,
                            sessionId = fileSessionId,
                            sessionToken = fileSessionToken
                        )
                    }
                }
            }
            if (sessionActive) {
                Text("Sesión de identidad autorizada · vence: $sessionExpiry")
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val tokenVault = InfinityConnectCredentialVault(context)
                            val token = tokenVault.retrieve("windows-device:$expectedServerId", "identity-session:$expectedServerId")
                            val revoked = runCatching {
                                withContext(Dispatchers.IO) {
                                    token != null && InfinityConnectMtlsTransport().revokeIdentitySession(
                                        "https://${if (companionHost.contains(':') && !companionHost.startsWith("[")) "[$companionHost]" else companionHost}:${companionPort}/",
                                        CONNECT_CLIENT_KEY_ALIAS,
                                        serverPin,
                                        activeSessionId,
                                        token,
                                        expectedServerId
                                    )
                                }
                            }.getOrDefault(false)
                            busy = false
                            if (revoked) {
                                tokenVault.delete("windows-device:$expectedServerId", "identity-session:$expectedServerId")
                                prefs.edit().remove("session_id").remove("session_expiry").apply()
                                sessionActive = false
                                activeSessionId = ""
                                status = "Sesión revocada en Windows."
                            } else {
                                status = "No se pudo confirmar la revocación. La sesión expira automáticamente en Windows en 15 minutos."
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Revocar sesión") }
            }
            Text(
                "El CSR y la cadena son archivos públicos, pero la clave privada nunca se exporta. La emisión y aprobación siguen siendo operaciones locales del administrador de Windows. Esta verificación no habilita escritorio remoto.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                enabled = !busy,
                onClick = { confirmForget = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Eliminar identidad y confianza de esta tablet") }
        }
    }
    if (confirmDeviceRevocation) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmDeviceRevocation = false },
            title = { Text("Revocar este dispositivo") },
            text = { Text("Windows marcará este certificado como revocado, cancelará sus sesiones y rechazará conexiones futuras. Después se eliminará la clave privada de Android Keystore. Esta acción no se puede deshacer; para volver a conectar habrá que emitir y aprobar un certificado nuevo.") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmDeviceRevocation = false
                        scope.launch {
                            busy = true
                            val revoked = runCatching {
                                withContext(Dispatchers.IO) {
                                    InfinityConnectMtlsTransport().revokeCurrentDevice(
                                        companionBaseUrl(companionHost, companionPort),
                                        CONNECT_CLIENT_KEY_ALIAS,
                                        serverPin,
                                        expectedServerId
                                    )
                                }
                            }
                            if (revoked.getOrDefault(false)) {
                                runCatching { InfinityConnectIdentityKeyStore().delete(CONNECT_CLIENT_KEY_ALIAS) }
                                val vault = InfinityConnectCredentialVault(context)
                                vault.delete("windows-device:$expectedServerId", "identity-session:$expectedServerId")
                                vault.delete("windows-device:$expectedServerId", "remote-session:$expectedServerId")
                                vault.delete("windows-device:$expectedServerId", "file-session:$expectedServerId")
                                prefs.edit().clear().apply()
                                identityVerified = false
                                remoteRevocationPending = false
                                onRemoteAuthorizationChanged(null)
                                sessionActive = false
                                activeSessionId = ""
                                remoteSessionActive = false
                                remoteSessionId = ""
                                remoteSessionToken = ""
                                fileSessionActive = false
                                fileSessionId = ""
                                fileSessionToken = ""
                                allowedCapabilities = setOf("identity.read")
                                deviceStatus = "Revocado"
                                status = "Dispositivo revocado en Windows. Sesiones canceladas y clave local eliminada."
                            } else {
                                status = "Windows no confirmó la revocación. La identidad local se conserva para permitir reintentar."
                            }
                            busy = false
                        }
                    }
                ) { Text("Revocar definitivamente") }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { confirmDeviceRevocation = false }
                ) { Text("Cancelar") }
            }
        )
    }

    if (confirmSessionConsent) {
        AlertDialog(
            onDismissRequest = { confirmSessionConsent = false },
            title = { Text("Autorizar sesión INFINITY CONNECT") },
            text = { Text("¿Autorizas una sesión protegida de 15 minutos? En esta etapa solo se concede identity.read. No se habilitan pantalla, teclado, ratón ni archivos.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSessionConsent = false
                    scope.launch {
                        busy = true
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                val host = companionHost.trim()
                                val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
                                InfinityConnectMtlsTransport().createIdentitySession(
                                    "https://$formattedHost:${companionPort}/",
                                    CONNECT_CLIENT_KEY_ALIAS,
                                    serverPin,
                                    expectedServerId
                                )
                            }
                        }
                        busy = false
                        if (result.isSuccess) {
                            val grant = result.getOrThrow()
                            val saved = InfinityConnectCredentialVault(context).save(
                                "windows-device:$expectedServerId",
                                "identity-session:$expectedServerId",
                                grant.token
                            )
                            if (saved) {
                                activeSessionId = grant.sessionId
                                sessionExpiry = grant.expiresAtUtc
                                sessionActive = true
                                prefs.edit()
                                    .putString("session_id", grant.sessionId)
                                    .putString("session_expiry", grant.expiresAtUtc)
                                    .apply()
                                status = "Sesión autorizada por mTLS. Capacidad concedida: identity.read."
                            } else {
                                status = "Windows creó la sesión, pero no se pudo guardar su token cifrado. Revoca la sesión desde Windows."
                            }
                        } else {
                            status = infinityConnectSafeFailure("Autorizar sesión", result.exceptionOrNull())
                        }
                    }
                }) { Text("Autorizar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSessionConsent = false }) { Text("Cancelar") }
            }
        )
    }

    if (confirmRemoteConsent) {
        AlertDialog(
            onDismissRequest = { confirmRemoteConsent = false },
            title = { Text("Autorizar escritorio remoto") },
            text = { Text("¿Autorizas que esta tablet solicite una sesión de 15 minutos para ver la pantalla y controlar teclado/ratón? Windows debe tener habilitadas ambas capacidades. No se activa el túnel hasta superar las validaciones de seguridad.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemoteConsent = false
                    scope.launch {
                        busy = true
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                InfinityConnectMtlsTransport().createRemoteSession(
                                    companionBaseUrl(companionHost, companionPort),
                                    CONNECT_CLIENT_KEY_ALIAS, serverPin, expectedServerId
                                )
                            }
                        }
                        busy = false
                        if (result.isSuccess) {
                            val grant = result.getOrThrow()
                            val saved = InfinityConnectCredentialVault(context).save(
                                "windows-device:$expectedServerId", "remote-session:$expectedServerId", grant.token
                            )
                            if (saved) {
                                remoteSessionId = grant.sessionId
                                remoteSessionToken = grant.token
                                remoteSessionExpiry = grant.expiresAtUtc
                                prefs.edit()
                                    .putString("remote_session_id", grant.sessionId)
                                    .putString("remote_session_expiry", grant.expiresAtUtc)
                                    .apply()
                                remoteSessionActive = true
                                remoteRevocationPending = false
                                onRemoteAuthorizationChanged(
                                    InfinityConnectRemoteAuthorization(
                                        companionHost = companionHost.trim(),
                                        companionPort = companionPort.toInt(),
                                        clientKeyAlias = CONNECT_CLIENT_KEY_ALIAS,
                                        companionServerPin = serverPin,
                                        expectedWindowsDeviceId = expectedServerId,
                                        remoteSessionId = grant.sessionId,
                                        remoteSessionToken = grant.token,
                                        remoteSessionExpiry = grant.expiresAtUtc
                                    )
                                )
                                status = "Permisos de escritorio concedidos por Windows. El túnel sigue protegido por validación."
                            } else status = "No se pudo guardar el token cifrado. Revoca la sesión desde Windows."
                        } else status = infinityConnectSafeFailure("Autorizar escritorio", result.exceptionOrNull())
                    }
                }) { Text("Autorizar escritorio") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoteConsent = false }) { Text("Cancelar") } }
        )
    }

    if (confirmFileConsent) {
        AlertDialog(
            onDismissRequest = { confirmFileConsent = false },
            title = { Text("Autorizar transferencia de archivos") },
            text = { Text("¿Autorizas una sesión de 15 minutos para enviar y recibir archivos? Cada archivo tiene un límite de 50 MiB y se verifica mediante SHA-256. Windows debe habilitar file.transfer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmFileConsent = false
                    scope.launch {
                        busy = true
                        val result = runCatching {
                            withContext(Dispatchers.IO) {
                                InfinityConnectMtlsTransport().createFileTransferSession(
                                    companionBaseUrl(companionHost, companionPort),
                                    CONNECT_CLIENT_KEY_ALIAS, serverPin, expectedServerId
                                )
                            }
                        }
                        busy = false
                        if (result.isSuccess) {
                            val grant = result.getOrThrow()
                            val saved = InfinityConnectCredentialVault(context).save(
                                "windows-device:$expectedServerId", "file-session:$expectedServerId", grant.token
                            )
                            if (saved) {
                                fileSessionId = grant.sessionId
                                fileSessionExpiry = grant.expiresAtUtc
                                fileSessionToken = grant.token
                                fileSessionActive = true
                                status = "Sesión de transferencia autorizada por Windows."
                            } else status = "No se pudo guardar el token cifrado. Revoca la sesión desde Windows."
                        } else status = infinityConnectSafeFailure("Autorizar archivos", result.exceptionOrNull())
                    }
                }) { Text("Autorizar archivos") }
            },
            dismissButton = { TextButton(onClick = { confirmFileConsent = false }) { Text("Cancelar") } }
        )
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Eliminar identidad local") },
            text = { Text("Se borrará la clave privada de Android Keystore y los pins guardados. El PC deberá revocar también el certificado emitido.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { InfinityConnectIdentityKeyStore().delete(CONNECT_CLIENT_KEY_ALIAS) }
                    val vault = InfinityConnectCredentialVault(context)
                    vault.delete("windows-device:$expectedServerId", "identity-session:$expectedServerId")
                    vault.delete("windows-device:$expectedServerId", "remote-session:$expectedServerId")
                    vault.delete("windows-device:$expectedServerId", "file-session:$expectedServerId")
                    identityVerified = false
                    allowedCapabilities = setOf("identity.read")
                    sessionActive = false
                    activeSessionId = ""
                    remoteSessionActive = false
                    remoteSessionId = ""
                    remoteSessionToken = ""
                    fileSessionActive = false
                    fileSessionId = ""
                    fileSessionToken = ""
                    prefs.edit().clear().apply()
                    remoteRevocationPending = false
                    onRemoteAuthorizationChanged(null)
                    confirmForget = false
                    status = "Identidad local eliminada. Revoca el certificado en Windows para cerrar su autorización."
                }) { Text("Eliminar") }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) { Text("Cancelar") }
            },
            properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
        )
    }
}


private fun companionBaseUrl(hostValue: String, port: String): String {
    val host = hostValue.trim()
    val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
    return "https://$formattedHost:$port/"
}


/** Produces user-safe enrollment errors without exposing endpoints, pins, tokens or key material. */
internal fun infinityConnectSafeFailure(operation: String, error: Throwable?): String {
    // Emit a stable category, never exception text, hostnames, paths, pins or credentials.
    val (category, reason) = when (error) {
        is kotlinx.coroutines.CancellationException ->
            "operación_cancelada" to "La operación fue cancelada."
        is SecurityException ->
            "permiso_denegado" to "Android no concedió el permiso necesario."
        is javax.net.ssl.SSLException,
        is java.security.cert.CertificateException ->
            "validación_de_certificado_o_tls" to "La identidad segura de Windows no pudo verificarse."
        is java.net.UnknownHostException,
        is java.net.ConnectException,
        is java.net.SocketTimeoutException,
        is java.io.IOException ->
            "problema_de_red_o_archivo" to "No se pudo completar la comunicación. Puedes intentarlo de nuevo."
        else ->
            "error_interno" to "La operación no pudo completarse. Puedes intentarlo de nuevo."
    }
    return "$operation [$category]: $reason"
}
