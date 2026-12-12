package dev.junta.firmamobile.signing.facturae

import java.math.BigDecimal
import java.time.LocalDate
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Ordered, direct children only. Each consumed element is either a scalar or a complete section. */
internal class InvoiceFields private constructor(
    element: Element,
    val version: String,
) {
    private var next: Node? = element.firstChild

    private fun skipSpace() {
        while (next?.nodeType == Node.TEXT_NODE && next?.nodeValue.orEmpty().all { it in " \t\r\n" }) {
            next = next?.nextSibling
        }
    }

    fun has(name: String): Boolean {
        skipSpace()
        return next?.nodeName == name
    }

    private fun take(name: String): Element {
        require(has(name))
        val field = next as Element
        require(field.namespaceURI.isNullOrEmpty() && !field.hasAttributes())
        next = field.nextSibling
        return field
    }

    fun <T> section(name: String, read: InvoiceFields.() -> T): T =
        InvoiceFields(take(name), version).consume(read)

    fun <T> repeated(name: String, read: InvoiceFields.() -> T): List<T> = buildList {
        do {
            add(section(name, read))
        } while (has(name))
    }

    private fun <T> consume(read: InvoiceFields.() -> T): T {
        val value = read()
        skipSpace()
        require(next == null)
        return value
    }

    fun text(name: String, max: Int = SHORT_TEXT): String {
        val field = take(name)
        val scalar = requireNotNull(field.firstChild)
        require(scalar.nodeType == Node.TEXT_NODE && scalar.nextSibling == null)
        val value = scalar.nodeValue
        require(value.isNotBlank() && value.length <= max && value == value.trim())
        require(value.none { it.isISOControl() || it.category == CharCategory.FORMAT })
        return value
    }

    fun expect(name: String, code: String) {
        require(text(name) == code)
    }

    fun date(name: String): String = text(name).also {
        require(it.matches(DATE) && LocalDate.parse(it).year > 0)
    }

    fun number(name: String, places: Int = MONEY): String = text(name).also {
        require(it.matches(DECIMAL))
        if (version == "3.2" && places != QUANTITY) require(BigDecimal(it).scale() == places)
    }

    companion object {
        const val SHORT_TEXT = 20
        const val NAME = 40
        const val ADDRESS = 80
        const val DESCRIPTION = 2500
        const val MONEY = 2
        const val LINE = 6
        const val QUANTITY = -1
        private val DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
        private val DECIMAL = Regex("[0-9]{1,11}(?:\\.[0-9]{1,8})?")

        fun <T> root(element: Element, version: String, read: InvoiceFields.() -> T): T =
            InvoiceFields(element, version).consume(read)
    }
}

internal fun InvoiceFields.amount(name: String): BigDecimal = section(name) { number("TotalAmount").toBigDecimal() }
