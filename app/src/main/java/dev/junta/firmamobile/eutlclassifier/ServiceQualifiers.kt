package dev.junta.firmamobile.eutlclassifier

// Exact, case-sensitive identifiers from ETSI TS 119 612 V2.4.1, Annex D.
private const val EXT = "http://uri.etsi.org/TrstSvc/TrustedList/SvcInfoExt/"
private const val NO_QUALIFICATION = EXT + "NotQualified"
private const val DEVICE = EXT + "QCWithQSCD"
private const val MANAGED_DEVICE = EXT + "QCQSCDManagedOnBehalf"
private const val NO_DEVICE = EXT + "QCNoQSCD"
private const val AS_IN_CERT = EXT + "QCQSCDStatusAsInCert"
private val purposes = mapOf(
    EXT + "QCForESig" to Purpose.SIGNATURE,
    EXT + "QCForESeal" to Purpose.SEAL,
    EXT + "QCForWSA" to Purpose.WEBSITE,
)
private val supported = purposes.keys + setOf(EXT + "QCStatement", DEVICE, MANAGED_DEVICE, NO_DEVICE, AS_IN_CERT)

internal fun evaluateScope(claims: QcClaims, qualifiers: Set<String>?): ServiceObservation = when {
    qualifiers == null -> ServiceObservation(ServiceStatus.UNKNOWN_SCOPE)
    NO_QUALIFICATION in qualifiers -> ServiceObservation(ServiceStatus.EXCLUDED)
    qualifiers.isEmpty() && claims.purpose == Purpose.TIME_STAMP -> ServiceObservation(ServiceStatus.GRANTED)
    claims.purpose == Purpose.TIME_STAMP -> ServiceObservation(ServiceStatus.UNKNOWN_SCOPE)
    qualifiers.size > supported.size || !supported.containsAll(qualifiers) ->
        ServiceObservation(ServiceStatus.UNKNOWN_SCOPE)
    qualifiers.mapNotNull { purposes[it] }.any { it != claims.purpose } -> ServiceObservation(ServiceStatus.CONFLICT)
    else -> deviceStatus(claims, qualifiers)
}

private fun deviceStatus(claims: QcClaims, qualifiers: Set<String>): ServiceObservation {
    val forced = DEVICE in qualifiers || MANAGED_DEVICE in qualifiers
    val excluded = NO_DEVICE in qualifiers
    val contradiction = forced && !claims.device || excluded && claims.device
    return when {
        // A matching negative TL qualifier overrides a certificate claim, not another TL mandate.
        excluded && forced -> ServiceObservation(ServiceStatus.CONFLICT)
        AS_IN_CERT in qualifiers && contradiction -> ServiceObservation(ServiceStatus.CONFLICT)
        forced -> ServiceObservation(ServiceStatus.GRANTED, DeviceEvidence.TRUST_LIST)
        excluded -> ServiceObservation(ServiceStatus.GRANTED, DeviceEvidence.EXCLUDED)
        claims.device -> ServiceObservation(ServiceStatus.GRANTED, DeviceEvidence.CERTIFICATE)
        else -> ServiceObservation(ServiceStatus.GRANTED)
    }
}
