package dev.junta.firmamobile.vidalaboral

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TgssCodesTest {
    @Test
    fun everyT19KeyButNoGapsOrFabricatedPairs() {
        val official = """
            100 109 130 139 150 189 200 209 230 239 250 289 300 309 330 339 350 389
            401 402 403 404 406 407 408 410 411 412 413 418 420 421 430 441 450 452
            500 501 502 503 506 507 508 510 511 513 518 520 521 530 540 541 550 552
        """.trimIndent().split(' ', '\n')
        val recognized = (100..999).map { it.toString() }.filter { TgssCodes.contract(it) != null }
        assertEquals(official, recognized)
        assertEquals(Schedule.FULL_TIME, TgssCodes.contract("100")?.schedule)
        assertEquals(Schedule.PART_TIME, TgssCodes.contract("289")?.schedule)
        assertEquals(Schedule.FIXED_DISCONTINUOUS, TgssCodes.contract("350")?.schedule)
        assertEquals("Formación en alternancia", TgssCodes.contract("521")?.description)
        assertEquals("Jubilación parcial", TgssCodes.contract("540")?.description)
        assertTrue(requireNotNull(TgssCodes.contract("109")).indefinite)
        assertFalse(requireNotNull(TgssCodes.contract("402")).indefinite)
        assertTrue(requireNotNull(TgssCodes.contract("401")).withdrawnInTable)
        assertTrue(requireNotNull(TgssCodes.contract("501")).withdrawnInTable)
    }

    @Test
    fun allContributionGroupsAreTwoDigitAsciiOnly() {
        val groups = (1..11).map { TgssCodes.contributionGroup(String.format(Locale.ROOT, "%02d", it)) }
        assertEquals(11, groups.filterNotNull().distinct().size)
        assertEquals("Auxiliares administrativos", TgssCodes.contributionGroup("07"))
        assertEquals("Peones", TgssCodes.contributionGroup("10"))
        for (invalid in listOf("", "00", "1", "12", "０１", "01 ", "0100", "١٠٠", "10\u0000", "1".repeat(8192))) {
            assertNull(TgssCodes.contract(invalid))
            assertNull(TgssCodes.contributionGroup(invalid))
        }
    }
}
