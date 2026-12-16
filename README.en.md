# Firma Mobile

[Español](README.md) · English

Sign PDFs and use your digital certificate to access Spanish public services on your Android phone.

**Independent, unofficial project.** Firma Mobile is not affiliated with any public authority and is not the official AutoFirma app.

[Installation and first steps (Spanish)](docs/instalacion.md) · [Privacy (Spanish)](docs/privacidad.md) · [What’s new](CHANGELOG.md)

## What would you like to do?

- **Find a service.** In **Portals**, look for the Spanish tax agency (AEAT), Social Security’s Import@ss or the Comunidad de Madrid’s Registro Electrónico General. You don’t need a certificate to search.
- **Sign in to a government website.** Select your certificate on the home screen and enter its password. Check the website address before signing in.
- **Sign a PDF.** In **Documents**, choose **Sign PDF**. Review the document, confirm and save the signed copy. The original stays unchanged.
- **Check a signature.** You can check a PDF offline to see whether its signed content has changed. This does not prove the signer’s identity.

## Will it work for my service?

Certificate sign-in has been tested on the Junta de Andalucía’s Oficina Virtual and the Gobierno de Aragón’s SIRAW. Finding a website does not guarantee that you can sign in, sign a document or submit an application. The app is experimental and [published versions](https://github.com/zaguzovmaksim0-hue/workspace-47/releases) may have fewer features.

**Signing a document does not submit it.** If you submit an application, save the receipt from the website. If you don’t see a receipt, check the status before trying again.

## What do you need?

Android 8.0 or later. To sign with your certificate, you need its `.p12` or `.pfx` file and password. Firma Mobile does not issue certificates.

The app uses your password and private key on your phone. When you confirm an action, the website may receive your public certificate, signature or document data. Never share your certificate file or password.

<details>
<summary>For developers</summary>

[Documentation](docs/README.md) · [Source version](version.properties) · [App signing and verification](docs/daily-apk-signing.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md)

The project’s code uses the [Apache 2.0 license](LICENSE). Third-party components retain their own licenses. See [notices](NOTICE) and [sources](docs/provenance.md).

</details>
