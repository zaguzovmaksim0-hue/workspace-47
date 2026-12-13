package dev.junta.firmamobile.l10nparity

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class L10nParityTest {
    @Test
    fun comparesAllFoldersByResourceIdentityAcrossFiles() {
        val base = resources(text("Abrir") + """<string translatable="false" name="brand">App</string>""")
        val more = resources("""<string name="next">Más</string><color name="ink">#000</color>""")
        val translated = resources(text("Open") + """<string name="next">More</string>""")
        val input = ResourceLocale.entries.associateWith { listOf(translated) }.toMutableMap()
        input[ResourceLocale.ES] = listOf(base, more)
        input[ResourceLocale.CA] = listOf(resources(text("Obrir") + """<string name="extra">Extra</string>"""))
        input[ResourceLocale.EU] = listOf(translated, resources(text("Ireki")))
        input.remove(ResourceLocale.GL)
        val result = L10nParity.inspect(input)
        assertFalse(result.valid)
        assertEquals(2, result.sourceKeys)
        assertEquals(
            setOf(
                Triple(ResourceLocale.CA, Issue.MISSING_KEY, "string/next"),
                Triple(ResourceLocale.CA, Issue.EXTRA_KEY, "string/extra"),
                Triple(ResourceLocale.EU, Issue.DUPLICATE_KEY, "string/title"),
                Triple(ResourceLocale.GL, Issue.MISSING_LOCALE, null),
            ),
            result.findings.map { Triple(it.locale, it.issue, it.key) }.toSet(),
        )
    }

    @Test
    fun independentOrdinaryAndRelativeIndicesSurviveReorderingAndNonArguments() {
        val original = "%2\$d %s %% %n %&lt;s %d"
        val translated = "%1\$s %1\$s %2\$d %2\$d %n %%"
        assertTrue(compare(text(original), text(translated)).valid)
        assertIssue(Issue.PLACEHOLDERS, original, translated.replaceFirst("1\$", "2\$"))
        assertIssue(Issue.PLACEHOLDERS, original, translated.replaceFirst("\$s", "\$d"))
        assertIssue(Issue.PLACEHOLDERS, original, translated.replace(" %%", ""))
        assertIssue(Issue.PLACEHOLDERS, "%1\$s %1\$s", "%s")
    }

    @Test
    fun handlesWidthPrecisionAndDateSuffixesWithoutRenderingUntrustedWidths() {
        val source = "%08d %.2f %tY %&lt;tm"
        val actual = "%3\$tm %1\$d %3\$tY %2\$.2f"
        assertTrue(compare(text(source), text(actual)).valid)
        assertIssue(Issue.PLACEHOLDERS, source, actual.replace("tm", "tM"))
        assertIssue(Issue.PLACEHOLDERS, "%s", "%2147483647d")
        listOf("%&lt;s", "%0\$d", "%xx %", "%1\$tq", "%2147483648\$d", "%--2s", "%+s").forEach {
            assertIssue(Issue.INVALID_FORMAT, "%s", it)
        }
    }

    @Test
    fun treatsPercentSignsAsLiteralOnlyForUnformattedResources() {
        val literal = """<string name="title" formatted="false">100%.</string>"""
        assertTrue(compare(literal, literal).valid)
        assertTrue(compare(text("%s"), literal).findings.any { it.issue == Issue.FORMAT_MODE })
    }

    @Test
    fun capturesInlineTextAndXliffIdentifiersByNamespaceNotPrefix() {
        fun grouped(prefix: String, id: String, value: String) = text(
            "<b>OK</b> <$prefix:g xmlns:$prefix=\"urn:oasis:names:tc:xliff:document:1.2\" " +
                "example=\"%9\$s\" id=\"$id\">$value</$prefix:g>",
        )
        val source = grouped("xliff", "total", "%1\$d")
        assertTrue(compare(source, grouped("x", "total", "%1\$d")).valid)
        val changed = compare(source, grouped("x", "total", "%1\$s"))
        assertTrue(changed.findings.any { it.issue == Issue.PLACEHOLDERS })
        assertTrue(compare(source, grouped("x", "price", "%1\$d")).findings.any { it.issue == Issue.XLIFF })
        assertFalse(compare(source, text("OK %1\$d")).valid)
    }

    @Test
    fun comparesPluralSlotsByQuantityAndArraysByIndex() {
        val one = """<item quantity="one">%d día</item>"""
        val other = """<item quantity="other">%d días</item>"""
        fun plural(items: String) = """<plurals name="days">$items</plurals>"""
        fun array(items: String) = """<string-array name="ids">$items</string-array>"""
        val source = plural(one + other)
        assertTrue(compare(source, plural(other + one)).valid)
        val wrong = compare(source, plural(other.replace("%d", "%s")))
        assertEquals(
            setOf("one" to Issue.MISSING_ITEM, "other" to Issue.PLACEHOLDERS),
            wrong.findings.map { it.item to it.issue }.toSet(),
        )
        assertFalse(compare(source, plural(one)).valid)
        assertFalse(compare(source, plural(other + other)).valid)
        val items = "<item>%s</item><item>%d</item>"
        val badArray = compare(array(items), array(items.replace("%d", "%s")))
        assertEquals("1", badArray.findings.single().item)
    }

    @Test
    fun distinguishesAndroidEscapingFromXmlAndPreservesLineBreakContracts() {
        assertTrue(compare(text("L\\'a &amp; B"), text("&quot;L'a &amp; B&quot;")).valid)
        assertTrue(compare(text("\\u0025s"), text("%s")).valid)
        assertTrue(compare(text("a\\nb"), text("a\\u000ab")).valid)
        assertIssue(Issue.ESCAPING, "Abrir", "L&apos;a")
        assertIssue(Issue.ESCAPING, "Abrir", "A\\")
        assertIssue(Issue.ESCAPING, "Abrir", "\\u00xx")
        assertIssue(Issue.ESCAPING, "Abrir", "\\u202e")
        assertIssue(Issue.CONTROLS, "A\\nB", "A B")
        assertIssue(Issue.XML, "A &amp; B", "A & B")
    }

    @Test
    fun measuresDecodedCodePointsNotBytesMarkupOrSpecifierLength() {
        val five = "abc&amp;%1\$s"
        assertTrue(compare(text(five), text("<b>😀😀😀😀😀😀</b>%s")).findings.isEmpty())
        val long = compare(text(five), text("<b>😀😀😀😀😀😀😀</b>%s"))
        assertTrue(long.valid)
        val single = long.findings.single()
        assertEquals(Issue.EXPANSION, single.issue)
        assertEquals(LengthChange(5, 8), single.expansion)
    }

    @Test
    fun rejectsUnusableSourceWithoutReportingSpuriousTranslationDifferences() {
        val empty = compare("", text("a"))
        assertEquals(Issue.EMPTY_BASE, empty.findings.single().issue)
        val broken = compare(text("bad &"), text("a"))
        assertEquals(Issue.XML, broken.findings.single().issue)
        assertEquals(ResourceLocale.ES, broken.findings.single().locale)
        val documents = ResourceLocale.entries.associateWith {
            listOf(resources(text(if (it == ResourceLocale.ES) "%&lt;d" else "%s")))
        }
        val invalidFormat = L10nParity.inspect(documents)
        assertEquals(Issue.INVALID_FORMAT, invalidFormat.findings.single().issue)
        assertEquals(ResourceLocale.ES, invalidFormat.findings.single().locale)
    }

    @Test
    fun boundsFileCountStructureAndTextAndDoesNotReportRawInvalidContent() {
        val base = resources(text("a"))
        val files = ResourceLocale.entries.associateWith { listOf(base) }
        listOf(
            listOf("<!DOCTYPE resources>$base") to Issue.XML,
            listOf(resources(text("<i>".repeat(60) + "b" + "</i>".repeat(60)))) to Issue.LIMIT,
            listOf(resources(text("b".repeat(40_000)))) to Issue.LIMIT,
            listOf(" ".repeat(300_000)) to Issue.LIMIT,
            List(300) { "<resources/>" } to Issue.LIMIT,
            listOf("<resources>not XML & PrivateText</resources>") to Issue.XML,
        ).forEach { (documents, issue) ->
            val result = L10nParity.inspect(files + (ResourceLocale.EN to documents))
            assertEquals(issue, result.findings.first().issue)
            assertFalse(result.toString().contains("PrivateText"))
        }
    }

    @Test
    fun seededFormatterPermutationsMatchButIndexOrTypeMutationsFail() {
        val random = Random(390_125)
        val source = StringBuilder()
        val reordered = StringBuilder()
        val broken = StringBuilder()
        repeat(300) { row ->
            val types = List(random.nextInt(2, 9)) { "sdfc"[random.nextInt(4)] }
            val positions = types.indices.shuffled(random)
            val target = positions.map { "%${it + 1}\$${types[it]}" }
            val name = "name_$row"
            source.append(text(types.joinToString(" ") { "%$it" }, name))
            reordered.append(text(target.joinToString(" "), name))
            val damaged = if (row % 2 == 0) "%9\$s" else "%1\$b"
            broken.append(text((target.drop(1) + damaged).joinToString(" "), name))
        }
        assertTrue(compare(source.toString(), reordered.toString()).valid)
        val errors = compare(source.toString(), broken.toString()).findings
        assertEquals(300, errors.count { it.issue == Issue.PLACEHOLDERS })
    }

    @Test
    fun handlesAdjacentMessagesAndLimitsWithoutLosingOtherDiagnostics() {
        val base = text("%s") + text("%d", "sum") + text("OK", "note")
        val invalid = text("%&lt;s") + text("%s", "sum") + text("L'a", "note")
        val report = compare(base, invalid)
        assertEquals(
            listOf(
                Issue.INVALID_FORMAT to "string/title",
                Issue.ESCAPING to "string/note",
                Issue.PLACEHOLDERS to "string/sum",
            ),
            report.findings.map { it.issue to it.key },
        )
        assertIssue(Issue.LIMIT, "%d", "%d".repeat(257))
        assertIssue(Issue.INVALID_FORMAT, "%s", "%" + "0".repeat(12_000))
        assertIssue(Issue.ESCAPING, "A", "\\ud83d")
        assertTrue(compare(text("😀"), text("\\ud83d\\ude00")).findings.isEmpty())
    }

    @Test
    fun rejectsMisleadingGroupsAndMalformedCollectionsRatherThanSilentlyDroppingText() {
        val plural = """<plurals name="count"><item quantity="other">%d</item></plurals>"""
        val examples = listOf(
            plural.replace("other", "missing"),
            """<string-array name="count"/>""",
            """<string name="title" translatable="false">%s</string>""",
            """<string name="title" formatted="maybe">%s</string>""",
            text("""<x:g xmlns:x="urn:other" id="a">%s</x:g>"""),
            text("""<g>%s</g>"""),
        )
        examples.forEach { target ->
            assertEquals(Issue.INVALID_RESOURCE, compare(text("%s"), target).findings.single().issue)
        }
    }

    private fun assertIssue(issue: Issue, source: String, actual: String) {
        val report = compare(text(source), text(actual))
        assertTrue("$actual: $report", report.findings.any { it.issue == issue })
    }

    private fun compare(source: String, target: String): ParityReport {
        val input = ResourceLocale.entries.associateWith {
            listOf(resources(if (it == ResourceLocale.EN) target else source))
        }
        return L10nParity.inspect(input)
    }

    private fun resources(content: String) = "<resources>$content</resources>"

    private fun text(value: String, name: String = "title") = """<string name="$name">$value</string>"""
}
