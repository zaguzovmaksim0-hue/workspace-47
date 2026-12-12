package dev.junta.firmamobile.verifactuchain

import java.time.LocalDate
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HuellaTest {
    // Published, non-personal example inputs, Huella 0.1.2 §§6.1–6.3. These old dates
    // and abstract totals exercise the algorithm only, not the current alta validator.
    @Test fun reproducesAllThreePublishedDigestsInOrder() {
        val first = InvoiceId("89890001K", "12345678/G33", LocalDate.of(2024, 1, 1))
        val second = first.copy(serial = "12345679/G34")
        val time = OffsetDateTime.parse("2024-01-01T19:20:30+01:00")
        val totals = HuellaTotals(InvoiceType.F1, "12.35", "123.45")
        val genesis = huella(first, time, null, totals)
        assertEquals("3C464DAF61ACB827C65FDA19F352A4E3BDC2C640E9E9FC4CC058073F38F12F60", genesis)
        val next = huella(second, time.plusSeconds(5), genesis, totals)
        assertEquals("F7B94CFD8924EDFF273501B01EE5153E4CE8F259766F88CF6ACB8935802A2B97", next)
        val cancellation = huella(second, time.plusSeconds(10), next, null)
        assertEquals("177547C0D57AC74748561D054A9CEC14B4C4EA23D1BEFD6F2E69E3A388F90C68", cancellation)
    }

    @Test fun malformedPredecessorAndFractionsAreNotSilentlyRewritten() {
        val id = InvoiceId("89890001K", "S01", LocalDate.of(2026, 1, 1))
        val time = OffsetDateTime.parse("2026-01-01T19:20:30+01:00")
        listOf("", "a".repeat(64), "0".repeat(63), "1".repeat(65), "X".repeat(64)).forEach {
            assertThrows(IllegalArgumentException::class.java) { huella(id, time, it, null) }
        }
        assertThrows(IllegalArgumentException::class.java) { huella(id, time.plusNanos(1), null, null) }
    }
}
