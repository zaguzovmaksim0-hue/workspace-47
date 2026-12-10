package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRemoteOptionsTest {
    private val validPre = URI("https://sede.juntadeandalucia.es/afirma/pre")
    private val validPost = URI("https://sede.juntadeandalucia.es/afirma/post")

    @Test
    fun formatBoundariesAndPresentationFormatAreEnforced() {
        val pades = NativeRemoteOptions("pades", validPre, validPost, emptyMap())
        assertEquals("PAdES", pades.presentationFormat)
        assertEquals("CAdES", NativeRemoteOptions("CAdES", validPre, validPost, emptyMap()).presentationFormat)
        assertEquals("XAdES", NativeRemoteOptions("XAdES", validPre, validPost, emptyMap()).presentationFormat)
        assertEquals("PADES", NativeRemoteOptions("PADES", validPre, validPost, emptyMap()).presentationFormat)

        val maxFormat = "A".repeat(128)
        assertEquals(maxFormat, NativeRemoteOptions(maxFormat, validPre, validPost, emptyMap()).format)

        for (invalidFormat in listOf("", "   ", "AUTO", "auto", "AuTo", "A".repeat(129))) {
            assertThrows(IllegalArgumentException::class.java) {
                NativeRemoteOptions(invalidFormat, validPre, validPost, emptyMap())
            }
        }
    }

    @Test
    fun remoteAndLocalBatchEndpointContractsAreEnforced() {
        val jsonBatch = sampleBatch(json = true)
        val xmlBatch = sampleBatch(json = false)

        val local = NativeRemoteOptions(
            format = "CAdES",
            preUrl = null,
            postUrl = null,
            properties = emptyMap(),
            batch = jsonBatch,
            localBatch = true,
        )
        assertTrue(local.localBatch)
        assertEquals("NativeRemoteOptions(batch=1,local=true)", local.toString())

        val invalidLocalCases = listOf(
            Triple(null, null, null),
            Triple(null, null, xmlBatch),
            Triple(validPre, null, jsonBatch),
            Triple(null, validPost, jsonBatch),
            Triple(validPre, validPost, jsonBatch),
        )
        for ((pre, post, batch) in invalidLocalCases) {
            assertThrows(IllegalArgumentException::class.java) {
                NativeRemoteOptions("CAdES", pre, post, emptyMap(), batch = batch, localBatch = true)
            }
        }

        val badUrls = listOf(
            URI("http://sede.juntadeandalucia.es/pre"),
            URI("https://localhost/pre"),
            URI("https://127.0.0.1/pre"),
            URI("https://printer.local/pre"),
            URI("https://user@sede.juntadeandalucia.es/pre"),
            URI("https://sede.juntadeandalucia.es/pre#frag"),
        )
        for (bad in badUrls) {
            assertThrows(IllegalArgumentException::class.java) {
                NativeRemoteOptions("CAdES", bad, validPost, emptyMap())
            }
            assertThrows(IllegalArgumentException::class.java) {
                NativeRemoteOptions("CAdES", validPre, bad, emptyMap())
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeRemoteOptions("CAdES", null, validPost, emptyMap())
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeRemoteOptions("CAdES", validPre, null, emptyMap())
        }
    }

    @Test
    fun propertiesAreDefensivelyCopiedUnmodifiableAndRedactedInToString() {
        val source = linkedMapOf("mode" to "explicit", "secretKey" to "topSecretValue")
        val options = NativeRemoteOptions("CAdES", validPre, validPost, source)
        source["mode"] = "mutated"
        source["injected"] = "yes"

        assertEquals(mapOf("mode" to "explicit", "secretKey" to "topSecretValue"), options.properties)
        assertThrows(UnsupportedOperationException::class.java) {
            @Suppress("UNCHECKED_CAST")
            (options.properties as MutableMap<String, String>)["extra"] = "fail"
        }

        val summary = options.toString()
        assertEquals("NativeRemoteOptions(batch=0,local=false)", summary)
        assertFalse(summary.contains("sede.juntadeandalucia.es"))
        assertFalse(summary.contains("topSecretValue"))
        assertFalse(summary.contains("secretKey"))
    }

    @Test
    fun seededPropertyCountAndCharacterBudgetsMatchExactLimits() {
        val maxEntries = (1..64).associate { "k$it" to "v$it" }
        assertEquals(64, NativeRemoteOptions("CAdES", validPre, validPost, maxEntries).properties.size)
        val overEntries = (1..65).associate { "k$it" to "v$it" }
        assertThrows(IllegalArgumentException::class.java) {
            NativeRemoteOptions("CAdES", validPre, validPost, overEntries)
        }

        val exactBudget = mapOf("a" to "b".repeat(16_383))
        assertEquals(1, NativeRemoteOptions("CAdES", validPre, validPost, exactBudget).properties.size)
        val overBudget = mapOf("a" to "b".repeat(16_384))
        assertThrows(IllegalArgumentException::class.java) {
            NativeRemoteOptions("CAdES", validPre, validPost, overBudget)
        }

        val random = Random(13038)
        repeat(60) {
            val count = random.nextInt(0, 72)
            val props = LinkedHashMap<String, String>(count)
            var totalChars = 0
            for (i in 0 until count) {
                val key = "p$i"
                val valueLen = if (count <= 8) random.nextInt(0, 3_000) else random.nextInt(0, 64)
                val value = "x".repeat(valueLen)
                props[key] = value
                totalChars += key.length + value.length
            }
            val expectedValid = props.size <= 64 && totalChars <= 16_384
            if (expectedValid) {
                assertEquals(props.size, NativeRemoteOptions("CAdES", validPre, validPost, props).properties.size)
            } else {
                assertThrows(IllegalArgumentException::class.java) {
                    NativeRemoteOptions("CAdES", validPre, validPost, props)
                }
            }
        }
    }

    @Test
    fun triphaseAndWireFormatResolversAreCaseInsensitiveAndStrict() {
        val random = Random(13038)
        val triphaseLabels = listOf(
            "cadestri", "padestri", "xadestri",
            "cades triphase", "pades triphase", "xades triphase",
        )
        val wireMappings = listOf(
            "cades" to "CAdES",
            "cadestri" to "CAdES",
            "cades triphase" to "CAdES",
            "pades" to "pades",
            "padestri" to "pades",
            "pades triphase" to "pades",
            "PAdES Detached" to "pades",
            "Adobe PDF" to "pades",
            "xades" to "XAdES",
            "xadestri" to "XAdES",
            "xades triphase" to "XAdES",
            "XAdES Detached" to "XAdES",
            "XAdES Enveloping" to "XAdES",
            "XAdES Enveloped" to "XAdES",
            "XAdES Externally Detached" to "XAdES",
        )

        repeat(40) {
            for (label in triphaseLabels) {
                assertTrue(NativeRemoteOptions.isTriphaseFormat(randomCase(random, label)))
            }
            for ((label, expected) in wireMappings) {
                assertEquals(expected, NativeRemoteOptions.wireFormat(randomCase(random, label)))
            }
        }

        for (unknown in listOf("", " ", "AUTO", "cades ", "cms", "pkcs7", "pdf", "xades-tri")) {
            assertFalse(NativeRemoteOptions.isTriphaseFormat(unknown))
            assertNull(NativeRemoteOptions.wireFormat(unknown))
        }
        assertFalse(NativeRemoteOptions.isTriphaseFormat("cades"))
        assertFalse(NativeRemoteOptions.isTriphaseFormat("pades"))
        assertFalse(NativeRemoteOptions.isTriphaseFormat("xades"))
    }

    private fun sampleBatch(json: Boolean): NativeBatchDescriptor {
        val item = NativeBatchItem(
            id = "doc-1",
            format = "CAdES",
            operation = "sign",
            dataReference = "SGVsbG8=",
            extraProperties = emptyMap(),
        )
        return NativeBatchDescriptor(
            json = json,
            algorithm = SigningAlgorithm.SHA256_WITH_RSA,
            stopOnError = false,
            items = listOf(item),
        )
    }

    private fun randomCase(random: Random, input: String): String =
        buildString(input.length) {
            for (ch in input) {
                append(if (random.nextBoolean()) ch.uppercaseChar() else ch.lowercaseChar())
            }
        }
}
