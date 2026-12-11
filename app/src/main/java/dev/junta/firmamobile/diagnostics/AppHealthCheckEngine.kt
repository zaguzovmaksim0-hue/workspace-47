package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant
import java.util.Locale

internal enum class DiagnosticLocale(val languageTag: String) {
    ES("es"),
    EN("en"),
    RU("ru"),
    ;

    companion object {
        fun fromLocale(locale: Locale?): DiagnosticLocale =
            fromLanguageTag(locale?.language)

        fun fromLanguageTag(languageTag: String?): DiagnosticLocale =
            when (languageTag?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')) {
                "ru" -> RU
                "en" -> EN
                else -> ES
            }
    }
}

internal enum class HealthCheckId {
    CERTIFICATE_READY,
    AFIRMA_HANDLER_READY,
    NOTIFICATIONS_READY,
    SYSTEM_CLOCK_HEALTHY,
}

internal enum class HealthStatus(val severity: Int) {
    GREEN(0),
    AMBER(1),
    RED(2),
}

internal enum class HealthActionType {
    NONE,
    IMPORT_CERTIFICATE,
    RENEW_CERTIFICATE,
    OPEN_AFIRMA_HANDLER_SETTINGS,
    ENABLE_NOTIFICATIONS,
    OPEN_DATE_TIME_SETTINGS,
}

internal sealed interface CertificateHealthInput {
    data object Missing : CertificateHealthInput
    data object Unreadable : CertificateHealthInput
    data class Installed(
        val validFrom: Instant,
        val validUntil: Instant,
        val isUnlocked: Boolean = false,
    ) : CertificateHealthInput
}

internal enum class AfirmaHandlerState {
    REGISTERED_DEFAULT,
    REGISTERED_NON_DEFAULT,
    UNAVAILABLE,
}

internal enum class NotificationHealthState {
    ENABLED,
    CHANNEL_MUTED_OR_LIMITED,
    DISABLED,
}

internal data class SystemClockHealthInput(
    val now: Instant,
    val autoTimeEnabled: Boolean,
    val localClockSkew: Duration? = null,
)

internal data class AppHealthCheckInput(
    val certificate: CertificateHealthInput,
    val afirmaHandler: AfirmaHandlerState,
    val notifications: NotificationHealthState,
    val systemClock: SystemClockHealthInput,
)

internal data class HealthCheckCard(
    val id: HealthCheckId,
    val status: HealthStatus,
    val title: String,
    val summary: String,
    val remediationHint: String,
    val actionType: HealthActionType,
)

internal data class AppHealthCheckReport(
    val overallStatus: HealthStatus,
    val checks: List<HealthCheckCard>,
    val evaluatedAt: Instant,
    val locale: DiagnosticLocale,
) {
    val isReadyForSigning: Boolean
        get() = checks
            .filter { it.id != HealthCheckId.NOTIFICATIONS_READY }
            .none { it.status == HealthStatus.RED }

    fun cardFor(id: HealthCheckId): HealthCheckCard =
        checks.first { it.id == id }
}

/**
 * Pure local 4-check diagnostic evaluator («Connection Doctor»).
 * Performs zero network calls and inspects only local device/app state snapshots.
 */
internal object AppHealthCheckEngine {
    val EXPIRY_WARNING_WINDOW: Duration = Duration.ofDays(30)
    val MAX_TOLERATED_CLOCK_SKEW: Duration = Duration.ofMinutes(5)
    val MIN_PLAUSIBLE_INSTANT: Instant = Instant.parse("2024-01-01T00:00:00Z")
    val MAX_PLAUSIBLE_INSTANT: Instant = Instant.parse("2100-01-01T00:00:00Z")

    fun evaluate(
        input: AppHealthCheckInput,
        locale: Locale? = null,
    ): AppHealthCheckReport = evaluate(input, DiagnosticLocale.fromLocale(locale))

    fun evaluate(
        input: AppHealthCheckInput,
        locale: DiagnosticLocale,
    ): AppHealthCheckReport {
        val now = input.systemClock.now
        val cards = listOf(
            evaluateCertificate(input.certificate, now, locale),
            evaluateAfirmaHandler(input.afirmaHandler, locale),
            evaluateNotifications(input.notifications, locale),
            evaluateSystemClock(input.systemClock, locale),
        )
        val overall = cards.maxBy { it.status.severity }.status
        return AppHealthCheckReport(
            overallStatus = overall,
            checks = cards,
            evaluatedAt = now,
            locale = locale,
        )
    }

