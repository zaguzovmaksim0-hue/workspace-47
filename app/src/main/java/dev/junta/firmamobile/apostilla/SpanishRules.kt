package dev.junta.firmamobile.apostilla

import java.time.LocalDate

private val otherEuStates = setOf(
    "AT", "BE", "BG", "CY", "CZ", "DE", "DK", "EE", "FI", "FR", "GR", "HR", "HU",
    "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PL", "PT", "RO", "SE", "SI", "SK",
)
private val educationPartners = otherEuStates + setOf("CH", "LI", "NO", "IS")

private val registryFacts = setOf(
    Subject.BIRTH, Subject.DEATH, Subject.NAME, Subject.MARRIAGE, Subject.MARITAL_STATUS,
    Subject.DIVORCE, Subject.PARENTHOOD, Subject.ADOPTION,
)
private val athensFacts = registryFacts + setOf(
    Subject.RESIDENCE, Subject.NATIONALITY, Subject.CAPACITY_TO_MARRY,
    Subject.REGISTERED_PARTNERSHIP, Subject.END_OF_PARTNERSHIP,
)

/** Article 3(2) of the Apostille Convention gives priority to simpler formalities. */
internal fun authenticationForSpain(
    document: DocumentForSpain,
    on: LocalDate,
    mode: SnapshotMode = SnapshotMode.REVIEWED_YEAR,
): Basis {
    val code = issuerCode(document.country)
    val status = hagueStatusForSpain(code, on, mode)
    if (document.subject == Subject.UNCLASSIFIED) return Basis.CHECK_SUBJECT
    return when (status) {
        HagueStatus.OUTSIDE_SNAPSHOT -> Basis.UNSUPPORTED_DATE
        HagueStatus.UNKNOWN_ISSUER -> Basis.UNKNOWN_ISSUER
        HagueStatus.SPAIN_OBJECTED -> Basis.SPANISH_OBJECTION
        HagueStatus.IN_FORCE -> exception(document, code) ?: Basis.HAGUE
        HagueStatus.NOT_YET_IN_FORCE -> exception(document, code) ?: Basis.PENDING_ENTRY
        HagueStatus.NON_PARTY -> exception(document, code) ?: Basis.DIPLOMATIC_CHAIN
    }
}

private fun exception(doc: DocumentForSpain, code: String): Basis? = when (doc.form) {
    DocumentForm.PRIVATE, DocumentForm.CUSTOMS_OR_TRADE, DocumentForm.OTHER_COPY -> Basis.CHECK_ORIGINAL
    DocumentForm.VIENNA_EXTRACT -> vienna(code, doc.subject)
    DocumentForm.CONSULAR -> euExemption(doc, code) ?: Basis.CONSULAR_RULES
    DocumentForm.CERTIFIED_COPY -> euExemption(doc, code) ?: Basis.CHECK_ORIGINAL
    DocumentForm.SEALED_REGISTRY -> registry(doc, code)
    DocumentForm.PUBLIC_ORIGINAL -> euExemption(doc, code) ?: otherRules(doc, code)
}

// Regulation (EU) 2016/1191, arts. 2–5. A third-country original certified by an EU state
// is OTHER_COPY, not CERTIFIED_COPY. https://eur-lex.europa.eu/eli/reg/2016/1191/oj
private fun euExemption(doc: DocumentForSpain, code: String): Basis? {
    if (code !in otherEuStates) return null
    return when (doc.subject) {
        Subject.CRIMINAL_HISTORY, Subject.ACADEMIC_CREDENTIAL, Subject.ADMINISTRATIVE_RECORD,
        Subject.NOTARIAL_ACT, Subject.UNCLASSIFIED -> null
        Subject.NO_CRIMINAL_RECORD -> when (doc.issuerIsNationality) {
            null -> Basis.CHECK_NATIONALITY
            true -> Basis.EU_PUBLIC_DOCUMENT
            false -> null
        }
        Subject.ELECTION -> when (doc.euElectionConditions) {
            null -> Basis.CHECK_ELECTION
            true -> Basis.EU_PUBLIC_DOCUMENT
            false -> null
        }
        Subject.BIRTH, Subject.ALIVE, Subject.DEATH, Subject.NAME, Subject.MARRIAGE, Subject.MARITAL_STATUS,
        Subject.DIVORCE, Subject.REGISTERED_PARTNERSHIP, Subject.END_OF_PARTNERSHIP, Subject.PARENTHOOD,
        Subject.ADOPTION, Subject.RESIDENCE, Subject.NATIONALITY, Subject.CAPACITY_TO_MARRY -> Basis.EU_PUBLIC_DOCUMENT
    }
}

