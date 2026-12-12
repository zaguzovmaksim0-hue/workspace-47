package dev.junta.firmamobile.docintel

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialPageCollectorTest {
    @Test fun onlyExplicitLabelsYieldReferencesAndNoUnrelatedTextIsReturned() {
        val summary = parse(
            "JUSTIFICANTE DE REGISTRO DE ENTRADA",
            "Persona de ejemplo: Prueba no guardar",
            "Código Seguro de Verificación (CSV): TestA123456789BX",
            "CVE: BOE-A-2026-00000",
            "Nº de registro: REGAGE26e000000000000",
            "N.º de expediente: 26/TEST/00124",
            "NRC: 303ABCD1234567890TEST0",
        )
        assertEquals(OfficialHeading.FILING_RECEIPT, summary.heading)
        assertEquals(OfficialField.entries.toSet(), summary.references.map { it.field }.toSet())
        val csv = summary.references.single { it.field == OfficialField.CSV }
        assertEquals("TestA123456789BX", csv.value)
        assertFalse(csv.toString().contains("TestA"))
        assertFalse(summary.toString().contains("Prueba"))
        assertEquals(1, csv.page)
        assertFalse(summary.omitted)
    }

    @Test fun differentHeadingsAndUnknownTitlesDoNotImplyAnOfficialType() {
        assertNull(parse("Notificación de ejemplo inventada", "El texto cita una RESOLUCIÓN").heading)
        assertNull(parse("RESOLUCIÓN", "CERTIFICADO").heading)
        for ((title, type) in mapOf(
            "JUSTIFICANTE DE PAGO" to OfficialHeading.PAYMENT_RECEIPT,
            "Requerimiento de subsanación" to OfficialHeading.REQUIREMENT,
            "Notificación electrónica" to OfficialHeading.NOTIFICATION,
            "Resolución" to OfficialHeading.DECISION,
            "CERTIFICADO" to OfficialHeading.CERTIFICATE,
        )) assertEquals(title, type, parse(title).heading)
    }

    @Test fun ambiguousDateOrPersonalNumberIsNotAcceptedAsAReference() {
        val summary = parse(
            "Expediente: 01/12/2026", "Expediente: 2026-12-01", "Expediente: 12345678Z",
            "Nº de registro: X1234567L", "Registro: 12/2026", "Nº de registro: 2026/02", "Registro: 601234567",
            "CVE: 1234", "CVE: CVE-2026-12345", "NRC: TEST1234567890", "CSV: 1234567890123456",
            "CSV: 001122334455TEST@example.invalid", "CSV: archivo.csv", "CSV: DOCUMENTOINTERNO",
            "CSV: PruebaIdentificación", "CSV: TEST1234567890 archivo", "Una cita: CSV: 001122334455TEST",
        )
        assertTrue(summary.references.map { it.field }.toString(), summary.references.isEmpty())
    }

    @Test fun boundedEntriesPreservePageLocationsAndRepeatedFooterIsNotDuplicated() {
        val collector = OfficialPageCollector()
        collector.accept(1, "CVE: 00343463\nExpediente: DEMO-2026-00001")
        collector.accept(2, "CVE: 00343463\nCSV: PRUEBA1234567890")
        val summary = collector.finish(PdfRead.Complete(2, 2))
        assertEquals(listOf(1, 1, 2), summary.references.map { it.page })
        assertEquals("00343463", summary.references.first().value)
        val crowded = parse(*(1..60).map { "Expediente: DEMO-2026-$it" }.toTypedArray())
        assertTrue(crowded.omitted)
        assertTrue(crowded.references.size in 1..12)
    }

    @Test fun literalPeriodPreservesWordsButDoesNotInventNotificationDate() {
        val summary = parse(
            "Fecha del documento: 20/11/2026",
            "Plazo de DIEZ (10) días hábiles a contar desde el día siguiente al de la notificación.",
            "Dispone de un mes desde el día siguiente al de la publicación.",
            "Plazo: 30 días naturales.",
            "Plazo máximo de cinco días.",
        )
        assertEquals(listOf(10, 1, 30, 5), summary.terms.map { it.amount })
        assertEquals(TermUnit.entries.toSet(), summary.terms.map { it.unit }.toSet())
        assertEquals(listOf(TermAnchor.NOTIFICATION, TermAnchor.PUBLICATION, null, null), summary.terms.map { it.anchor })
        assertEquals("DIEZ (10) días hábiles", summary.terms.first().phrase)
        assertTrue(summary.terms.none { it.phrase.contains("2026") })
    }

    @Test fun invalidOrOutOfScopeExpressionsAreNotCalculationInputs() {
        val summary = parse(
            "Tiene 15 días naturales de vacaciones",
            "No dispone de 10 días hábiles desde el día siguiente al de la notificación.",
            "Plazo de diez (15) días hábiles.",
            "Plazo de 0 días hábiles",
            "Plazo de 3 horas",
            "Plazo de 400 días hábiles",
            "Plazo de 1,5 meses",
            "Plazo de 15 días laborables",
            "La Administración resolverá en el plazo de dos años.",
        )
        assertTrue(summary.terms.isEmpty())
        val noAnchor = parse("Plazo de un mes a partir de la firma", "Plazo de 10 días desde la fecha del informe")
        assertEquals(2, noAnchor.terms.size)
        assertTrue(noAnchor.terms.none { it.anchor != null })
    }

    @Test fun explicitUrgentSuspendedOrConflictingAuthorityOverridesEvenARecognizedOrdinaryPeriod() {
        val period = "Dispone de diez días hábiles desde el día siguiente al de la notificación."
        for (veto in listOf(
            "Tramitación urgente", "Carácter urgente del procedimiento", "Se tramitará por vía urgente.",
            "Queda suspendido el cómputo.", "Se suspende el cómputo.", "Se amplía el periodo para subsanar.",
            "Periodo prorrogado.", "Ayuntamiento de Madrid", "Gobierno de Canarias",
            "Administración General del Estado", "Administración\nGeneral\ndel\nEstado",
        )) {
            val summary = parse(veto, period)
            assertEquals(1, summary.terms.size)
            assertTrue(veto, summary.possibleException)
        }
        assertFalse(parse("Junta de Andalucía", period).possibleException)
    }

    @Test fun specialTermsCanWrapAcrossLinesAndPagesWithoutLeakingBetweenDocuments() {
        for (text in listOf(
            "Seguridad Social", "Protección internacional", "Silencio administrativo",
            "Régimen especial", "Comparecencia electrónica", "Legislación específica",
        )) {
            val first = text.substringBefore(" ")
            val second = text.substringAfter(" ")
            assertTrue(parse(first, "", second).possibleException)
            val collector = OfficialPageCollector()
            collector.accept(1, first)
            collector.accept(2, second)
            assertTrue(text, collector.finish(PdfRead.Complete(2, 2)).possibleException)
            assertFalse(parse(second).possibleException)
            assertFalse(parse(first, "texto distinto", second).possibleException)
        }
    }

    @Test fun periodUnitsAreAccountedForIndependentlyOfHowTheirAmountsAreWritten() {
        val explicit = "Plazo de DIEZ (10) días hábiles desde el día siguiente al de la notificación."
        assertFalse(parse(explicit).omitted)
        val random = Random(47_003)
        repeat(96) {
            val unit = listOf("días", "semanas", "meses", "horas", "años", "trimestres").random(random)
            val amount = listOf("cinco", "doce", "veintiún", "tres (3)", "10").random(random)
            val gap = listOf(" ", "\n", "\t").random(random)
            val other = "Para el recurso: $amount$gap$unit."
            val mixed = if (random.nextBoolean()) parse("$other $explicit") else parse(explicit, other)
            assertTrue(mixed.omitted)
            assertEquals("DIEZ (10) días hábiles", mixed.terms.single().phrase)
        }
    }

    @Test fun noSilentRestitchAcrossPagesOrInvisibleControls() {
        val accumulator = OfficialPageCollector()
        accumulator.accept(1, "CSV:\nPlazo de diez")
        accumulator.accept(2, "PRUEBA1234567890\ndías naturales\nCSV: TEST1234\u202e567890AB")
        val result = accumulator.finish(PdfRead.Complete(2, 2))
        assertTrue(result.references.isEmpty())
        assertTrue(result.terms.isEmpty())
    }

    @Test fun seededCorpusDoesNotTreatBareIdentifiersAsLabeledOrChangeCase() {
        val random = Random(47_2026)
        repeat(120) {
            val code = "Ab" + (1..14).joinToString("") { random.nextInt(10).toString() }
            val good = parse("c.s.v.: $code", "CSV: $code")
            assertEquals(code, good.references.single().value)
            for (line in listOf(code, "DNI: $code", "CSV: $code,", "CSV: $code/otro", "CSV: $code\u200b")) {
                assertTrue(parse(line).references.isEmpty())
            }
        }
    }

    @Test fun conflictingIssuerOrInterruptedComputationVetoesDatesButKeepsTheQuotedPeriod() {
        val period = "Plazo de 10 días hábiles desde el día siguiente al de la notificación."
        val vetoes = listOf(
            "Ministerio de Justicia", "MINISTERIO DEL INTERIOR", "Comunidad de Madrid",
            "Gobierno Vasco", "Generalitat de Catalunya", "Generalitat Valenciana",
            "Delegación del Gobierno en Sevilla", "Órgano emisor: Ministerio de Educación",
            "Se interrumpe el cómputo.", "Se suspendió el cómputo.",
            "Se ha acordado la paralización del procedimiento.", "Queda interrumpido el cómputo.",
            "Se interrumpe el\ncómputo.", "Se paraliza el procedimiento.", "El cómputo queda interrumpido.",
        )
        val missed = vetoes.filterNot { evidence ->
            val summary = parse(evidence, period)
            assertEquals("10 días hábiles", summary.terms.single().phrase)
            summary.possibleException
        }
        assertTrue("Missing veto: $missed", missed.isEmpty())
        assertTrue(parse(period, "Órgano emisor: Ministerio de Justicia").possibleException)
    }

    @Test fun referencesToOtherBodiesAndServiceOutagesAreNotAnIssuerOrAnInterruptedTerm() {
        val period = "Plazo de 10 días hábiles desde el día siguiente al de la notificación."
        for (note in listOf(
            "Ministerio de Justicia", "Véase el informe del Ministerio de Justicia.", "Referencia: Comunidad de Madrid",
            "Servicio de información del Gobierno Vasco", "Se interrumpe la atención telefónica.",
            "Se suspendió el servicio de cita previa.", "Código de interoperabilidad: Generalitat Valenciana",
        )) {
            val summary = parse("Junta de Andalucía", period, note)
            assertFalse(note, summary.possibleException)
            assertFalse(note, summary.omitted)
        }
    }

    private fun parse(vararg lines: String): DocumentReading.Summary = OfficialPageCollector().apply {
        accept(1, lines.joinToString("\n"))
    }.finish(PdfRead.Complete(1, 1))
}
