# Firma Mobile

Español · [English](README.en.md)

Firma Mobile es un cliente para Android compatible con AutoFirma. Usa tu certificado digital para firmar documentos y hacer trámites desde el móvil.

Puedes acceder a servicios de la Agencia Tributaria (AEAT), la Seguridad Social, la Junta de Andalucía, la Comunidad de Madrid, la Xunta de Galicia y otras administraciones españolas.

**Proyecto independiente y no oficial.** No pertenece a ninguna administración pública ni es la aplicación oficial AutoFirma. Está en pruebas: no todos los trámites se pueden completar desde el móvil.

[Instalación y primeros pasos](docs/instalacion.md) · [Privacidad](docs/privacidad.md) · [Cambios de versión](CHANGELOG.md)

## ¿Qué quieres hacer?

Estos pasos corresponden a **0.2.25**. En la [versión pública 0.2.12](https://github.com/zaguzovmaksim0-hue/workspace-47/releases/tag/v0.2.12), la firma de archivos se guarda por separado. Conserva también el original.

- **Buscar una sede.** En **Portales**, escribe el nombre del organismo o del trámite. Puedes buscar sin certificado.
- **Identificarte en una sede.** Elige tu certificado en **Inicio** y escribe su contraseña. Comprueba la dirección de la sede antes de identificarte.
- **Firmar un PDF.** En **Documentos**, elige **Firmar PDF**. Revisa el documento y confirma la firma. Guarda la copia firmada: el original no cambia.
- **Comprobar una firma.** Puedes revisar sin conexión si ha cambiado el contenido firmado de un PDF. Esta comprobación no acredita la identidad del firmante.

**La firma por sí sola no confirma la presentación.** Si envías una solicitud, guarda el justificante de la sede. Si no lo ves, consulta el estado del trámite antes de repetirlo.

## ¿Qué necesitas?

Android 8.0 o posterior. Para firmar con tu certificado necesitas el archivo `.p12` o `.pfx` y su contraseña. Firma Mobile no emite certificados.

La contraseña y la clave privada se usan en el móvil. Al confirmar una operación puedes enviar a la sede tu certificado público, la firma o datos del documento. No compartas tu archivo de certificado ni su contraseña.

<details>
<summary>Información para desarrolladores</summary>

[Documentación](docs/README.md) · [Versión del código](version.properties) · [Firma y verificación de la app](docs/daily-apk-signing.md) · [Seguridad](SECURITY.md) · [Cómo contribuir](CONTRIBUTING.md)

El código del proyecto se distribuye con la [licencia Apache 2.0](LICENSE). Los componentes de terceros conservan sus propias licencias. Consulta los [avisos](NOTICE) y la [procedencia](docs/provenance.md).

</details>
