package dev.junta.firmamobile.verifactuchain

import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

internal data class RecordLink(val id: InvoiceId, val huella: String) : FiscalValue()

/** A typed, possibly untrusted copy. Only the journal exports records as XML. */
internal data class JournalRecord(
    val profile: BillingProfile,
    val event: InvoiceEvent,
    val generatedAt: OffsetDateTime,
    val previous: RecordLink?,
    val huella: String,
) : FiscalValue()

internal enum class InvoiceState { UNKNOWN, ACTIVE, CANCELLED }

internal enum class ChainStatus {
    LINKS_ONLY, MATCHES_ANCHOR, MATCHES_COPY,
    SIZE, SCOPE, TIME, DUPLICATE, MISSING_ACTIVE, LINK, HASH, ANCHOR, XML,
}

internal data class ChainCheck(val status: ChainStatus, val index: Int? = null)
internal data class ChainAnchor(val count: Int, val xmlDigest: String) : FiscalValue()

// Local memory bound, not a legal chain boundary. Never silently roll over to a new genesis.
private const val CAPACITY = 1_000
private val madrid = ZoneId.of("Europe/Madrid")
private val firstDate = LocalDate.parse("2024-10-28")
private val lastDate = LocalDate.parse("9999-12-31")

/**
 * In-memory preview for one Spanish issuer and a fixed installation, from first record.
 * Orden HAC/1177/2024 arts. 7, 10–13, 21 (BOE-A-2024-22138); RD 1007/2023 arts. 9–12.
 * The historical issue-date window is for offline preview, not a grace period for issuance:
 * RD 1007/2023 art. 9 requires live generation at or immediately before issuing the invoice.
 * The caller supplies an accurate Madrid clock. No remote time check, filing, signature,
 * retention, correction, retry or claim of tax compliance or acceptance by AEAT.
 */
internal class VeriFactuChain(private val profile: BillingProfile, private val clock: Clock) {
    private val ledger = Ledger(profile)

    init {
        require(clock.zone == madrid)
    }

    @Synchronized
    fun append(event: InvoiceEvent): JournalRecord {
        val now = clock.instant()
        val timestamp = now.atZone(madrid).toOffsetDateTime().withNano(0)
        val error = ledger.checkEvent(event, timestamp, now)
        require(error == null) { "Cannot append: " + error?.name }
        return ledger.record(event, timestamp)
    }

    @Synchronized
    fun records(): List<JournalRecord> = ledger.entries.toList()

    @Synchronized
    fun status(id: InvoiceId): InvoiceState = ledger.status(id)

    /** Sensitive, standalone UTF-8 RegistroAlta / RegistroAnulacion, not a SOAP request. */
    @Synchronized
    fun xml(index: Int): String = registrationXml(ledger.entries[index])

    @Synchronized
    fun qr(id: InvoiceId): VerificationQr = VerificationQr(ledger.active(id))

    /** Keep separately in trusted custody. Not a signature and NOT the AEAT huella. */
    @Synchronized
    fun anchor(): ChainAnchor {
        require(ledger.entries.isNotEmpty())
        return checkpoint(ledger.entries)
    }

    /**
     * Replay independently from genesis. Without a trusted anchor the mandated hash fields
     * cannot detect a removed suffix, changes outside those fields, or a rewritten chain.
     * Return the first failing zero-based index where known, never invoice contents.
     */
    fun audit(records: List<JournalRecord>, expected: ChainAnchor? = null): ChainCheck {
        if (records.size !in 1..CAPACITY) return ChainCheck(ChainStatus.SIZE)
        val replay = Ledger(profile)
        val now = clock.instant()
        val broken = records.withIndex().firstNotNullOfOrNull { (index, row) ->
            replay.verifyNext(row, now)?.let { ChainCheck(it, index) }
        }
        return when {
            broken != null -> broken
            expected == null -> ChainCheck(ChainStatus.LINKS_ONLY)
            expected != checkpoint(replay.entries) -> ChainCheck(ChainStatus.ANCHOR)
            else -> ChainCheck(ChainStatus.MATCHES_ANCHOR)
        }
    }

