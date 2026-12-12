package dev.junta.firmamobile.certificate.dnie

import java.time.Instant

internal enum class DnieDateState { NOT_YET, IN_RANGE, EXPIRED }

internal class DnieCertificateDates(val from: Instant, val until: Instant) {
    fun stateAt(now: Instant): DnieDateState = when {
        now < from -> DnieDateState.NOT_YET
        now > until -> DnieDateState.EXPIRED
        else -> DnieDateState.IN_RANGE
    }
}

internal class DnieCertificateReport(val authentication: DnieCertificateDates, val signature: DnieCertificateDates)

/** No storage, key session, trust result or identity attributes leave this read. */
internal object DnieCertificateReader {
    fun read(link: DnieLink, can: ByteArray): DnieCertificateReport = DniePace().read(link, can, ::inspect)

    fun inspect(files: DnieFiles): DnieCertificateReport {
        files.read(DnieFile.DIRECTORY).wiping(DnieDirectory::verify)
        return DnieCertificateReport(
            dates(files, DnieFile.AUTHENTICATION),
            dates(files, DnieFile.SIGNATURE),
        )
    }

    private fun dates(files: DnieFiles, role: DnieFile): DnieCertificateDates =
        files.read(role).wiping { raw ->
            DnieCertificateBytes.unpack(raw).wiping { der -> DnieX509.dates(der, role) }
        }
}
