# INFINITY CONNECT — Informe de aseguramiento de enrolamiento y certificados

**Estado del documento:** informe técnico intermedio; NO constituye certificación ni aceptación final.  
**Repositorio:** `jochydlacruz01-blip/INFINITY-CORE-5`  
**Rama:** `INFINITY-RECOVERY-CONNECT`  
**PR:** #95 (abierto; no fusionado)  
**Commit de referencia al crear este informe:** `2d114b24879c3494facc43e6b35c65485a935d40`  
**Fecha de revisión:** 2026-11-30

## 1. Dictamen ejecutivo

La implementación contiene controles de enrolamiento separado, aprobación administrativa en Windows, emisión condicionada, TLS 1.3, pinning del certificado servidor, desafío firmado, PoP de la clave Android y verificación mTLS posterior. Se integró en Android una interfaz inicial que permite importar el certificado público de CA y el desafío firmado, iniciar la solicitud, consultar su estado y descargar/instalar la cadena únicamente después de que Windows informe `approved`.

**No se declara cumplimiento integral.** La ejecución CI de este commit debe terminar y las pruebas HTTP de integración, captura de negociación TLS y prueba física LTE↔VPN aún deben completarse. No se dispone de evidencia de captura de paquetes ni de una sesión real entre la tablet y un PC Windows en redes independientes. La certificación final queda bloqueada hasta esas pruebas.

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

**Límite de evidencia:** estas pruebas prueban el almacén; no sustituyen una prueba HTTP de extremo a extremo que invoque el endpoint real antes/después de la aprobación. Esa prueba sigue pendiente y es condición de cierre.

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

**Evidencia pendiente:** no se ha capturado una negociación TLS real (por ejemplo, logs de handshake controlados o captura de red). La configuración de código no se presenta como prueba de una sesión ejecutada.

## 6. Aislamiento de listeners y APIs mTLS

El middleware enruta por puerto local y prefijo: listener de enrolamiento solo acepta rutas `/v1/enrollment`; el listener principal devuelve 404 para dichas rutas. El listener principal solicita certificado cliente en el handshake y aplica validación de CA/registro/revocación.

| Caso | Resultado esperado | Evidencia actual |
|---|---|---|
| Sin certificado → listener principal | Fallo TLS / conexión rechazada | Configuración observada; prueba funcional pendiente |
| Certificado inválido/revocado → principal | Fallo de validación TLS | Política y CI de Windows; prueba handshake pendiente |
| Sin certificado → endpoint enrollment | HTTPS permitido solo en rutas enrollment | Configuración observada |
| GET /v1/identity en puerto enrollment | 404 | Middleware observado; prueba HTTP pendiente |
| POST /v1/enrollment/requests en puerto principal | 404 o fallo de handshake sin mTLS | Middleware observado; prueba HTTP pendiente |
| Descargar certificado en Pending | 409, sin cuerpo de certificado | Gate de endpoint y prueba unitaria de almacén; integración HTTP pendiente |
| Descargar certificado en Approved | 200 con cadena aprobada | Gate observado; integración HTTP pendiente |

La inspección estática no descarta por sí sola rutas alternativas futuras. Las pruebas de integración de ambos listeners son una puerta obligatoria antes de certificar aislamiento.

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
| IC-01 | Falta prueba HTTP real de bloqueo de descarga en Pending y éxito en Approved | Alta | TestServer/servidor Kestrel de integración con endpoint real |
| IC-02 | Falta prueba funcional de aislamiento cruzado de puertos | Alta | Pruebas TLS/HTTP para rutas de ambos listeners |
| IC-03 | Falta evidencia de handshake TLS 1.3 y pinning en dispositivo real | Alta | Captura de logs/pcap y pruebas de pin erróneo, expiración y redirect |
| IC-04 | Falta prueba E2E LTE Android ↔ Windows VPN | Alta | Ejecutar en tablet y PC reales, adjuntar logs anonimizados |
| IC-05 | El flujo UI de enrolamiento automático está integrado en fuente, pero falta validar UX/lifecycle y recuperación tras cierre de app | Media | Prueba en dispositivo, reanudación de solicitudes pendientes |
| IC-06 | Validar resolución y SAN cuando se use MagicDNS; el control de host Android actualmente admite direcciones privadas numéricas | Media | Probar IP privada VPN y documentar nombre/IP usado |

## 10. Resultado de cumplimiento

- **Diseño y controles de fuente:** implementados parcialmente y revisados estáticamente.
- **Bloqueo de certificado antes de aprobación:** respaldado por endpoint y pruebas unitarias del almacén; falta prueba HTTP del endpoint.
- **TLS 1.3/pinning/challenge/redirect:** configuración y lógica presentes; falta evidencia de handshake y pruebas negativas ejecutadas.
- **Aislamiento mTLS:** configuración presente; falta prueba funcional de puertos.
- **LTE ↔ VPN:** no probado.
- **Certificación final:** NO APROBADO / PENDIENTE DE EVIDENCIA.

No habilitar RDP, túnel remoto ni transferencia de archivos como parte de esta aceptación. No fusionar PR #95 hasta que todas las puertas de prueba estén verdes y revisadas.
