# INFINITY CONNECT — Windows Companion

## Implemented Windows components

- Windows Service Control Manager host with controlled startup and graceful shutdown.
- WPF administrative console: service status/start/stop, device inventory, certificate approval, block, re-enable and terminal revocation.
- TLS 1.3 with mandatory client-certificate authentication.
- Local-console enrollment CA, CSR issuance, explicit device approval and certificate revocation.
- Machine authorization registry with SYSTEM/Administrators write ACLs; runtime authorization checks are read-only. Permanent certificate approval/block/enable/revocation is local elevated-console-only.
- Runtime last-seen updates open the pre-provisioned metadata key for value writes and do not recreate it or rewrite its DACL.
- ProgramData storage is split into Configuration (PFX/DPAPI read material), Audit (append/rotation) and Transfers (per-device payloads).
- Short-lived in-memory sessions bound to an approved client certificate and explicit capabilities.
- Session heartbeat with a sliding 15-minute expiry; invalid token/certificate and expired sessions fail closed.
- Administrator-controlled, default-deny remote capability policy.
- RDP WebSocket tunnel upstream fixed to 127.0.0.1:3389.
- Managed file-transfer store with per-device ownership, size/hash validation and authenticated endpoints.
- Active operation leases cancelled on session/device revocation and expiry.
- Persistent bounded audit trail without bearer tokens, private keys, screen content or file contents.

These are source-level capabilities, not proof of physical interoperability or production readiness. The actual Samsung tablet ↔ Windows PC test matrix remains a release gate. Keep remote desktop and file transfer disabled until the exact Android/Windows SHAs pass physical validation.

## Build and test

Run from the repository root on Windows with .NET 8 SDK:

```powershell
dotnet test .\windows\Infinity.WindowsCompanion.Tests\Infinity.WindowsCompanion.Tests.csproj --configuration Release
dotnet publish .\windows\Infinity.WindowsCompanion\Infinity.WindowsCompanion.csproj --configuration Release --runtime win-x64 --self-contained true --output .\artifacts\infinity-windows-companion
dotnet publish .\windows\Infinity.WindowsCompanion.Desktop\Infinity.WindowsCompanion.Desktop.csproj --configuration Release --runtime win-x64 --self-contained true --output .\artifacts\infinity-windows-companion-desktop
```

Android CONNECT JVM unit tests (source validation only; this does not assemble or publish an APK):

```bash
gradle :app:testDebugUnitTest --stacktrace
```

The GitHub Actions workflow `INFINITY CONNECT Android Unit Tests` runs this task on the hardening branch and the INFINITY 0.11 pull request. The separate APK workflow remains disabled.

## Install the Windows service

Use an elevated PowerShell 7.4+ session. Supply the publish directory and a PFX with a valid TLS server certificate. The installer:

1. Copies binaries to Program Files and separates ProgramData into protected `Configuration`, `Audit` and `Transfers` directories. The PFX and DPAPI ciphertext are stored only under `Configuration`; audit rotation and file transfers never write into that directory.
2. Protects the PFX password using machine-scope Windows DPAPI; plaintext is not stored in the registry or a configuration file. The installer provisions explicit service-SID ACLs: Configuration Read, Audit Modify, Transfers FullControl, Program Files Read/Execute, and shared ProgramData traversal only. **This does not reduce LocalSystem privileges**: the process still runs as LocalSystem, so these ACLs are preparatory boundaries, not proof of least-privilege execution. Effective access must be tested with a real SCM service token before any account migration.
3. Requires an explicit private/VPN bind address assigned to a local interface and a stable non-empty device GUID.
4. Installs the service as LocalSystem with manual startup; it remains stopped unless `-StartService` is explicitly supplied.
5. Configures SCM recovery actions (restart after 5, 15 and 60 seconds) for a service that is explicitly started.
6. Accepts only `LocalSubnet` or explicit private/VPN IP addresses for the firewall remote scope; broad aliases, DNS names, public, loopback and link-local addresses are rejected. No inbound firewall rule is created unless `-StartService` is supplied.

