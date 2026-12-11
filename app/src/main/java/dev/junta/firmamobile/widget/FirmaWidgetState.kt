package dev.junta.firmamobile.widget

import dev.junta.firmamobile.certificate.CertificateExpirationPolicy
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.STORED_DEFAULT_CERTIFICATE_NAME
import dev.junta.firmamobile.certificate.SavedCertificateCatalogSnapshot
import dev.junta.firmamobile.certificate.StoredCertificateCatalog
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

enum class WidgetCertStatus {
    ACTIVE,
    RENEWAL_WINDOW,
    NOT_YET_VALID,
    EXPIRED,
    NO_CERTIFICATE,
}

enum class WidgetLocale {
    ES,
    EN,
    RU,
    ;

    companion object {
        fun fromLocale(locale: Locale): WidgetLocale = when (locale.language.lowercase(Locale.ROOT)) {
            "ru" -> RU
            "en" -> EN
            else -> ES
        }
    }
}

data class FirmaWidgetState(
    val status: WidgetCertStatus,
    val daysRemaining: Long?,
    val maskedOwnerLabel: String?,
) {
    companion object {
        /** Official FNMT user certificate renewal window (60 calendar days before expiry). */
        const val DEFAULT_RENEWAL_WINDOW_DAYS = 60L

        fun fromCatalog(
            catalog: StoredCertificateCatalog,
            now: Instant,
            zoneId: ZoneId,
            renewalWindowDays: Long = DEFAULT_RENEWAL_WINDOW_DAYS,
            showOwnerHint: Boolean = false,
        ): FirmaWidgetState = fromEntry(
            entry = catalog.active,
            now = now,
            zoneId = zoneId,
            renewalWindowDays = renewalWindowDays,
            showOwnerHint = showOwnerHint,
        )

        fun fromSnapshot(
            snapshot: SavedCertificateCatalogSnapshot,
            now: Instant,
            zoneId: ZoneId,
            renewalWindowDays: Long = DEFAULT_RENEWAL_WINDOW_DAYS,
            showOwnerHint: Boolean = false,
        ): FirmaWidgetState = fromEntry(
            entry = snapshot.currentKeyEntry,
            now = now,
            zoneId = zoneId,
            renewalWindowDays = renewalWindowDays,
            showOwnerHint = showOwnerHint,
        )

        fun fromEntry(
            entry: StoredCertificateEntry?,
            now: Instant,
            zoneId: ZoneId,
            renewalWindowDays: Long = DEFAULT_RENEWAL_WINDOW_DAYS,
            showOwnerHint: Boolean = false,
        ): FirmaWidgetState {
            if (entry == null) {
                return FirmaWidgetState(
                    status = WidgetCertStatus.NO_CERTIFICATE,
                    daysRemaining = null,
                    maskedOwnerLabel = null,
                )
            }
            return fromSummary(
                summary = entry.reference?.summary,
                now = now,
                zoneId = zoneId,
                renewalWindowDays = renewalWindowDays,
                showOwnerHint = showOwnerHint,
            )
        }

        fun fromSummary(
            summary: CertificateSummary?,
            now: Instant,
            zoneId: ZoneId,
            renewalWindowDays: Long = DEFAULT_RENEWAL_WINDOW_DAYS,
            showOwnerHint: Boolean = false,
        ): FirmaWidgetState {
            require(renewalWindowDays >= 0L) { "renewalWindowDays must be non-negative" }
            if (summary == null) {
                return FirmaWidgetState(
                    status = WidgetCertStatus.NO_CERTIFICATE,
                    daysRemaining = null,
                    maskedOwnerLabel = null,
                )
            }
            val maskedOwner = if (showOwnerHint) {
                FirmaWidgetPrivacy.maskOwnerLabel(summary.ownerName)
            } else {
                null
            }
            return when {
                now.isAfter(summary.validUntil) -> FirmaWidgetState(
                    status = WidgetCertStatus.EXPIRED,
                    daysRemaining = 0L,
                    maskedOwnerLabel = maskedOwner,
                )
                now.isBefore(summary.validFrom) -> FirmaWidgetState(
                    status = WidgetCertStatus.NOT_YET_VALID,
                    daysRemaining = null,
                    maskedOwnerLabel = maskedOwner,
                )
                else -> {
                    val days = CertificateExpirationPolicy.calendarDaysRemaining(summary.validUntil, now, zoneId)
                    val status = if (days <= renewalWindowDays) {
                        WidgetCertStatus.RENEWAL_WINDOW
                    } else {
                        WidgetCertStatus.ACTIVE
                    }
                    FirmaWidgetState(
                        status = status,
                        daysRemaining = days,
                        maskedOwnerLabel = maskedOwner,
                    )
                }
            }
        }
    }
}

