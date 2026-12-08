package dev.junta.firmamobile.ui

import java.net.IDN
import java.util.Locale

/** Reject an ambiguous label as a whole; stripping invisible characters can invent a different identity. */
internal object ConsentDisplayText {
    private const val MAX_LABEL_CHARS = 256
    private const val MAX_HOST_CHARS = 253

    fun label(value: String?): String? = value?.takeIf {
        it.length in 1..MAX_LABEL_CHARS && it.isNotBlank() && it.codePoints().noneMatch(::unsafeCodePoint)
    }

    fun optionalSubjectReadable(value: String?): Boolean = value == null ||
        (value.length <= MAX_LABEL_CHARS && value.all { it == ' ' }) || label(value) != null

    fun host(value: String?): String? = label(value)?.let { text ->
        try {
            IDN.toASCII(text, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT).takeIf { ascii ->
                ascii.length in 1..MAX_HOST_CHARS && ascii.split('.').none(String::isEmpty)
            }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun unsafeCodePoint(point: Int): Boolean = when (Character.getType(point)) {
        Character.FORMAT.toInt(), Character.SURROGATE.toInt(), Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(), Character.CONTROL.toInt() -> true
        else -> false
    }
}

internal class ExternalAppConsentDetails(
    sourceHost: String,
    scheme: String,
    requestedPackage: String?,
    fallbackHost: String?,
    contactDestination: String? = null,
    contactSubject: String? = null,
) {
    private val readableTarget = listOfNotNull(scheme, requestedPackage, contactDestination)
        .all { ConsentDisplayText.label(it) != null } && ConsentDisplayText.optionalSubjectReadable(contactSubject)
    val sourceHost = ConsentDisplayText.host(sourceHost)
    val scheme = ConsentDisplayText.label(scheme)
    val requestedPackage = ConsentDisplayText.label(requestedPackage)
    val contactDestination = ConsentDisplayText.label(contactDestination)
    val contactSubject = ConsentDisplayText.label(contactSubject)
    val fallbackHost = ConsentDisplayText.host(fallbackHost)?.takeIf { this.sourceHost != null }
    val canOpenApp = this.sourceHost != null && readableTarget

    /** A label comes from the installed explicit package, never from a URI or its query. */
    fun summary(installedLabel: String?): HandoffAppSummary {
        val kind = when (scheme) {
            "tel" -> HandoffAppKind.PHONE
            "mailto" -> HandoffAppKind.EMAIL
            else -> HandoffAppKind.OTHER
        }
        val name = ConsentDisplayText.label(installedLabel)?.trim()?.takeIf {
            canOpenApp && kind == HandoffAppKind.OTHER && requestedPackage != null &&
                it.length <= MAX_APP_NAME && it != requestedPackage && it.none { c -> c in ":/?#\\" }
        }
        return HandoffAppSummary(kind, name)
    }

    private companion object {
        const val MAX_APP_NAME = 48
    }
}

internal enum class HandoffAppKind { PHONE, EMAIL, OTHER }
internal data class HandoffAppSummary(val kind: HandoffAppKind, val installedName: String?)
