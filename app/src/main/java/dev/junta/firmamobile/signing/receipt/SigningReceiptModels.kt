package dev.junta.firmamobile.signing.receipt

import java.util.Locale

private const val REDACTED = "[REDACTED]"
private const val DIGEST_PREFIX_LENGTH = 8

/**
 * Immutable metadata describing a completed electronic signature operation,
 * used to render a human-readable and auditable signing receipt
 * (*Justificante de firma electrónica*).
 */
data class SigningReceiptData(
    val documentName: String,
    val signedFileName: String,
    val sha256Hex: String,
    val signerCommonName: String,
    val signerIdentifier: String,
    val issuerName: String,
    val certificateSerialHex: String,
    val signedAtUtcIso: String,
    val signatureFormat: String,
    val originDomain: String? = null,
    val verificationSummary: String? = null,
) {
    override fun toString(): String {
        val normalizedHex = runCatching { SigningReceiptFormatter.normalizeSha256Hex(sha256Hex) }.getOrNull()
        val digestPrefix = normalizedHex?.take(DIGEST_PREFIX_LENGTH) ?: REDACTED
        val safeTimestamp = runCatching { SigningReceiptFormatter.normalizeUtcTimestamp(signedAtUtcIso) }
            .getOrDefault(REDACTED)
        val safeFormat = signatureFormat.trim()
            .takeIf { it.matches(SAFE_FORMAT_REGEX) }
            ?: REDACTED
        return "SigningReceiptData(" +
            "documentName=$REDACTED, " +
            "signedFileName=$REDACTED, " +
            "sha256Prefix=$digestPrefix, " +
            "signerCommonName=$REDACTED, " +
            "signerIdentifier=$REDACTED, " +
            "issuerName=$REDACTED, " +
            "certificateSerialHex=$REDACTED, " +
            "signedAtUtcIso=$safeTimestamp, " +
            "signatureFormat=$safeFormat, " +
            "originDomain=$REDACTED, " +
            "verificationSummary=$REDACTED)"
    }

    private companion object {
        val SAFE_FORMAT_REGEX = Regex("^[A-Za-z0-9._-]{1,24}$")
    }
}

/**
 * Validated, normalized core fields extracted from [SigningReceiptData].
 */
data class ValidatedReceiptData(
    val sha256Hex: String,
    val signedAtUtcIso: String,
    val originDomain: String?,
)

enum class SigningReceiptLocale(val languageTag: String) {
    ES("es"),
    EN("en"),
    RU("ru"),
    ;

    companion object {
        fun fromLocale(locale: Locale): SigningReceiptLocale = fromLanguageTag(locale.language)

        fun fromLanguageTag(languageTag: String?): SigningReceiptLocale =
            when (languageTag?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')) {
                "es" -> ES
                "ru" -> RU
                "en" -> EN
                else -> EN
            }
    }
}

data class SigningReceiptLabels(
    val title: String,
    val subtitle: String,
    val sectionDocument: String,
    val sectionSigner: String,
    val sectionChecksum: String,
    val sectionVerification: String,
    val documentName: String,
    val signedFileName: String,
    val signatureFormat: String,
    val signedAtUtc: String,
    val originDomain: String,
    val localOriginFallback: String,
    val signerCommonName: String,
    val signerIdentifier: String,
    val issuerName: String,
    val certificateSerial: String,
    val sha256Label: String,
    val verificationSummary: String,
    val verificationDefault: String,
    val auditPayloadLabel: String,
    val footerNote: String,
    val pageIndicator: String,
    val emptyValue: String = "—",
)

object SigningReceiptStrings {
    private val spanish = SigningReceiptLabels(
        title = "Justificante de firma electrónica",
        subtitle = "Resumen local de la operación de firma",
        sectionDocument = "Datos del documento",
        sectionSigner = "Datos del firmante y certificado",
        sectionChecksum = "Huella digital SHA-256",
        sectionVerification = "Verificación y auditoría",
        documentName = "Documento original",
        signedFileName = "Archivo firmado",
        signatureFormat = "Formato de firma",
        signedAtUtc = "Fecha y hora (UTC)",
        originDomain = "Origen / Portal",
        localOriginFallback = "Firma local en dispositivo",
        signerCommonName = "Firmante",
        signerIdentifier = "Identificador",
        issuerName = "Entidad emisora",
        certificateSerial = "Número de serie",
        sha256Label = "SHA-256",
        verificationSummary = "Resultado",
        verificationDefault = "Resumen local de la operación de firma en el dispositivo. " +
            "No constituye una verificación criptográfica independiente ni de terceros.",
        auditPayloadLabel = "Código de auditoría",
        footerNote = "Este justificante resume los metadatos de la operación de firma electrónica " +
            "y no sustituye al documento firmado.",
        pageIndicator = "Página 1 de 1",
    )

    private val english = SigningReceiptLabels(
        title = "Electronic Signature Receipt",
        subtitle = "Local signing operation summary",
        sectionDocument = "Document Details",
        sectionSigner = "Signer & Certificate Details",
        sectionChecksum = "SHA-256 Checksum",
        sectionVerification = "Verification & Audit",
        documentName = "Original document",
        signedFileName = "Signed file",
        signatureFormat = "Signature format",
        signedAtUtc = "Timestamp (UTC)",
        originDomain = "Origin / Portal",
        localOriginFallback = "Local on-device signing",
        signerCommonName = "Signer",
        signerIdentifier = "Identifier",
        issuerName = "Certificate issuer",
        certificateSerial = "Certificate serial",
        sha256Label = "SHA-256",
        verificationSummary = "Status",
        verificationDefault = "Local summary of the on-device signing operation. " +
            "Not an independent cryptographic or third-party verification proof.",
        auditPayloadLabel = "Audit payload",
        footerNote = "This receipt summarizes the electronic signing metadata " +
            "and does not replace the signed document.",
        pageIndicator = "Page 1 of 1",
    )

    private val russian = SigningReceiptLabels(
        title = "Подтверждение электронной подписи",
        subtitle = "Локальная сводка операции подписания",
        sectionDocument = "Сведения о документе",
        sectionSigner = "Сведения о подписанте и сертификате",
        sectionChecksum = "Контрольная сумма SHA-256",
        sectionVerification = "Проверка и аудит",
        documentName = "Исходный документ",
        signedFileName = "Подписанный файл",
        signatureFormat = "Формат подписи",
        signedAtUtc = "Дата и время (UTC)",
        originDomain = "Источник / Портал",
        localOriginFallback = "Локальная подпись на устройстве",
        signerCommonName = "Подписант",
        signerIdentifier = "Идентификатор",
        issuerName = "Издатель сертификата",
        certificateSerial = "Серийный номер",
        sha256Label = "SHA-256",
        verificationSummary = "Результат",
        verificationDefault = "Локальная сводка операции подписания на устройстве. " +
            "Не является независимой криптографической или сторонней проверкой.",
        auditPayloadLabel = "Код аудита",
        footerNote = "Данное подтверждение содержит метаданные операции электронной подписи " +
            "и не заменяет подписанный документ.",
        pageIndicator = "Страница 1 из 1",
    )

    fun forLocale(locale: SigningReceiptLocale): SigningReceiptLabels = when (locale) {
        SigningReceiptLocale.ES -> spanish
        SigningReceiptLocale.EN -> english
        SigningReceiptLocale.RU -> russian
    }

    fun forLocale(locale: Locale): SigningReceiptLabels =
        forLocale(SigningReceiptLocale.fromLocale(locale))
}
