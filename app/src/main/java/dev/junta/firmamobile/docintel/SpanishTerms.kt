package dev.junta.firmamobile.docintel

import java.util.Locale

/** A literal term is separate from both its trigger and a computed date. Never read a PDF date as notification. */
internal object SpanishTerms {
    private val amounts = mapOf(
        "un" to "1", "uno" to "1", "dos" to "2", "tres" to "3", "cuatro" to "4", "cinco" to "5", "seis" to "6",
        "siete" to "7", "ocho" to "8", "nueve" to "9", "diez" to "10", "quince" to "15", "veinte" to "20",
        "treinta" to "30", "sesenta" to "60", "noventa" to "90",
    )
    private val term = Regex(
        """\b(?:plazo(?: m[áa]ximo)? de |plazo: *|dispone de )""" +
            """(([1-9][0-9]{0,2}|[a-z]{2,10})(?: \(([1-9][0-9]{0,2})\))? """ +
            """(d[ií]as?(?: h[áa]bil(?:es)?| natural(?:es)?)?|mes(?:es)?))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val nextDay = Regex(
        """(?:a contar )?desde el d[ií]a siguiente (?:al de |a )la (notificaci[óo]n|publicaci[óo]n)[.;]?""",
        RegexOption.IGNORE_CASE,
    )
    private val unsupported = Regex("""^ *(?:laborables?|lectivos?|corridos?|útiles?)\b""", RegexOption.IGNORE_CASE)

    private val negated = Regex("""\b(?:no|sin|anulad[oa]|suspendid[oa]|vencid[oa])\b""", RegexOption.IGNORE_CASE)

    // Art. 32–33 and additional provision 1 of Law 39/2015. This is a veto, never positive
    // evidence of an ordinary procedure. Still require a person's separate confirmation.
    private val exceptionMarker = Regex(
        """\b(?:aeat|tributari[oa]s?|tributos?|aduan(?:as?|er[oa]s?)|seguridad social|desempleo|""" +
            """tr[áa]fico|seguridad vial|extranjer[ií]a|asilo|protecci[óo]n internacional|urgencia|""" +
            """urgentes?|ampliaci[óo]n|ampl[ií]an?|ampliad[oa]s?|pr[óo]rroga|prorrog(?:an?|ad[oa]s?)|""" +
            """suspensi[óo]n|suspend(?:en?|id[oa]s?)|interrupci[óo]n|silencio administrativo|""" +
            """ayuntamientos?|administraci[óo]n general del estado|gobierno de|""" +
            """comparecencia electr[óo]nica|judicial|contencioso.administrativo|r[ée]gimen especial|""" +
            """(?:normativa|legislaci[óo]n) (?:especial|espec[ií]fica))\b""",
        RegexOption.IGNORE_CASE,
    )
    // A named authority at the start of a heading can contradict the selected calendar.
    // Ordinary mentions in body text and references after the term are not issuer evidence.
    private val issuerLabel = Regex(
        """^(?:[óo]rgano (?:emisor|responsable|competente)|entidad emisora|emisor|autoridad): *""",
        RegexOption.IGNORE_CASE,
    )
    private val competingHeading = Regex(
        """^(?:ministerio (?:de|del)|comunidad (?:aut[óo]noma )?de madrid|gobierno vasco|""" +
            """generalitat (?:de catalu(?:nya|ña)|valenciana)|(?:sub)?delegaci[óo]n del gobierno en)\b""",
        RegexOption.IGNORE_CASE,
    )
    private const val PAUSE = """(?:interrump(?:en?|id[oa]s?|i[óo]|ieron|ir[áa]n?)|""" +
        """suspend(?:i[óo]|ieron|er[áa]n?)|paraliz(?:an?|ad[oa]s?|aci[óo]n|[óo]|aron|ar[áa]n?))"""
    private const val SUBJECT = """(?:c[óo]mputo|procedimiento|t[ée]rmino|plazo)s?"""
    private const val ARTICLE = """(?:el|la|los|las|del|de|su|sus)"""
    private val interrupted = Regex(
        """\b(?:$PAUSE (?:$ARTICLE )?$SUBJECT|$SUBJECT (?:se |queda[n]? |fue )?$PAUSE)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val pauseAtEnd = Regex("""\b$PAUSE(?: $ARTICLE)?$""", RegexOption.IGNORE_CASE)
    private val subjectAtStart = Regex("""^(?:$ARTICLE )?$SUBJECT\b""", RegexOption.IGNORE_CASE)
    private val mention = Regex("""\bplazos?\b""", RegexOption.IGNORE_CASE)
    private val periodUnit = Regex(
        """\b(?:minutos?|horas?|d[ií]as?|semanas?|quincenas?|mes(?:es)?|trimestres?|semestres?|a[ñn]os?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Keep only a reference to a fixed dictionary prefix across a line or page boundary, never PDF text. */
    class ExceptionCheck {
        private var prefix = ""
        private var headerLines = HEADER_LINES
        private var pendingPause = false

        fun matches(line: String): Boolean {
            if (line.isBlank()) return false
            val joined = " $prefix $line"
            prefix = prefixes.firstOrNull { joined.endsWith(" $it", ignoreCase = true) }.orEmpty()
            val continued = pendingPause && subjectAtStart.containsMatchIn(line)
            pendingPause = pauseAtEnd.containsMatchIn(line)
            return continued || exceptionMarker.containsMatchIn(joined) ||
                interrupted.containsMatchIn(line) || conflictingIssuer(line)
        }

        private fun conflictingIssuer(line: String): Boolean {
            val heading = headerLines > 0
            headerLines = if (term.containsMatchIn(line)) 0 else (headerLines - 1).coerceAtLeast(0)
            val label = issuerLabel.find(line)
            val name = if (label != null) line.drop(label.value.length) else line
            return (heading || label != null) && competingHeading.containsMatchIn(name)
        }

        private companion object {
            const val HEADER_LINES = 6
            val prefixes = listOf(
                "administración general del", "administracion general del",
                "administración general", "administracion general", "administración", "administracion",
                "seguridad", "protección", "proteccion", "silencio", "comparecencia", "régimen", "regimen",
                "normativa", "legislación", "legislacion", "gobierno",
            )
        }
    }

    fun hasUnmatchedTerm(line: String, accepted: List<LiteralTerm>): Boolean {
        // One unit per literal period and one more for each exact "día siguiente" anchor.
        // Counting the units themselves also catches written-out and line-wrapped alternatives.
        val explained = accepted.size + accepted.count { it.anchor != null }
        return mention.findAll(line).count() > accepted.size || periodUnit.findAll(line).count() > explained
    }

    fun recognize(line: String, page: Int): Sequence<LiteralTerm> =
        term.findAll(line).mapNotNull { match ->
            val phrase = match.groupValues[1]
            val token = match.groupValues[WORD_GROUP].lowercase(Locale.ROOT)
            val paired = match.groupValues[CHECK_GROUP]
            val number = (amounts[token] ?: token).toIntOrNull()
            val tail = line.substring(match.range.last + 1)
            val mismatch = paired.isNotEmpty() && paired.toInt() != number
            when {
                number == null || mismatch || unsupported.containsMatchIn(tail) -> null
                negated.containsMatchIn(line) -> null
                else -> candidate(phrase, match.groupValues[UNIT_GROUP], number, tail.trim(), page)
            }
        }

    private fun candidate(phrase: String, rawUnit: String, amount: Int, tail: String, page: Int): LiteralTerm? {
        val label = rawUnit.lowercase(Locale.ROOT).replace('á', 'a').replace('í', 'i')
        val unit = when (label) {
            "dia habil", "dias habiles" -> TermUnit.WORKING_DAYS
            "dia natural", "dias naturales" -> TermUnit.CALENDAR_DAYS
            "mes", "meses" -> TermUnit.MONTHS
            "dia", "dias" -> TermUnit.UNSPECIFIED_DAYS
            else -> return null
        }
        val max = if (unit == TermUnit.MONTHS) MAX_MONTHS else MAX_DAYS
        val singular = label.startsWith("dia ") || label == "dia" || label == "mes"
        return if (amount in 1..max && (amount == 1) == singular) {
            LiteralTerm(page, amount, unit, phrase, anchor(tail))
        } else null
    }

    private fun anchor(tail: String): TermAnchor? = nextDay.matchEntire(tail)?.groupValues?.get(1)?.let {
        if (it.startsWith("n", ignoreCase = true)) TermAnchor.NOTIFICATION else TermAnchor.PUBLICATION
    }

    private const val WORD_GROUP = 2
    private const val CHECK_GROUP = 3
    private const val UNIT_GROUP = 4
    private const val MAX_DAYS = 365
    private const val MAX_MONTHS = 12
}