    /** Exact string match against this journal. No parsing, entity expansion or URI resolution. */
    @Synchronized
    fun checkXml(copies: List<String>): ChainCheck {
        if (copies.isEmpty() || copies.size != ledger.entries.size) return ChainCheck(ChainStatus.SIZE)
        val mismatch = copies.withIndex().firstOrNull { (index, copy) ->
            copy.length > XML_LIMIT || copy != xml(index)
        }
        return if (mismatch == null) ChainCheck(ChainStatus.MATCHES_COPY)
        else ChainCheck(ChainStatus.XML, mismatch.index)
    }
}

private fun checkpoint(entries: List<JournalRecord>): ChainAnchor {
    val digest = MessageDigest.getInstance("SHA-256")
    for (record in entries) {
        digest.update(registrationXml(record).toByteArray(Charsets.UTF_8))
        digest.update(0.toByte()) // NUL cannot occur in an XML 1.0 record.
    }
    return ChainAnchor(entries.size, digest.digest().toHexString(HexFormat.UpperCase))
}

private class Ledger(private val profile: BillingProfile) {
    val entries = mutableListOf<JournalRecord>()
    private val invoices = mutableMapOf<String, Alta>()
    private val cancelled = mutableSetOf<InvoiceId>()

    fun status(id: InvoiceId): InvoiceState = when {
        id in cancelled -> InvoiceState.CANCELLED
        invoices[id.serial]?.id == id -> InvoiceState.ACTIVE
        else -> InvoiceState.UNKNOWN
    }

    fun active(id: InvoiceId): Alta {
        require(status(id) == InvoiceState.ACTIVE)
        return invoices.getValue(id.serial)
    }

    private fun timeMatches(event: InvoiceEvent, at: OffsetDateTime, now: Instant): Boolean {
        val local = at.toLocalDate()
        val last = entries.lastOrNull()?.generatedAt
        val supported = local in firstDate..lastDate && at.nano == 0 &&
            madrid.rules.isValidOffset(at.toLocalDateTime(), at.offset)
        val ordered = !at.toInstant().isAfter(now) && (last == null || !at.isBefore(last))
        // AEAT Validaciones 1.2.2 §3.1.3.1: use the record's Madrid day, not the day of a later audit.
        val validIssue = event !is Alta || event.id.issued in firstDate..local
        return supported && ordered && validIssue
    }

    fun checkEvent(event: InvoiceEvent, at: OffsetDateTime, now: Instant): ChainStatus? = when {
        entries.size >= CAPACITY -> ChainStatus.SIZE
        event.id.issuerNif != profile.issuer.nif -> ChainStatus.SCOPE
        !timeMatches(event, at, now) -> ChainStatus.TIME
        event is Alta && event.id.serial in invoices -> ChainStatus.DUPLICATE
        event is Anulacion && status(event.id) != InvoiceState.ACTIVE -> ChainStatus.MISSING_ACTIVE
        else -> null
    }

    fun verifyNext(row: JournalRecord, now: Instant): ChainStatus? {
        val error = if (row.profile != profile) ChainStatus.SCOPE else checkEvent(row.event, row.generatedAt, now)
        if (error != null) return error
        val rebuilt = record(row.event, row.generatedAt)
        return when {
            row.previous != rebuilt.previous -> ChainStatus.LINK
            row.huella != rebuilt.huella -> ChainStatus.HASH
            else -> null
        }
    }

    fun record(event: InvoiceEvent, at: OffsetDateTime): JournalRecord {
        val previous = entries.lastOrNull()?.let { RecordLink(it.event.id, it.huella) }
        val digest = huella(event.id, at, previous?.huella, (event as? Alta)?.totals)
        val row = JournalRecord(profile, event, at, previous, digest)
        when (event) {
            is Alta -> invoices[event.id.serial] = event
            is Anulacion -> cancelled.add(event.id)
        }
        entries.add(row)
        return row
    }
}
