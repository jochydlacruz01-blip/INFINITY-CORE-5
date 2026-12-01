# INFINITY CONNECT — Runbook de aceptación Android LTE ↔ Windows VPN

**Estado:** procedimiento preparado; NO ejecutado en dispositivos físicos.  
**Objetivo:** comprobar el enrolamiento aprobado y la autenticación mTLS desde una tablet Android usando LTE/SIM mientras Windows está en otra conexión, unidos exclusivamente por una VPN privada.  
**No cubre:** escritorio remoto, túnel RDP, transferencia de archivos ni exposición de puertos a Internet.

## 1. Requisitos previos

- PC Windows con Windows Companion compilado desde un commit identificado y verificado.
- Samsung Galaxy Tab S7 FE LTE (o dispositivo Android de prueba) con la versión de INFINITY CONNECT correspondiente.
- VPN privada instalada y conectada en ambos dispositivos, en cuentas/identidades autorizadas.
- La PC tiene una dirección privada de VPN estable y alcanzable desde la tablet.
- Certificado de servidor emitido por la CA local de INFINITY y SAN que coincida exactamente con el host/IP configurado en Android.
- CA pública y fingerprint SHA-256 entregados a Android por un canal separado y verificados por comparación fuera de banda.
- Hora automática habilitada en ambos dispositivos.
- Backup del registro de dispositivos, CA y almacén de solicitudes; clave privada CA permanece en Windows y protegida por ACL.

## 2. Límites de red obligatorios

1. No crear reglas de port-forwarding en router ni publicar 7443/7444 en Internet.
2. No permitir conexiones entrantes desde interfaces públicas, Wi-Fi de terceros ni rangos completos de Internet.
3. Restringir Windows Firewall para que los puertos configurados de Companion sean accesibles solo por la interfaz/subred VPN autorizada y, cuando sea posible, por la IP VPN de la tablet.
4. Verificar que el listener de enrolamiento está enlazado a la dirección privada configurada. Revisar también que el listener principal, aunque use ListenAnyIP en la implementación actual, quede efectivamente limitado por Windows Firewall a la interfaz/subred VPN autorizada.
5. Mantener RDP/túnel remoto y FileTransfer deshabilitados. No abrir 3389 ni puertos auxiliares.
6. No usar certificados de producción ni datos personales reales durante la primera prueba; usar un dispositivo de prueba y una solicitud identificable.

## 3. Preparación de Windows

Registrar antes de comenzar, sin publicar secretos:

- Commit SHA del Companion y versión del servicio.
- Dirección VPN privada de Windows.
- Puerto principal y puerto de enrolamiento configurados.
- SAN DNS/IP del certificado servidor.
- SHA-256 del certificado servidor y fingerprint SHA-256 de la CA pública.
- Estado de Windows Firewall y nombres de las reglas limitadas a VPN.
- Confirmación de que los puertos no están publicados en el router ni accesibles desde la interfaz pública.

Comprobar que el certificado servidor está vigente, contiene EKU Server Authentication, tiene clave privada disponible para el servicio y su SAN cubre exactamente el host que Android usará. No desactivar la validación del nombre del host para hacer pasar una prueba.

Crear un desafío nuevo desde la herramienta administrativa existente. No reutilizar desafíos ni nonces anteriores. Transferir a Android solo el desafío y el certificado CA público; verificar el fingerprint CA por canal independiente.

## 4. Preparación de Android

1. Conectar la tablet a la misma VPN privada que Windows.
2. Desactivar Wi-Fi y confirmar que el acceso a Internet sale por LTE/SIM.
3. Confirmar que la tablet tiene una dirección VPN privada y que la ruta a la dirección VPN de Windows está activa.
4. Configurar en INFINITY CONNECT la dirección privada VPN de Windows y el puerto de enrolamiento.
5. Confirmar que el host/certificado coincide con el SAN y que el pin SHA-256 corresponde al certificado servidor esperado.
6. No aceptar avisos de certificado, no instalar CA desconocidas y no desactivar pinning/hostname verification.

## 5. Prueba positiva de enrolamiento

1. Enviar una única solicitud nueva desde Android.
2. Confirmar en Windows que aparece Pending y que el log estructurado contiene RequestId, DeviceId, CSR SHA-256 y dirección remota, sin incluir CSR, nonce, PoP ni claves.
3. Antes de aprobar, consultar el estado desde Android y confirmar Pending. La descarga de certificado debe estar bloqueada (HTTP 409); no debe instalarse ninguna cadena.
4. Aprobar manualmente la solicitud en Windows usando el flujo administrativo ya existente.
5. Confirmar Approved en el registro local de Windows.
6. Android consulta el estado, descarga la cadena aprobada, valida CA, fingerprint, vigencia, EKU/KeyUsage y correspondencia de clave pública con Android Keystore.
7. Android ejecuta la verificación mTLS contra el listener principal.
8. Confirmar que la identidad del dispositivo coincide con el registro aprobado y que solo se concede la capacidad de identidad actualmente permitida.
9. Guardar hora UTC, RequestId, SHA del Companion, resultado de cada paso y logs anonimizados.

