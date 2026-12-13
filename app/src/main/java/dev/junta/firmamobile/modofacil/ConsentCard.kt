package dev.junta.firmamobile.modofacil

import java.util.Collections
import java.util.EnumSet
import java.util.Locale

/** Ordered by what to check first. These are not authorisation or compatibility decisions. */
internal enum class ConsentRisk(val advice: Phrase) {
    INCONSISTENT(Phrase.CONFLICT_ADVICE),
    INVALID_BATCH(Phrase.SIZE_ADVICE),
    UNKNOWN_OPERATION(Phrase.ACTION_ADVICE),
    EXTERNAL_CALLER(Phrase.EXTERNAL_ADVICE),
    UNKNOWN_CALLER(Phrase.SOURCE_ADVICE),
    UNKNOWN_RECIPIENT(Phrase.RECIPIENT_ADVICE),
    UNKNOWN_FORMAT(Phrase.FORMAT_ADVICE),
    DIGEST_ONLY(Phrase.DIGEST_ADVICE),
    BATCH_DIGEST(Phrase.MIXED_ADVICE),
    LEGACY_ALGORITHM(Phrase.LEGACY_ADVICE),
    CUSTOM_PORT(Phrase.PORT_ADVICE),
    DIFFERENT_RECIPIENT(Phrase.DESTINATION_ADVICE),
    CONTENT_NOT_SHOWN(Phrase.UNSEEN_ADVICE),
    DELEGATED(Phrase.SERVICE_ADVICE),
    UNVERIFIED_FLOW(Phrase.TESTING_ADVICE),
    BATCH(Phrase.BATCH_ADVICE),
    COUNTERSIGNATURE(Phrase.COUNTER_ADVICE),
    CHALLENGE(Phrase.CHALLENGE_ADVICE),
    CERTIFICATE_DISCLOSURE(Phrase.CERTIFICATE_ADVICE),
}

internal data class ConsentWarning(val risk: ConsentRisk, val advice: String)

/** Three logical rows, not a line limit. Details retain every caution, including simultaneous ones. */
internal class ConsentCard internal constructor(
    who: String,
    what: String,
    review: String,
    warnings: List<ConsentWarning>,
) {
    val rows: List<String> = Collections.unmodifiableList(listOf(who, what, review))
    val warnings: List<ConsentWarning> = Collections.unmodifiableList(warnings.toList())
}

internal fun summarize(request: ConsentRequest, locale: Locale): ConsentCard {
    val risks = request.risks()
    val warnings = risks.map { ConsentWarning(it, it.advice.inLocale(locale)) }
    val saving = request.action == Action.SAVE && ConsentRisk.INCONSISTENT !in risks
    val fallback = if (saving) Phrase.SAVE_ADVICE else Phrase.REVIEW_ADVICE
    val primary = warnings.firstOrNull()?.advice ?: fallback.inLocale(locale)
    val more = if (warnings.size > 1) " (+${warnings.size - 1})" else ""
    val action = if (ConsentRisk.INCONSISTENT in risks) {
        Phrase.CONFLICT.inLocale(locale)
    } else {
        request.actionText(locale)
    }
    return ConsentCard(
        request.parties(locale, saving),
        "${Phrase.ACTION.inLocale(locale)}: $action",
        "${Phrase.CHECK.inLocale(locale)}: $primary$more",
        warnings,
    )
}

private fun ConsentRequest.parties(locale: Locale, saving: Boolean): String {
    val missing = Phrase.UNKNOWN.inLocale(locale)
    val source = if (evidence.externalCaller) Phrase.EXTERNAL.inLocale(locale) else caller ?: missing
    val target = if (saving) Phrase.STATUS else Phrase.RECIPIENT
    return "${Phrase.CALLER.inLocale(locale)}: $source · ${target.inLocale(locale)}: ${recipient ?: missing}"
}

