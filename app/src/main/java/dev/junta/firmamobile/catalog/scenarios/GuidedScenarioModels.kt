package dev.junta.firmamobile.catalog.scenarios

import java.net.URI
import java.util.Locale

/** Stable identifier for an offline guided e-Gov scenario. */
@JvmInline
value class GuidedScenarioId(val value: String) {
    init {
        require(ID_PATTERN.matches(value)) {
            "Invalid GuidedScenarioId '$value': must match ${ID_PATTERN.pattern}"
        }
    }

    private companion object {
        val ID_PATTERN = Regex("[a-z0-9][a-z0-9-]{0,95}")
    }
}

/** Supported UI and instruction locales for guided e-Gov scenarios. */
enum class ScenarioLocale(val languageTag: String) {
    ES("es"),
    EN("en"),
    RU("ru"),
    ;

    companion object {
        fun fromLanguageTag(tag: String?): ScenarioLocale {
            val normalized = tag?.trim()?.lowercase(Locale.ROOT)?.substringBefore('-')?.substringBefore('_')
            return when (normalized) {
                "en" -> EN
                "ru" -> RU
                else -> ES
            }
        }

        fun fromLocale(locale: Locale): ScenarioLocale = fromLanguageTag(locale.language)
    }
}

/** Trilingual text bundle (Spanish, English, Russian) for offline guided scenarios. */
data class LocalizedScenarioText(
    val es: String,
    val en: String,
    val ru: String,
) {
    init {
        require(es.isNotBlank()) { "Spanish (es) text must not be blank." }
        require(en.isNotBlank()) { "English (en) text must not be blank." }
        require(ru.isNotBlank()) { "Russian (ru) text must not be blank." }
    }

    fun forLocale(locale: ScenarioLocale): String = when (locale) {
        ScenarioLocale.ES -> es
        ScenarioLocale.EN -> en
        ScenarioLocale.RU -> ru
    }

    fun allValues(): List<String> = listOf(es, en, ru)
}

/** High-level procedure category for quick filtering in the guided recipes catalog. */
enum class GuidedScenarioCategory(val label: LocalizedScenarioText) {
    SOCIAL_SECURITY(
        LocalizedScenarioText(
            es = "Seguridad Social",
            en = "Social Security",
            ru = "Социальное страхование",
        ),
    ),
    TAX_AGENCY(
        LocalizedScenarioText(
            es = "Hacienda (AEAT)",
            en = "Tax Agency (AEAT)",
            ru = "Налоговая (AEAT)",
        ),
    ),
    CITIZEN_FOLDER(
        LocalizedScenarioText(
            es = "Carpeta Ciudadana",
            en = "Citizen Folder",
            ru = "Кабинет гражданина",
        ),
    ),
    NOTIFICATIONS(
        LocalizedScenarioText(
            es = "Notificaciones",
            en = "Notifications",
            ru = "Уведомления",
        ),
    ),
    IMMIGRATION(
        LocalizedScenarioText(
            es = "Extranjería",
            en = "Immigration",
            ru = "Иммиграция (Extranjería)",
        ),
    ),
    TRAFFIC(
        LocalizedScenarioText(
            es = "Tráfico (DGT)",
            en = "Traffic (DGT)",
            ru = "Транспорт (DGT)",
        ),
    ),
    CERTIFICATES(
        LocalizedScenarioText(
            es = "Certificados (FNMT)",
            en = "Certificates (FNMT)",
            ru = "Сертификаты (FNMT)",
        ),
    ),
    ;

    fun labelFor(locale: ScenarioLocale): String = label.forLocale(locale)
}

/**
 * Single step inside a guided scenario.
 *
 * [originalButtonLabel] preserves the exact Spanish UI button or link text shown on the
 * government portal (e.g., "Acceso con Certificado") so non-Spanish users can recognize it.
 */
data class GuidedScenarioStep(
    val stepNumber: Int,
    val instruction: LocalizedScenarioText,
    val originalButtonLabel: String? = null,
) {
    init {
        require(stepNumber >= 1) { "stepNumber must be >= 1, got $stepNumber" }
        require(originalButtonLabel == null || originalButtonLabel.isNotBlank()) {
            "originalButtonLabel must be null or non-blank."
        }
    }

    fun instructionFor(locale: ScenarioLocale): String = instruction.forLocale(locale)
}

/**
 * Curated offline e-Gov scenario ("В 1 клик" quick recipe) with verified Spanish official entry URL,
 * host matching hints, and 3–4 concise multilingual steps.
 */
data class GuidedScenario(
    val id: GuidedScenarioId,
    val category: GuidedScenarioCategory,
    val authority: String,
    val officialUrl: URI,
    val domainHints: Set<String>,
    val requiresCertificate: Boolean,
    val title: LocalizedScenarioText,
    val summary: LocalizedScenarioText,
    val steps: List<GuidedScenarioStep>,
    val keywords: Set<String> = emptySet(),
) {
    init {
        require(authority.isNotBlank()) { "authority must not be blank." }
        require(officialUrl.scheme.equals("https", ignoreCase = true)) {
            "officialUrl must use https scheme: $officialUrl"
        }
        require(!officialUrl.host.isNullOrBlank()) {
            "officialUrl must include a valid host: $officialUrl"
        }
        require(domainHints.isNotEmpty()) { "domainHints must not be empty." }
        require(domainHints.all { it.isNotBlank() && it == it.lowercase(Locale.ROOT) && "://" !in it }) {
            "domainHints must contain lowercase hostnames without schemes: $domainHints"
        }
        require(steps.size in MIN_STEPS..MAX_STEPS) {
            "GuidedScenario '${id.value}' must have $MIN_STEPS..$MAX_STEPS steps, got ${steps.size}"
        }
        steps.forEachIndexed { index, step ->
            require(step.stepNumber == index + 1) {
                "Steps in '${id.value}' must be sequentially numbered starting at 1."
            }
        }
    }

    fun titleFor(locale: ScenarioLocale): String = title.forLocale(locale)

    fun summaryFor(locale: ScenarioLocale): String = summary.forLocale(locale)

    companion object {
        const val MIN_STEPS = 3
        const val MAX_STEPS = 4
    }
}
