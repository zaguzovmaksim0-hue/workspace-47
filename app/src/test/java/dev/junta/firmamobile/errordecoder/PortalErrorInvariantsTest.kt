package dev.junta.firmamobile.errordecoder

import dev.junta.firmamobile.errordecoder.ErrorSource.AF_ANDROID
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_DESKTOP
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_LEGACY
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_RETRIEVE
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_STORAGE
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_TRIPHASE
import dev.junta.firmamobile.errordecoder.ErrorSource.CLAVE_AEAT
import dev.junta.firmamobile.errordecoder.ErrorSource.SAML_STATUS
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalErrorInvariantsTest {
    @Test
    fun errorDetailsAreNeverShownAndCannotChangeTheDiagnosis() {
        val random = Random(511_022)
        val replies = listOf(
            Triple(AF_LEGACY, "ERR-13:=", Issue.NO_SELECTION),
            Triple(AF_STORAGE, "ERR-18:=", Issue.DELIVERY_UNCERTAIN),
            Triple(AF_RETRIEVE, "ERR-07:=", Issue.INVALID_DATA),
            Triple(AF_TRIPHASE, "ERR-11: ", Issue.UNSUPPORTED_OPERATION),
            Triple(AF_DESKTOP, "err-00:=AF401201 - ", Issue.DELIVERY_UNCERTAIN),
            Triple(AF_DESKTOP, "SAF_52: ", Issue.CERTIFICATE_LOCKED),
            Triple(AF_ANDROID, "AA401200 - ", Issue.DELIVERY_UNCERTAIN),
        )
        repeat(1_024) { index ->
            val (source, prefix, expected) = replies[index % replies.size]
            val marker = "private-" + random.nextLong()
            val detail = "CANCEL https://example.invalid/$marker?session=$marker ERR-11:=AF500001"
            val issue = decodePortalError(source, prefix + detail)
            assertSame(expected, issue)
            assertFalse(marker in "$issue " + issue.causeEs + issue.nextStep.adviceEs)
            assertSame(Issue.UNKNOWN, decodePortalError(source, "$marker $prefix$detail"))
        }
    }

    @Test
    fun entireBoundedResponseOnlyRejectsHiddenControlsAndMultipleLines() {
        val prefix = "ERR-11:="
        val exact = prefix + "a".repeat(1_024 - prefix.length)
        assertSame(Issue.CANCELLED, decodePortalError(AF_LEGACY, exact))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_LEGACY, exact + "a"))
        assertSame(Issue.CANCELLED, decodePortalError(AF_LEGACY, "  ERR-11 \r\n"))
        for (separator in listOf("\n", "\r", "\u0000", "\t", "\u0085", "\u2028", "\u2029", "\u202e", "\u200b")) {
            assertSame(Issue.UNKNOWN, decodePortalError(AF_LEGACY, prefix + separator + "ERR-18"))
        }
        for (source in ErrorSource.entries) {
            for (invalid in listOf(null, "", "  ", "ERR-11\n\n", "ERR-11\r", "https://example.invalid/?err=ERR-11")) {
                assertSame(Issue.UNKNOWN, decodePortalError(source, invalid))
            }
        }
    }

    @Test
    fun malformedLookalikesAreNotSilentlyReinterpreted() {
        val random = Random(8_221)
        val codes = listOf("ERR-11", "ERR-21", "CANCEL", "06", "66", "98", "AF500001", "AA401200", "AuthnFailed")
        repeat(512) {
            val code = codes.random(random)
            val extra = listOf("?", "~", ";", "://", "%00", "-", ".0", "٠", "\u202d").random(random)
            for (source in ErrorSource.entries) {
                assertSame(Issue.UNKNOWN, decodePortalError(source, code + extra))
                assertSame(Issue.UNKNOWN, decodePortalError(source, extra + code))
            }
        }
        assertSame(Issue.UNKNOWN, decodePortalError(CLAVE_AEAT, "06."))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_LEGACY, "ERR-11:="))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_TRIPHASE, "ERR-11:=texto"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_ANDROID, "AA4012000 - texto"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_DESKTOP, "SAF_11:unparsed"))
    }

    @Test
    fun allOfficialSamlVersionFailuresStayDistinctFromTheCitizensLogin() {
        for (key in listOf("RequestVersionTooLow", "RequestVersionTooHigh", "RequestVersionDeprecated")) {
            assertSame(Issue.SERVICE_VERSION, decodePortalError(SAML_STATUS, key))
        }
        assertSame(Issue.LOGIN_FAILED, decodePortalError(SAML_STATUS, "UnknownPrincipal"))
        assertSame(Issue.BAD_REQUEST, decodePortalError(SAML_STATUS, "InvalidAttrNameOrValue"))
        assertSame(Issue.UNSUPPORTED_OPERATION, decodePortalError(SAML_STATUS, "RequestUnsupported"))
    }

    @Test
    fun allDisplayMessagesAreBriefAndIndependentOfSourceData() {
        for (issue in Issue.entries) {
            for (line in listOf(issue.causeEs, issue.nextStep.adviceEs)) {
                assertTrue(line.length in 10..120)
                assertFalse(line.contains('\n'))
                assertFalse(line.contains("://"))
                assertFalse(line.contains("ERR-"))
            }
        }
    }
}
