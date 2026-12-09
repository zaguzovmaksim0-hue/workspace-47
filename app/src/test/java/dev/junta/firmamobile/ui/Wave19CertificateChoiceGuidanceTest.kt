package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateEntryChoice
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Wave19CertificateChoiceGuidanceTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")
    private val presentation = Wave12CertificateChoicePresentation(Locale.ENGLISH, ZoneOffset.UTC)
    private val resources get() = ApplicationProvider.getApplicationContext<Context>().let { context ->
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        context.createConfigurationContext(config).resources
    }

    @Test
    fun seededChoicesPreserveOrderNumbersIdentityAndDateOnlyHints() {
        val random = Random(1902)
        val res = resources
        val guidance = res.getString(R.string.wave19_choice_guidance)
        assertTrue(guidance.contains("holder, issuer and expiry date"))
        assertTrue(guidance.contains("only describes date validity"))
        val calls = mutableListOf<CertificateEntryChoice>()
        val actions = CertificateEntryChoiceActions({ calls += it }, {})
        repeat(200) {
            val entries = (1..random.nextInt(0, 16)).shuffled(random).map { number ->
                val from = now.plusSeconds(random.nextLong(-120, 120))
                val owner = if (random.nextBoolean()) "Same holder" else "Holder $number"
                CertificateEntryChoice(
                    number,
                    CertificateSummary(owner, "Issuer $number", from, from.plusSeconds(random.nextLong(0, 180))),
                    "fingerprint-$number",
                )
            }
            val rows = presentation.rows(entries, now)
            assertEquals(entries.size, rows.size)
            assertEquals(entries.map { it.number }, rows.map { it.choice.number })
            assertEquals("Certificates found: ${entries.size}", res.getString(R.string.wave19_choice_count, rows.size))
            val availableActions = if (random.nextBoolean()) actions else null
            assertEquals(availableActions != null, availableActions.choiceEnabled)
            assertTrue(calls.isEmpty())
            entries.zip(rows).forEach { (entry, row) ->
                assertSame(entry, row.choice)
                val expected = when {
                    now < entry.summary.validFrom -> "Its validity period has not started yet."
                    now > entry.summary.validUntil -> "It has expired. You will normally need a current certificate."
                    else -> null
                }
                val hint = row.status.choiceHintRes()?.let { res.getString(it) }
                assertEquals(expected, hint)
                val text = listOfNotNull(guidance, hint, res.getString(row.status.labelRes())).joinToString(" ")
                assertFalse(text.contains("trusted", ignoreCase = true))
                assertFalse(text.contains("revocation checked", ignoreCase = true))
                assertFalse(text.contains("not revoked", ignoreCase = true))
            }
        }
    }

    @Test
    fun duplicateOwnerExpiredAndValidRemainSelectableAndFutureHasSeparateHint() {
        val entries = listOf(
            choice(8, now.minusSeconds(100), now.minusSeconds(1)),
            choice(2, now.minusSeconds(100), now.plusSeconds(100)),
            choice(5, now.plusSeconds(1), now.plusSeconds(200)),
        )
        val rows = presentation.rows(entries, now)
        assertEquals(listOf(8, 2, 5), rows.map { it.choice.number })
        assertEquals(listOf(CertificateValidityStatus.EXPIRED, CertificateValidityStatus.VALID,
            CertificateValidityStatus.NOT_YET_VALID), rows.map { it.status })
        assertEquals(R.string.wave19_choice_expired_hint, rows[0].status.choiceHintRes())
        assertNull(rows[1].status.choiceHintRes())
        assertEquals(R.string.wave19_choice_future_hint, rows[2].status.choiceHintRes())
        val calls = mutableListOf<CertificateEntryChoice>()
        var cancels = 0
        val actions = CertificateEntryChoiceActions({ calls += it }, { cancels++ })
        assertTrue(actions.choiceEnabled)
        rows.forEach { actions.onChoose(it.choice) }
        entries.zip(calls).forEach { (entry, call) -> assertSame(entry, call) }
        val absent: CertificateEntryChoiceActions? = null
        assertFalse(absent.choiceEnabled)
        absent?.onCancel?.invoke()
        assertEquals(0, cancels)
        actions.onCancel()
        assertEquals(1, cancels)
    }

    private fun choice(number: Int, from: Instant, until: Instant) = CertificateEntryChoice(
        number, CertificateSummary("Same holder", "Issuer", from, until), "fingerprint-$number",
    )
}
