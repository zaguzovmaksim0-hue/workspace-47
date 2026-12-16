# Firma Mobile

Español · [English](README.en.md)

Firma documentos PDF y entra en las sedes electrónicas de España con tu certificado digital desde un móvil Android.

**Proyecto independiente y no oficial.** No pertenece a ninguna administración pública ni es la aplicación oficial AutoFirma.

[Instalación y primeros pasos](docs/instalacion.md) · [Privacidad](docs/privacidad.md) · [Cambios de versión](CHANGELOG.md)

## ¿Qué quieres hacer?

- **Buscar una sede.** En **Portales**, busca el área personal de la Agencia Tributaria (AEAT), Import@ss de la Seguridad Social o el Registro Electrónico General de la Comunidad de Madrid. Para buscar no necesitas certificado.
- **Identificarte en una sede.** Elige tu certificado en **Inicio** y escribe su contraseña. Comprueba la dirección de la sede antes de identificarte.
- **Firmar un PDF.** En **Documentos**, elige **Firmar PDF**. Revisa el documento y confirma la firma. Guarda la copia firmada: el original no cambia.
- **Comprobar una firma.** Puedes revisar sin conexión si ha cambiado el contenido firmado de un PDF. Esta comprobación no acredita la identidad del firmante.

## ¿Funciona para mi trámite?

Se ha probado el acceso con certificado a la Oficina Virtual de la Junta de Andalucía y a SIRAW del Gobierno de Aragón. Encontrar una sede no garantiza que puedas entrar, firmar o enviar una solicitud. La aplicación está en pruebas y las [versiones publicadas](https://github.com/zaguzovmaksim0-hue/workspace-47/releases) pueden tener menos funciones.

**Firmar no es presentar.** Si envías una solicitud, guarda el justificante de la sede. Si no lo ves, consulta el estado del trámite antes de repetirlo.

## ¿Qué necesitas?

Android 8.0 o posterior. Para firmar con tu certificado necesitas el archivo `.p12` o `.pfx` y su contraseña. Firma Mobile no emite certificados.

La contraseña y la clave privada se usan en el móvil. Al confirmar una operación puedes enviar a la sede tu certificado público, la firma o datos del documento. No compartas tu archivo de certificado ni su contraseña.

<details>
<summary>Información para desarrolladores</summary>

[Documentación](docs/README.md) · [Versión del código](version.properties) · [Firma y verificación de la app](docs/daily-apk-signing.md) · [Seguridad](SECURITY.md) · [Cómo contribuir](CONTRIBUTING.md)

El código del proyecto se distribuye con la [licencia Apache 2.0](LICENSE). Los componentes de terceros conservan sus propias licencias. Consulta los [avisos](NOTICE) y la [procedencia](docs/provenance.md).

</details>