```powershell
.\windows\scripts\Install-INFINITYCompanion.ps1 `
  -PublishDirectory .\artifacts\infinity-windows-companion `
  -ServerCertificatePfx C:\Secure\infinity-server.pfx `
  -BindAddress 192.168.1.20 `
  -CertificateHostName 192.168.1.20 `
  -DeviceId 11111111-1111-4111-8111-111111111111 `
  -Port 7443 `
  -RemoteAddress LocalSubnet
```

The command above only installs the service and leaves it stopped. After the security review, activate it explicitly with `-StartService` (and use the narrowest private/VPN peer address scope possible):

```powershell
.\windows\scripts\Install-INFINITYCompanion.ps1 `
  -PublishDirectory .\artifacts\infinity-windows-companion `
  -ServerCertificatePfx C:\Secure\infinity-server.pfx `
  -BindAddress 192.168.1.20 `
  -CertificateHostName 192.168.1.20 `
  -DeviceId 11111111-1111-4111-8111-111111111111 `
  -Port 7443 `
  -RemoteAddress 100.64.12.34 `
  -StartService
```

`-StartService` is an explicit activation step, not approval to enable remote display, input or file transfer; those capabilities remain disabled by default.

## Puerta de autorización administrativa obligatoria

INFINITY CONNECT aplica una política de **denegar por defecto**. La emisión de un certificado Android, conocer la IP del PC, estar conectado a la misma LAN/VPN o aceptar un diálogo en Android nunca autoriza por sí solo el acceso al Companion.

1. **Autenticación mutua obligatoria:** Kestrel exige un certificado cliente válido mediante TLS 1.3. Un cliente sin certificado válido no completa la autenticación TLS.
2. **Aprobación individual del administrador:** el certificado debe figurar como `approved` en el registro protegido de Windows. La aprobación se realiza únicamente desde la consola local elevada con `--approve-client-cert`; emitir el certificado no lo aprueba. El servicio solo consulta el registro y no puede aprobar dispositivos.
3. **Comprobación continua:** el Companion vuelve a comprobar la autorización en cada petición HTTP. Los dispositivos bloqueados o revocados pierden el acceso; sus sesiones y operaciones activas se desactivan/cancelan mediante el monitor de revocación.
4. **Permisos remotos separados:** `remote.display` y `remote.input` requieren que el administrador habilite conjuntamente `INFINITY_ENABLE_REMOTE_DISPLAY=true` y `INFINITY_ENABLE_REMOTE_INPUT=true`. `file.transfer` requiere por separado `INFINITY_ENABLE_FILE_TRANSFER=true`. Los valores ausentes o distintos de `true` se interpretan como deshabilitados.
5. **Consentimiento adicional:** Android también debe solicitar consentimiento explícito para crear una sesión. Ese consentimiento no puede ampliar los permisos que Windows haya habilitado.
6. **Concesión individual por dispositivo:** después de aprobar el certificado, el administrador concede los permisos de ese equipo desde una consola Windows elevada. Los dispositivos ya registrados y los metadatos antiguos no reciben permisos remotos automáticamente.
7. **Revocación administrativa:** bloquear o revocar un certificado se hace desde la consola elevada. La revocación terminal no se puede revertir: se debe emitir un certificado nuevo y aprobarlo de nuevo.

### Administrar permisos por dispositivo

Ejecuta estos comandos desde PowerShell elevado, en el directorio donde está publicado `Infinity.WindowsCompanion.exe`. Usa la huella SHA-256 completa mostrada por `--list-authorized-devices`:

```powershell
# Ver dispositivos y permisos actuales
.\Infinity.WindowsCompanion.exe --list-authorized-devices

# Conceder pantalla remota + entrada, y transferencia de archivos
.\Infinity.WindowsCompanion.exe --set-device-capabilities <SHA256> remote.display,remote.input,file.transfer

# Conceder solamente transferencia de archivos
.\Infinity.WindowsCompanion.exe --set-device-capabilities <SHA256> file.transfer

