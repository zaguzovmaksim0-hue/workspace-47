# Instalación y primeros pasos

Firma Mobile funciona en **Android 8.0 o posterior**. Es compatible con AutoFirma, pero es una aplicación independiente y no oficial. No pertenece a ninguna administración pública. Está en pruebas.

## Instalar la aplicación

En la [versión pública 0.2.12](https://github.com/zaguzovmaksim0-hue/workspace-47/releases/tag/v0.2.12), **Firmar un archivo local** guarda la firma en un archivo aparte. Conserva ambos archivos. En **0.2.25** también puedes guardar una copia del PDF con la firma dentro. No instales una versión más antigua para actualizar la aplicación.

1. Busca el archivo de instalación para Android (`.apk`) en las [versiones publicadas por el proyecto](https://github.com/zaguzovmaksim0-hue/workspace-47/releases). Si usas la versión que te facilitó directamente el desarrollador, pídele una actualización compatible.
2. Comprueba el origen y la versión del archivo. Si no puedes verificarlo o Android te avisa de un riesgo, no lo instales. Nadie necesita tu certificado ni tu contraseña para darte la aplicación.
3. Abre el archivo en **Descargas** y pulsa **Instalar**. Si Android pide permiso para instalar desde esa aplicación, concédelo solo si confías en el archivo. Retira el permiso al terminar.
4. Abre **Firma Mobile**. Para buscar un trámite sin certificado, pulsa **Explorar sedes sin desbloquear el certificado** en 0.2.12 o **Portales** en 0.2.25.

## Usar tu certificado en 0.2.25

En **Inicio**, elige tu archivo `.p12` o `.pfx`, escribe su contraseña y elige durante cuánto tiempo quedará desbloqueado: 15 minutos, una hora o 24 horas. Si no tienes un certificado, solicítalo a una entidad emisora. Firma Mobile no lo expide.

- **Para hacer un trámite**, abre **Portales**, busca el servicio y comprueba la dirección de la sede. Puedes elegir tu región sin dar permiso de ubicación. Confirma solo las solicitudes que esperabas.
- **Para firmar un PDF**, abre **Documentos** y pulsa **Firmar PDF**. Revisa el documento, confirma y guarda la copia firmada. No se envía a ninguna sede por el hecho de firmarla.

Si una página intenta abrir otra ventana sin que lo hayas pedido, puedes cancelarlo. La petición caduca a los 15 segundos y se cancela si cambias de página o sales de la aplicación. La nueva ventana no recibe los permisos de la anterior. Abrirla no autoriza el uso de tu certificado.

Si presentas una solicitud, **guarda el justificante que te dé la sede**. Si la conexión se corta, comprueba si la solicitud figura como presentada antes de volver a enviarla.

Al terminar, cierra la sesión en la sede y bloquea el certificado en la aplicación. Bloquearlo no cierra la sesión de la web, no borra el archivo ni anula el certificado.

## Firma del APK y actualizaciones

Para conservar tus datos, instala la actualización sobre la aplicación que ya tienes. Android comprueba que las dos versiones estén firmadas con la misma clave. Esta firma identifica a quien distribuye la aplicación y no tiene relación con tu certificado personal.

### «El paquete entra en conflicto con un paquete existente»

**No desinstales la aplicación ni borres sus datos.** Puede que la nueva versión esté firmada con otra clave. Pide una actualización compatible. No desactives las protecciones de Android.

Si necesitas cambiar a una versión con otra firma, confirma primero el origen del archivo. Guarda fuera de la aplicación tu certificado original, su contraseña por separado y los documentos que quieras conservar. **Al desinstalar se pierden los datos y las claves guardadas en la aplicación.** Si no puedes recuperar tu certificado, detente. Tras reinstalar tendrás que añadirlo de nuevo.

[Volver al inicio](../README.md) · [Privacidad](privacidad.md) · [Seguridad](../SECURITY.md)

<details>
<summary>Comprobación técnica del archivo</summary>

- **Versión pública 0.2.12**: compara la suma SHA-256 del APK y la huella del certificado de firma con los campos `apk_sha256` y `signer_sha256` de [VERIFICATION.json](https://github.com/zaguzovmaksim0-hue/workspace-47/releases/tag/v0.2.12). La huella corresponde a la [clave de publicación](release-signing.md#legacy-release-key).
- **APK diario**: sigue la [guía de verificación del APK diario](daily-apk-signing.md#verifying-an-apk). Usa otra clave y no sirve para actualizar la versión pública 0.2.12.

Si la firma o la suma no coinciden con las de tu versión, no instales el archivo.

</details>
