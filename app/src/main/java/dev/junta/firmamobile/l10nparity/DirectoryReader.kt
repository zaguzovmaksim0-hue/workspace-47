package dev.junta.firmamobile.l10nparity

import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

internal class RejectedInput(val issue: Issue) : SAXException()

internal fun enforce(condition: Boolean, issue: Issue = Issue.INVALID_RESOURCE) {
    if (!condition) throw RejectedInput(issue)
}

/** Character budgets refer to UTF-16 input. Counters span the whole directory, not just one file. */
internal class DirectoryReader(
    private val locale: ResourceLocale,
    private val findings: MutableList<ParityFinding>,
) {
    private val entries = linkedMapOf<String, Entry>()
    private val names = mutableSetOf<String>()
    private var number = 0
    private var elements = 0
    private var messages = 0
    private var specifiers = 0

    fun load(files: List<String>): Map<String, Entry>? = try {
        enforce(files.isNotEmpty(), Issue.MISSING_LOCALE)
        enforce(files.size <= MAX_FILES && files.sumOf { it.length.toLong() } <= MAX_FOLDER, Issue.LIMIT)
        val reader = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
        }.newSAXParser().xmlReader
        reader.setEntityResolver { _, _ -> throw RejectedInput(Issue.XML) }
        for (file in files) {
            number++
            enforce(file.length <= MAX_DOCUMENT, Issue.LIMIT)
            // A Reader fixes the character decoding before the declaration ban on every SAX provider.
            enforce("<!DOCTYPE" !in file && "<!ENTITY" !in file, Issue.XML)
            val handler = ValuesHandler(this)
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.parse(InputSource(StringReader(file.removePrefix("\uFEFF"))))
        }
        entries
    } catch (error: RejectedInput) {
        failure(error.issue)
    } catch (_: SAXException) {
        failure(Issue.XML)
    } catch (_: ParserConfigurationException) {
        failure(Issue.XML)
    } catch (_: IOException) {
        failure(Issue.XML)
    }

    private fun failure(issue: Issue): Nothing? {
        findings += ParityFinding(locale, issue, document = number.takeIf { it > 0 })
        return null
    }

    fun countElement() {
        elements++
        enforce(elements <= MAX_ELEMENTS, Issue.LIMIT)
    }

    fun start(key: String, attrs: Attributes): Entry? {
        val translatable = attrs.flag("translatable")
        enforce(translatable || locale == ResourceLocale.ES)
        val unique = names.add(key)
        if (!unique) findings += ParityFinding(locale, Issue.DUPLICATE_KEY, key, document = number)
        return if (translatable && unique) Entry(attrs.flag("formatted")).also { entries[key] = it } else null
    }

    private fun Attributes.flag(name: String): Boolean = when (getValue("", name)) {
        null, "true" -> true
        "false" -> false
        else -> throw RejectedInput(Issue.INVALID_RESOURCE)
    }

    fun finish(key: String, entry: Entry, item: String?, body: StyledText) {
        messages++
        enforce(messages <= MAX_MESSAGES, Issue.LIMIT)
        enforce(item !in entry.items)
        val value = try {
            body.shape(entry.formatted)
        } catch (error: RejectedInput) {
            if (error.issue == Issue.LIMIT) throw error
            findings += ParityFinding(locale, error.issue, key, item, number)
            null
        }
        specifiers += value?.arguments?.values?.sum() ?: 0
        enforce(specifiers <= MAX_SPECIFIERS, Issue.LIMIT)
        entry.items[item] = value
    }

    private companion object {
        const val MAX_FILES = 256
        const val MAX_DOCUMENT = 262_144
        const val MAX_FOLDER = 1_048_576
        const val MAX_ELEMENTS = 20_000
        const val MAX_MESSAGES = 6_000
        const val MAX_SPECIFIERS = 32_000
    }
}

/** Android resource grammar: https://developer.android.com/guide/topics/resources/string-resource */
private class ValuesHandler(private val directory: DirectoryReader) : DefaultHandler() {
    private var depth = 0
    private var kind = ""
    private var key = ""
    private var entry: Entry? = null
    private var item: String? = null
    private var text: StyledText? = null

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        directory.countElement()
        depth++
        enforce(depth <= MAX_DEPTH && attributes.length <= MAX_ATTRIBUTES, Issue.LIMIT)
        when {
            depth == 1 -> enforce(uri.isEmpty() && localName == "resources", Issue.XML)
            depth == RESOURCE -> startResource(uri, localName, attributes)
            entry == null -> Unit
            text == null -> startItem(uri, localName, attributes)
            else -> text?.startSpan(uri, localName, attributes)
        }
    }

    private fun startResource(uri: String, name: String, attrs: Attributes) {
        if (name in KINDS) {
            enforce(uri.isEmpty())
            kind = name
            val id = attrs.getValue("", "name").orEmpty()
            enforce(NAME.matches(id))
            key = "$kind/$id"
            entry = directory.start(key, attrs)
            if (kind == "string" && entry != null) text = StyledText()
        }
    }

    private fun startItem(uri: String, name: String, attrs: Attributes) {
        enforce(uri.isEmpty() && name == "item" && depth == ITEM)
        val quantity = attrs.getValue("", "quantity")
        item = when (kind) {
            "plurals" -> quantity.also { enforce(it in QUANTITIES) }
            else -> entry?.items?.size.toString().also { enforce(quantity == null) }
        }
        text = StyledText()
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (text != null) {
            text?.append(ch, start, length)
        } else if (depth == 1 || entry != null) {
            enforce((start until start + length).all { ch[it].isWhitespace() }, Issue.XML)
        }
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        entry?.let { active ->
            val level = if (kind == "string") RESOURCE else ITEM
            when {
                depth > level -> text?.endSpan(uri, localName)
                depth == level -> {
                    directory.finish(key, active, item, checkNotNull(text))
                    item = null
                    text = null
                }
                else -> enforce(active.items.isNotEmpty() && (kind != "plurals" || "other" in active.items))
            }
        }
        if (depth == RESOURCE) entry = null
        depth--
    }

    override fun error(e: SAXParseException): Unit = throw RejectedInput(Issue.XML)
    override fun skippedEntity(name: String): Unit = throw RejectedInput(Issue.XML)

    private companion object {
        const val RESOURCE = 2
        const val ITEM = 3
        const val MAX_DEPTH = 24
        const val MAX_ATTRIBUTES = 32
        val KINDS = setOf("string", "plurals", "string-array")
        val QUANTITIES = setOf("zero", "one", "two", "few", "many", "other")
        val NAME = Regex("[a-zA-Z_][a-zA-Z_0-9.]{0,159}")
    }
}