# Retirar todos los permisos remotos de ese dispositivo
.\Infinity.WindowsCompanion.exe --clear-device-capabilities <SHA256>
```

Solo se aceptan `remote.display`, `remote.input` y `file.transfer`; pantalla y entrada son inseparables. `identity.read` es la capacidad básica y no se incluye en la lista de permisos configurables. El permiso efectivo es la intersección entre el límite global de la máquina y la concesión del dispositivo. El endpoint de identidad informa las capacidades efectivas de ese certificado, no las de otros dispositivos. Al retirar un permiso, el servicio recibe una señal local y también revisa el estado periódicamente; invalida las sesiones del dispositivo y cancela sus operaciones activas para evitar que un token anterior conserve permisos. Una nueva sesión requiere consentimiento Android y vuelve a comprobar las concesiones actuales.

**Regla de seguridad:** un certificado emitido pero no aprobado no obtiene acceso; un dispositivo aprobado sin capacidades remotas solo puede usar la identidad básica; ninguna capacidad remota se concede por una petición del cliente. Las variables de política son configuración administrativa de la máquina y se cargan al iniciar el Companion; después de cambiarlas, reinicia el servicio de forma controlada para aplicar la nueva política. Mantén el servicio detenido hasta completar las pruebas de aceptación y no configures exposición pública ni reenvío de puertos RDP.

The PFX must include a current TLS server-auth certificate with its private key, an ECDSA public key of at least 256 bits or RSA of at least 2048 bits, and a non-SHA-1/MD5 certificate signature. Its SAN must match the host/IP used by Android. Android first validates the chain with the platform trust store. If that fails, it may use only a separately imported private root CA: the user selects the CA certificate in DER format and manually enters its SHA-256 fingerprint; the app requires a current self-signed CA certificate with CA:TRUE, keyCertSign and a strong supported key. The exact TLS leaf SHA-256 fingerprint remains mandatory, and the default HTTPS hostname verifier remains enabled. Importing a CA does not disable PKIX validation, certificate-purpose checks or hostname verification; a missing, invalid, expired or mismatched CA fails closed. Keep the server leaf pin separate from the private root CA fingerprint. The Android enrollment CA used to issue client certificates is a distinct trust role and must not be confused with the TLS server CA. The installer does not create router port forwarding or expose TCP/3389. The Companion endpoint is not activated by default. For access across different networks, first establish a separately reviewed private VPN and bind to its private interface. Do not use a public bind address.

The desktop console is published separately as `INFINITY-WINDOWS-COMPANION-DESKTOP-win-x64`. It requests elevation because approval, blocking, enabling and revocation are local administrator operations.

Uninstall without deleting authorization/audit data:

```powershell
.\windows\scripts\Uninstall-INFINITYCompanion.ps1
```

To additionally delete the protected PFX/password copies, pass `-RemoveProtectedPassword`. The CA private key, authorization registry and audit history are intentionally preserved; removal of those trust records must be a separate reviewed operation.

## Security boundary and remaining acceptance

- LocalSystem is still used by this initial service package because the current registry and enrollment CA ACLs are explicitly provisioned for SYSTEM/Administrators. The installer now defaults to manual startup and leaves the service stopped; a dedicated virtual service identity remains a hardening follow-up before broad production deployment.
- Local administrators and SYSTEM remain trusted principals. Keep the Windows host patched and limit local administrator access.
- Sessions are in-memory and intentionally not restored after service restart. Android must re-authenticate the pinned Windows identity and create a fresh session after restart; an old bearer token is never replayed.
- SCM recovery restarts the Windows service after unexpected termination. It does not silently restore desktop-control or file-transfer operations.
- Android reconnect policy is bounded (1, 2, 4, 8, 16 seconds) and must not retry authentication, user-cancelled or invalid-configuration failures. The policy is not a substitute for the physical reconnect acceptance test.
- The native RDP engine and tablet/PC physical handshake still require the documented device acceptance gate. Remote display/input/file transfer remain default-deny.

## Service identity access matrix

The source-derived permission inventory, exact runtime operations, migration blockers and candidate virtual-service-account ACL model are maintained in [SECURITY-SERVICE-IDENTITY-MATRIX.md](./SECURITY-SERVICE-IDENTITY-MATRIX.md). It is a design document only: the service remains LocalSystem until effective access tests under the candidate identity pass in Windows CI.

### Protección de la clave privada de la CA local

La inicialización de la CA local aplica una ACL protegida a la clave CNG de máquina: únicamente
`NT AUTHORITY\SYSTEM` y `BUILTIN\Administrators` reciben control total. La inicialización vuelve a aplicar y verificar
esa ACL cuando la CA ya existe; si el proveedor de claves no permite confirmar la restricción,
la operación falla cerrada. La prueba Windows
`EnrollmentAuthorityPrivateKeyIsRestrictedToSystemAndAdministrators`
comprueba el descriptor persistido. Esta medida no sustituye la validación de permisos efectivos
en un PC Windows real.

### Inventario de accesos y validación pendiente para reducir privilegios

La siguiente tabla resume las operaciones del servicio. El instalador ya provisiona las ACL indicadas para el service SID; la validación pendiente es demostrar el acceso efectivo bajo un token SCM real antes de cambiar la identidad:

| Recurso | Acceso del servicio observado/necesario | Nota de seguridad |
|---|---|---|
| PFX TLS y configuración protegida | Lectura | El proceso carga el PFX con DPAPI de ámbito máquina; la cuenta nueva necesitará leer los archivos protegidos. |
| Certificado público de la CA de enrolamiento en LocalMachine\My | Lectura | La validación de clientes usa la parte pública; el servicio no necesita firmar certificados. |
| Clave privada de la CA de enrolamiento | No requerido por el flujo del servicio | La emisión y administración de certificados se ejecutan desde consola elevada; la ACL permanece SYSTEM/Administrators. |
| Registro de dispositivos autorizados | Lectura | El servicio consulta el estado aprobado/bloqueado/revocado. |
| Registro de metadatos de dispositivos | Lectura y SetValue | `TouchLastSeen` abre una clave existente; no crea subclaves ni reescribe la ACL. La provisión de ACL permanece en la consola local elevada. |
| Registro de permisos por dispositivo | Solo lectura | `AuthorizedDeviceCapabilities` es independiente de LastSeen; solo SYSTEM/Administrators pueden conceder o retirar permisos. El service SID no recibe SetValue. |
| Directorio ProgramData Transfers | Control sobre archivos y subdirectorios | Está separado de Configuration; DACL protegida y FullControl para el service SID en Transfers. Falta probar create/read/delete con token SCM real. |
| Directorio Audit | Crear, anexar y rotar | DACL protegida y Modify para el service SID en Audit. Falta probar append/rotation con token SCM real. |
| Evento global de revocación | Crear/esperar; consola local abre y señala | DACL SDDL protegida y explícita para SYSTEM, Administrators y service SID, con ModifyState + Synchronize. Falta probar señalización cruzada con token SCM real. |
| Bind de red y ejecución como servicio | Permisos de servicio y red | Deben verificarse con la identidad candidata en CI Windows, sin instalar el servicio real. |

**Decisión actual:** mantener `LocalSystem` y el inicio manual detenido por defecto. Las ACL explícitas para registro, Configuration, Audit, Transfers, Program Files y el evento de revocación ya están provisionadas por el código; lo que falta no es concederlas otra vez, sino demostrar el acceso efectivo con un token SCM real. Antes de cambiar a `NT SERVICE\\...`, añadir pruebas Windows que ejerciten PFX/DPAPI, validación de CA pública sin acceso a su clave privada, límites de registro, creación/lectura/borrado de transferencias, append/rotación de auditoría, señal del evento y red. La clave privada de la CA no se debe conceder al servicio.

**Importante:** el servicio continúa configurado como `LocalSystem` en esta fase. El instalador ya
habilita el service SID y concede ACLs explícitas a cada recurso, pero eso no restringe los
privilegios heredados de LocalSystem. No se cambia la identidad hasta probar el acceso efectivo
con un token SCM real (PFX/DPAPI, CA pública sin clave privada, registro, transferencias,
auditoría, evento y red) y confirmar que el enrollment local sigue funcionando.
