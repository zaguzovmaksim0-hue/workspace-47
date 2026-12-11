package dev.junta.firmamobile.catalog.scenarios

import java.net.URI
import java.text.Normalizer
import java.util.Locale

/**
 * Curated offline catalog of the top 8 Spanish e-Gov procedures ("В 1 клик" quick recipes),
 * with multilingual search, category filtering, and official host matching helpers.
 */
object GuidedScenarioCatalog {

    val all: List<GuidedScenario> = listOf(
        GuidedScenario(
            id = GuidedScenarioId("tgss-vida-laboral"),
            category = GuidedScenarioCategory.SOCIAL_SECURITY,
            authority = "TGSS / Importass",
            officialUrl = URI("https://portal.seg-social.gob.es/wps/myportal/importass/importass/personal/"),
            domainHints = setOf(
                "portal.seg-social.gob.es",
                "sede.seg-social.gob.es",
                "idp.seg-social.es",
                "ipce.seg-social.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Informe de Vida Laboral",
                en = "Employment History Report (Vida Laboral)",
                ru = "Справка о трудовом стаже (Vida Laboral)",
            ),
            summary = LocalizedScenarioText(
                es = "Descarga al instante tu informe oficial de cotización en Importass (TGSS).",
                en = "Download your official Social Security contribution history via Importass (TGSS).",
                ru = "Мгновенная выгрузка официальной выписки о стаже и отчислениях в Importass (TGSS).",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Entrar en tu área personal» en el portal Importass.",
                        en = "Tap \"Entrar en tu área personal\" on the Importass portal.",
                        ru = "Нажмите «Entrar en tu área personal» на портале Importass.",
                    ),
                    originalButtonLabel = "Entrar en tu área personal",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Elige «DNIe o certificado» y confirma tu certificado digital en Firma Mobile.",
                        en = "Choose \"DNIe o certificado\" and confirm your digital certificate in Firma Mobile.",
                        ru = "Выберите «DNIe o certificado» и подтвердите цифровой сертификат в Firma Mobile.",
                    ),
                    originalButtonLabel = "DNIe o certificado",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Abre «Consultar vida laboral» dentro de tu área personal.",
                        en = "Open \"Consultar vida laboral\" inside your personal area.",
                        ru = "Откройте раздел «Consultar vida laboral» в личном кабинете.",
                    ),
                    originalButtonLabel = "Consultar vida laboral",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Descargar vida laboral» para guardar el PDF oficial con CSV.",
                        en = "Tap \"Descargar vida laboral\" to save the official PDF with CSV code.",
                        ru = "Нажмите «Descargar vida laboral», чтобы сохранить официальный PDF с кодом CSV.",
                    ),
                    originalButtonLabel = "Descargar vida laboral",
                ),
            ),
            keywords = setOf(
                "vida laboral",
                "tgss",
                "importass",
                "seguridad social",
                "cotizacion",
                "employment history",
                "стаж",
                "соцстрах",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("aeat-estar-al-corriente"),
            category = GuidedScenarioCategory.TAX_AGENCY,
            authority = "AEAT",
            officialUrl = URI("https://sede.agenciatributaria.gob.es/Sede/procedimientoini/G304.shtml"),
            domainHints = setOf(
                "sede.agenciatributaria.gob.es",
                "www1.agenciatributaria.gob.es",
                "www2.agenciatributaria.gob.es",
                "www6.agenciatributaria.gob.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Certificado de Estar al Corriente",
                en = "Tax Compliance Certificate (AEAT)",
                ru = "Справка об отсутствии налоговых долгов (AEAT)",
            ),
            summary = LocalizedScenarioText(
                es = "Obtén el certificado tributario de estar al corriente de obligaciones con Hacienda.",
                en = "Request your official AEAT certificate confirming you are up to date with taxes.",
                ru = "Получите официальную справку налоговой об отсутствии задолженностей.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "En el trámite G304 pulsa «Solicitud» para iniciar el certificado.",
                        en = "On procedure G304 tap \"Solicitud\" to start the certificate request.",
                        ru = "На странице процедуры G304 нажмите «Solicitud» для подачи запроса.",
                    ),
                    originalButtonLabel = "Solicitud",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Selecciona «Acceso con Certificado o DNIe» y aprueba el certificado.",
                        en = "Select \"Acceso con Certificado o DNIe\" and approve your certificate.",
                        ru = "Выберите «Acceso con Certificado o DNIe» и подтвердите сертификат.",
                    ),
                    originalButtonLabel = "Acceso con Certificado o DNIe",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Elige el tipo de certificado (genérico o subvenciones) y pulsa «Firmar y Enviar».",
                        en = "Pick the certificate purpose (general or grants) and tap \"Firmar y Enviar\".",
                        ru = "Выберите назначение справки и нажмите «Firmar y Enviar».",
                    ),
                    originalButtonLabel = "Firmar y Enviar",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Descarga el justificante y el PDF desde «Descargar certificado».",
                        en = "Download the signed PDF directly from \"Descargar certificado\".",
                        ru = "Скачайте готовый PDF-документ по кнопке «Descargar certificado».",
                    ),
                    originalButtonLabel = "Descargar certificado",
                ),
            ),
            keywords = setOf(
                "aeat",
                "hacienda",
                "estar al corriente",
                "certificado tributario",
                "g304",
                "tax compliance",
                "налоговая",
                "долги",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("aeat-renta-expedientes"),
            category = GuidedScenarioCategory.TAX_AGENCY,
            authority = "AEAT",
            officialUrl = URI("https://sede.agenciatributaria.gob.es/Sede/mi-area-personal.html"),
            domainHints = setOf(
                "sede.agenciatributaria.gob.es",
                "www1.agenciatributaria.gob.es",
                "www2.agenciatributaria.gob.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Declaración de la Renta / Mis Expedientes",
                en = "Income Tax Return (Renta) & My Files",
                ru = "Декларация Renta и мои дела (AEAT)",
            ),
            summary = LocalizedScenarioText(
                es = "Consulta el estado de tu Renta, declaraciones presentadas y expedientes en AEAT.",
                en = "Check your IRPF tax return status, filed returns, and open AEAT cases.",
                ru = "Проверка статуса декларации Renta, поданных отчётов и дел в налоговой.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Abre «Mis expedientes» en el Área Personal de la Agencia Tributaria.",
                        en = "Open \"Mis expedientes\" inside the AEAT Personal Area.",
                        ru = "Откройте «Mis expedientes» в личном кабинете Agencia Tributaria.",
                    ),
                    originalButtonLabel = "Mis expedientes",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Acceso con Certificado o DNIe» y autentícate con tu certificado.",
                        en = "Tap \"Acceso con Certificado o DNIe\" and authenticate with your certificate.",
                        ru = "Нажмите «Acceso con Certificado o DNIe» и войдите по сертификату.",
                    ),
                    originalButtonLabel = "Acceso con Certificado o DNIe",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Filtra por ejercicio fiscal o entra en «Renta / Borrador» para ver el detalle.",
                        en = "Filter by tax year or open \"Renta / Borrador\" to inspect your return.",
                        ru = "Выберите налоговый год или откройте «Renta / Borrador» для просмотра деталей.",
                    ),
                    originalButtonLabel = "Renta / Borrador",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Consultar expediente» para revisar estado de devolución o descargar el PDF.",
                        en = "Tap \"Consultar expediente\" to check refund status or download the PDF.",
                        ru = "Нажмите «Consultar expediente», чтобы проверить возврат или скачать PDF.",
                    ),
                    originalButtonLabel = "Consultar expediente",
                ),
            ),
            keywords = setOf(
                "renta",
                "irpf",
                "aeat",
                "hacienda",
                "mis expedientes",
                "tax return",
                "декларация",
                "налоги",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("age-carpeta-ciudadana"),
            category = GuidedScenarioCategory.CITIZEN_FOLDER,
            authority = "AGE — Mi Carpeta Ciudadana",
            officialUrl = URI("https://carpetaciudadana.gob.es/"),
            domainHints = setOf(
                "carpetaciudadana.gob.es",
                "carpeta.gob.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Carpeta Ciudadana",
                en = "Citizen Folder (Carpeta Ciudadana)",
                ru = "Кабинет гражданина (Carpeta Ciudadana)",
            ),
            summary = LocalizedScenarioText(
                es = "Revisa en un solo sitio tus expedientes, padrón, titulaciones y citas con la AGE.",
                en = "View your public administration files, padrón, degrees, and appointments in one place.",
                ru = "Единый кабинет для проверки дел, прописки (padrón), дипломов и записей.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Acceder a la Carpeta» en la portada oficial.",
                        en = "Tap \"Acceder a la Carpeta\" on the official home page.",
                        ru = "Нажмите «Acceder a la Carpeta» на главной странице портала.",
                    ),
                    originalButtonLabel = "Acceder a la Carpeta",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "En la pasarela Cl@ve selecciona «DNIe / Certificado electrónico».",
                        en = "On the Cl@ve gateway choose \"DNIe / Certificado electrónico\".",
                        ru = "На экране Cl@ve выберите «DNIe / Certificado electrónico».",
                    ),
                    originalButtonLabel = "DNIe / Certificado electrónico",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Explora «Mis expedientes» o «Mi carpeta» para consultar avisos y documentos.",
                        en = "Browse \"Mis expedientes\" or \"Mi carpeta\" to review alerts and documents.",
                        ru = "Откройте «Mis expedientes» или «Mi carpeta» для просмотра уведомлений и справок.",
                    ),
                    originalButtonLabel = "Mis expedientes",
                ),
            ),
            keywords = setOf(
                "carpeta ciudadana",
                "carpeta.gob.es",
                "padron",
                "expedientes",
                "citizen folder",
                "кабинет гражданина",
                "прописка",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("dehu-notificaciones"),
            category = GuidedScenarioCategory.NOTIFICATIONS,
            authority = "DEHú — Red SARA",
            officialUrl = URI("https://dehu.redsara.es/"),
            domainHints = setOf(
                "dehu.redsara.es",
                "notificaciones.060.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "DEHú — Notificaciones Oficiales",
                en = "DEHú — Official Electronic Notifications",
                ru = "DEHú — Официальные уведомления",
            ),
            summary = LocalizedScenarioText(
                es = "Consulta y firma la comparecencia de notificaciones electrónicas de organismos públicos.",
                en = "Read and sign receipt of official electronic notifications from Spanish agencies.",
                ru = "Просмотр и подписание получения официальных уведомлений от госорганов.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Acceso con Certificado» en la pantalla inicial de DEHú.",
                        en = "Tap \"Acceso con Certificado\" on the DEHú welcome screen.",
                        ru = "Нажмите «Acceso con Certificado» на стартовой странице DEHú.",
                    ),
                    originalButtonLabel = "Acceso con Certificado",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Selecciona «DNIe / Certificado electrónico» y confirma el certificado.",
                        en = "Choose \"DNIe / Certificado electrónico\" and confirm your certificate.",
                        ru = "Выберите «DNIe / Certificado electrónico» и подтвердите сертификат.",
                    ),
                    originalButtonLabel = "DNIe / Certificado electrónico",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Abre la pestaña «Notificaciones pendientes» y elige el aviso a consultar.",
                        en = "Open \"Notificaciones pendientes\" and select the notification to inspect.",
                        ru = "Откройте вкладку «Notificaciones pendientes» и выберите нужное уведомление.",
                    ),
                    originalButtonLabel = "Notificaciones pendientes",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Firmar y comparecer» para abrir el contenido oficial y descargar el resguardo.",
                        en = "Tap \"Firmar y comparecer\" to open the official notice and download the receipt.",
                        ru = "Нажмите «Firmar y comparecer», чтобы открыть текст уведомления и скачать квитанцию.",
                    ),
                    originalButtonLabel = "Firmar y comparecer",
                ),
            ),
            keywords = setOf(
                "dehu",
                "redsara",
                "notificaciones",
                "comparecer",
                "notifications",
                "уведомления",
                "письма",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("extranjeria-mercurio"),
            category = GuidedScenarioCategory.IMMIGRATION,
            authority = "Extranjería — Mercurio",
            officialUrl = URI("https://sede.administracionespublicas.gob.es/mercurio/inicioMercurio.html"),
            domainHints = setOf(
                "sede.administracionespublicas.gob.es",
                "sede.mpt.gob.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Extranjería — Mercurio",
                en = "Immigration Portal — Mercurio",
                ru = "Иммиграция — Портал Mercurio",
            ),
            summary = LocalizedScenarioText(
                es = "Presenta renovaciones, aportación de documentos o solicitudes de extranjería en Mercurio.",
                en = "Submit residence renewals, supporting documents, or new immigration applications.",
                ru = "Подача продлений ВНЖ, досыл документов и новых заявок в Extranjería через Mercurio.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Continuar» en la página informativa de Mercurio.",
                        en = "Tap \"Continuar\" on the Mercurio overview page.",
                        ru = "Нажмите «Continuar» на информационной странице Mercurio.",
                    ),
                    originalButtonLabel = "Continuar",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Elige «Acceso con Certificado» para identificarte con tu certificado digital.",
                        en = "Choose \"Acceso con Certificado\" to sign in with your digital certificate.",
                        ru = "Выберите «Acceso con Certificado» для входа по цифровому сертификату.",
                    ),
                    originalButtonLabel = "Acceso con Certificado",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Selecciona «Presentar renovación» o «Aportar documentación» según tu trámite.",
                        en = "Pick \"Presentar renovación\" or \"Aportar documentación\" for your procedure.",
                        ru = "Выберите «Presentar renovación» или «Aportar documentación» под вашу задачу.",
                    ),
                    originalButtonLabel = "Presentar renovación",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Adjunta los PDF y pulsa «Firmar y registrar» para obtener el justificante.",
                        en = "Attach your PDFs and tap \"Firmar y registrar\" to obtain the filing receipt.",
                        ru = "Прикрепите PDF-файлы и нажмите «Firmar y registrar» для получения квитанции.",
                    ),
                    originalButtonLabel = "Firmar y registrar",
                ),
            ),
            keywords = setOf(
                "extranjeria",
                "mercurio",
                "nie",
                "tie",
                "residencia",
                "renovacion",
                "immigration",
                "внж",
                "экстранхерия",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("dgt-puntos-multas"),
            category = GuidedScenarioCategory.TRAFFIC,
            authority = "DGT",
            officialUrl = URI("https://sede.dgt.gob.es/es/permisos-de-conducir/consulta-tus-puntos/"),
            domainHints = setOf(
                "sede.dgt.gob.es",
                "sedeclave.dgt.gob.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "DGT — Puntos y Multas",
                en = "DGT — Driving Points & Fines",
                ru = "DGT — Баллы прав и штрафы",
            ),
            summary = LocalizedScenarioText(
                es = "Consulta tu saldo de puntos del carnet, historial y multas pendientes en la DGT.",
                en = "Check your Spanish driving license points balance, history, and pending fines.",
                ru = "Проверка остатка баллов водительских прав, истории и штрафов в DGT.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Consulta de puntos con certificado» en la ficha de la DGT.",
                        en = "Tap \"Consulta de puntos con certificado\" on the DGT service page.",
                        ru = "Нажмите «Consulta de puntos con certificado» на странице услуги DGT.",
                    ),
                    originalButtonLabel = "Consulta de puntos con certificado",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Elige «DNIe / Certificado electrónico» en la pasarela Cl@ve.",
                        en = "Select \"DNIe / Certificado electrónico\" on the Cl@ve screen.",
                        ru = "Выберите «DNIe / Certificado electrónico» на экране Cl@ve.",
                    ),
                    originalButtonLabel = "DNIe / Certificado electrónico",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Revisa tu saldo de puntos o abre «Mis multas» para comprobar sanciones.",
                        en = "Review your points balance or open \"Mis multas\" to check traffic fines.",
                        ru = "Проверьте баланс баллов или откройте «Mis multas» для проверки штрафов.",
                    ),
                    originalButtonLabel = "Mis multas",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Si necesitas justificante, pulsa «Descargar certificado de puntos».",
                        en = "If you need proof, tap \"Descargar certificado de puntos\".",
                        ru = "Если нужна справка, нажмите «Descargar certificado de puntos».",
                    ),
                    originalButtonLabel = "Descargar certificado de puntos",
                ),
            ),
            keywords = setOf(
                "dgt",
                "puntos",
                "multas",
                "carnet",
                "trafico",
                "driving points",
                "fines",
                "штрафы",
                "права",
            ),
        ),
        GuidedScenario(
            id = GuidedScenarioId("fnmt-renovacion-certificado"),
            category = GuidedScenarioCategory.CERTIFICATES,
            authority = "FNMT-RCM",
            officialUrl = URI("https://www.sede.fnmt.gob.es/certificados/persona-fisica/renovar"),
            domainHints = setOf(
                "sede.fnmt.gob.es",
                "www.sede.fnmt.gob.es",
                "ceres.fnmt.es",
            ),
            requiresCertificate = true,
            title = LocalizedScenarioText(
                es = "Renovación Certificado FNMT",
                en = "FNMT Certificate Renewal",
                ru = "Продление сертификата FNMT",
            ),
            summary = LocalizedScenarioText(
                es = "Renueva tu certificado de Persona Física FNMT en los últimos 60 días antes de caducar.",
                en = "Renew your FNMT personal digital certificate within 60 days before expiration.",
                ru = "Продление личного сертификата FNMT в течение последних 60 дней до истечения срока.",
            ),
            steps = listOf(
                GuidedScenarioStep(
                    stepNumber = 1,
                    instruction = LocalizedScenarioText(
                        es = "Abre «Solicitar Renovación» dentro del apartado de Persona Física FNMT.",
                        en = "Open \"Solicitar Renovación\" in the FNMT Personal Certificate section.",
                        ru = "Откройте «Solicitar Renovación» в разделе сертификата физического лица FNMT.",
                    ),
                    originalButtonLabel = "Solicitar Renovación",
                ),
                GuidedScenarioStep(
                    stepNumber = 2,
                    instruction = LocalizedScenarioText(
                        es = "Pulsa «Acceso con Certificado» usando tu certificado FNMT todavía vigente.",
                        en = "Tap \"Acceso con Certificado\" using your still-valid FNMT certificate.",
                        ru = "Нажмите «Acceso con Certificado», используя действующий сертификат FNMT.",
                    ),
                    originalButtonLabel = "Acceso con Certificado",
                ),
                GuidedScenarioStep(
                    stepNumber = 3,
                    instruction = LocalizedScenarioText(
                        es = "Revisa tus datos, acepta condiciones y pulsa «Firmar solicitud».",
                        en = "Verify your details, accept the terms, and tap \"Firmar solicitud\".",
                        ru = "Проверьте данные, примите условия и нажмите «Firmar solicitud».",
                    ),
                    originalButtonLabel = "Firmar solicitud",
                ),
                GuidedScenarioStep(
                    stepNumber = 4,
                    instruction = LocalizedScenarioText(
                        es = "Con el código recibido por correo, entra en «Descargar Certificado» e impórtalo.",
                        en = "Using the emailed code, open \"Descargar Certificado\" and import it.",
                        ru = "С кодом из письма откройте «Descargar Certificado» и импортируйте сертификат.",
                    ),
                    originalButtonLabel = "Descargar Certificado",
                ),
            ),
            keywords = setOf(
                "fnmt",
                "certificado",
                "renovar",
                "renovacion",
                "ceres",
                "certificate renewal",
                "сертификат",
                "продление",
            ),
        ),
    )

    private val byIdMap: Map<String, GuidedScenario> = all.associateBy { it.id.value }

    fun findById(id: GuidedScenarioId): GuidedScenario? = byIdMap[id.value]

    fun findById(rawId: String): GuidedScenario? = byIdMap[rawId.trim().lowercase(Locale.ROOT)]

    fun filterByCategory(category: GuidedScenarioCategory?): List<GuidedScenario> =
        if (category == null) all else all.filter { it.category == category }

    /**
     * Searches scenarios by optional [category] and free-text [query], matching localized titles,
     * summaries, authority, steps, Spanish original button labels, and multilingual keywords.
     */
    fun search(
        query: String,
        locale: ScenarioLocale = ScenarioLocale.ES,
        category: GuidedScenarioCategory? = null,
    ): List<GuidedScenario> {
        val scoped = filterByCategory(category)
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return scoped

        return scoped.filter { scenario ->
            val searchableFields = buildSearchableCorpus(scenario, locale)
            tokens.all { token -> searchableFields.any { field -> token in field } }
        }
    }

    /**
     * Finds all scenarios whose [GuidedScenario.domainHints] match [hostOrUrl] (exact host or
     * valid subdomain boundary). Rejects empty or malformed hosts.
     */
    fun findByHost(hostOrUrl: String): List<GuidedScenario> {
        val normalizedHost = extractNormalizedHost(hostOrUrl) ?: return emptyList()
        return all.filter { scenario ->
            scenario.domainHints.any { hint -> hostMatchesHint(normalizedHost, hint) }
        }
    }

    /**
     * Finds all scenarios matching the given HTTPS [url], ordered with the most specific URL/host
     * match first (e.g. distinguishing multiple AEAT procedures by path prefix).
     */
    fun findByUrl(url: String): List<GuidedScenario> {
        val uri = parseHttpsUri(url) ?: return emptyList()
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return emptyList()
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)

        return all
            .mapIndexedNotNull { index, scenario ->
                val score = urlMatchScore(scenario, host, path)
                if (score > 0) Triple(scenario, score, index) else null
            }
            .sortedWith(compareByDescending<Triple<GuidedScenario, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
    }

    /** Returns the highest-priority scenario matching [url], or `null` if no official host matches. */
    fun findBestMatchForUrl(url: String): GuidedScenario? = findByUrl(url).firstOrNull()

    private fun urlMatchScore(scenario: GuidedScenario, host: String, path: String): Int {
        val exactOfficialHost = scenario.officialUrl.host.equals(host, ignoreCase = true)
        val exactHint = scenario.domainHints.any { it == host }
        val subdomainHint = scenario.domainHints.any { hostMatchesHint(host, it) }
        if (!exactOfficialHost && !exactHint && !subdomainHint) return 0

        var score = when {
            exactOfficialHost -> 30
            exactHint -> 20
            else -> 10
        }
        val officialPath = scenario.officialUrl.path.orEmpty().lowercase(Locale.ROOT).trimEnd('/')
        if (officialPath.isNotEmpty() && path.trimEnd('/').startsWith(officialPath)) {
            score += 50
        }
        return score
    }

    private fun parseHttpsUri(raw: String): URI? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrBlank()) return null
        return uri
    }

    private fun extractNormalizedHost(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if ("://" in trimmed) {
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            uri.host
        } else {
            val withoutPath = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
            withoutPath.substringBefore(':')
        }
        val normalized = candidate?.trim()?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
        if (normalized.isEmpty() || '.' !in normalized || normalized.any(Char::isWhitespace)) return null
        return normalized
    }

    private fun hostMatchesHint(host: String, hint: String): Boolean =
        host == hint || host.endsWith(".$hint")

    private fun buildSearchableCorpus(scenario: GuidedScenario, locale: ScenarioLocale): List<String> = buildList {
        add(normalize(scenario.titleFor(locale)))
        add(normalize(scenario.summaryFor(locale)))
        add(normalize(scenario.category.labelFor(locale)))
        add(normalize(scenario.authority))
        addAll(scenario.title.allValues().map(::normalize))
        addAll(scenario.summary.allValues().map(::normalize))
        addAll(scenario.category.label.allValues().map(::normalize))
        addAll(scenario.keywords.map(::normalize))
        addAll(scenario.domainHints.map(::normalize))
        scenario.steps.forEach { step ->
            add(normalize(step.instructionFor(locale)))
            step.originalButtonLabel?.let { add(normalize(it)) }
        }
    }

    private fun tokenize(input: String): List<String> =
        normalize(input).split(' ').filter(String::isNotBlank)

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val withoutDiacritics = DIACRITICS_REGEX.replace(decomposed, "")
        return NON_ALNUM_REGEX.replace(withoutDiacritics, " ").trim()
    }

    private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}.]+")
}
