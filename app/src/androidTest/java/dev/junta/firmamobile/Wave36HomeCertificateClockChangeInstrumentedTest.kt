package dev.junta.firmamobile

import android.content.res.Configuration
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.ui.CertificateClockEvents
import dev.junta.firmamobile.ui.CertificateClockSnapshot
import dev.junta.firmamobile.ui.CertificateExpirationNotice
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.rememberCertificateForegroundClock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class Wave36HomeCertificateClockChangeInstrumentedTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun visibleNoticeRespondsToSyntheticJumpsAndDisposal() {
        val summary = CertificateSummary(
            "Fixture", "Fixture CA",
            Instant.parse("2026-10-01T12:00:00Z"),
            Instant.parse("2026-12-15T00:10:00Z"),
        )
        val fixture = ClockFixture()
        val visible = mutableStateOf(true)
        withWave14Content({
            if (visible.value) {
                val clock = rememberCertificateForegroundClock(summary, fixture.sample, fixture.events)
                CertificateExpirationNotice(summary, clock)
            }
        }) { activity ->
            val configuration = Configuration(activity.resources.configuration)
            configuration.setLocale(effectiveHomeLocale(configuration))
            val strings = activity.createConfigurationContext(configuration)
            val expired = strings.getString(R.string.certificate_expiration_expired_title)
            val startsLater = strings.getString(R.string.certificate_validity_not_yet_valid)
            val today = strings.getString(R.string.certificate_expiration_today_title)
            val week = strings.getString(R.string.certificate_expiration_week_title)
            assertNotice(week)
            rule.runOnIdle { fixture.jump(summary.validUntil.plusSeconds(10)) }
            assertNotice(expired)
            rule.runOnIdle { fixture.jump(summary.validFrom.minusSeconds(50)) }
            assertNotice(startsLater)
            rule.runOnIdle { fixture.jump(Instant.parse("2026-12-14T23:50:10Z")) }
            assertNotice(week)
            rule.runOnIdle { fixture.jump(fixture.clock.now, ZoneOffset.ofHours(1)) }
            assertNotice(today)
            rule.runOnIdle { fixture.jump(fixture.clock.now) }
            assertNotice(week)
            rule.runOnIdle { visible.value = false }
            rule.onNodeWithTag(NOTICE).assertDoesNotExist()
            rule.runOnIdle { assertNull(fixture.listener) }
        }
    }

    private fun assertNotice(text: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(NOTICE).assertTextContains(text)
    }

    private class ClockFixture {
        var clock = CertificateClockSnapshot(Instant.parse("2026-12-14T23:50:10Z"), ZoneOffset.UTC)
        var listener: (() -> Unit)? = null
        val sample = { clock }
        val events = CertificateClockEvents { callback ->
            check(listener == null)
            listener = callback
            val unsubscribe: () -> Unit = { listener = null }
            unsubscribe
        }

        fun jump(now: Instant, zone: ZoneOffset = ZoneOffset.UTC) {
            clock = CertificateClockSnapshot(now, zone)
            checkNotNull(listener).invoke()
        }
    }

    private companion object {
        const val NOTICE = "certificate-expiration-notice"
    }
}
