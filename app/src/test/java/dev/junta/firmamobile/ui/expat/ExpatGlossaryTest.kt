package dev.junta.firmamobile.ui.expat

import java.io.ByteArrayInputStream
import java.io.File
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ExpatGlossaryTest {
    private val resource = listOf(File("src/main/res/raw"), File("app/src/main/res/raw"))
        .map { File(it, "expat_egov_glossary_v1.json") }.first { it.isFile }
    private val glossary = requireNotNull(ExpatGlossary.read(resource.inputStream()))

    @Test
    fun actualResourceDistinguishesFilingFromApprovalAndSlipFromOfficialCertificate() {
        assertEquals(250, glossary.entries.size)
        assertEquals(1, glossary.match(" Subsanar "))
        assertEquals(2, glossary.match("TASA 790‑012"))
        assertEquals(2, glossary.match("Modelo 790 código 012"))
        assertNotEquals(glossary.match("Volante"), glossary.match("Certificado"))
        assertNotEquals(glossary.match("Volante de padrón"), glossary.match("Certificado de padrón"))
        val receipt = glossary.entries.single { it.id == glossary.match("Justificante de registro") }
        assertTrue(receipt.explain(GlossaryLanguage.EN).contains("not mean approval"))
        assertTrue(receipt.explain(GlossaryLanguage.RU).contains("не одобрение"))
        assertTrue(receipt.explain(GlossaryLanguage.UK).contains("не схвалення"))
        assertEquals(GlossaryLanguage.UK, GlossaryLanguage.forDevice("uk"))
        assertEquals(GlossaryLanguage.RU, GlossaryLanguage.forDevice("ru"))
        assertEquals(GlossaryLanguage.EN, GlossaryLanguage.forDevice("es"))
    }

    @Test
    fun everyAliasAndExplanationIsUsableInEveryLanguage() {
        val random = Random(20261212)
        val seen = mutableSetOf<String>()
        glossary.entries.forEachIndexed { index, entry ->
            assertEquals(index + 1, entry.id)
            assertEquals(3, GlossaryLanguage.entries.map { entry.explain(it) }.distinct().size)
            for (label in listOf(entry.spanish) + entry.aliases) {
                assertTrue(seen.add(requireNotNull(glossaryKey(label))))
                assertEquals(entry.id, glossary.match(label))
                val variant = Normalizer.normalize(label, Normalizer.Form.NFD)
                    .uppercase(Locale.ROOT).replace(" ", if (random.nextBoolean()) "\t" else " \u00a0")
                assertEquals(entry.id, glossary.match(variant))
                assertEquals(entry.id, glossary.search(variant).first().id)
            }
        }
        assertTrue(seen.size >= 500)
        assertNull(glossary.match("Ano fiscal"))
        assertEquals(glossary.match("Año fiscal"), glossary.match(" AN\u0303O  fiscal "))
        for (key in PortalLabel.entries) {
            listOf("es", "en", "ca", "eu", "gl").forEach { assertTrue(glossary.label(key, it).isNotBlank()) }
            assertEquals(glossary.label(key, "es"), glossary.label(key, "invalid"))
        }
    }

    @Test
    fun partialSearchIsForTheManualInputOnly() {
        assertEquals(250, glossary.search("").size)
        assertEquals("Certificado", glossary.search("certificado").first().spanish)
        assertTrue(glossary.search("empadron").any { it.id == 4 })
        assertTrue(glossary.search("790").any { it.id == 2 })
        assertNull(glossary.match("790"))
        assertEquals(glossary.search("registro"), glossary.search(" REGISTRO "))
        listOf("Subsanar 000", "Subsanar TEST", "NIE: 000", "Subsanar\u200b", "\u202eCSV", "\u0000DNI")
            .forEach { assertNull(glossary.match(it)) }
        assertTrue(glossary.search("a".repeat(8000)).isEmpty())
        assertTrue(glossary.search("\u200b").isEmpty())
        assertFalse(glossary.search("  eXPeDieNTE  ").isEmpty())
    }

    @Test
    fun refusesOversizeInvalidUtf8OrAmbiguousBundledResources() {
        val raw = resource.readText()
        fun rejected(change: (JSONObject) -> Unit) {
            val data = JSONObject(raw).also(change).toString()
            assertNull(ExpatGlossary.read(data.byteInputStream()))
        }
        rejected { it.put("schema", 2) }
        rejected { it.getJSONArray("terms").getJSONObject(1).put("id", 1) }
        rejected { it.getJSONArray("terms").getJSONObject(0).put("ru", JSONObject.NULL) }
        rejected { it.getJSONArray("terms").getJSONObject(1).put("es", "SUBSANÁR") }
        rejected { it.getJSONArray("terms").getJSONObject(0).put("source", "absent") }
        rejected { it.getJSONObject("labels").getJSONObject("title").remove("gl") }
        assertNull(ExpatGlossary.read((raw + " ".repeat(240_000)).byteInputStream()))
        val invalid = raw.toByteArray().also { it[raw.indexOf("schema")] = 0xff.toByte() }
        assertNull(ExpatGlossary.read(ByteArrayInputStream(invalid)))
        assertNull(ExpatGlossary.read(raw.take(raw.length / 2).byteInputStream()))
    }
}
