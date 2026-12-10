package dev.junta.firmamobile.afirma.servlet

import java.nio.charset.CharacterCodingException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeProtocolJsonTest {
    @Test
    fun rejectsDuplicateKeysIncludingUnicodeEscapedDuplicates() {
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse("""{"a":1,"a":2}""".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse("""{"nested":{"x":true,"x":false}}""".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse("""{"a":1,"\u0061":2}""".toByteArray())
        }
    }

    @Test
    fun enforcesDepthContainerSizeStringAndByteLimits() {
        var nestedAtLimit: Map<String, Any?> = emptyMap()
        repeat(MAX_DEPTH) { nestedAtLimit = mapOf("k" to nestedAtLimit) }
        val encodedLimit = NativeProtocolJson.encode(nestedAtLimit)
        assertEquals(nestedAtLimit, NativeProtocolJson.parse(encodedLimit))

        val tooDeep = mapOf("k" to nestedAtLimit)
        assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.encode(tooDeep) }
        val tooDeepBytes = "{\"k\":".repeat(MAX_DEPTH + 1) + "{}" + "}".repeat(MAX_DEPTH + 1)
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse(tooDeepBytes.toByteArray())
        }

        val maxEntries = (0 until MAX_CONTAINER_SIZE).associate { "k$it" to it.toLong() }
        assertEquals(maxEntries, NativeProtocolJson.parse(NativeProtocolJson.encode(maxEntries)))
        val overEntries = maxEntries + ("overflow" to 0L)
        assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.encode(overEntries) }

        val maxList = mapOf("items" to List(MAX_CONTAINER_SIZE) { it.toLong() })
        assertEquals(maxList, NativeProtocolJson.parse(NativeProtocolJson.encode(maxList)))
        val overList = mapOf("items" to List(MAX_CONTAINER_SIZE + 1) { it.toLong() })
        assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.encode(overList) }

        val exactString = mapOf("s" to "a".repeat(SMALL_STRING_LIMIT))
        val exactEncoded = NativeProtocolJson.encode(exactString, maxStringChars = SMALL_STRING_LIMIT)
        assertEquals(exactString, NativeProtocolJson.parse(exactEncoded, maxStringChars = SMALL_STRING_LIMIT))
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.encode(
                mapOf("s" to "a".repeat(SMALL_STRING_LIMIT + 1)),
                maxStringChars = SMALL_STRING_LIMIT,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse(exactEncoded, maxBytes = exactEncoded.size - 1)
        }
        assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.parse(byteArrayOf('{'.code.toByte())) }
    }

    @Test
    fun parsesAndEscapesControlCharactersAndUnicodeSequences() {
        val raw = """{"v":"\"\\\/\b\f\n\r\t\u0000\u001f\u00f1\u20ac"}""".toByteArray()
        val parsed = NativeProtocolJson.parse(raw)
        assertEquals("\"\\/\b\u000c\n\r\t\u0000\u001f\u00f1\u20ac", parsed["v"])

        val reEncoded = NativeProtocolJson.encode(parsed)
        assertEquals(parsed, NativeProtocolJson.parse(reEncoded))

        for (code in 0 until FIRST_PRINTABLE_CHAR) {
            val bad = "{\"v\":\"${code.toChar()}\"}".toByteArray()
            assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.parse(bad) }
        }
        assertThrows(IllegalStateException::class.java) {
            NativeProtocolJson.parse("""{"v":"\a"}""".toByteArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse("""{"v":"\u12"}""".toByteArray())
        }
        assertThrows(IllegalStateException::class.java) {
            NativeProtocolJson.parse("""{"v":"unterminated}""".toByteArray())
        }
    }

    @Test
    fun enforcesStrictIntegerSyntaxUtf8ValidityAndRootType() {
        val edgeNumbers = """{"z":0,"nz":-0,"max":${Long.MAX_VALUE},"min":${Long.MIN_VALUE}}"""
        val parsed = NativeProtocolJson.parse(edgeNumbers.toByteArray())
        assertEquals(0L, parsed["z"])
        assertEquals(0L, parsed["nz"])
        assertEquals(Long.MAX_VALUE, parsed["max"])
        assertEquals(Long.MIN_VALUE, parsed["min"])

        val badNumbers = listOf(
            """{"n":01}""",
            """{"n":-01}""",
            """{"n":1.5}""",
            """{"n":+1}""",
            """{"n":-}""",
            """{"n":999999999999999999999999}""",
        )
        for (sample in badNumbers) {
            assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.parse(sample.toByteArray()) }
        }

        val badUtf8 = byteArrayOf(
            '{'.code.toByte(),
            '"'.code.toByte(),
            0xff.toByte(),
            '"'.code.toByte(),
            ':'.code.toByte(),
            '1'.code.toByte(),
            '}'.code.toByte(),
        )
        assertThrows(CharacterCodingException::class.java) { NativeProtocolJson.parse(badUtf8) }

        assertThrows(IllegalStateException::class.java) { NativeProtocolJson.parse("[1,2]".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) {
            NativeProtocolJson.parse("""{"a":1} trailing""".toByteArray())
        }
        assertThrows(IllegalStateException::class.java) { NativeProtocolJson.encode(mapOf("d" to 1.5)) }
        assertThrows(IllegalArgumentException::class.java) { NativeProtocolJson.encode(mapOf(1 to "non-string-key")) }
    }

    @Test
    fun batchDescriptorAndBatchResultHelpersRoundTrip() {
        val descriptor = linkedMapOf<String, Any?>(
            "stoponerror" to true,
            "algorithm" to "SHA256withRSA",
            "singlesigns" to listOf(mapOf("id" to "doc-1", "format" to "PAdES")),
        )
        val encodedDescriptor = NativeProtocolJson.encodeBatchDescriptor(descriptor)
        assertEquals(descriptor, NativeProtocolJson.parseBatchDescriptor(encodedDescriptor))

        val result = linkedMapOf<String, Any?>(
            "signs" to listOf(mapOf("id" to "doc-1", "result" to "DONE_AND_SAVED")),
        )
        val encodedResult = NativeProtocolJson.encodeBatchResult(result)
        assertEquals(result, NativeProtocolJson.parseBatchResult(encodedResult))
    }

    @Test
    fun propertyEncodeParseRoundTripPreservesStructuredMaps() {
        val random = Random(SEED)
        repeat(PROPERTY_ITERATIONS) {
            val original = randomJsonObject(random, maxDepth = RANDOM_MAX_DEPTH)
            val encoded = NativeProtocolJson.encode(original)
            val decoded = NativeProtocolJson.parse(encoded)
            assertEquals(original, decoded)
        }
    }

    @Test
    fun propertyTruncatedOrTrailingJsonIsRejected() {
        val random = Random(SEED)
        repeat(PROPERTY_ITERATIONS) {
            val encoded = NativeProtocolJson.encode(randomJsonObject(random, maxDepth = 2))
            val cut = random.nextInt(1, encoded.size)
            val thrown = assertThrows(Exception::class.java) {
                NativeProtocolJson.parse(encoded.copyOf(encoded.size - cut))
            }
            assertTrue(
                "Unexpected exception: ${thrown::class.java.name}",
                thrown is IllegalArgumentException ||
                    thrown is IllegalStateException ||
                    thrown is CharacterCodingException,
            )
            assertThrows(IllegalArgumentException::class.java) {
                NativeProtocolJson.parse(encoded + " x".toByteArray())
            }
        }
    }

    private fun randomJsonObject(random: Random, maxDepth: Int): Map<String, Any?> {
        val size = random.nextInt(0, MAX_RANDOM_FIELDS + 1)
        val map = linkedMapOf<String, Any?>()
        repeat(size) { index ->
            map["f${index}_${random.nextInt(KEY_RANGE)}"] = randomJsonValue(random, maxDepth)
        }
        return map
    }

    private fun randomJsonValue(random: Random, maxDepth: Int): Any? {
        val kind = if (maxDepth <= 0) random.nextInt(SCALAR_KINDS) else random.nextInt(ALL_KINDS)
        return when (kind) {
            0 -> null
            1 -> random.nextBoolean()
            2 -> random.nextLong(-NUMBER_BOUND, NUMBER_BOUND)
            3 -> buildString {
                repeat(random.nextInt(0, MAX_STRING_LEN + 1)) {
                    append(SAMPLE_ALPHABET[random.nextInt(SAMPLE_ALPHABET.length)])
                }
            }
            4 -> List(random.nextInt(0, MAX_RANDOM_ITEMS + 1)) { randomJsonValue(random, maxDepth - 1) }
            else -> randomJsonObject(random, maxDepth - 1)
        }
    }

    private companion object {
        const val SEED = 13035
        const val PROPERTY_ITERATIONS = 140
        const val MAX_DEPTH = 16
        const val MAX_CONTAINER_SIZE = 128
        const val SMALL_STRING_LIMIT = 12
        const val FIRST_PRINTABLE_CHAR = 32
        const val RANDOM_MAX_DEPTH = 3
        const val MAX_RANDOM_FIELDS = 5
        const val MAX_RANDOM_ITEMS = 4
        const val KEY_RANGE = 1000
        const val SCALAR_KINDS = 4
        const val ALL_KINDS = 6
        const val NUMBER_BOUND = 1_000_000L
        const val MAX_STRING_LEN = 24
        const val SAMPLE_ALPHABET = "abcXYZ019\"\\\n\r\t\u0001\u001f\u00f1\u20ac /"
    }
}
