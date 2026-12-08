package dev.junta.firmamobile.browser

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/** Direct links only; reconstruct one bounded destination and an optional subject. */
internal object ContactLinkPolicy {
    private const val MAX_RAW = 4096
    private const val MAX_ADDRESS = 254
    private const val MAX_LOCAL = 64
    private const val MAX_SUBJECT = 200
    private val phone = Regex("""\+?[0-9(). -]+""")
    private val digits = Regex("""\+?[0-9]{3,15}""")
    private val local = Regex("""[A-Za-z0-9_+-]+(?:\.[A-Za-z0-9_+-]+)*""")
    private val domain = Regex("""[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?""")
    private val subjectCharacters = Regex("""[\p{L}\p{M}\p{N} .,!:¿?¡()'’·_+/-]*""")

    class Contact(val uri: String, val destination: String, val subject: String? = null)

    fun parse(raw: String): Contact? {
        if (raw.length > MAX_RAW) return null
        val body = raw.substringAfter(':', "")
        return when (raw.substringBefore(':').lowercase(Locale.ROOT)) {
            "tel" -> parsePhone(body)
            "mailto" -> parseMail(body)
            else -> null
        }
    }

    private fun parsePhone(body: String): Contact? {
        val decoded = decode(body)?.takeIf(phone::matches) ?: return null
        val number = decoded.filter { it in '0'..'9' || it == '+' }
        return if (digits.matches(number)) Contact("tel:$number", number) else null
    }

    private fun parseMail(body: String): Contact? {
        val address = decode(body.substringBefore('?'))?.takeIf(::validAddress)
        val subject = if ('?' in body) parseSubject(body.substringAfter('?')) else null
        if (address == null || ('?' in body && subject == null)) return null
        val suffix = subject?.let { "?subject=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") }.orEmpty()
        return Contact("mailto:$address$suffix", address, subject)
    }

    private fun validAddress(address: String): Boolean {
        val name = address.substringBefore('@')
        val labels = address.substringAfter('@', "").split('.')
        return address.length <= MAX_ADDRESS && name.length <= MAX_LOCAL && local.matches(name) &&
            labels.size >= 2 && labels.all(domain::matches)
    }

    private fun parseSubject(query: String): String? {
        if (query.substringBefore('=', "").lowercase(Locale.ROOT) != "subject") return null
        return decode(query.substringAfter('='))?.takeIf {
            it.length <= MAX_SUBJECT && subjectCharacters.matches(it)
        }
    }

    // Percent decoding is performed exactly once; a literal plus is not a form-space.
    private fun decode(raw: String): String? =
        runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrNull()
}
