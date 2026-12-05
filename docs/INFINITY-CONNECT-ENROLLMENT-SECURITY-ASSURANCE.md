# INFINITY CONNECT — Informe de aseguramiento de enrolamiento y certificados

**Estado del documento:** informe técnico intermedio; NO constituye certificación ni aceptación final.  
**Repositorio:** `jochydlacruz01-blip/INFINITY-CORE-5`  
**Rama:** `INFINITY-CONNECT-RECOVERY-INTEGRATION`  
**PR:** #97 (Draft, abierto; no fusionado)  
**Commit de referencia de CI:** `0aa04a8c314e9451a367038d4b12ccd40a27bb4c`  
**Workflow Windows anterior:** [run 46548988937](https://github.com/jochydlacruz01-blip/INFINITY-CORE-5/actions/runs/46548988937) — SUCCESS, 78 pruebas aprobadas.  
**Primera ejecución HTTPS:** [run 46549525780](https://github.com/jochydlacruz01-blip/INFINITY-CORE-5/actions/runs/46549525780) — FAILURE: build correcto, 78 pruebas aprobadas y 1 fallida. La prueba de aislamiento intentó acceder al listener principal sin certificado cliente; el listener mTLS la rechazó durante el handshake TLS, antes de llegar al middleware.  
**Corrección aplicada:** `a4c1335a9113a00394106b6d0da0d380628d369b` actualiza esa prueba para presentar un certificado autorizado en el listener principal.  
**Revalidación HTTPS/TLS 1.3:** [run 46549814137](https://github.com/jochydlacruz01-blip/INFINITY-CORE-5/actions/runs/46549814137) — SUCCESS; 79 pruebas aprobadas, 0 fallidas, 0 omitidas.  
**Revisión de advertencias y regresión Companion:** [run 46550275760](https://github.com/jochydlacruz01-blip/INFINITY-CORE-5/actions/runs/46550275760) — SUCCESS; compilación correcta, 79 pruebas aprobadas, 0 fallidas, 0 omitidas. El log de compilación no contiene advertencias `CS8601` ni `CS0162`.  
**Fecha de revisión:** 2026-12-05

## 1. Dictamen ejecutivo

La implementación contiene controles de enrolamiento separado, aprobación administrativa en Windows, emisión condicionada, TLS 1.3 configurado en producción, pinning del certificado servidor, desafío firmado, PoP de la clave Android y verificación mTLS posterior. Se añadieron pruebas HTTP reales con Kestrel para los endpoints de enrolamiento y aislamiento de rutas, además de pruebas de handshake TLS con `SslStream` que reutilizan la política de certificados de producción.

**Resultado CI actualizado:** `46549814137` compiló y aprobó 79/79 pruebas con ambos listeners Kestrel HTTPS restringidos a TLS 1.3. La prueba valida rutas cruzadas, identidad con certificado autorizado y rechazo de conexiones al listener mTLS sin certificado y con certificado de CA no confiable. La ejecución posterior `46550275760`, sobre commit `2cf24df0d1cbf59816f1832a9658cca7bb514a50`, volvió a compilar y aprobó 79/79 pruebas. La inspección de su log de build no encontró las advertencias `CS8601` ni `CS0162` que aparecían anteriormente; por tanto, esas cuatro advertencias ya no se observaron en esta ejecución. Esta evidencia prueba los listeners Kestrel del harness, no el arranque integral de `Program.cs` de producción ni una sesión física LTE↔VPN.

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

El middleware compartido `ListenerIsolationMiddleware` enruta por puerto local y prefijo: listener de enrolamiento solo acepta rutas `/v1/enrollment`; el listener principal devuelve 404 para dichas rutas. Se extrajo el middleware de `Program.cs` a una clase reutilizable por producción y pruebas. Las pruebas levantan dos puertos Kestrel loopback, ambos con HTTPS/TLS 1.3: listener de enrolamiento sin certificado cliente y listener principal con certificado cliente obligatorio y la política `ClientCertificatePolicy` real. La batería quedó aprobada en CI: run `46549814137` SUCCESS, 79/79 pruebas; la regresión posterior `46550275760` también SUCCESS, 79/79. El cliente de aislamiento presenta un certificado autorizado al listener principal, permitiendo comprobar que `POST /v1/enrollment/requests` llega al middleware y devuelve 404, mientras `GET /v1/identity` en enrolamiento devuelve 404. El endpoint `/v1/identity` del listener principal devuelve 200 con certificado autorizado. La prueba adicional intenta el listener principal sin certificado y con certificado de CA no confiable y espera fallo de transporte/handshake. La primera ejecución reveló que el test antiguo sin certificado nunca podía llegar al middleware; se corrigió en `a4c1335`. La revalidación posterior aprobó ambos listeners HTTPS/TLS 1.3 en CI.

El handshake mTLS se verifica por separado mediante `SslStream` con la misma `ClientCertificatePolicy` de producción. Además, el harness ahora inicia dos listeners Kestrel HTTPS simultáneos con TLS 1.3 y los modos de certificado de producción. La configuración de ambos endpoints se restringe a TLS 1.3 en servidor y cliente, de modo que una respuesta HTTP exitosa demuestra que se negoció TLS 1.3; los intentos sin certificado o con CA no confiable deben fallar antes de HTTP. Esta batería fue aprobada por el workflow `46549814137` (79/79) y volvió a pasar en `46550275760` (79/79). El harness usa los mismos componentes de política y endpoint, pero no arranca el `Program.cs` completo del servicio Windows.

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

## 8. Persistencia y recuperación del enrolamiento Android

**Actualización de implementación en `0aa04a8c314e9451a367038d4b12ccd40a27bb4c`:** Android ya dispone de un checkpoint privado cifrado con AES-256-GCM y clave no exportable de Android Keystore. El checkpoint vincula por AAD la identidad inmutable de la solicitud (RequestId, DeviceId, hash CSR, Companion ID, expiración del desafío, URL/puerto de enrolamiento, pin del servidor, pin CA y alias de clave cliente). El cuerpo POST original se conserva cifrado; no se serializa la clave privada ni se guarda CSR/nonce/PoP en claro.

Antes del primer efecto de red se confirma el checkpoint y se programa `InfinityConnectEnrollmentResumeWorker` con WorkManager. Tras reinicio de proceso, el worker consulta primero el RequestId exacto en el listener de enrolamiento. Solo puede enviar el cuerpo POST original si el checkpoint sigue en `SUBMITTING`, el servidor no encuentra esa solicitud y el desafío de un solo uso continúa vigente. Si el servidor ya aceptó la solicitud, no reenvía el desafío: actualiza el checkpoint a `PENDING` y consulta el estado. Descarga el certificado únicamente con estado autenticado `approved`, valida e instala la cadena mediante el instalador idempotente y persiste el estado UI terminal antes de borrar el checkpoint. Los fallos de red/timeout/HTTP 429/5xx usan reintento acotado de WorkManager; fallos TLS, pin, identidad, URL, certificado o estado no válido fallan cerrados.

La pantalla conserva el RequestId y ofrece consulta manual del estado. El worker automático proporciona recuperación tras interrupción del proceso/red, siempre ligada al mismo RequestId y al cuerpo cifrado original. El test `InfinityConnectEnrollmentRecoveryPolicyTest` cubre que el challenge no se reenvía cuando ya existe solicitud en servidor, cuando el stage no es `SUBMITTING` o cuando el challenge expiró.

**Evidencia disponible:** compilación, tests unitarios, Lint, ensamblado APK/AAB sin firma de producción y verificación de payload nativo completados en el workflow Android del commit indicado. No se debe presentar esa evidencia CI como prueba de reinicio forzado, interrupción LTE↔VPN ni operación real de Android Keystore en la tablet física.

**Pendiente para cerrar IC-08:** pruebas instrumentadas/operativas en Galaxy Tab S7 FE que maten el proceso en los puntos previos y posteriores al POST, interrumpan/restauren conectividad durante polling, confirmen que el RequestId no cambia ni se duplica y comprueben instalación única tras aprobación. Mantener secretos y datos criptográficos fuera de logs/evidencias. La tablet no estuvo disponible durante esta validación; por tanto, IC-08 queda implementado en fuente y cubierto parcialmente por tests de política/CI, pero NO aceptado físicamente.

No persistir CSR completo, nonce, firma PoP, token de sesión, clave privada ni material de CA en claro. La clave Android permanece en Android Keystore.

## 9. Operación en redes independientes

Escenario de aceptación pendiente:

- Tablet Android con LTE, sin Wi-Fi conectado a la LAN del PC.
- Windows en una VPN privada (por ejemplo, una red overlay administrada), listener 7444 y 7443 vinculados a IP privada.
- Host de Windows y certificado servidor deben corresponder al mismo nombre/IP utilizado por Android; el SAN debe cubrir el host exacto.
- Firewall permite solo los puertos privados necesarios desde la VPN; no publicar 7443/7444 directamente en Internet.
- Ejecutar solicitud, aprobación local, polling, descarga Approved, instalación y handshake mTLS.
- Repetir con aprobación denegada, challenge expirado, nonce reutilizado, pin incorrecto y host no autorizado.

No se ha ejecutado todavía una sesión física LTE↔VPN; no se afirma independencia de red probada.

## 10. Hallazgos y acciones de cierre

| ID | Hallazgo | Severidad | Acción requerida |
|---|---|---|---|
| IC-01 | Estados HTTP y dos listeners HTTPS/TLS 1.3 probados en Kestrel; 79/79 pruebas aprobadas en runs 46549814137 y 46550275760 | Media | Evaluar arranque completo del servicio y pruebas físicas de red |
| IC-02 | Aislamiento de rutas en ambos listeners Kestrel HTTPS/TLS 1.3 aprobado en CI; 79/79 pruebas | Media | Confirmar también el arranque completo de producción y firewall en equipo real |
| IC-03 | Kestrel TLS 1.3 y aceptación/rechazo mTLS aprobados en CI; pinning Android/SAN/redirect aún sin prueba de red física | Alta | Ejecutar pruebas Android de pin correcto/incorrecto, SAN y redirects |
| IC-04 | Falta prueba E2E LTE Android ↔ Windows VPN | Alta | Ejecutar en tablet y PC reales, adjuntar logs anonimizados |
| IC-05 | El flujo UI de enrolamiento automático está integrado en fuente, pero falta validar UX/lifecycle y recuperación tras cierre de app | Media | Prueba en dispositivo, reanudación de solicitudes pendientes |
| IC-06 | Validar resolución y SAN cuando se use MagicDNS; el control de host Android actualmente admite direcciones privadas numéricas | Media | Probar IP privada VPN y documentar nombre/IP usado |
| IC-07 | Cuatro advertencias anteriores (CS8601 y tres CS0162) corregidas en código; el log de build del run 46550275760 no muestra esas advertencias | Baja | Mantener análisis de warnings en futuras compilaciones y evitar supresiones globales |\n| IC-08 | Checkpoint AES-GCM + Android Keystore y worker WorkManager de recuperación por RequestId implementados; cobertura unitaria de política y CI aprobada | Media | Pruebas físicas/instrumentadas de process death, cambio LTE↔VPN, no duplicación e instalación idempotente en la tablet

## 11. Resultado de cumplimiento

- **Diseño y controles de fuente:** implementados parcialmente y revisados estáticamente.
- **Bloqueo de certificado antes de aprobación:** probado por HTTP real Kestrel: Pending=409, Approved=200 con cadena exacta, Rejected/Expired=410.
- **Aislamiento de rutas:** dos listeners Kestrel HTTPS/TLS 1.3 probados y aprobados en CI (79/79).
- **Política mTLS:** handshake TCP/TLS real con `SslStream`; certificado aprobado aceptado, certificado ausente y CA no confiable rechazados. Prueba ejecutada con TLS 1.2.
- **TLS 1.3:** negociación demostrada por requests exitosas con Kestrel y HttpClient restringidos a TLS 1.3; pinning/hostname/redirect Android siguen pendientes de prueba física E2E.
- **Recuperación Android:** implementada en fuente mediante checkpoint AES-GCM/Keystore y WorkManager; política unitaria incluida. No se ha demostrado todavía con cierre forzado ni LTE↔VPN físico; IC-08 sigue abierto para aceptación.
- **CI actual del commit `0aa04a8`:** PR Verification run `47533912392` SUCCESS; FreeRDP ARM64 run `47533912401` SUCCESS; Windows Companion run `47533912533` SUCCESS; Android closeout run `47533912784` SUCCESS. El job Android completó tests, compilación, Lint, APK DEBUG, APK RELEASE sin firma de producción, AAB sin firma y verificación de payload nativo. Los artefactos son evidencia técnica, no una versión firmada lista para distribución.
- **Advertencias de compilación:** las cuatro advertencias observadas anteriormente no aparecen en el log de compilación de run 46550275760; continuar vigilando regresiones.
- **Certificación final:** NO APROBADO / PENDIENTE DE EVIDENCIA.

No habilitar RDP, túnel remoto ni transferencia de archivos como parte de esta aceptación. No fusionar PR #95 hasta que todas las puertas de prueba estén verdes y revisadas.
