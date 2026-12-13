package dev.junta.firmamobile.apostilla

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentForSpainTest {
    private val application = LocalDate.of(2026, 12, 12)
    private val birth = DocumentForSpain("FR", Subject.BIRTH, DocumentForm.PUBLIC_ORIGINAL)
    private val diploma = birth.copy(subject = Subject.ACADEMIC_CREDENTIAL)

    @Test
    fun anApostilleDoesNotReplaceTranslationNorIsItAlwaysNecessary() {
        val untranslated = diploma.copy(country = "ru", language = Language.OTHER)
        val plan = prepareForSpain(untranslated, application)
        assertEquals(Basis.HAGUE, plan.authentication)
        assertEquals(Translation.OFFICIAL_SPANISH, plan.translation)
        assertEquals(Translation.NOT_NEEDED, untranslated.copy(language = Language.SPANISH).plan().translation)
        assertEquals(Basis.DIPLOMATIC_CHAIN, diploma.copy(country = "CU").plan().authentication)
        assertEquals(Basis.PENDING_ENTRY, diploma.copy(country = "TH").plan().authentication)
        assertEquals(Route.DIPLOMATIC, diploma.copy(country = "TH").plan().authentication.route)
        assertEquals(Basis.SPANISH_OBJECTION, diploma.copy(country = "XK").plan().authentication)
        assertEquals(Basis.UNKNOWN_ISSUER, diploma.copy(country = "ZZ").plan().authentication)
        assertFalse(plan.projection)
        assertTrue(prepareForSpain(untranslated, application.plusDays(1)).projection)
        assertEquals(Basis.UNSUPPORTED_DATE, prepareForSpain(birth, application.plusYears(1)).authentication)
    }

    @Test
    fun laterYearsCanExplicitlyProjectTheReviewedRoutesWithoutConfirmingValidity() {
        val january = LocalDate.of(2027, 1, 1)
        val certificate = birth.copy(form = DocumentForm.SEALED_REGISTRY, subject = Subject.RESIDENCE)
        val examples = mapOf(
            certificate to Basis.EU_PUBLIC_DOCUMENT,
            diploma.copy(country = "us") to Basis.HAGUE,
            diploma.copy(country = "CU") to Basis.DIPLOMATIC_CHAIN,
            diploma.copy(country = "XK") to Basis.SPANISH_OBJECTION,
            diploma.copy(country = "ZZ") to Basis.UNKNOWN_ISSUER,
        )
        for ((document, expected) in examples) {
            assertEquals(Basis.UNSUPPORTED_DATE, prepareForSpain(document, january).authentication)
            val estimate = prepareForSpain(document, january, SnapshotMode.PROJECT_KNOWN_RULES)
            assertTrue(estimate.projection)
            assertEquals(application, estimate.reviewedOn)
            assertEquals(expected, estimate.authentication)
        }
        val record = birth.copy(
            country = "US", subject = Subject.NO_CRIMINAL_RECORD, procedure = Procedure.NATIONALITY_BY_RESIDENCE,
            dates = DocumentDates.NoExpiry(application),
        )
        val estimate = prepareForSpain(record, january, SnapshotMode.PROJECT_KNOWN_RULES)
        assertEquals(Basis.HAGUE, estimate.authentication)
        assertEquals(ValidityBasis.UNKNOWN, estimate.validity.basis)
        val dated = record.copy(dates = DocumentDates.Printed(application, january))
        assertEquals(Timing.AT_LIMIT, prepareForSpain(dated, january, SnapshotMode.PROJECT_KNOWN_RULES).validity.timing)
    }

    @Test
    fun nonUniversityRecognitionDiffersFromTheEUFreeCirculationList() {
        val recognition = diploma.copy(procedure = Procedure.NON_UNIVERSITY_RECOGNITION)
        for (country in listOf("fr", "DK", "DE", "LI", "NO", "IS", "CH")) {
            assertEquals(Basis.EDUCATION, recognition.copy(country = country).plan().authentication)
            assertEquals(Basis.HAGUE, diploma.copy(country = country).plan().authentication)
        }
        for (country in listOf("US", "UA", "RU", "GB", "CA")) {
            assertEquals(Basis.HAGUE, recognition.copy(country = country).plan().authentication)
        }
        assertEquals(Basis.HAGUE, birth.copy(country = "NO").plan().authentication)
        assertEquals(Basis.EU_PUBLIC_DOCUMENT, birth.copy(country = "PL").plan().authentication)
        assertEquals(Basis.CHECK_ORIGINAL, recognition.copy(form = DocumentForm.CERTIFIED_COPY).plan().authentication)
    }

    @Test
    fun foreignCopiesAndPrivateActsCannotInheritAnExemptionFromAnEUCountry() {
        assertEquals(Basis.EU_PUBLIC_DOCUMENT, birth.copy(form = DocumentForm.CERTIFIED_COPY).plan().authentication)
        assertEquals(Basis.EU_PUBLIC_DOCUMENT, birth.copy(form = DocumentForm.CONSULAR).plan().authentication)
        assertEquals(Basis.CHECK_ORIGINAL, birth.copy(form = DocumentForm.OTHER_COPY).plan().authentication)
        assertEquals(Basis.CHECK_ORIGINAL, birth.copy(form = DocumentForm.PRIVATE).plan().authentication)
        assertEquals(Basis.CHECK_ORIGINAL, birth.copy(form = DocumentForm.CUSTOMS_OR_TRADE).plan().authentication)
        assertEquals(Basis.CONSULAR_RULES, diploma.copy(form = DocumentForm.CONSULAR).plan().authentication)
        val foreign = birth.copy(country = "CN", form = DocumentForm.CONSULAR)
        assertEquals(Basis.CONSULAR_RULES, foreign.plan().authentication)
    }

    @Test
    fun criminalAndElectoralExceptionsHaveExtraConditions() {
        val record = birth.copy(subject = Subject.NO_CRIMINAL_RECORD)
        assertEquals(Basis.CHECK_NATIONALITY, record.plan().authentication)
        assertEquals(Basis.EU_PUBLIC_DOCUMENT, record.copy(issuerIsNationality = true).plan().authentication)
        assertEquals(Basis.HAGUE, record.copy(issuerIsNationality = false).plan().authentication)
        assertEquals(Basis.HAGUE, record.copy(country = "GB", issuerIsNationality = true).plan().authentication)
        assertEquals(Basis.HAGUE, birth.copy(subject = Subject.CRIMINAL_HISTORY).plan().authentication)
        val election = birth.copy(subject = Subject.ELECTION)
        assertEquals(Basis.CHECK_ELECTION, election.plan().authentication)
        assertEquals(Basis.EU_PUBLIC_DOCUMENT, election.copy(euElectionConditions = true).plan().authentication)
        val outsideScope = election.copy(euElectionConditions = false, language = Language.OTHER)
        assertEquals(Basis.HAGUE, outsideScope.plan().authentication)
        assertEquals(Translation.OFFICIAL_SPANISH, outsideScope.plan().translation)
        assertEquals(Basis.CONSULAR_RULES, outsideScope.copy(form = DocumentForm.CONSULAR).plan().authentication)
        assertEquals(Basis.CHECK_ORIGINAL, outsideScope.copy(form = DocumentForm.CERTIFIED_COPY).plan().authentication)
    }

    @Test
    fun sealedRegistryCertificatesUseTheEuScopeNotJustBilateralCivilStatusFacts() {
        for (fact in listOf(Subject.RESIDENCE, Subject.NATIONALITY, Subject.ALIVE)) {
            val paper = birth.copy(
                form = DocumentForm.SEALED_REGISTRY, subject = fact,
                language = Language.OTHER, euForm = EuForm.SUFFICIENT,
            )
            val plan = paper.plan()
            assertEquals(fact.name, Basis.EU_PUBLIC_DOCUMENT, plan.authentication)
            val expected = if (fact == Subject.NATIONALITY) Translation.EU_CERTIFIED else Translation.NOT_NEEDED
            assertEquals(fact.name, expected, plan.translation)
            assertEquals(Basis.CHECK_ORIGINAL, paper.copy(country = "RU").plan().authentication)
            assertEquals(Basis.CHECK_ORIGINAL, paper.copy(form = DocumentForm.OTHER_COPY).plan().authentication)
        }
        val sealed = birth.copy(form = DocumentForm.SEALED_REGISTRY)
        assertEquals(Basis.CHECK_ORIGINAL, sealed.copy(subject = Subject.ACADEMIC_CREDENTIAL).plan().authentication)
        assertEquals(Basis.CHECK_NATIONALITY, sealed.copy(subject = Subject.NO_CRIMINAL_RECORD).plan().authentication)
        assertEquals(Basis.CHECK_ELECTION, sealed.copy(subject = Subject.ELECTION).plan().authentication)
    }

    @Test
    fun formIsATranslationAidOnlyWhenTheReceivingAuthorityAcceptsItAndThePurposeQualifies() {
        val query = birth.copy(language = Language.OTHER)
        assertEquals(Translation.EU_CERTIFIED, query.plan().translation)
        assertEquals(Translation.CHECK_FORM, query.copy(euForm = EuForm.PENDING).plan().translation)
        assertEquals(Translation.EU_CERTIFIED, query.copy(euForm = EuForm.INSUFFICIENT).plan().translation)
        val translated = query.copy(euForm = EuForm.SUFFICIENT)
        assertEquals(Translation.NOT_NEEDED, translated.plan().translation)
        assertEquals(Translation.EU_CERTIFIED, translated.copy(subject = Subject.ADOPTION).plan().translation)
        assertEquals(Translation.OFFICIAL_SPANISH, translated.copy(country = "MX").plan().translation)
        assertEquals(Translation.UNKNOWN, birth.plan().translation)
    }

    @Test
    fun datedAndSignedCivilRegistryTreatiesDoNotExemptAcademicOrCourtDocuments() {
        val certificate = birth.copy(form = DocumentForm.SEALED_REGISTRY, language = Language.OTHER)
        assertEquals(Basis.RUSSIAN_REGISTRY, certificate.copy(country = "RU").plan().authentication)
        assertEquals(Basis.MOROCCAN_REGISTRY, certificate.copy(country = "MA").plan().authentication)
        assertEquals(Basis.ATHENS, certificate.copy(country = "TR").plan().authentication)
        for (country in listOf("RU", "MA", "TR")) {
            assertEquals(Route.UNKNOWN, birth.copy(country = country).plan().authentication.route)
            assertEquals(Translation.OFFICIAL_SPANISH, certificate.copy(country = country).plan().translation)
            assertEquals(Route.UNKNOWN, diploma.copy(country = country, form = DocumentForm.SEALED_REGISTRY)
                .plan().authentication.route)
        }
        assertEquals(Basis.HAGUE, diploma.copy(country = "RU").plan().authentication)
        assertEquals(Basis.CHECK_TREATY, diploma.copy(country = "MA").plan().authentication)
        listOf("UA", "BY", "AM", "UZ", "KZ").forEach {
            assertEquals(Basis.HAGUE, certificate.copy(country = it).plan().authentication)
        }
    }

    @Test
    fun viennaExtractIsNotAnArbitraryBilingualOrMultilingualForm() {
        val swiss = birth.copy(country = "CH", form = DocumentForm.VIENNA_EXTRACT, language = Language.OTHER)
        assertEquals(Basis.VIENNA, swiss.plan().authentication)
        assertEquals(Translation.NOT_NEEDED, swiss.plan().translation)
        assertEquals(Route.UNKNOWN, swiss.copy(country = "RU").plan().authentication.route)
        assertEquals(Route.UNKNOWN, swiss.copy(subject = Subject.DIVORCE).plan().authentication.route)
        assertEquals(Basis.HAGUE, swiss.copy(form = DocumentForm.PUBLIC_ORIGINAL).plan().authentication)
    }

    @Test
    fun europeanScopeAndMultilingualScopeAreDistinctForEverySubjectAndMemberState() {
        val members = "AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI SE".split(' ')
        val withForm = setOf(
            Subject.BIRTH, Subject.ALIVE, Subject.DEATH, Subject.MARRIAGE,
            Subject.CAPACITY_TO_MARRY, Subject.MARITAL_STATUS,
            Subject.REGISTERED_PARTNERSHIP, Subject.RESIDENCE, Subject.NO_CRIMINAL_RECORD,
        )
        val withoutForm = setOf(
            Subject.NAME, Subject.DIVORCE, Subject.END_OF_PARTNERSHIP, Subject.PARENTHOOD,
            Subject.ADOPTION, Subject.NATIONALITY, Subject.ELECTION,
        )
        for (country in members) for (subject in Subject.entries) {
            val report = birth.copy(
                country = country, subject = subject, language = Language.OTHER,
                issuerIsNationality = true, euElectionConditions = true, euForm = EuForm.SUFFICIENT,
            ).plan()
            assertEquals(
                "$country $subject", subject in withForm || subject in withoutForm,
                report.authentication == Basis.EU_PUBLIC_DOCUMENT,
            )
            assertEquals("$country $subject", subject in withForm, report.translation == Translation.NOT_NEEDED)
        }
    }

    @Test
    fun translationEvidenceNeverChangesAuthenticationAndUnsupportedFormsNeverGetARoute() {
        val random = Random(242010)
        val countries = listOf("RU", "FR", "US", "AE", "ZZ", "MA", "UA", "TR", "VN", "ES", "XK")
        repeat(4096) {
            val doc = birth.copy(
                country = countries[random.nextInt(countries.size)],
                subject = Subject.entries[random.nextInt(Subject.entries.size)],
                form = DocumentForm.entries[random.nextInt(DocumentForm.entries.size)],
            )
            val alternate = doc.copy(
                language = Language.entries[random.nextInt(Language.entries.size)],
                euForm = EuForm.entries[random.nextInt(EuForm.entries.size)],
            )
            assertEquals(doc.plan().authentication, alternate.plan().authentication)
            if (doc.form in setOf(DocumentForm.CUSTOMS_OR_TRADE, DocumentForm.OTHER_COPY, DocumentForm.PRIVATE)) {
                assertEquals(Route.UNKNOWN, doc.plan().authentication.route)
            }
        }
    }

    @Test
    fun anUnknownFactRequiresClarificationEvenIfTheCountryNormallyUsesApostilles() {
        for (issuer in listOf("DE", "TR", "RU", "CA", "CU")) {
            val plan = birth.copy(country = issuer, subject = Subject.UNCLASSIFIED).plan()
            assertEquals(Basis.CHECK_SUBJECT, plan.authentication)
            assertEquals(Route.UNKNOWN, plan.authentication.route)
            assertEquals(application, plan.reviewedOn)
        }
    }

    @Test
    fun capacityToMarryIsNotAViennaMarriageRecordAndSignatureAloneIsNotRatification() {
        val extract = birth.copy(form = DocumentForm.VIENNA_EXTRACT, subject = Subject.MARRIAGE)
        assertEquals(Basis.CHECK_TREATY, extract.copy(country = "GR").plan().authentication)
        val parties = "AT BA BE BG CH CV DE EE FR HR IT LT LU MD ME MK NL PL PT RO RS SI TR"
        for (country in parties.split(' ')) {
            val paper = extract.copy(country = country)
            assertEquals(Basis.VIENNA, paper.plan().authentication)
            val capacity = paper.copy(subject = Subject.CAPACITY_TO_MARRY)
            assertEquals(Basis.CHECK_TREATY, capacity.plan().authentication)
        }
    }

    @Test
    fun affirmativeEvidenceOfAcceptanceDoesNotDependOnRecognisingTheSourceLanguage() {
        val matched = birth.copy(euForm = EuForm.SUFFICIENT)
        assertEquals(Translation.NOT_NEEDED, matched.plan().translation)
        assertEquals(Translation.UNKNOWN, matched.copy(country = "AR").plan().translation)
        assertEquals(Translation.UNKNOWN, matched.copy(subject = Subject.DIVORCE).plan().translation)
        val accepted = diploma.copy(country = "BR", language = Language.ACCEPTED_BY_RECIPIENT)
        assertEquals(Translation.NOT_NEEDED, accepted.plan().translation)
    }

    private fun DocumentForSpain.plan() = prepareForSpain(this, application)
}