data class FirmaWidgetCopy(
    val title: String,
    val statusBadge: String,
    val statusDetail: String,
    val ownerLine: String,
    val signPdfActionLabel: String,
    val openCatalogActionLabel: String,
    val contentDescription: String,
)

/**
 * Strips Spanish DNI, NIE, NIF, CIF, IDCES serials, emails, long tokens, and arbitrary aliases
 * so home-screen widgets never expose personal identifiers to third-party launchers.
 */
object FirmaWidgetPrivacy {
    private const val MIN_NAME_TOKENS = 2
    private const val MIN_TOKEN_LENGTH = 2
    private const val MAX_TOKEN_LENGTH = 16

    private val dnPrefix = Regex(
        """^(?:CN|O|OU|C|L|ST|UID|E|EMAILADDRESS|GIVENNAME|SURNAME|SERIALNUMBER|2\.5\.4\.\d+)\s*=""",
        RegexOption.IGNORE_CASE,
    )
    private val dnAttribute = Regex(
        """(?:^|,\s*)(CN|GIVENNAME|SURNAME|O|OU)\s*=\s*([^,]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val fileExtension = Regex("""\.(?:p12|pfx|cer|crt|pem)\b""", RegexOption.IGNORE_CASE)
    private val urlPattern = Regex("""://""")
    private val domainLikePattern = Regex(
        """\b[A-Z0-9-]+\.(?:com|org|net|es|eu|gov|edu|io|co|uk|ru|de|fr)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val longTokenPattern = Regex("""\S{21,}""")
    private val idcesToken = Regex("""\bIDCES[-:\s]*[A-Z0-9.-]{6,15}\b""", RegexOption.IGNORE_CASE)
    private val labeledTaxId = Regex(
        """\b(?:DNI|NIE|NIF|CIF)\s*[:#-]?\s*(?:""" +
            """[XYZ][-.\s]?\d{1,3}[.\s-]?\d{3}[.\s-]?\d{1,3}[-.\s]?[A-Z]|""" +
            """\d{1,2}[.\s-]?\d{3}[.\s-]?\d{3}[-.\s]?[A-Z]|""" +
            """[ABCDEFGHJNPQRSUVW][-.\s]?\d{7}[-.\s]?[0-9A-J])\b""",
        RegexOption.IGNORE_CASE,
    )
    private val dniPattern = Regex(
        """(?<![A-Z0-9])\d{2}[.\s-]?\d{3}[.\s-]?\d{3}[-.\s]?[A-Z](?![A-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val niePattern = Regex(
        """(?<![A-Z0-9])[XYZ][-.\s]?\d{1,3}[.\s-]?\d{3}[.\s-]?\d{1,3}[-.\s]?[A-Z](?![A-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val cifPattern = Regex(
        """(?<![A-Z0-9])[ABCDEFGHJNPQRSUVW][-.\s]?\d{7}[-.\s]?[0-9A-J](?![A-Z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val longDigitRun = Regex("""\d{6,}""")
    private val idKeywordOnly = Regex("""\b(?:DNI|NIE|NIF|CIF|IDCES)\b""", RegexOption.IGNORE_CASE)
    private val wordSplit = Regex("""[\s,;()]+""")

    private val rejectedRawPatterns = listOf(
        fileExtension,
        urlPattern,
        domainLikePattern,
        longTokenPattern,
    )
    private val sensitivePatterns = listOf(
        idcesToken,
        dniPattern,
        niePattern,
        cifPattern,
        longDigitRun,
        fileExtension,
        urlPattern,
        domainLikePattern,
        longTokenPattern,
    )

    fun maskOwnerLabel(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals(STORED_DEFAULT_CERTIFICATE_NAME, ignoreCase = true)
        } ?: return null

        val extracted = if (dnPrefix.containsMatchIn(trimmed)) {
            extractFromDistinguishedName(trimmed)
        } else {
            trimmed
        }

        val tokens = extracted
            ?.takeUnless(::isRejectedRawHint)
            ?.let(::extractSafeOwnerTokens)
            .orEmpty()
        val candidate = if (tokens.size >= MIN_NAME_TOKENS) {
            val primary = formatWord(tokens.first()).take(MAX_TOKEN_LENGTH)
            val secondInitial = tokens[1].first().uppercaseChar()
            "$primary $secondInitial."
        } else {
            null
        }
        return candidate?.takeUnless(::containsSensitiveIdentifier)
    }

    private fun isRejectedRawHint(text: String): Boolean =
        text.contains('@') ||
            text.contains('_') ||
            rejectedRawPatterns.any { it.containsMatchIn(text) }

    private fun extractSafeOwnerTokens(source: String): List<String> = source
        .replace(idcesToken, " ")
        .replace(labeledTaxId, " ")
        .replace(dniPattern, " ")
        .replace(niePattern, " ")
        .replace(cifPattern, " ")
        .replace(longDigitRun, " ")
        .replace(idKeywordOnly, " ")
        .trim()
        .split(wordSplit)
        .map { it.trim().trim('.') }
        .filter(::isSafeNameToken)

    private fun isSafeNameToken(token: String): Boolean =
        token.length in MIN_TOKEN_LENGTH..MAX_TOKEN_LENGTH && token.all(Char::isLetter)

    fun containsSensitiveIdentifier(text: String): Boolean =
        text.contains('@') ||
            text.contains('_') ||
            sensitivePatterns.any { it.containsMatchIn(text) }

    private fun extractFromDistinguishedName(dn: String): String? {
        val values = LinkedHashMap<String, String>()
        for (match in dnAttribute.findAll(dn)) {
            val key = match.groupValues[1].uppercase(Locale.ROOT)
            val value = match.groupValues[2].trim().replace("\\,", ",")
            if (value.isNotEmpty() && key !in values) {
                values[key] = value
            }
        }
        val givenAndSurname = listOfNotNull(values["GIVENNAME"], values["SURNAME"])
            .joinToString(" ")
            .trim()
            .takeIf(String::isNotEmpty)
        return values["CN"]?.takeIf(String::isNotBlank)
            ?: givenAndSurname
            ?: values["O"]
            ?: values["OU"]
    }

    private fun formatWord(word: String): String {
        val lower = word.lowercase(Locale.ROOT)
        return lower.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
        }
    }
}

object FirmaWidgetFormatter {
    private const val APP_TITLE = "Firma Mobile"

    fun format(
        state: FirmaWidgetState,
        locale: WidgetLocale,
        showOwnerHint: Boolean = false,
    ): FirmaWidgetCopy {
        val safeOwner = if (showOwnerHint) {
            state.maskedOwnerLabel?.takeUnless(FirmaWidgetPrivacy::containsSensitiveIdentifier)
        } else {
            null
        }
        val badge = statusBadge(state.status, locale)
        val detail = statusDetail(state.status, state.daysRemaining, locale)
        val ownerLine = safeOwner ?: defaultOwnerLine(state.status, locale)
        val signPdf = when (locale) {
            WidgetLocale.ES -> "Firmar PDF"
            WidgetLocale.EN -> "Sign PDF"
            WidgetLocale.RU -> "Подписать PDF"
        }
        val openCatalog = when (locale) {
            WidgetLocale.ES -> "Portales"
            WidgetLocale.EN -> "Portals"
            WidgetLocale.RU -> "Порталы"
        }
        return FirmaWidgetCopy(
            title = APP_TITLE,
            statusBadge = badge,
            statusDetail = detail,
            ownerLine = ownerLine,
            signPdfActionLabel = signPdf,
            openCatalogActionLabel = openCatalog,
            contentDescription = "$APP_TITLE: $badge. $detail",
        )
    }

    private const val RU_MOD_HUNDRED = 100L
    private const val RU_MOD_TEN = 10L
    private const val RU_TEEN_START = 11L
    private const val RU_TEEN_END = 14L
    private const val RU_FEW_END = 4L

    internal fun formatDaysRu(days: Long): String {
        val mod100 = days % RU_MOD_HUNDRED
        val mod10 = days % RU_MOD_TEN
        val unit = when {
            mod100 in RU_TEEN_START..RU_TEEN_END -> "дней"
            mod10 == 1L -> "день"
            mod10 in 2L..RU_FEW_END -> "дня"
            else -> "дней"
        }
        return "$days $unit"
    }
}

private fun statusBadge(status: WidgetCertStatus, locale: WidgetLocale): String = when (locale) {
    WidgetLocale.ES -> statusBadgeEs(status)
    WidgetLocale.EN -> statusBadgeEn(status)
    WidgetLocale.RU -> statusBadgeRu(status)
}

private fun statusBadgeEs(status: WidgetCertStatus): String = when (status) {
    WidgetCertStatus.ACTIVE -> "Activo"
    WidgetCertStatus.RENEWAL_WINDOW -> "Renovar pronto"
    WidgetCertStatus.NOT_YET_VALID -> "Aún no válido"
    WidgetCertStatus.EXPIRED -> "Caducado"
    WidgetCertStatus.NO_CERTIFICATE -> "Sin certificado"
}

private fun statusBadgeEn(status: WidgetCertStatus): String = when (status) {
    WidgetCertStatus.ACTIVE -> "Active"
    WidgetCertStatus.RENEWAL_WINDOW -> "Renew soon"
    WidgetCertStatus.NOT_YET_VALID -> "Not yet valid"
    WidgetCertStatus.EXPIRED -> "Expired"
    WidgetCertStatus.NO_CERTIFICATE -> "No certificate"
}

private fun statusBadgeRu(status: WidgetCertStatus): String = when (status) {
    WidgetCertStatus.ACTIVE -> "Активен"
    WidgetCertStatus.RENEWAL_WINDOW -> "Скоро продление"
    WidgetCertStatus.NOT_YET_VALID -> "Ещё не активен"
    WidgetCertStatus.EXPIRED -> "Истёк"
    WidgetCertStatus.NO_CERTIFICATE -> "Нет сертификата"
}

private fun statusDetail(status: WidgetCertStatus, daysRemaining: Long?, locale: WidgetLocale): String {
    val days = (daysRemaining ?: 0L).coerceAtLeast(0L)
    return when (locale) {
        WidgetLocale.ES -> statusDetailEs(status, days)
        WidgetLocale.EN -> statusDetailEn(status, days)
        WidgetLocale.RU -> statusDetailRu(status, days)
    }
}

private fun statusDetailEs(status: WidgetCertStatus, days: Long): String {
    val label = if (days == 1L) "1 día" else "$days días"
    return when (status) {
        WidgetCertStatus.ACTIVE -> "Válido · $label"
        WidgetCertStatus.RENEWAL_WINDOW -> if (days == 0L) "Caduca hoy · Renovar" else "Caduca en $label · Renovar"
        WidgetCertStatus.NOT_YET_VALID -> "Certificado aún no válido"
        WidgetCertStatus.EXPIRED -> "Certificado caducado"
        WidgetCertStatus.NO_CERTIFICATE -> "Añade tu certificado .p12/.pfx"
    }
}

private fun statusDetailEn(status: WidgetCertStatus, days: Long): String {
    val label = if (days == 1L) "1 day" else "$days days"
    return when (status) {
        WidgetCertStatus.ACTIVE -> "Valid · $label left"
        WidgetCertStatus.RENEWAL_WINDOW -> if (days == 0L) "Expires today · Renew" else "Expires in $label · Renew"
        WidgetCertStatus.NOT_YET_VALID -> "Certificate not yet valid"
        WidgetCertStatus.EXPIRED -> "Certificate expired"
        WidgetCertStatus.NO_CERTIFICATE -> "Add your .p12/.pfx certificate"
    }
}

private fun statusDetailRu(status: WidgetCertStatus, days: Long): String = when (status) {
    WidgetCertStatus.ACTIVE -> "Действителен · ещё ${FirmaWidgetFormatter.formatDaysRu(days)}"
    WidgetCertStatus.RENEWAL_WINDOW -> if (days == 0L) {
        "Истекает сегодня · Продлите"
    } else {
        "Истекает через ${FirmaWidgetFormatter.formatDaysRu(days)} · Продлите"
    }
    WidgetCertStatus.NOT_YET_VALID -> "Срок действия ещё не начался"
    WidgetCertStatus.EXPIRED -> "Сертификат истёк"
    WidgetCertStatus.NO_CERTIFICATE -> "Добавьте сертификат .p12/.pfx"
}

private fun defaultOwnerLine(status: WidgetCertStatus, locale: WidgetLocale): String = when (locale) {
    WidgetLocale.ES -> if (status == WidgetCertStatus.NO_CERTIFICATE) {
        "Sin certificado activo"
    } else {
        "Certificado digital"
    }
    WidgetLocale.EN -> if (status == WidgetCertStatus.NO_CERTIFICATE) {
        "No active certificate"
    } else {
        "Digital certificate"
    }
    WidgetLocale.RU -> if (status == WidgetCertStatus.NO_CERTIFICATE) {
        "Сертификат не выбран"
    } else {
        "Цифровой сертификат"
    }
}
