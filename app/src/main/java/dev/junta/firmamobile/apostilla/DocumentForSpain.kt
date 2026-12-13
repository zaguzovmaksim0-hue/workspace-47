package dev.junta.firmamobile.apostilla

import java.time.LocalDate

/** The main fact the document establishes, not terms mentioned in its text. */
internal enum class Subject {
    BIRTH, ALIVE, DEATH, NAME,
    MARRIAGE, CAPACITY_TO_MARRY, MARITAL_STATUS, DIVORCE,
    REGISTERED_PARTNERSHIP, END_OF_PARTNERSHIP,
    PARENTHOOD, ADOPTION, RESIDENCE, NATIONALITY,
    NO_CRIMINAL_RECORD, CRIMINAL_HISTORY, ELECTION,
    ACADEMIC_CREDENTIAL, NOTARIAL_ACT, ADMINISTRATIVE_RECORD, UNCLASSIFIED,
}

internal enum class DocumentForm {
    PUBLIC_ORIGINAL,

    /**
     * Dated, signed, officially sealed civil registration certificate issued by the competent
     * authority under the applicable procedure. Where compliance is unclear (e.g. Russian
     * diplomatic channel, BOE-A-2024-23023 §7), use PUBLIC_ORIGINAL for a treaty check.
     */
    SEALED_REGISTRY,

    /** In-scope CIEC 16 extract already issued on official form A/B/C, including Spanish. */
    VIENNA_EXTRACT,

    /** Authorised true copy of an original public document FROM THE SAME MEMBER STATE. */
    CERTIFIED_COPY,
    OTHER_COPY,
    CONSULAR,
    PRIVATE,
    CUSTOMS_OR_TRADE,
}

internal enum class Procedure { GENERAL, NON_UNIVERSITY_RECOGNITION, NATIONALITY_BY_RESIDENCE }
internal enum class Language { SPANISH, ACCEPTED_BY_RECIPIENT, OTHER, UNKNOWN }

/** Attached official EU multilingual standard form. Sufficiency is the recipient's decision. */
internal enum class EuForm { NONE, PENDING, SUFFICIENT, INSUFFICIENT }

/**
 * Foreign document for a Spanish public authority. No applicant identifiers are needed.
 * DIVORCE includes annulment/legal separation. Partnership
 * includes capacity and status, END_OF_PARTNERSHIP includes dissolution and annulment.
 * [issuerIsNationality] is true if the person is a national of the issuing Member State.
 * [euElectionConditions] means evidence for a non-Spanish EU citizen resident in Spain voting
 * or standing here in municipal or European Parliament elections under art. 2(2).
 */
internal data class DocumentForSpain(
    val country: String,
    val subject: Subject,
    val form: DocumentForm,
    val procedure: Procedure = Procedure.GENERAL,
    val language: Language = Language.UNKNOWN,
    val issuerIsNationality: Boolean? = null,
    val euElectionConditions: Boolean? = null,
    val euForm: EuForm = EuForm.NONE,
    val dates: DocumentDates = DocumentDates.Unchecked,
)

internal enum class Route { APOSTILLE, DIPLOMATIC, EXEMPT, UNKNOWN }

internal enum class Basis(val route: Route) {
    HAGUE(Route.APOSTILLE),
    DIPLOMATIC_CHAIN(Route.DIPLOMATIC),
    PENDING_ENTRY(Route.DIPLOMATIC),
    EU_PUBLIC_DOCUMENT(Route.EXEMPT),
    EDUCATION(Route.EXEMPT),
    RUSSIAN_REGISTRY(Route.EXEMPT),
    MOROCCAN_REGISTRY(Route.EXEMPT),
    ATHENS(Route.EXEMPT),
    VIENNA(Route.EXEMPT),
    UNSUPPORTED_DATE(Route.UNKNOWN),
    UNKNOWN_ISSUER(Route.UNKNOWN),
    SPANISH_OBJECTION(Route.UNKNOWN),
    CHECK_ORIGINAL(Route.UNKNOWN),
    CHECK_SUBJECT(Route.UNKNOWN),
    CONSULAR_RULES(Route.UNKNOWN),
    CHECK_NATIONALITY(Route.UNKNOWN),
    CHECK_ELECTION(Route.UNKNOWN),
    CHECK_TREATY(Route.UNKNOWN),
}

/**
 * OFFICIAL_SPANISH: obtain an official Spanish translation, e.g. a traducción jurada, not
 * necessarily the only admissible route. EU_CERTIFIED allows certification in any Member State.
 * https://www.exteriores.gob.es/es/ServiciosAlCiudadano/Paginas/Legalizacion-y-Apostilla.aspx
 */
internal enum class Translation { NOT_NEEDED, OFFICIAL_SPANISH, EU_CERTIFIED, CHECK_FORM, UNKNOWN }

internal data class DocumentPlan(
    val authentication: Basis,
    val translation: Translation,
    val validity: Validity,
    val projection: Boolean,
) {
    val reviewedOn: LocalDate get() = DOCUMENT_RULES_REVIEWED
}

/**
 * Standard route IF authentication is requested and no further special agreement applies.
 * An exemption does not imply acceptance of a copy or legal recognition of its contents.
 * Projection = filing after review; recheck before presentation. By default only the reviewed
 * calendar year is covered. PROJECT_KNOWN_RULES carries the known authentication routes into
 * later years, not new treaties or assumptions about a document's period of validity.
 */
internal fun prepareForSpain(
    document: DocumentForSpain,
    filingOn: LocalDate,
    mode: SnapshotMode = SnapshotMode.REVIEWED_YEAR,
): DocumentPlan {
    val basis = authenticationForSpain(document, filingOn, mode)
    return DocumentPlan(
        authentication = basis,
        translation = translationForSpain(document, basis),
        validity = documentValidity(document, filingOn),
        projection = filingOn > DOCUMENT_RULES_REVIEWED,
    )
}
