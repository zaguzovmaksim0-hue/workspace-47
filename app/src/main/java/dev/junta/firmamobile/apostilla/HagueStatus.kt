package dev.junta.firmamobile.apostilla

import java.time.LocalDate
import java.util.Locale

internal enum class SnapshotMode { REVIEWED_YEAR, PROJECT_KNOWN_RULES }

internal enum class HagueStatus {
    IN_FORCE,
    NOT_YET_IN_FORCE,
    NON_PARTY,
    SPAIN_OBJECTED,
    UNKNOWN_ISSUER,
    OUTSIDE_SNAPSHOT,
}

/**
 * Spanish destination, calendar 2026. HCCH Convention 12, arts. 1, 3, 12 and 13.
 * https://www.hcch.net/en/instruments/conventions/status-table/?cid=41 (30 June 2026; checked 12 Dec)
 * https://www.hcch.net/en/instruments/conventions/full-text/?cid=41
 * https://unstats.un.org/unsd/methodology/m49/overview/ (alpha-2 codes)
 *
 * Test the relationship when preparing for presentation, NOT the age of the underlying document.
 * A pre-accession original may be apostilled after entry into force (HCCH Apostille Handbook §92).
 * This does not assess the validity of a previously attached legalisation or apostille.
 *
 * Use the issuing authority's own country, not the applicant's nationality or a territory's parent
 * state. No automatic extensions to dependencies; e.g. Gibraltar needs a separate check.
 */
internal fun hagueStatusForSpain(
    issuer: String,
    on: LocalDate,
    mode: SnapshotMode = SnapshotMode.REVIEWED_YEAR,
): HagueStatus {
    val project = mode == SnapshotMode.PROJECT_KNOWN_RULES && on > DOCUMENT_RULES_REVIEWED
    if (!project && on.year != DOCUMENT_RULES_REVIEWED.year) return HagueStatus.OUTSIDE_SNAPSHOT
    val code = issuerCode(issuer)
    val firstDay = newAccessions[code]
    return when {
        code == "XK" -> HagueStatus.SPAIN_OBJECTED
        code in operativeAtStart -> HagueStatus.IN_FORCE
        code in nonParties -> HagueStatus.NON_PARTY
        firstDay == null -> HagueStatus.UNKNOWN_ISSUER
        on < firstDay -> HagueStatus.NOT_YET_IN_FORCE
        // A scheduled date alone cannot rule out an objection by Spain (art. 12).
        firstDay > DOCUMENT_RULES_REVIEWED -> HagueStatus.OUTSIDE_SNAPSHOT
        else -> HagueStatus.IN_FORCE
    }
}

// Reject Unicode lookalikes before case mapping (e.g. dotless i or long s).
internal fun issuerCode(value: String): String =
    if (value.length == 2 && value.all { it in 'a'..'z' || it in 'A'..'Z' }) value.uppercase(Locale.ROOT) else ""

internal val DOCUMENT_RULES_REVIEWED: LocalDate = LocalDate.parse("2026-12-12")

// 130 HCCH rows less Spain (domestic), XK (unofficial code) and the three later transitions.
// An objection by a third State is not a Spanish objection. Spain withdrew its own objections to
// India (12 Feb 2008) and Albania (7 Feb 2017), but not Kosovo. See HCCH notices:
// https://www.hcch.net/en/instruments/conventions/status-table/notifications/?csid=929&disp=type
// https://www.hcch.net/en/instruments/conventions/status-table/notifications/?csid=43&disp=type
// https://www.hcch.net/en/instruments/conventions/status-table/notifications/?csid=1319&disp=type
private val operativeAtStart = setOf(
    "AD", "AG", "AL", "AM", "AR", "AT", "AU", "AZ", "BA", "BB", "BD", "BE", "BG", "BH", "BI",
    "BN", "BO", "BR", "BS", "BW", "BY", "BZ", "CA", "CH", "CK", "CL", "CN", "CO", "CR", "CV",
    "CY", "CZ", "DE", "DK", "DM", "DO", "EC", "EE", "FI", "FJ", "FR", "GB", "GD", "GE", "GR",
    "GT", "GY", "HN", "HR", "HU", "ID", "IE", "IL", "IN", "IS", "IT", "JM", "JP", "KG", "KN",
    "KR", "KZ", "LC", "LI", "LR", "LS", "LT", "LU", "LV", "MA", "MC", "MD", "ME", "MH", "MK",
    "MN", "MT", "MU", "MW", "MX", "NA", "NI", "NL", "NO", "NU", "NZ", "OM", "PA", "PE", "PH",
    "PK", "PL", "PT", "PW", "PY", "RO", "RS", "RU", "RW", "SA", "SC", "SE", "SG", "SI", "SK",
    "SM", "SN", "SR", "ST", "SV", "SZ", "TJ", "TN", "TO", "TR", "TT", "UA", "US", "UY", "UZ",
    "VC", "VE", "VU", "WS", "ZA",
)

// No Spanish objection in HCCH notices 1555 and 1557. Thailand's scheduled date is NOT a
// prediction that its bilateral relationship will be operative in 2027.
private val newAccessions = mapOf(
    "DZ" to LocalDate.parse("2026-07-09"),
    "VN" to LocalDate.parse("2026-09-11"),
    "TH" to LocalDate.parse("2027-02-28"),
)

// Positive list of UN members absent from the snapshot. Never infer this from a failed lookup.
private val nonParties = setOf(
    "AE", "AF", "AO", "BF", "BJ", "BT", "CD", "CF", "CG", "CI", "CM", "CU", "DJ", "EG", "ER",
    "ET", "FM", "GA", "GH", "GM", "GN", "GQ", "GW", "HT", "IQ", "IR", "JO", "KE", "KH", "KI",
    "KM", "KP", "KW", "LA", "LB", "LK", "LY", "MG", "ML", "MM", "MR", "MV", "MY", "MZ", "NE",
    "NG", "NP", "NR", "PG", "QA", "SB", "SD", "SL", "SO", "SS", "SY", "TD", "TG", "TL", "TM",
    "TV", "TZ", "UG", "YE", "ZM", "ZW",
)
