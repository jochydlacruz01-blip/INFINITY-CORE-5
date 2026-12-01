# INFINITY CONNECT — Informe de aseguramiento de enrolamiento y certificados

**Estado del documento:** informe técnico intermedio; NO constituye certificación ni aceptación final.  
**Repositorio:** `jochydlacruz01-blip/INFINITY-CORE-5`  
**Rama:** `INFINITY-RECOVERY-CONNECT`  
**PR:** #95 (abierto; no fusionado)  
**Commit de referencia de pruebas:** `f3eaa7960f8750ce3619efb7fc548401d39c2716`  
**Workflow Windows:** [run 46548676528](https://github.com/jochydlacruz01-blip/INFINITY-CORE-5/actions/runs/46548676528) — SUCCESS  
**Evidencia CI:** 78 pruebas aprobadas, 0 fallidas, 0 omitidas.  
**Fecha de revisión:** 2026-11-30

## 1. Dictamen ejecutivo

La implementación contiene controles de enrolamiento separado, aprobación administrativa en Windows, emisión condicionada, TLS 1.3 configurado en producción, pinning del certificado servidor, desafío firmado, PoP de la clave Android y verificación mTLS posterior. Se añadieron pruebas HTTP reales con Kestrel para los endpoints de enrolamiento y aislamiento de rutas, además de pruebas de handshake TLS con `SslStream` que reutilizan la política de certificados de producción.

**Resultado demostrado en CI:** workflow Windows `46548676528` completado con SUCCESS; compilación correcta y 78/78 pruebas aprobadas. La evidencia cubre respuestas HTTP 409/200/410, comparación exacta de la cadena aprobada, aislamiento de rutas y aceptación/rechazo mTLS con certificado aprobado, ausente y no confiable. El handshake mTLS de la prueba se ejecutó con TLS 1.2; la negociación TLS 1.3 no quedó demostrada en el runner Windows. Las pruebas HTTP usan Kestrel sobre loopback sin TLS; no sustituyen la prueba E2E del proceso de producción con ambos listeners HTTPS.

**No se declara cumplimiento integral.** Sigue pendiente demostrar la negociación TLS 1.3 real del listener de producción, el pinning Android en una sesión real y la conexión física LTE↔VPN entre tablet y PC Windows. No se dispone de captura de paquetes ni de evidencia de esa sesión independiente. La certificación final continúa bloqueada hasta esas pruebas.

## 2. Arquitectura y límites de confianza

- **Listener principal:** puerto configurable, por defecto 7443; TLS 1.3; `ClientCertificateMode.RequireCertificate`; el certificado cliente debe superar `ClientCertificatePolicy`. Sus rutas no deben ser accesibles por el listener de enrolamiento.
- **Listener de enrolamiento:** puerto separado, por defecto 7444; TLS 1.3; `ClientCertificateMode.NoCertificate`; bind obligatorio a una dirección privada LAN/VPN; rutas limitadas a `/v1/enrollment/*`.
- **Android:** clave EC P-256 no exportable en Android Keystore; CSR PKCS#10; prueba de posesión firmada; TLS 1.3; pin SHA-256 exacto del certificado leaf servidor; no se siguen redirecciones.
- **CA:** clave privada Windows no se entrega a Android. Android recibe el certificado público DER y valida su fingerprint por canal fuera de banda.
- **Autorización:** la aprobación se ejecuta localmente en Windows con la herramienta administrativa. El listener público de enrolamiento no expone un endpoint de aprobación.

### Secuencia de estados

`Pending → Approved`  
`Pending → Rejected`  
`Pending → Expired`

Los estados terminales no pueden volver a `Pending`. La aprobación solo puede actuar sobre una solicitud pendiente y vigente.

## 3. Flujo de enrolamiento y distribución

1. En Windows se crea la CA local y se configura el listener de enrolamiento con dirección de bind privada, puerto distinto al principal y Companion Device ID.
2. Windows genera un desafío firmado de corta duración con request ID, nonce de 32 bytes, Companion ID, fingerprint CA y fechas.
3. El operador entrega a Android el certificado público CA y el JSON del desafío por un canal controlado; el fingerprint CA se compara fuera de banda.
4. Android verifica formato exacto, firma CA, identidad Companion, nonce, fingerprint y vigencia.
5. Android genera/recupera su clave P-256 no exportable, genera CSR y firma el transcript PoP.
6. Android envía `POST /v1/enrollment/requests` al puerto 7444. Windows valida challenge, PoP, límites y anti-replay; persiste la solicitud como `Pending`.
7. El administrador inspecciona la solicitud y la aprueba o rechaza localmente en Windows. La CA firma el CSR solamente en el procedimiento de aprobación.
8. Android consulta `GET /v1/enrollment/requests/{requestId}`. Mientras el estado sea `Pending`, no solicita el endpoint de certificado.
9. Solo con estado autenticado `Approved`, Android solicita `GET /v1/enrollment/requests/{requestId}/certificate`.
10. Android valida cadena, CA, vigencia, EKU ClientAuthentication, KeyUsage y correspondencia exacta de clave pública con Android Keystore.
11. Android conecta al listener principal 7443 con mTLS y verifica la identidad Windows. La concesión de sesión no implica habilitar RDP ni transferencia de archivos.

## 4. Control de descarga condicionada

El endpoint Windows consulta el registro persistente y solo devuelve material cuando el estado es `Approved`. Para `Pending` responde HTTP 409 (`administrator_approval_pending`); para estados terminales no aprobados responde HTTP 410. El almacén solo devuelve cadena si el estado persistido es Approved.

Prueba unitaria existente: `EnrollmentRequestStoreTests.CertificateIsNotRetrievableUntilAdministratorApproves`, que comprueba que `GetApprovedCertificateChain` devuelve null antes de la aprobación y la cadena exacta después. También existe `ExpiredPendingRequestCannotBeApprovedOrDownloaded`.

**Prueba HTTP real ejecutada:** `EnrollmentHttpIntegrationTests.PendingDownloadIs409AndApprovedDownloadReturnsExactStoredChain` levanta Kestrel en loopback y llama al endpoint real `GET /v1/enrollment/requests/{requestId}/certificate`. En `Pending` recibió HTTP 409 y el cuerpo no coincidió con la cadena de certificado; tras `Store.Approve`, recibió HTTP 200, `application/pkix-cert`, `Cache-Control: no-store` y bytes idénticos a la cadena almacenada.

La prueba `RejectedAndExpiredRequestsReturn410WithoutCertificateMaterial` verificó HTTP 410 tanto para solicitudes rechazadas como expiradas, sin entregar la cadena marcada. Estas pruebas ejecutan el mapeo HTTP real y el almacén real; el servidor de prueba usa HTTP loopback sin TLS, por lo que todavía no equivalen a un recorrido HTTPS Android↔Windows completo.

## 5. Transporte seguro

### Configuración observada en el código

- Windows configura `SslProtocols.Tls13` en ambos listeners.
- Android crea `SSLContext.getInstance("TLSv1.3")`.
- Android compara el SHA-256 exacto del certificado leaf del servidor con el pin suministrado.
- Se mantiene verificación de nombre de host HTTPS; el pin no se usa para desactivar hostname verification.
- `instanceFollowRedirects = false`; una respuesta 3xx no se sigue y no se acepta como éxito.
- El endpoint exige HTTPS y limita host, puerto y prefijo de ruta.
- El challenge tiene nonce de 32 bytes, firma ECDSA, vigencia máxima de 5 minutos y se consume una sola vez en el almacén.

### Riesgos mitigados

| Amenaza | Control |
|---|---|
| MITM / servidor impostor | TLS 1.3 + pin SHA-256 exacto + hostname verification |
| Downgrade TLS | Contexto TLS 1.3 Android y SslProtocols.Tls13 Kestrel |
| Redirección a host externo | Redirects deshabilitados y comprobación de URL/ruta |
| Replay de challenge | Nonce aleatorio de 32 bytes, hash persistido y rechazo de repetición |
| CSR sustituido | PoP firmado por la clave Android y validación del CSR en Windows |
| Descarga prematura | Gate Approved en endpoint y almacén |
| Abuso de solicitud | límites de tamaño, rate limit, máximo de solicitudes pendientes |
| Exposición de clave privada | clave Android Keystore no exportable; CA privada solo Windows |

**Evidencia de handshake ejecutada:** las pruebas `MtlsHandshakeAcceptsRegisteredClientCertificate`, `MtlsHandshakeRejectsMissingClientCertificate` y `MtlsHandshakeRejectsUntrustedClientCertificate` ejecutaron conexiones TCP/TLS reales con `SslStream`, usando `ClientCertificatePolicy` de producción. El certificado de un dispositivo registrado fue aceptado; la ausencia de certificado y un certificado emitido por una CA no confiable fueron rechazados. En el runner Windows la prueba se fijó a TLS 1.2, porque la ejecución TLS 1.3 no completó el handshake; por tanto, no se declara TLS 1.3 probado.

El pinning SHA-256, hostname verification y rechazo de redirects están comprobados por inspección de la implementación Android, pero todavía no por una sesión de red real Android↔Windows. Tampoco se adjunta pcap.

## 6. Aislamiento de listeners y APIs mTLS

El middleware compartido `ListenerIsolationMiddleware` enruta por puerto local y prefijo: listener de enrolamiento solo acepta rutas `/v1/enrollment`; el listener principal devuelve 404 para dichas rutas. Se extrajo el middleware de `Program.cs` a una clase reutilizable por producción y pruebas. Las pruebas levantan dos puertos Kestrel loopback y ejecutan rutas reales: `GET /v1/identity` en el puerto de enrolamiento devuelve 404; `POST /v1/enrollment/requests` en el puerto principal devuelve 404; `/v1/identity` en el puerto principal de prueba devuelve 200.

El handshake mTLS se verifica por separado mediante `SslStream` con la misma `ClientCertificatePolicy` de producción. Esto prueba la política de certificado y los rechazos, pero no inicia el `Program.cs` de producción con ambos listeners HTTPS simultáneos.

| Caso | Resultado esperado | Evidencia actual |
|---|---|---|
| Sin certificado → política mTLS | Fallo de handshake | Probado con `SslStream`; rechazado |
| Certificado de CA no confiable → política mTLS | Fallo de handshake | Probado con `SslStream`; rechazado por `ClientCertificatePolicy` |
| Sin certificado → endpoints enrollment de Kestrel de prueba | HTTP permitido solo en rutas enrollment | Kestrel loopback y middleware compartido; probado |
| GET /v1/identity en puerto enrollment | 404 | Kestrel loopback; probado |
| POST /v1/enrollment/requests en puerto principal de prueba | 404 | Kestrel loopback; probado |
| Descargar certificado en Pending | 409, sin cadena | Kestrel HTTP real; probado |
| Descargar certificado en Approved | 200 con cadena exacta | Kestrel HTTP real; probado byte por byte |

La inspección estática no descarta por sí sola rutas alternativas futuras. Las pruebas verifican el middleware y los mapeos reales en Kestrel, pero el harness de rutas usa HTTP loopback, no los dos listeners HTTPS de producción. Por ello el aislamiento funcional de rutas está probado y la validación completa del arranque HTTPS de producción sigue pendiente.

## 7. Trazabilidad y auditoría

El listener registra eventos estructurados sin incluir CSR, nonce, firma PoP, clave privada ni contenido de certificado:

- `CONNECT enrollment accepted`: RequestId, DeviceId, CSR SHA-256 y dirección remota.
- `CONNECT certificate download denied`: RequestId, estado y dirección remota.
- `CONNECT approved certificate downloaded`: RequestId, DeviceId, SHA-256 de la cadena y dirección remota.

La aprobación/rechazo administrativa debe conservar además la salida de la herramienta local y los registros del sistema Windows. Los logs deben almacenarse con ACL restringidas, retención definida, sincronización horaria y protección contra modificación. No registrar tokens, claves ni datos privados.

## 8. Operación en redes independientes

Escenario de aceptación pendiente:

- Tablet Android con LTE, sin Wi-Fi conectado a la LAN del PC.
- Windows en una VPN privada (por ejemplo, una red overlay administrada), listener 7444 y 7443 vinculados a IP privada.
- Host de Windows y certificado servidor deben corresponder al mismo nombre/IP utilizado por Android; el SAN debe cubrir el host exacto.
- Firewall permite solo los puertos privados necesarios desde la VPN; no publicar 7443/7444 directamente en Internet.
- Ejecutar solicitud, aprobación local, polling, descarga Approved, instalación y handshake mTLS.
- Repetir con aprobación denegada, challenge expirado, nonce reutilizado, pin incorrecto y host no autorizado.

No se ha ejecutado todavía una sesión física LTE↔VPN; no se afirma independencia de red probada.

## 9. Hallazgos y acciones de cierre

| ID | Hallazgo | Severidad | Acción requerida |
|---|---|---|---|
| IC-01 | HTTP Pending/Approved/Rejected/Expired probado en Kestrel loopback; falta repetir sobre HTTPS de producción | Media | Integrar ambos listeners HTTPS de `Program.cs` en el harness y verificar respuestas por puerto |
| IC-02 | Aislamiento de rutas probado con middleware compartido en dos puertos Kestrel HTTP; falta validación del arranque HTTPS simultáneo | Media | Prueba de integración contra ambos listeners HTTPS reales |
| IC-03 | Handshake mTLS probado con `SslStream` y política real en TLS 1.2; TLS 1.3 y pinning Android no probados en red | Alta | Ejecutar handshake TLS 1.3 y prueba Android con pin correcto/incorrecto, SAN y redirects |
| IC-04 | Falta prueba E2E LTE Android ↔ Windows VPN | Alta | Ejecutar en tablet y PC reales, adjuntar logs anonimizados |
| IC-05 | El flujo UI de enrolamiento automático está integrado en fuente, pero falta validar UX/lifecycle y recuperación tras cierre de app | Media | Prueba en dispositivo, reanudación de solicitudes pendientes |
| IC-06 | Validar resolución y SAN cuando se use MagicDNS; el control de host Android actualmente admite direcciones privadas numéricas | Media | Probar IP privada VPN y documentar nombre/IP usado |
| IC-07 | CI Windows compila con cuatro advertencias: CS8601 en `EnrollmentRequestStore.cs:105` y CS0162 en `Program.cs:160,233,305` | Media | Revisar nulabilidad y confirmar/documentar ramas intencionalmente inalcanzables sin silenciar advertencias globalmente |

## 10. Resultado de cumplimiento

- **Diseño y controles de fuente:** implementados parcialmente y revisados estáticamente.
- **Bloqueo de certificado antes de aprobación:** probado por HTTP real Kestrel: Pending=409, Approved=200 con cadena exacta, Rejected/Expired=410.
- **Aislamiento de rutas:** probado con Kestrel en dos puertos y middleware compartido; falta ejecutar los dos listeners HTTPS de producción simultáneamente.
- **Política mTLS:** handshake TCP/TLS real con `SslStream`; certificado aprobado aceptado, certificado ausente y CA no confiable rechazados. Prueba ejecutada con TLS 1.2.
- **TLS 1.3/pinning Android:** TLS 1.3 está configurado en producción, pero el handshake no quedó demostrado en CI; pinning/hostname/redirect siguen pendientes de E2E Android.
- **LTE ↔ VPN:** no probado.
- **CI Windows:** SUCCESS; 78/78 pruebas aprobadas; artefacto de evidencia `INFINITY-WINDOWS-COMPANION-TESTS-a90f28752cc4ee6439bc2f4c656ac25c92bc53ac.zip` (Artifact ID `15439926381`).
- **Advertencias de compilación:** 4, registradas como IC-07; no bloquearon el build.
- **Certificación final:** NO APROBADO / PENDIENTE DE EVIDENCIA.

No habilitar RDP, túnel remoto ni transferencia de archivos como parte de esta aceptación. No fusionar PR #95 hasta que todas las puertas de prueba estén verdes y revisadas.
