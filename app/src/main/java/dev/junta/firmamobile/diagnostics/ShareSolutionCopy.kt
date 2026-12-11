package dev.junta.firmamobile.diagnostics

import java.util.Locale

internal data class ShareSolutionMessage(
    val locale: DiagnosticLocale,
    val actionLabel: String,
    val subject: String,
    val body: String,
    val promoSiteUrl: String,
    val portalContext: String?,
)

/**
 * Opt-in localized shareable help copy («Помочь другу») for expat and Spanish chats.
 *
 * Pure text builder only: strictly opt-in, carries no document attachments, and never inspects or
 * modifies any signed PDF.
 */
internal object ShareSolutionCopy {
    const val DEFAULT_PROMO_SITE_URL: String = "https://zaguzovmaksim0-hue.github.io/workspace-47/"
    private const val MAX_PORTAL_CONTEXT_LENGTH: Int = 80

    fun actionLabel(locale: Locale?): String =
        actionLabel(DiagnosticLocale.fromLocale(locale))

    fun actionLabel(locale: DiagnosticLocale): String = when (locale) {
        DiagnosticLocale.ES -> "Ayudar a un amigo"
        DiagnosticLocale.EN -> "Help a friend"
        DiagnosticLocale.RU -> "Помочь другу"
    }

    fun build(
        locale: Locale?,
        portalName: String? = null,
        promoSiteUrl: String = DEFAULT_PROMO_SITE_URL,
    ): ShareSolutionMessage = build(DiagnosticLocale.fromLocale(locale), portalName, promoSiteUrl)

    fun build(
        locale: DiagnosticLocale,
        portalName: String? = null,
        promoSiteUrl: String = DEFAULT_PROMO_SITE_URL,
    ): ShareSolutionMessage {
        val cleanUrl = sanitizePromoUrl(promoSiteUrl)
        val cleanPortal = sanitizePortalName(portalName)
        val label = actionLabel(locale)
        return when (locale) {
            DiagnosticLocale.ES -> ShareSolutionMessage(
                locale = locale,
                actionLabel = label,
                subject = "Firma Mobile: firmar trámites con certificado digital en Android",
                body = if (cleanPortal != null) {
                    "Si necesitas completar un trámite en $cleanPortal desde Android con tu certificado digital, " +
                        "Firma Mobile (app independiente) te permite firmar directamente desde el móvil sin ordenador.\n\n" +
                        "Más información y descarga: $cleanUrl"
                } else {
                    "Si necesitas firmar trámites en sedes electrónicas españolas desde Android con tu certificado digital, " +
                        "Firma Mobile (app independiente) te permite hacerlo directamente desde el móvil sin ordenador.\n\n" +
                        "Más información y descarga: $cleanUrl"
                },
                promoSiteUrl = cleanUrl,
                portalContext = cleanPortal,
            )

            DiagnosticLocale.EN -> ShareSolutionMessage(
                locale = locale,
                actionLabel = label,
                subject = "Firma Mobile: sign Spanish e-government procedures on Android",
                body = if (cleanPortal != null) {
                    "If you need to sign a procedure on $cleanPortal from Android with your Spanish digital certificate, " +
                        "Firma Mobile (independent app) lets you sign directly on your phone without a computer.\n\n" +
                        "Details and download: $cleanUrl"
                } else {
                    "If you need to sign Spanish e-government procedures on Android with your digital certificate, " +
                        "Firma Mobile (independent app) lets you sign directly on your phone without a computer.\n\n" +
                        "Details and download: $cleanUrl"
                },
                promoSiteUrl = cleanUrl,
                portalContext = cleanPortal,
            )

            DiagnosticLocale.RU -> ShareSolutionMessage(
                locale = locale,
                actionLabel = label,
                subject = "Firma Mobile: подпись испанских госуслуг с телефона на Android",
                body = if (cleanPortal != null) {
                    "Если нужно подписать документы на портале $cleanPortal с Android по цифровому сертификату " +
                        "(certificado digital), попробуй Firma Mobile — независимое приложение для подписи прямо с телефона без компьютера.\n\n" +
                        "Подробности и загрузка: $cleanUrl"
                } else {
                    "Если нужно подписывать испанские госуслуги с Android по цифровому сертификату " +
                        "(certificado digital), попробуй Firma Mobile — независимое приложение для подписи прямо с телефона без компьютера.\n\n" +
                        "Подробности и загрузка: $cleanUrl"
                },
                promoSiteUrl = cleanUrl,
                portalContext = cleanPortal,
            )
        }
    }

    private fun sanitizePortalName(portalName: String?): String? {
        if (portalName.isNullOrBlank()) return null
        val normalized = portalName
            .map { ch -> if (ch.isISOControl()) ' ' else ch }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return null
        return normalized.take(MAX_PORTAL_CONTEXT_LENGTH)
    }

    private fun sanitizePromoUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("https://") && trimmed.none(Char::isWhitespace) && trimmed.none(Char::isISOControl)) {
            trimmed
        } else {
            DEFAULT_PROMO_SITE_URL
        }
    }
}