## 6. Pruebas negativas obligatorias

Ejecutar con solicitudes/dispositivos de prueba separados y registrar el resultado:

| Caso | Acción | Resultado esperado |
|---|---|---|
| Aprobación pendiente | Intentar descargar cadena antes de aprobar | HTTP 409; ningún certificado instalado |
| Rechazo administrativo | Rechazar una solicitud y consultar descarga | HTTP 410; sin cadena |
| Solicitud expirada | Dejar vencer un desafío/solicitud de prueba | Rechazo; no emitir ni instalar certificado |
| CA/pin incorrecto | Probar con fingerprint distinto en un entorno controlado | Android aborta antes de confiar en el servidor |
| SAN/hostname incorrecto | Usar un nombre que no figure en SAN | Fallo de hostname verification |
| Sin certificado cliente | Conectar al listener principal sin certificado | Fallo de handshake mTLS |
| Certificado no confiable | Presentar certificado de CA ajena | Fallo de handshake mTLS |
| Rutas cruzadas | Llamar endpoint de identidad en puerto enrollment y endpoint enrollment en puerto principal | HTTP 404 cuando la conexión TLS del listener principal se autentica correctamente |
| Redirección | Simular respuesta 3xx en entorno controlado | Android no sigue la redirección ni acepta éxito |
| Pérdida de VPN/LTE | Interrumpir temporalmente conectividad y restaurarla durante el polling | Actualmente la reanudación tras cierre de proceso/pérdida de red no está implementada; registrar la limitación y NO aprobar aceptación hasta implementar y probar recuperación por RequestId sin reenviar el challenge |

No generar deliberadamente certificados maliciosos ni manipular CA de producción. Las pruebas negativas se realizan con certificados y solicitudes desechables.

## 7. Criterios de aprobación

La prueba física se considera aprobada únicamente si:

- La tablet está realmente en LTE con Wi-Fi desactivado y Windows usa otra red física.
- Ambos extremos alcanzan la VPN privada; no existe acceso directo por IP pública.
- El certificado servidor y SAN se validan sin excepciones.
- La solicitud permanece Pending hasta aprobación manual.
- La descarga previa a aprobación no entrega material.
- La descarga posterior entrega la cadena exacta aprobada y Android la vincula a su clave no exportable.
- mTLS acepta el dispositivo aprobado y rechaza ausencia de certificado y CA no confiable.
- Las rutas de enrolamiento y principal permanecen aisladas.
- La capacidad efectiva se limita a identidad; RDP y transferencia siguen deshabilitados.
- No aparecen secretos ni material criptográfico sensible en logs.
- Se conserva evidencia reproducible con fecha UTC, versiones, SHA y resultados.

Cualquier incumplimiento bloquea la aceptación. No se relajan TLS, pinning, SAN, firewall ni políticas para conseguir un resultado verde. La reanudación segura del polling tras pérdida de red/cierre de proceso (hallazgo IC-08 del informe de seguridad) debe implementarse y probarse antes de declarar aprobada la aceptación LTE↔VPN.

## 8. Plantilla de evidencia (sin secretos)

- Fecha/hora UTC:
- Commit SHA Companion:
- Versión Android / versión app:
- Modelo Android y versión del sistema:
- Operador VPN / versión:
- Windows VPN IP (puede anonimizarse parcialmente en el informe):
- Tablet VPN IP (puede anonimizarse parcialmente):
- Wi-Fi desactivado y LTE confirmado: Sí/No
- Fingerprint CA verificado fuera de banda: Sí/No
- SAN coincide: Sí/No
- RequestId (identificador de prueba):
- Pending bloqueó descarga: Sí/No
- Aprobación manual confirmada: Sí/No
- Cadena aprobada instalada: Sí/No
- mTLS autorizado aceptado: Sí/No
- Sin certificado rechazado: Sí/No
- CA no confiable rechazada: Sí/No
- Rutas cruzadas rechazadas: Sí/No
- RDP y FileTransfer deshabilitados: Sí/No
- Incidencias / logs anonimizados:

**Nunca adjuntar:** claves privadas, contraseñas, tokens, CSR completo, nonce, firma PoP, PFX, certificado cliente privado ni archivos de CA privada.