    private fun evaluateCertificate(
        input: CertificateHealthInput,
        now: Instant,
        locale: DiagnosticLocale,
    ): HealthCheckCard = when (input) {
        CertificateHealthInput.Missing -> HealthCheckCard(
            id = HealthCheckId.CERTIFICATE_READY,
            status = HealthStatus.RED,
            title = text(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат"),
            summary = text(
                locale,
                "No hay ningún certificado instalado.",
                "No digital certificate is installed.",
                "Цифровой сертификат не установлен.",
            ),
            remediationHint = text(
                locale,
                "Importa tu archivo .p12 o .pfx de la FNMT u otra autoridad emisora para poder firmar.",
                "Import your .p12 or .pfx certificate file (for example from FNMT) before signing.",
                "Импортируйте файл .p12 или .pfx (например, от FNMT), чтобы подписывать документы.",
            ),
            actionType = HealthActionType.IMPORT_CERTIFICATE,
        )

        CertificateHealthInput.Unreadable -> HealthCheckCard(
            id = HealthCheckId.CERTIFICATE_READY,
            status = HealthStatus.RED,
            title = text(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат"),
            summary = text(
                locale,
                "No se pueden leer los datos del certificado guardado.",
                "The saved certificate metadata cannot be read.",
                "Не удаётся прочитать данные сохранённого сертификата.",
            ),
            remediationHint = text(
                locale,
                "Vuelve a importar tu archivo .p12/.pfx para restaurar el acceso al certificado.",
                "Re-import your .p12/.pfx file to restore access to the certificate.",
                "Импортируйте файл .p12/.pfx заново, чтобы восстановить доступ к сертификату.",
            ),
            actionType = HealthActionType.IMPORT_CERTIFICATE,
        )

        is CertificateHealthInput.Installed -> evaluateInstalledCertificate(input, now, locale)
    }

    private fun evaluateInstalledCertificate(
        cert: CertificateHealthInput.Installed,
        now: Instant,
        locale: DiagnosticLocale,
    ): HealthCheckCard {
        val title = text(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат")
        if (cert.validFrom.isAfter(cert.validUntil)) {
            return HealthCheckCard(
                id = HealthCheckId.CERTIFICATE_READY,
                status = HealthStatus.RED,
                title = title,
                summary = text(
                    locale,
                    "Las fechas de validez del certificado no son válidas.",
                    "The certificate validity dates are invalid.",
                    "Срок действия сертификата содержит некорректные даты.",
                ),
                remediationHint = text(
                    locale,
                    "Vuelve a importar un archivo .p12/.pfx válido emitido por tu autoridad.",
                    "Re-import a valid .p12/.pfx file from your certificate authority.",
                    "Импортируйте корректный файл .p12/.pfx, выданный удостоверяющим центром.",
                ),
                actionType = HealthActionType.IMPORT_CERTIFICATE,
            )
        }
        if (!now.isBefore(cert.validUntil)) {
            return HealthCheckCard(
                id = HealthCheckId.CERTIFICATE_READY,
                status = HealthStatus.RED,
                title = title,
                summary = text(
                    locale,
                    "Tu certificado digital está caducado.",
                    "Your digital certificate has expired.",
                    "Срок действия цифрового сертификата истёк.",
                ),
                remediationHint = text(
                    locale,
                    "Renueva el certificado en tu entidad emisora e importa el nuevo archivo .p12/.pfx.",
                    "Renew your certificate with your issuer and import the new .p12/.pfx file.",
                    "Продлите сертификат в удостоверяющем центре и импортируйте новый файл .p12/.pfx.",
                ),
                actionType = HealthActionType.RENEW_CERTIFICATE,
            )
        }
        if (now.isBefore(cert.validFrom)) {
            return HealthCheckCard(
                id = HealthCheckId.CERTIFICATE_READY,
                status = HealthStatus.AMBER,
                title = title,
                summary = text(
                    locale,
                    "El certificado aún no ha entrado en vigor según la hora del dispositivo.",
                    "The certificate is not valid yet according to the device clock.",
                    "Сертификат ещё не вступил в силу по часам устройства.",
                ),
                remediationHint = text(
                    locale,
                    "Comprueba la fecha y hora del teléfono o verifica que importaste el certificado correcto.",
                    "Check your phone's date and time or confirm you imported the right certificate.",
                    "Проверьте дату и время на телефоне или убедитесь, что выбран нужный сертификат.",
                ),
                actionType = HealthActionType.OPEN_DATE_TIME_SETTINGS,
            )
        }
        val remaining = Duration.between(now, cert.validUntil)
        if (remaining <= EXPIRY_WARNING_WINDOW) {
            return HealthCheckCard(
                id = HealthCheckId.CERTIFICATE_READY,
                status = HealthStatus.AMBER,
                title = title,
                summary = text(
                    locale,
                    "Tu certificado caduca pronto (menos de 30 días).",
                    "Your certificate expires soon (within 30 days).",
                    "Срок действия сертификата скоро истекает (меньше 30 дней).",
                ),
                remediationHint = text(
                    locale,
                    "Renuévalo antes de que caduque para evitar interrupciones en tus trámites.",
                    "Renew it before it expires to avoid interruptions during official procedures.",
                    "Продлите его заранее, чтобы не прерывать оформление документов.",
                ),
                actionType = HealthActionType.RENEW_CERTIFICATE,
            )
        }
        val readySummary = if (cert.isUnlocked) {
            text(
                locale,
                "Certificado válido y desbloqueado para firmar.",
                "Valid certificate unlocked and ready to sign.",
                "Сертификат действителен и разблокирован для подписи.",
            )
        } else {
            text(
                locale,
                "Certificado válido e instalado.",
                "Valid certificate installed.",
                "Действительный сертификат установлен.",
            )
        }
        return HealthCheckCard(
            id = HealthCheckId.CERTIFICATE_READY,
            status = HealthStatus.GREEN,
            title = title,
            summary = readySummary,
            remediationHint = text(
                locale,
                "No hace falta ninguna acción.",
                "No action needed.",
                "Никаких действий не требуется.",
            ),
            actionType = HealthActionType.NONE,
        )
    }

    private fun evaluateAfirmaHandler(
        state: AfirmaHandlerState,
        locale: DiagnosticLocale,
    ): HealthCheckCard {
        val title = text(
            locale,
            "Enlace de firma (afirma://)",
            "Signing link handler (afirma://)",
            "Обработчик ссылок afirma://",
        )
        return when (state) {
            AfirmaHandlerState.REGISTERED_DEFAULT -> HealthCheckCard(
                id = HealthCheckId.AFIRMA_HANDLER_READY,
                status = HealthStatus.GREEN,
                title = title,
                summary = text(
                    locale,
                    "Firma Mobile está lista para abrir enlaces afirma://.",
                    "Firma Mobile is set to open afirma:// signing links.",
                    "Firma Mobile готова открывать ссылки подписи afirma://.",
                ),
                remediationHint = text(
                    locale,
                    "No hace falta ninguna acción.",
                    "No action needed.",
                    "Никаких действий не требуется.",
                ),
                actionType = HealthActionType.NONE,
            )

            AfirmaHandlerState.REGISTERED_NON_DEFAULT -> HealthCheckCard(
                id = HealthCheckId.AFIRMA_HANDLER_READY,
                status = HealthStatus.AMBER,
                title = title,
                summary = text(
                    locale,
                    "Otra aplicación puede interceptar los enlaces afirma://.",
                    "Another app may intercept afirma:// signing links.",
                    "Другое приложение может перехватывать ссылки afirma://.",
                ),
                remediationHint = text(
                    locale,
                    "En Ajustes de la app, activa «Abrir de forma predeterminada» para elegir Firma Mobile al firmar.",
                    "In App Settings, enable Open by default so portals hand off signing links to Firma Mobile.",
                    "В настройках приложения выберите Firma Mobile для открытия ссылок afirma:// по умолчанию.",
                ),
                actionType = HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
            )

            AfirmaHandlerState.UNAVAILABLE -> HealthCheckCard(
                id = HealthCheckId.AFIRMA_HANDLER_READY,
                status = HealthStatus.RED,
                title = title,
                summary = text(
                    locale,
                    "El gestor de enlaces afirma:// no está disponible.",
                    "The afirma:// link handler is not available.",
                    "Обработчик ссылок afirma:// недоступен.",
                ),
                remediationHint = text(
                    locale,
                    "Abre los ajustes de enlaces de la aplicación y habilita los enlaces compatibles.",
                    "Open the app's link settings and enable supported signing links.",
                    "Откройте настройки ссылок приложения и включите поддержку ссылок подписи.",
                ),
                actionType = HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
            )
        }
    }

    private fun evaluateNotifications(
        state: NotificationHealthState,
        locale: DiagnosticLocale,
    ): HealthCheckCard {
        val title = text(locale, "Notificaciones", "Notifications", "Уведомления")
        return when (state) {
            NotificationHealthState.ENABLED -> HealthCheckCard(
                id = HealthCheckId.NOTIFICATIONS_READY,
                status = HealthStatus.GREEN,
                title = title,
                summary = text(
                    locale,
                    "Los avisos de caducidad del certificado están activos.",
                    "Certificate expiry reminders are enabled.",
                    "Напоминания об истечении сертификата включены.",
                ),
                remediationHint = text(
                    locale,
                    "No hace falta ninguna acción.",
                    "No action needed.",
                    "Никаких действий не требуется.",
                ),
                actionType = HealthActionType.NONE,
            )

            NotificationHealthState.CHANNEL_MUTED_OR_LIMITED -> HealthCheckCard(
                id = HealthCheckId.NOTIFICATIONS_READY,
                status = HealthStatus.AMBER,
                title = title,
                summary = text(
                    locale,
                    "Algunos avisos de caducidad están silenciados o limitados.",
                    "Some expiry reminder notifications are muted or limited.",
                    "Часть уведомлений о сроке сертификата отключена или ограничена.",
                ),
                remediationHint = text(
                    locale,
                    "Revisa el canal de recordatorios en Ajustes para recibir avisos antes de que caduque tu certificado.",
                    "Review the reminder notification channel in Settings so you do not miss expiry alerts.",
                    "Проверьте канал напоминаний в настройках, чтобы не пропустить срок продления сертификата.",
                ),
                actionType = HealthActionType.ENABLE_NOTIFICATIONS,
            )

            NotificationHealthState.DISABLED -> HealthCheckCard(
                id = HealthCheckId.NOTIFICATIONS_READY,
                status = HealthStatus.RED,
                title = title,
                summary = text(
                    locale,
                    "Las notificaciones están desactivadas.",
                    "Notifications are turned off.",
                    "Уведомления отключены.",
                ),
                remediationHint = text(
                    locale,
                    "Activa las notificaciones para recibir recordatorios locales antes de que caduque tu certificado.",
                    "Enable notifications to get local reminders before your certificate expires.",
                    "Включите уведомления, чтобы получать локальные напоминания до истечения сертификата.",
                ),
                actionType = HealthActionType.ENABLE_NOTIFICATIONS,
            )
        }
    }

    private fun evaluateSystemClock(
        input: SystemClockHealthInput,
        locale: DiagnosticLocale,
    ): HealthCheckCard {
        val title = text(locale, "Reloj del sistema", "System clock", "Системные часы")
        val implausibleTime = input.now.isBefore(MIN_PLAUSIBLE_INSTANT) ||
            input.now.isAfter(MAX_PLAUSIBLE_INSTANT)
        val excessiveSkew = input.localClockSkew?.abs()?.let { it > MAX_TOLERATED_CLOCK_SKEW } == true
        return when {
            implausibleTime || excessiveSkew -> HealthCheckCard(
                id = HealthCheckId.SYSTEM_CLOCK_HEALTHY,
                status = HealthStatus.RED,
                title = title,
                summary = text(
                    locale,
                    "La fecha u hora del dispositivo parece desajustada.",
                    "Your device date or time appears out of sync.",
                    "Дата или время на устройстве, похоже, сбиты.",
                ),
                remediationHint = text(
                    locale,
                    "Activa la fecha y hora automáticas en Ajustes de Android; un reloj desajustado rompe las firmas y TLS.",
                    "Turn on automatic date and time in Android Settings; an inaccurate clock breaks TLS and signatures.",
                    "Включите автоматическую дату и время в настройках Android: сбитые часы мешают TLS и электронной подписи.",
                ),
                actionType = HealthActionType.OPEN_DATE_TIME_SETTINGS,
            )

            !input.autoTimeEnabled -> HealthCheckCard(
                id = HealthCheckId.SYSTEM_CLOCK_HEALTHY,
                status = HealthStatus.AMBER,
                title = title,
                summary = text(
                    locale,
                    "La hora automática de Android está desactivada.",
                    "Automatic date and time is turned off.",
                    "Автоматическая синхронизация времени отключена.",
                ),
                remediationHint = text(
                    locale,
                    "Activa «Establecer hora automáticamente» para evitar errores de validez de certificados.",
                    "Enable \"Set time automatically\" to avoid certificate validity errors.",
                    "Включите «Устанавливать время автоматически», чтобы избежать ошибок проверки сертификата.",
                ),
                actionType = HealthActionType.OPEN_DATE_TIME_SETTINGS,
            )

            else -> HealthCheckCard(
                id = HealthCheckId.SYSTEM_CLOCK_HEALTHY,
                status = HealthStatus.GREEN,
                title = title,
                summary = text(
                    locale,
                    "La fecha y hora automáticas están sincronizadas.",
                    "Automatic date and time are active.",
                    "Автоматическая дата и время работают корректно.",
                ),
                remediationHint = text(
                    locale,
                    "No hace falta ninguna acción.",
                    "No action needed.",
                    "Никаких действий не требуется.",
                ),
                actionType = HealthActionType.NONE,
            )
        }
    }

    private fun text(locale: DiagnosticLocale, es: String, en: String, ru: String): String =
        when (locale) {
            DiagnosticLocale.ES -> es
            DiagnosticLocale.EN -> en
            DiagnosticLocale.RU -> ru
        }
}