private fun ConsentRequest.actionText(locale: Locale): String {
    val verb = action.text.inLocale(locale)
    return when {
        action == Action.BATCH -> {
            val count = batchCount?.toString() ?: Phrase.UNKNOWN.inLocale(locale)
            "$verb · ${Phrase.DOCUMENTS.inLocale(locale)}: $count"
        }
        !action.individualSignature -> verb
        digest -> Phrase.DIGEST.inLocale(locale)
        evidence.payload == Payload.CHALLENGE -> Phrase.CHALLENGE.inLocale(locale)
        else -> "$verb · ${family.text.inLocale(locale)}"
    }
}

private fun ConsentRequest.conflicting(): Boolean {
    val hasBatchFacts = evidence.batchItems != null || evidence.providedDigestItems != 0 || family == Family.BATCH
    return when {
        action != Action.BATCH && hasBatchFacts -> true
        evidence.saveOnDevice && action != Action.SAVE -> true
        action == Action.SAVE && evidence.delegated -> true
        action.certificateOnly -> family != Family.ABSENT || evidence.payload != Payload.UNAVAILABLE
        else -> contradictoryPayload()
    }
}

private fun ConsentRequest.contradictoryPayload(): Boolean {
    val challenge = evidence.payload == Payload.CHALLENGE
    return ((challenge || digest) && action != Action.SIGN) ||
        (family.precomputed && (challenge || evidence.payload == Payload.DOCUMENT))
}

// EnumSet iterates in priority order regardless of which facts triggered a warning.
private fun ConsentRequest.risks(): Set<ConsentRisk> = EnumSet.noneOf(ConsentRisk::class.java).also { result ->
    if (conflicting()) result.add(ConsentRisk.INCONSISTENT)
    if (action == Action.UNKNOWN) result.add(ConsentRisk.UNKNOWN_OPERATION)
    if (action.certificateOnly) result.add(ConsentRisk.CERTIFICATE_DISCLOSURE)
    if (action == Action.COUNTERSIGN) result.add(ConsentRisk.COUNTERSIGNATURE)
    if (action == Action.BATCH) {
        result.add(ConsentRisk.BATCH)
        if (batchCount == null || evidence.providedDigestItems !in 0..batchCount) {
            result.add(ConsentRisk.INVALID_BATCH)
        }
    }
    if (action.individualSignature && (family == Family.UNRECOGNIZED || family == Family.ABSENT)) {
        result.add(ConsentRisk.UNKNOWN_FORMAT)
    }
    assessParties(result)
    assessEvidence(result)
}

private fun ConsentRequest.assessParties(result: MutableSet<ConsentRisk>) {
    when {
        evidence.externalCaller -> result.add(ConsentRisk.EXTERNAL_CALLER)
        caller == null -> result.add(ConsentRisk.UNKNOWN_CALLER)
    }
    if (recipient == null) result.add(ConsentRisk.UNKNOWN_RECIPIENT)
    if (caller != null && recipient != null && caller != recipient) result.add(ConsentRisk.DIFFERENT_RECIPIENT)
    if (caller?.contains(':') == true || recipient?.contains(':') == true) result.add(ConsentRisk.CUSTOM_PORT)
}

private fun ConsentRequest.assessEvidence(result: MutableSet<ConsentRisk>) {
    if (digest) result.add(ConsentRisk.DIGEST_ONLY)
    if (evidence.providedDigestItems > 0) result.add(ConsentRisk.BATCH_DIGEST)
    if (evidence.legacySha1 || family == Family.LEGACY_DIGEST) result.add(ConsentRisk.LEGACY_ALGORITHM)
    if (evidence.delegated) result.add(ConsentRisk.DELEGATED)
    if (evidence.compatibilityUnverified) result.add(ConsentRisk.UNVERIFIED_FLOW)
    if (evidence.payload == Payload.CHALLENGE) result.add(ConsentRisk.CHALLENGE)
    val requiresDocument = action.individualSignature || action == Action.BATCH
    if (requiresDocument && evidence.payload == Payload.UNAVAILABLE && !digest) {
        result.add(ConsentRisk.CONTENT_NOT_SHOWN)
    }
}
