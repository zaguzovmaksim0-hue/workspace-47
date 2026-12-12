package dev.junta.firmamobile.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.certificate.CertificateErrorCode
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave25CertificateHelpSearchTest {
    private val entries = certificateHelpOrder.mapIndexed { index, error ->
        CertificateHelpEntry(error, "Diagnóstico-$index", "Solución-$index")
    }

    @Test
    fun commonSolutionsAndAllOtherEntriesRetainTheirOriginalOrder() {
        val common = listOf(
            CertificateUiError.INVALID_PASSWORD,
            CertificateUiError.INVALID_PKCS12_FILE,
            CertificateUiError.CERTIFICATE_EXPIRED,
        )
        assertEquals(common + CertificateUiError.entries.filterNot { it in common }, certificateHelpOrder)
        assertEquals(CertificateUiError.entries.toSet(), certificateHelpOrder.toSet())
        assertEquals(certificateHelpOrder.size, certificateHelpOrder.distinct().size)
        val seed = Random(250101)
        repeat(100) {
            val shuffled = entries.shuffled(seed)
            assertEquals(shuffled, filterCertificateHelp(shuffled, " ".repeat(seed.nextInt(0, 12))))
        }
        assertTrue(CertificateErrorCode.entries.all { code ->
            CertificateErrorPresentation.forCode(code) in certificateHelpOrder
        })
    }

    @Test
    fun seededAccentAndCaseVariantsMatchOnlyExpectedTitlesAndGuidance() {
        val seed = Random(250102)
        repeat(200) {
            val index = seed.nextInt(entries.size)
            val entry = entries[index]
            val source = if (seed.nextBoolean()) entry.title else entry.guidance
            val normalized = normalizeCertificateHelpSearch(source)
            val variant = normalized.map { ch ->
                val accented = when (ch) {
                    'a' -> "a\u0301"
                    'i' -> "í"
                    'o' -> "ó"
                    'u' -> "ü"
                    'n' -> "ñ"
                    else -> ch.toString()
                }
                if (seed.nextBoolean()) accented.uppercase(Locale.ROOT) else accented
            }.joinToString("")
            assertEquals(normalized, normalizeCertificateHelpSearch(variant))
            val shuffled = entries.shuffled(seed)
            // Punctuation is now a separator; a unique alphanumeric token disambiguates 1 vs 10.
            val unique = shuffled.map {
                val marker = "id${certificateHelpOrder.indexOf(it.error)}x"
                it.copy(title = "${it.title}! $marker", guidance = "${it.guidance}! $marker")
            }
            assertEquals(
                listOf(entry.error),
                filterCertificateHelp(unique, "  $variant! id${index}x ").map { it.error },
            )
            assertTrue(filterCertificateHelp(shuffled, "absent-${seed.nextLong()}").isEmpty())
        }
    }

    @Test
    fun matchingAllowsSeparateTokensAcrossFieldsButNeverBridgesOneToken() {
        assertEquals(entries.filter { "0" in it.title }, filterCertificateHelp(entries, "diagnostico-0 solucion-0"))
        assertTrue(filterCertificateHelp(entries, "diagnosticosolucion").isEmpty())
        assertEquals(entries, filterCertificateHelp(entries, "solucion diagnostico"))
        assertEquals(entries, filterCertificateHelp(entries, "SOLUCION"))
        assertEquals("contrasena", normalizeCertificateHelpSearch(" CONTRASEÑA "))
        assertEquals("contrasena", normalizeCertificateHelpSearch("contrasen\u0303a"))
    }

    @Test
    fun practicalQueriesMatchRealLocalizedTopics() {
        val cases = listOf(
            Triple("es", "fnmt contraseña", CertificateUiError.INVALID_PASSWORD),
            Triple("es", "contraseña p12", CertificateUiError.INVALID_PASSWORD),
            Triple("es", "caducado renovar", CertificateUiError.CERTIFICATE_EXPIRED),
            Triple("es", "fnmt caducado", CertificateUiError.CERTIFICATE_EXPIRED),
            Triple("es", "clave fabrica", CertificateUiError.PRIVATE_KEY_MISSING),
            Triple("es", "android descargar", CertificateUiError.CERTIFICATE_NOT_SELECTED),
            Triple("en", "password fnmt", CertificateUiError.INVALID_PASSWORD),
            Triple("en", "expired renewal", CertificateUiError.CERTIFICATE_EXPIRED),
            Triple("ca", "contrasenya fnmt", CertificateUiError.INVALID_PASSWORD),
            Triple("ca", "caducat renovació", CertificateUiError.CERTIFICATE_EXPIRED),
            Triple("gl", "contrasinal fnmt", CertificateUiError.INVALID_PASSWORD),
            Triple("gl", "caducou renovar", CertificateUiError.CERTIFICATE_EXPIRED),
            Triple("eu", "pasahitza fnmt", CertificateUiError.INVALID_PASSWORD),
            Triple("eu", "iraungi berritu", CertificateUiError.CERTIFICATE_EXPIRED),
        )
        for ((language, query, expected) in cases) {
            val localized = localizedEntries(language)
            val results = filterCertificateHelp(localized, query)
            assertTrue("$language: $query", results.any { it.error == expected })
            val punctuated = query.replace(" ", ", / ").uppercase(Locale.ROOT)
            assertEquals(results, filterCertificateHelp(localized, punctuated))
            assertEquals(results, filterCertificateHelp(localized, normalizeCertificateHelpSearch(query)))
        }
        val spanish = localizedEntries("es")
        assertEquals(
            filterCertificateHelp(spanish, "fnmt contraseña"),
            filterCertificateHelp(spanish, "  CONTRASEN\u0303A,  FNMT!! "),
        )
        assertEquals(spanish, filterCertificateHelp(spanish, " , / ! "))
    }

    @Test
    fun certificateVocabularyTravelsWithTheUserNotTheDisplayLanguage() {
        val random = Random(470205)
        val needs = mapOf(
            CertificateUiError.INVALID_PASSWORD to listOf(
                "pfx contraseña", "password p12", "contrasenya fnmt", "pasahitza pfx", "contrasinal p12",
            ),
            CertificateUiError.CERTIFICATE_EXPIRED to listOf(
                "fnmt caducado", "expired fnmt", "caducat fnmt", "fnmt iraungi", "caducou fnmt",
            ),
            CertificateUiError.PRIVATE_KEY_MISSING to listOf(
                "clave privada p12", "pfx private key", "clau privada pfx", "gako pribatua p12", "chave privada p12",
            ),
        )
        for (language in listOf("es", "en", "ca", "eu", "gl")) {
            val topics = localizedEntries(language)
            for ((expected, queries) in needs) {
                for (query in queries) {
                    val mixed = query.uppercase(Locale.ROOT).split(' ').shuffled(random).joinToString(" / ")
                    val results = filterCertificateHelp(topics, mixed)
                    assertTrue("$language: $mixed", results.any { it.error == expected })
                    assertEquals(results, filterCertificateHelp(topics, query))
                    assertEquals(results, topics.filter { it in results })
                    assertTrue(filterCertificateHelp(topics, "$mixed zzunknown").isEmpty())
                }
            }
        }
    }

    @Test
    fun seededTokenPropertiesAcrossAllBundledTopicsAndLanguages() {
        val seed = Random(280401)
        for (language in listOf("es", "en", "ca", "gl", "eu")) {
            val localized = localizedEntries(language)
            for (topic in localized) {
                val words = listOf(topic.title, topic.guidance, topic.keywords)
                    .flatMap { normalizeCertificateHelpSearch(it).split(Regex("[^\\p{L}\\p{N}]+")) }
                    .filter { it.length >= 2 }.distinct()
                assertTrue(words.size >= 2)
                repeat(12) {
                    val shuffled = localized.shuffled(seed)
                    val tokens = words.shuffled(seed).take(seed.nextInt(2, minOf(5, words.size) + 1))
                    val query = tokens.joinToString(" ")
                    val results = filterCertificateHelp(shuffled, query)
                    assertTrue("$language: ${topic.error}: $query", topic in results)
                    assertEquals(results, filterCertificateHelp(shuffled, tokens.shuffled(seed).joinToString(" / ")))
                    val additional = words.random(seed)
                    val extended = filterCertificateHelp(shuffled, "$query $additional")
                    assertTrue(results.containsAll(extended))
                    assertTrue(topic in extended)
                    val extra = "zzzxunmatched${seed.nextInt(10000)}"
                    val narrowed = filterCertificateHelp(shuffled, "$query $extra")
                    assertTrue(results.containsAll(narrowed))
                    assertTrue(narrowed.isEmpty())
                    val accented = query.map { ch ->
                        if (ch in "aeiou" && seed.nextBoolean()) "$ch\u0301" else ch.toString()
                    }.joinToString("").uppercase(Locale.ROOT)
                    assertEquals(results, filterCertificateHelp(shuffled, accented))
                    assertEquals(shuffled, filterCertificateHelp(shuffled, " \t\n".repeat(seed.nextInt(0, 8))))
                    assertEquals(results, shuffled.filter { it in results })
                }
            }
        }
    }

    @Test
    fun oversizedQueriesRejectRatherThanSilentlyDropTokens() {
        val localized = localizedEntries("es")
        val atLimit = "fnmt" + " ".repeat(252)
        val expected = filterCertificateHelp(localized, "fnmt")
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, filterCertificateHelp(localized, atLimit))
        assertTrue(filterCertificateHelp(localized, atLimit + " ").isEmpty())
        assertTrue(filterCertificateHelp(localized, atLimit + "x").isEmpty())
        assertTrue(filterCertificateHelp(localized, "x" + atLimit).isEmpty())
        for (length in listOf(256, 257)) {
            assertEquals(localized, filterCertificateHelp(localized, " ".repeat(length)))
            assertEquals(localized, filterCertificateHelp(localized, "!".repeat(length)))
            val mixed = " !".repeat(length).take(length)
            assertEquals(localized, filterCertificateHelp(localized, mixed))
            assertEquals(localized, filterCertificateHelp(localized, "\u0301".repeat(length)))
        }
    }

    @Test
    fun unicodeTokensRetainMeaningAtTheLengthBoundary() {
        val tokens = listOf("á", "ñ", "ç", "ü", "a\u0301", "²", "Ⅷ", "\uD801\uDC00")
        for (token in tokens) {
            val entry = CertificateHelpEntry(CertificateUiError.INVALID_PASSWORD, token, "", "")
            val other = CertificateHelpEntry(CertificateUiError.CERTIFICATE_EXPIRED, "zzz", "", "")
            val candidates = listOf(entry, other)
            val atLimit = token + "!".repeat(256 - token.length)
            assertEquals(listOf(entry), filterCertificateHelp(candidates, atLimit))
            assertTrue(filterCertificateHelp(candidates, atLimit + "!").isEmpty())
        }
    }

    private fun localizedEntries(language: String): List<CertificateHelpEntry> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }
        val resources = context.createConfigurationContext(configuration).resources
        return certificateHelpOrder.map { error ->
            CertificateHelpEntry(
                error,
                resources.getString(error.helpTitleRes),
                resources.getString(error.recoveryHintRes),
            )
        }
    }
}
