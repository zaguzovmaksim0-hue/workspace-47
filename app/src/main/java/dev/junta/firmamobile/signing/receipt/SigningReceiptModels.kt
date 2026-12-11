package dev.junta.firmamobile.signing.receipt

import java.util.Locale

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
        subtitle = "Resumen criptográfico de verificación",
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
        verificationDefault = "Firma generada localmente con el certificado del usuario.",
        auditPayloadLabel = "Código de auditoría",
        footerNote = "Este justificante resume los metadatos de la operación de firma electrónica " +
            "y no sustituye al documento firmado.",
        pageIndicator = "Página 1 de 1",
    )

    private val english = SigningReceiptLabels(
        title = "Electronic Signature Receipt",
        subtitle = "Cryptographic verification summary",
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
        verificationDefault = "Signature generated locally with the user's certificate.",
        auditPayloadLabel = "Audit payload",
        footerNote = "This receipt summarizes the electronic signing metadata " +
            "and does not replace the signed document.",
        pageIndicator = "Page 1 of 1",
    )

    private val russian = SigningReceiptLabels(
        title = "Подтверждение электронной подписи",
        subtitle = "Криптографическая сводка проверки",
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
        verificationDefault = "Подпись сформирована локально с использованием сертификата пользователя.",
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
