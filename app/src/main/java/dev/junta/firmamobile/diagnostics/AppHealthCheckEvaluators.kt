package dev.junta.firmamobile.diagnostics

import java.time.Duration
import java.time.Instant

internal fun evaluateCertificateCard(
    input: CertificateHealthInput,
    now: Instant,
    locale: DiagnosticLocale,
): HealthCheckCard = when (input) {
    CertificateHealthInput.Missing -> certCard(
        status = HealthStatus.RED,
        title = localizedText(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат"),
        summary = localizedText(
            locale,
            "No hay ningún certificado instalado.",
            "No digital certificate is installed.",
            "Цифровой сертификат не установлен.",
        ),
        hint = localizedText(
            locale,
            "Importa tu archivo .p12 o .pfx de la FNMT u otra autoridad emisora para poder firmar.",
            "Import your .p12 or .pfx certificate file (for example from FNMT) before signing.",
            "Импортируйте файл .p12 или .pfx (например, от FNMT), чтобы подписывать документы.",
        ),
        action = HealthActionType.IMPORT_CERTIFICATE,
    )

    CertificateHealthInput.Unreadable -> certCard(
        status = HealthStatus.RED,
        title = localizedText(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат"),
        summary = localizedText(
            locale,
            "No se pueden leer los datos del certificado guardado.",
            "The saved certificate metadata cannot be read.",
            "Не удаётся прочитать данные сохранённого сертификата.",
        ),
        hint = localizedText(
            locale,
            "Vuelve a importar tu archivo .p12/.pfx para restaurar el acceso al certificado.",
            "Re-import your .p12/.pfx file to restore access to the certificate.",
            "Импортируйте файл .p12/.pfx заново, чтобы восстановить доступ к сертификату.",
        ),
        action = HealthActionType.IMPORT_CERTIFICATE,
    )

    is CertificateHealthInput.Installed -> evaluateInstalledCertificate(input, now, locale)
}

private fun evaluateInstalledCertificate(
    cert: CertificateHealthInput.Installed,
    now: Instant,
    locale: DiagnosticLocale,
): HealthCheckCard {
    val title = localizedText(locale, "Certificado digital", "Digital certificate", "Цифровой сертификат")
    return when {
        cert.validFrom.isAfter(cert.validUntil) -> certCard(
            HealthStatus.RED,
            title,
            localizedText(
                locale,
                "Las fechas de validez del certificado no son válidas.",
                "The certificate validity dates are invalid.",
                "Срок действия сертификата содержит некорректные даты.",
            ),
            localizedText(
                locale,
                "Vuelve a importar un archivo .p12/.pfx válido emitido por tu autoridad.",
                "Re-import a valid .p12/.pfx file from your certificate authority.",
                "Импортируйте корректный файл .p12/.pfx, выданный удостоверяющим центром.",
            ),
            HealthActionType.IMPORT_CERTIFICATE,
        )
        !now.isBefore(cert.validUntil) -> certCard(
            HealthStatus.RED,
            title,
            localizedText(
                locale,
                "Tu certificado digital está caducado.",
                "Your digital certificate has expired.",
                "Срок действия цифрового сертификата истёк.",
            ),
            localizedText(
                locale,
                "Renueva el certificado en tu entidad emisora e importa el nuevo archivo .p12/.pfx.",
                "Renew your certificate with your issuer and import the new .p12/.pfx file.",
                "Продлите сертификат в удостоверяющем центре и импортируйте новый файл .p12/.pfx.",
            ),
            HealthActionType.RENEW_CERTIFICATE,
        )
        now.isBefore(cert.validFrom) ||
            Duration.between(now, cert.validUntil) <= AppHealthCheckEngine.EXPIRY_WARNING_WINDOW ->
            evaluateAmberCertificate(cert, now, title, locale)
        else -> evaluateHealthyCertificate(cert, title, locale)
    }
}

private fun evaluateAmberCertificate(
    cert: CertificateHealthInput.Installed,
    now: Instant,
    title: String,
    locale: DiagnosticLocale,
): HealthCheckCard = if (now.isBefore(cert.validFrom)) {
    certCard(
        HealthStatus.AMBER,
        title,
        localizedText(
            locale,
            "El certificado aún no ha entrado en vigor según la hora del dispositivo.",
            "The certificate is not valid yet according to the device clock.",
            "Сертификат ещё не вступил в силу по часам устройства.",
        ),
        localizedText(
            locale,
            "Comprueba la fecha y hora del teléfono o verifica que importaste el certificado correcto.",
            "Check your phone's date and time or confirm you imported the right certificate.",
            "Проверьте дату и время на телефоне или убедитесь, что выбран нужный сертификат.",
        ),
        HealthActionType.OPEN_DATE_TIME_SETTINGS,
    )
} else {
    certCard(
        HealthStatus.AMBER,
        title,
        localizedText(
            locale,
            "Tu certificado caduca pronto (menos de 30 días).",
            "Your certificate expires soon (within 30 days).",
            "Срок действия сертификата скоро истекает (меньше 30 дней).",
        ),
        localizedText(
            locale,
            "Renuévalo antes de que caduque para evitar interrupciones en tus trámites.",
            "Renew it before it expires to avoid interruptions during official procedures.",
            "Продлите его заранее, чтобы не прерывать оформление документов.",
        ),
        HealthActionType.RENEW_CERTIFICATE,
    )
}

private fun evaluateHealthyCertificate(
    cert: CertificateHealthInput.Installed,
    title: String,
    locale: DiagnosticLocale,
): HealthCheckCard {
    val summary = if (cert.isUnlocked) {
        localizedText(
            locale,
            "Certificado válido y desbloqueado para firmar.",
            "Valid certificate unlocked and ready to sign.",
            "Сертификат действителен и разблокирован для подписи.",
        )
    } else {
        localizedText(
            locale,
            "Certificado válido e instalado.",
            "Valid certificate installed.",
            "Действительный сертификат установлен.",
        )
    }
    return certCard(HealthStatus.GREEN, title, summary, noActionHint(locale), HealthActionType.NONE)
}

internal fun evaluateAfirmaHandlerCard(
    state: AfirmaHandlerState,
    locale: DiagnosticLocale,
): HealthCheckCard {
    val title = localizedText(
        locale,
        "Enlace de firma (afirma://)",
        "Signing link handler (afirma://)",
        "Обработчик ссылок afirma://",
    )
    return when (state) {
        AfirmaHandlerState.REGISTERED_DEFAULT -> HealthCheckCard(
            HealthCheckId.AFIRMA_HANDLER_READY,
            HealthStatus.GREEN,
            title,
            localizedText(
                locale,
                "Firma Mobile está lista para abrir enlaces afirma://.",
                "Firma Mobile is set to open afirma:// signing links.",
                "Firma Mobile готова открывать ссылки подписи afirma://.",
            ),
            noActionHint(locale),
            HealthActionType.NONE,
        )

        AfirmaHandlerState.REGISTERED_NON_DEFAULT -> HealthCheckCard(
            HealthCheckId.AFIRMA_HANDLER_READY,
            HealthStatus.AMBER,
            title,
            localizedText(
                locale,
                "Otra aplicación puede interceptar los enlaces afirma://.",
                "Another app may intercept afirma:// signing links.",
                "Другое приложение может перехватывать ссылки afirma://.",
            ),
            localizedText(
                locale,
                "En Ajustes de la app, activa «Abrir de forma predeterminada» para elegir Firma Mobile al firmar.",
                "In App Settings, enable Open by default so portals hand off signing links to Firma Mobile.",
                "В настройках приложения выберите Firma Mobile для открытия ссылок afirma:// по умолчанию.",
            ),
            HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
        )

        AfirmaHandlerState.UNAVAILABLE -> HealthCheckCard(
            HealthCheckId.AFIRMA_HANDLER_READY,
            HealthStatus.RED,
            title,
            localizedText(
                locale,
                "El gestor de enlaces afirma:// no está disponible.",
                "The afirma:// link handler is not available.",
                "Обработчик ссылок afirma:// недоступен.",
            ),
            localizedText(
                locale,
                "Abre los ajustes de enlaces de la aplicación y habilita los enlaces compatibles.",
                "Open the app's link settings and enable supported signing links.",
                "Откройте настройки ссылок приложения и включите поддержку ссылок подписи.",
            ),
            HealthActionType.OPEN_AFIRMA_HANDLER_SETTINGS,
        )
    }
}

internal fun evaluateNotificationsCard(
    state: NotificationHealthState,
    locale: DiagnosticLocale,
): HealthCheckCard {
    val title = localizedText(locale, "Notificaciones", "Notifications", "Уведомления")
    return when (state) {
        NotificationHealthState.ENABLED -> HealthCheckCard(
            HealthCheckId.NOTIFICATIONS_READY,
            HealthStatus.GREEN,
            title,
            localizedText(
                locale,
                "Los avisos de caducidad del certificado están activos.",
                "Certificate expiry reminders are enabled.",
                "Напоминания об истечении сертификата включены.",
            ),
            noActionHint(locale),
            HealthActionType.NONE,
        )

        NotificationHealthState.CHANNEL_MUTED_OR_LIMITED -> HealthCheckCard(
            HealthCheckId.NOTIFICATIONS_READY,
            HealthStatus.AMBER,
            title,
            localizedText(
                locale,
                "Algunos avisos de caducidad están silenciados o limitados.",
                "Some expiry reminder notifications are muted or limited.",
                "Часть уведомлений о сроке сертификата отключена или ограничена.",
            ),
            localizedText(
                locale,
                "Revisa el canal de recordatorios en Ajustes para recibir avisos " +
                    "antes de que caduque tu certificado.",
                "Review the reminder notification channel in Settings so you do not miss expiry alerts.",
                "Проверьте канал напоминаний в настройках, чтобы не пропустить срок продления сертификата.",
            ),
            HealthActionType.ENABLE_NOTIFICATIONS,
        )

        NotificationHealthState.DISABLED -> HealthCheckCard(
            HealthCheckId.NOTIFICATIONS_READY,
            HealthStatus.RED,
            title,
            localizedText(
                locale,
                "Las notificaciones están desactivadas.",
                "Notifications are turned off.",
                "Уведомления отключены.",
            ),
            localizedText(
                locale,
                "Activa las notificaciones para recibir recordatorios locales antes de que caduque tu certificado.",
                "Enable notifications to get local reminders before your certificate expires.",
                "Включите уведомления, чтобы получать локальные напоминания до истечения сертификата.",
            ),
            HealthActionType.ENABLE_NOTIFICATIONS,
        )
    }
}

internal fun evaluateSystemClockCard(
    input: SystemClockHealthInput,
    locale: DiagnosticLocale,
): HealthCheckCard {
    val title = localizedText(locale, "Reloj del sistema", "System clock", "Системные часы")
    val implausible = input.now.isBefore(AppHealthCheckEngine.MIN_PLAUSIBLE_INSTANT) ||
        input.now.isAfter(AppHealthCheckEngine.MAX_PLAUSIBLE_INSTANT)
    val skewed = input.localClockSkew?.abs()?.let { it > AppHealthCheckEngine.MAX_TOLERATED_CLOCK_SKEW } == true
    return when {
        implausible || skewed -> HealthCheckCard(
            HealthCheckId.SYSTEM_CLOCK_HEALTHY,
            HealthStatus.RED,
            title,
            localizedText(
                locale,
                "La fecha u hora del dispositivo parece desajustada.",
                "Your device date or time appears out of sync.",
                "Дата или время на устройстве, похоже, сбиты.",
            ),
            localizedText(
                locale,
                "Activa la fecha y hora automáticas en Ajustes de Android; un reloj desajustado rompe firmas y TLS.",
                "Turn on automatic date and time in Android Settings; an inaccurate clock breaks TLS and signatures.",
                "Включите автоматическую дату и время в настройках Android: сбитые часы мешают TLS и подписи.",
            ),
            HealthActionType.OPEN_DATE_TIME_SETTINGS,
        )
        !input.autoTimeEnabled -> HealthCheckCard(
            HealthCheckId.SYSTEM_CLOCK_HEALTHY,
            HealthStatus.AMBER,
            title,
            localizedText(
                locale,
                "La hora automática de Android está desactivada.",
                "Automatic date and time is turned off.",
                "Автоматическая синхронизация времени отключена.",
            ),
            localizedText(
                locale,
                "Activa «Establecer hora automáticamente» para evitar errores de validez de certificados.",
                "Enable \"Set time automatically\" to avoid certificate validity errors.",
                "Включите «Устанавливать время автоматически», чтобы избежать ошибок проверки сертификата.",
            ),
            HealthActionType.OPEN_DATE_TIME_SETTINGS,
        )
        else -> HealthCheckCard(
            HealthCheckId.SYSTEM_CLOCK_HEALTHY,
            HealthStatus.GREEN,
            title,
            localizedText(
                locale,
                "La fecha y hora automáticas están sincronizadas.",
                "Automatic date and time are active.",
                "Автоматическая дата и время работают корректно.",
            ),
            noActionHint(locale),
            HealthActionType.NONE,
        )
    }
}

private fun certCard(
    status: HealthStatus,
    title: String,
    summary: String,
    hint: String,
    action: HealthActionType,
): HealthCheckCard = HealthCheckCard(
    id = HealthCheckId.CERTIFICATE_READY,
    status = status,
    title = title,
    summary = summary,
    remediationHint = hint,
    actionType = action,
)

private fun noActionHint(locale: DiagnosticLocale): String = localizedText(
    locale,
    "No hace falta ninguna acción.",
    "No action needed.",
    "Никаких действий не требуется.",
)

private fun localizedText(locale: DiagnosticLocale, es: String, en: String, ru: String): String =
    when (locale) {
        DiagnosticLocale.ES -> es
        DiagnosticLocale.EN -> en
        DiagnosticLocale.RU -> ru
    }
