package dev.junta.firmamobile.formcatalog

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostalPrefixTest {
    @Test
    fun provinceAndCommunityHaveDifferentCodesAndPreserveZeros() {
        val cadiz = requireNotNull(postalPrefixFor("11401"))
        assertEquals("11", cadiz.provinceCode)
        assertEquals("Cádiz", cadiz.province)
        assertEquals("01", cadiz.autonomyCode)
        assertEquals("Andalucía", cadiz.autonomy)
        assertFalse(cadiz.autonomousCity)
        assertEquals("Araba/Álava", postalPrefixFor("01000")?.province)
        assertEquals("Comunidad de Madrid", postalPrefixFor("28080")?.autonomy)
        assertEquals("Santa Cruz de Tenerife", postalPrefixFor("38001")?.province)
        assertEquals("Las Palmas", postalPrefixFor("35001")?.province)
        assertEquals("Canarias", postalPrefixFor("35001")?.autonomy)
    }

    @Test
    fun autonomousCitiesDoNotFallBackToCadizOrMalaga() {
        val ceuta = requireNotNull(postalPrefixFor("51001"))
        val melilla = requireNotNull(postalPrefixFor("52999"))
        assertEquals("18", ceuta.autonomyCode)
        assertEquals("Ceuta", ceuta.province)
        assertEquals("19", melilla.autonomyCode)
        assertEquals("Melilla", melilla.province)
        assertTrue(ceuta.autonomousCity && melilla.autonomousCity)
    }

    @Test
    fun noTrimmingTruncationOrCountryFallback() {
        for (invalid in listOf("", "0100", "010000", "00000", "00999", "53000", "99999", "AB001",
            " 28001", "28001 ", "28 001", "28.01", "٠١٠٠٠", "３５００１", "2800\n", "2800\u0000")) {
            assertNull(invalid, postalPrefixFor(invalid))
        }
    }

    @Test
    fun everySuffixHasTheSameGeographyNotAnAddressValidation() {
        val byCommunity = listOf(
            "04 11 14 18 21 23 29 41", "22 44 50", "33", "07", "35 38", "39",
            "05 09 24 34 37 40 42 47 49", "02 13 16 19 45", "08 17 25 43", "03 12 46",
            "06 10", "15 27 32 36", "28", "30", "31", "01 20 48", "26", "51", "52",
        )
        val prefixes = byCommunity.flatMapIndexed { index, group ->
            val autonomy = (index + 1).toString().padStart(2, '0')
            group.split(" ").map { it to autonomy }
        }.toMap()
        assertEquals(52, prefixes.size)
        for ((province, autonomy) in prefixes) {
            val entry = requireNotNull(postalPrefixFor(province + "000"))
            assertEquals(autonomy, entry.autonomyCode)
            assertEquals(province, entry.provinceCode)
            for (suffix in 0..999) {
                assertEquals(entry, postalPrefixFor(province + suffix.toString().padStart(3, '0')))
            }
        }
    }

    @Test
    fun oneForeignCharacterAlwaysInvalidatesEvenARecognizedPrefix() {
        val random = Random(0x23a)
        val nonDigits = "\t\n\u0000xí/+١．\u200b"
        repeat(4096) {
            val number = random.nextInt(1000, 53000).toString().padStart(5, '0').toCharArray()
            number[random.nextInt(number.size)] = nonDigits.random(random)
            assertNull(postalPrefixFor(number.concatToString()))
        }
    }
}