// Ministry of Education: non-university recognition only, not a general diploma exemption.
// https://www.educacionfpydeportes.gob.es/mc/convalidacion-homologacion/preguntas-frecuentes/faq-homologaciones.html
private fun otherRules(doc: DocumentForSpain, code: String): Basis? = when {
    doc.procedure == Procedure.NON_UNIVERSITY_RECOGNITION &&
        doc.subject == Subject.ACADEMIC_CREDENTIAL && code in educationPartners -> Basis.EDUCATION
    code == "MA" -> Basis.CHECK_TREATY // Verify art. 40's wider judicial-cooperation scope with the recipient.
    code == "RU" && doc.subject in registryFacts -> Basis.CHECK_TREATY
    code == "TR" && doc.subject in athensFacts -> Basis.CHECK_TREATY
    else -> null
}

// Spain–USSR notes apply to Russia, not automatically all successor states:
// BOE-A-1985-6208; BOE-A-2024-23023 §§6–7. Morocco: BOE-A-1997-13925 art. 39.
// Athens CIEC 17 (BOE-A-1981-10570 arts. 1–2): Turkey in force since 1 August 1987.
private fun registry(doc: DocumentForSpain, code: String): Basis? =
    euExemption(doc, code) ?: when {
        code == "TR" && doc.subject in athensFacts -> Basis.ATHENS
        doc.subject !in registryFacts -> Basis.CHECK_ORIGINAL
        code == "RU" -> Basis.RUSSIAN_REGISTRY
        code == "MA" -> Basis.MOROCCAN_REGISTRY
        else -> null
    }

// Vienna CIEC 16 (BOE-A-1983-22432 arts. 1, 8; BOE-A-1987-22424). CIEC status checked 12 Dec
// 2026: GR signed only. Not a request to issue an extract (e.g. Swiss reservation, art. 11).
private val viennaIssuers = setOf(
    "AT", "BA", "BE", "BG", "CH", "CV", "DE", "EE", "FR", "HR", "IT", "LT",
    "LU", "MD", "ME", "MK", "NL", "PL", "PT", "RO", "RS", "SI", "TR",
)
private val viennaFacts = setOf(Subject.BIRTH, Subject.MARRIAGE, Subject.DEATH)

private fun vienna(code: String, subject: Subject): Basis =
    if (code in viennaIssuers && subject in viennaFacts) Basis.VIENNA else Basis.CHECK_TREATY

// Regulation 2016/1191 arts. 6–8. A multilingual form is an aid, not an independent certificate.
private val multilingualFacts = setOf(
    Subject.BIRTH, Subject.ALIVE, Subject.DEATH, Subject.MARRIAGE, Subject.MARITAL_STATUS,
    Subject.CAPACITY_TO_MARRY, Subject.REGISTERED_PARTNERSHIP, Subject.RESIDENCE, Subject.NO_CRIMINAL_RECORD,
)

internal fun translationForSpain(doc: DocumentForSpain, basis: Basis): Translation = when {
    basis == Basis.VIENNA -> Translation.NOT_NEEDED
    doc.language == Language.SPANISH || doc.language == Language.ACCEPTED_BY_RECIPIENT -> Translation.NOT_NEEDED
    basis.route == Route.UNKNOWN -> Translation.UNKNOWN
    basis == Basis.EU_PUBLIC_DOCUMENT && doc.subject in multilingualFacts -> when (doc.euForm) {
        EuForm.SUFFICIENT -> Translation.NOT_NEEDED
        EuForm.PENDING -> Translation.CHECK_FORM
        EuForm.NONE, EuForm.INSUFFICIENT -> certifiedTranslation(doc.language, basis)
    }
    else -> certifiedTranslation(doc.language, basis)
}

private fun certifiedTranslation(language: Language, basis: Basis): Translation = when {
    language == Language.UNKNOWN -> Translation.UNKNOWN
    basis == Basis.EU_PUBLIC_DOCUMENT -> Translation.EU_CERTIFIED
    else -> Translation.OFFICIAL_SPANISH
}
