# Firma Mobile

[Español](README.md) · English

Firma Mobile is an Android app compatible with AutoFirma. Use your digital certificate to sign documents and access Spanish public services from your phone.

Services include the Spanish tax agency (AEAT), Social Security, the Junta de Andalucía, the Comunidad de Madrid, the Xunta de Galicia and other public authorities.

**Independent, unofficial project.** Firma Mobile is not affiliated with any public authority and is not the official AutoFirma app. It’s still in testing, and not every service works on a phone.

[Installation and first steps (Spanish)](docs/instalacion.md) · [Privacy (Spanish)](docs/privacidad.md) · [What’s new](CHANGELOG.md)

## What would you like to do?

These steps are for **0.2.25**. The [public release, 0.2.12](https://github.com/zaguzovmaksim0-hue/workspace-47/releases/tag/v0.2.12), saves the signature in a separate file. Keep the original too.

- **Find a service.** In **Portals**, search by agency or by what you need to do. You don’t need a certificate to search.
- **Sign in to a government website.** Select your certificate on the home screen and enter its password. Check the website address before signing in.
- **Sign a PDF.** In **Documents**, choose **Sign PDF**. Review the document, confirm and save the signed copy. The original stays unchanged.
- **Check a signature.** You can check a PDF offline to see whether its signed content has changed. This does not prove the signer’s identity.

**Signing alone does not confirm submission.** If you submit an application, save the receipt from the website. If you don’t see a receipt, check the status before trying again.

## What do you need?

Android 8.0 or later. To sign with your certificate, you need its `.p12` or `.pfx` file and password. Firma Mobile does not issue certificates.

The app uses your password and private key on your phone. When you confirm an action, the website may receive your public certificate, signature or document data. Never share your certificate file or password.

<details>
<summary>For developers</summary>

[Documentation](docs/README.md) · [Source version](version.properties) · [App signing and verification](docs/daily-apk-signing.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md)

The project’s code uses the [Apache 2.0 license](LICENSE). Third-party components retain their own licenses. See [notices](NOTICE) and [sources](docs/provenance.md).

</details>
