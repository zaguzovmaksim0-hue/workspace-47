package dev.junta.firmamobile.catastroref

import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CadastralInvariantTest {
    @Test
    fun checksummedNonsenseOrSpecialLayoutsNeverBecomeAnUrbanDefault() {
        val bodies = listOf(
            "0".repeat(18),
            "Z".repeat(18),
            "2P13087P03CABE0001", // BICE identifier plus a speculative unit is not an ordinary parcel.
            "123456700AB01A0001", // Diseminado map without the required leading 00 on the parcel.
            "0012345BA000000001", // Missing sheet letter.
            "13077A0180Q0390000", // Letter inside the rural plot.
            "13077A01800039000A", // Non-numeric unit.
        )
        for (body in bodies) {
            check(body.length == 18)
            assertEquals(ReferenceIssue.UNSUPPORTED_LAYOUT, CadastralReference.parse(withControls(body)))
        }
    }

    @Test
    fun exactlyOneControlPairPassesOverTheEntireInputAlphabet() {
        val alphabet = "0123456789ABCDEFGHIJKLMNÑOPQRSTUVWXYZ"
        val body = "9872023VH5797S0001"
        for (first in alphabet) {
            for (second in alphabet) {
                val result = CadastralReference.parse(body + first + second)
                if (first == 'W' && second == 'X') {
                    assertTrue(result is CadastralReference)
                } else {
                    assertEquals(ReferenceIssue.CHECKSUM_MISMATCH, result)
                }
            }
        }
    }

    @Test
    fun eachPayloadPositionContributesToTheRightControlOrBoth() {
        for (code in listOf("9872023VH5797S0001WX", "13077A018000390000MS", "002500400PH18B0001JS")) {
            val body = code.take(18)
            assertEquals(code, withControls(body))
            for (i in body.indices) {
                val replacement = if (body[i] == '9') '0' else body[i] + 1
                val changed = body.replaceRange(i, i + 1, replacement.toString())
                val recomputed = withControls(changed)
                assertEquals(i < 7 || i >= 14, code[18] != recomputed[18])
                assertEquals(i >= 7, code[19] != recomputed[19])
                assertEquals(ReferenceIssue.CHECKSUM_MISMATCH, CadastralReference.parse(changed + code.takeLast(2)))
            }
        }
    }

    @Test
    fun seededLayoutsAgainstIndependentOracleRetainEveryFieldAndCompareOnlyParcelPrefixes() {
        val random = Random(0xCA7A570)
        val expectedLetters = "MQWERTYUIOPASDFGHJKLBZX".toSet()
        val seen = listOf(mutableSetOf<Char>(), mutableSetOf<Char>())
        repeat(1_200) { iteration ->
            val prefix = random.prefix(iteration % 3)
            val unit = random.digits(4)
            val canonical = withControls(prefix + unit)
            val parsed = CadastralReference.parse(canonical.lowercase(Locale.ROOT)) as CadastralReference
            assertEquals(canonical, parsed.canonical)
            assertEquals(prefix, parsed.parcelKey)
            assertEquals(unit, parsed.unit)
            assertEquals(prefix, assembled(parsed.layout))
            assertEquals(iteration % 3 == 1, (parsed.layout as? ParcelLayout.Urban)?.isDiseminado == true)
            assertEquals(iteration % 3 == 2, parsed.layout is ParcelLayout.Rural)
            parsed.controlLetters.forEachIndexed { i, letter -> seen[i].add(letter) }

            val nextUnit = unit.dropLast(1) + if (unit.last() == '9') '0' else unit.last() + 1
            val sibling = CadastralReference.parse(withControls(prefix + nextUnit)) as CadastralReference
            assertTrue(parsed.sameParcelAs(sibling))
            assertNotEquals(parsed.controlLetters.first(), sibling.controlLetters.first())
            assertNotEquals(parsed.controlLetters.last(), sibling.controlLetters.last())
            val different = prefix.dropLast(1) + when (prefix.last()) {
                '9' -> '0'
                'S' -> 'N'
                else -> prefix.last() + 1
            }
            val other = CadastralReference.parse(withControls(different + unit)) as CadastralReference
            assertFalse(parsed.sameParcelAs(other))
        }
        for (position in seen) assertEquals(expectedLetters, position)
    }

    private fun assembled(layout: ParcelLayout): String = when (layout) {
        is ParcelLayout.Urban -> layout.block + layout.plot + layout.mapSheet
        is ParcelLayout.Rural -> layout.delegation + layout.municipality + layout.sector + layout.polygon + layout.plot
    }

    private fun Random.digits(count: Int) = buildString { repeat(count) { append(nextInt(10)) } }

    private fun Random.prefix(layout: Int): String {
        val alphabet = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ"
        return when (layout) {
            0 -> digits(7) + alphabet.random(this) + alphabet.random(this) + digits(4) + 'S'
            1 -> "00" + digits(5) + "00" + alphabet.random(this) + alphabet.random(this) + digits(2) + 'S'
            else -> digits(5) + alphabet.random(this) + digits(8)
        }
    }

    // Separate oracle: use alphabet arithmetic and unrolled columns, not the parser's indexing or weight loops.
    private fun withControls(body: String): String {
        val v = body.map { ch ->
            when (ch) {
                in '0'..'9' -> ch.digitToInt()
                in 'A'..'N' -> ch - 'A' + 1
                'Ñ' -> 15
                in 'O'..'Z' -> ch - 'O' + 16
                else -> error("Not a synthetic code character")
            }
        }
        val shared = v[17] + 7 * v[16] + 3 * v[15] + 21 * v[14]
        val first = shared + 9 * v[6] + 17 * v[5] + 4 * v[4] + 5 * v[3] + 12 * v[2] + 15 * v[1] + 13 * v[0]
        val second = shared + 9 * v[13] + 17 * v[12] + 4 * v[11] + 5 * v[10] + 12 * v[9] + 15 * v[8] + 13 * v[7]
        val table = "MQWERTYUIOPASDFGHJKLBZX"
        return body + table[first % 23] + table[second % 23]
    }
}
