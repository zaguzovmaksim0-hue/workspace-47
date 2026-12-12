package dev.junta.firmamobile.errordecoder

import dev.junta.firmamobile.errordecoder.ErrorSource.AF_ANDROID
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_DESKTOP
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_LEGACY
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_RETRIEVE
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_STORAGE
import dev.junta.firmamobile.errordecoder.ErrorSource.AF_TRIPHASE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AutoFirmaIssueTest {
    @Test
    fun elevenIsNotAlwaysCancellationAndZeroIsNotAlwaysAMissingOperation() {
        assertSame(Issue.CANCELLED, decodePortalError(AF_LEGACY, "ERR-11:=fin"))
        assertSame(Issue.UNSUPPORTED_OPERATION, decodePortalError(AF_TRIPHASE, "ERR-11: detalle"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_STORAGE, "ERR-11"))
        assertSame(Issue.SAVE_FAILED, decodePortalError(AF_DESKTOP, "err-00:=AF200301 - texto"))
        assertSame(Issue.MISSING_OPERATION, decodePortalError(AF_STORAGE, "ERR-00:=texto"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_DESKTOP, "ERR-00"))
    }

    @Test
    fun legacyTableUsesTwoDigitsAndDoesNotInventAnError21() {
        val expected = listOf(
            Issue.MISSING_OPERATION, Issue.UNSUPPORTED_OPERATION, Issue.MISSING_DATA, Issue.INVALID_XML,
            Issue.INVALID_CERTIFICATE, Issue.MISSING_REFERENCE, Issue.INVALID_REFERENCE, Issue.INVALID_DATA,
            Issue.MISSING_ENDPOINT, Issue.INVALID_ENDPOINT, Issue.UNSUPPORTED_FORMAT, Issue.CANCELLED,
            Issue.ENCODING, Issue.NO_SELECTION, Issue.SIGNATURE_FAILED, Issue.INVALID_TRANSFER_KEY,
            Issue.TRANSFER_PROTECTION, Issue.NO_SELECTION, Issue.DELIVERY_UNCERTAIN, Issue.CONFIGURATION,
            Issue.MISSING_VERSION, Issue.UNKNOWN,
        )
        expected.forEachIndexed { i, issue ->
            val code = "ERR-" + i.toString().padStart(2, '0')
            assertSame(code, issue, decodePortalError(AF_LEGACY, code))
            assertSame(code, issue, decodePortalError(AF_LEGACY, "$code:=texto"))
        }
        assertSame(Issue.UNKNOWN, decodePortalError(AF_LEGACY, "ERR-3"))
    }

    @Test
    fun triPhaseUsesNonPaddedNumbersAndOnlyTheLeadingCode() {
        val expected = listOf(
            Issue.UNKNOWN, Issue.MISSING_OPERATION, Issue.MISSING_REFERENCE, Issue.MISSING_ALGORITHM,
            Issue.MISSING_FORMAT, Issue.MISSING_CERTIFICATE, Issue.INVALID_OPTIONS, Issue.INVALID_CERTIFICATE,
            Issue.UNSUPPORTED_FORMAT, Issue.PREPARATION_FAILED, Issue.SAVE_FAILED, Issue.UNSUPPORTED_OPERATION,
            Issue.FINALIZATION_FAILED, Issue.INVALID_SUBOPERATION, Issue.RETRIEVAL_FAILED, Issue.INVALID_SESSION,
            Issue.VERIFICATION_CODE_MISSING, Issue.VERIFICATION_CODE_FAILED, Issue.INTEGRITY_FAILED, Issue.INVALID_DATA,
            Issue.UNSUPPORTED_ALGORITHM, Issue.INPUT_REQUIRED,
        )
        expected.forEachIndexed { i, issue ->
            assertSame(issue, decodePortalError(AF_TRIPHASE, "ERR-$i"))
            assertSame(issue, decodePortalError(AF_TRIPHASE, "ERR-$i:detail: no se pudo"))
        }
        assertSame(Issue.UNKNOWN, decodePortalError(AF_TRIPHASE, "ERR-01"))
        assertSame(Issue.INPUT_REQUIRED, decodePortalError(AF_TRIPHASE, "ERR-21: configuración"))
    }

    @Test
    fun relayOnlyAcceptsCodesPublishedByThatService() {
        val common = setOf("00", "01", "05", "06", "07", "20")
        for (i in 0..99) {
            val part = i.toString().padStart(2, '0')
            val wire = "ERR-$part:=detalle"
            val legacy = decodePortalError(AF_LEGACY, wire)
            assertSame(if (part in common) legacy else Issue.UNKNOWN, decodePortalError(AF_RETRIEVE, wire))
            val storage = if (part in common + setOf("02", "18")) legacy else Issue.UNKNOWN
            assertSame(storage, decodePortalError(AF_STORAGE, wire))
        }
    }

    @Test
    fun codedOrLegacySaveRepliesAreCompatibleAndConflictsAreUnknown() {
        assertSame(Issue.CANCELLED, decodePortalError(AF_DESKTOP, "CANCEL\r\n"))
        assertSame(Issue.CANCELLED, decodePortalError(AF_DESKTOP, "err-11:=AF500001 - fin"))
        assertSame(Issue.SAVE_FAILED, decodePortalError(AF_DESKTOP, "SAF_05: texto"))
        assertSame(Issue.SAVE_FAILED, decodePortalError(AF_DESKTOP, "AF200301"))
        for (raw in listOf(
            "err-11:=AF200301 - texto", "err-00:=AF500001 - texto", "err-00:=AF999999 - texto",
            "err-11:=AF5000010", "err-00:=AF200301z", "err-11:=", "CANCEL: texto", "CANCELLED", "OK",
        )) {
            assertSame(raw, Issue.UNKNOWN, decodePortalError(AF_DESKTOP, raw))
        }
    }

    @Test
    fun desktopAndAndroidCodesAreNotInterchangeable() {
        for (suffix in 100..111) {
            val expected = if (suffix < 106) Issue.RETRIEVAL_FAILED else Issue.TIMEOUT
            assertSame(expected, decodePortalError(AF_DESKTOP, "AF401$suffix"))
            val mobile = if (suffix <= 101) Issue.RETRIEVAL_FAILED else Issue.UNKNOWN
            assertSame(mobile, decodePortalError(AF_ANDROID, "AA401$suffix - mensaje"))
        }
        assertSame(Issue.NO_MATCHING_CERTIFICATE, decodePortalError(AF_DESKTOP, "AF501001"))
        assertSame(Issue.PDF_PASSWORD, decodePortalError(AF_DESKTOP, "SAF_33"))
        assertSame(Issue.NEWER_VERSION_REQUIRED, decodePortalError(AF_DESKTOP, "AF500005"))
        assertSame(Issue.CERTIFICATE_LOCKED, decodePortalError(AF_DESKTOP, "SAF_52"))
    }

    @Test
    fun failedDeliveryNeverAdvisesSigningAgain() {
        listOf(
            AF_LEGACY to "ERR-18", AF_STORAGE to "ERR-18:=error", AF_ANDROID to "AA401200",
            AF_DESKTOP to "SAF_11", AF_DESKTOP to "err-00:=AF401201 - timeout",
        ).forEach { (source, code) ->
            val issue = decodePortalError(source, code)
            assertSame(Issue.DELIVERY_UNCERTAIN, issue)
            assertEquals(NextStep.CHECK_RECEIPT, issue.nextStep)
        }
        assertSame(Issue.INTEGRITY_FAILED, decodePortalError(AF_TRIPHASE, "ERR-18"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_ANDROID, "AF401200"))
        assertSame(Issue.UNKNOWN, decodePortalError(AF_DESKTOP, "AA401200"))
    }
}
