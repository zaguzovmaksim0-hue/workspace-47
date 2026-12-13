package dev.junta.firmamobile.verification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfIncrementalUpdatePolicyTest {
    private fun hash(tag: Byte): ByteArray = ByteArray(32) { tag }

    private fun baseSnapshot(): PdfDocSnapshot = PdfDocSnapshot(
        pageCount = 1,
        catalogObjNum = 1L,
        catalogNonDssAcroHash = hash(1),
        acroFormNonFieldsHash = hash(2),
        acroFormFieldObjNums = listOf(5L, 7L),
        infoHash = hash(3),
        dssObjNums = setOf(8L),
        pageObjNums = setOf(3L),
        docTimestampObjNums = setOf(6L),
        docTimestampWidgetObjNums = setOf(7L),
        objectHashes = mapOf(
            1L to hash(10),
            2L to hash(20),
            3L to hash(30),
            4L to hash(40),
            5L to hash(50),
            6L to hash(60),
            7L to hash(70),
            8L to hash(80),
        ),
    )

    @Test
    fun orphanedPriorDssObjectDuringDssReplacementIsAllowed() {
        val base = baseSnapshot()
        val target = PdfDocSnapshot(
            pageCount = 1,
            catalogObjNum = 1L,
            catalogNonDssAcroHash = hash(1),
            acroFormNonFieldsHash = hash(2),
            acroFormFieldObjNums = listOf(5L, 7L, 10L),
            infoHash = hash(3),
            dssObjNums = setOf(11L),
            pageObjNums = setOf(3L),
            docTimestampObjNums = setOf(6L, 9L),
            docTimestampWidgetObjNums = setOf(7L, 10L),
            objectHashes = mapOf(
                1L to hash(11),
                2L to hash(20),
                3L to hash(30),
                4L to hash(40),
                5L to hash(50),
                6L to hash(60),
                7L to hash(70),
                9L to hash(90),
                10L to hash(100),
                11L to hash(110),
            ),
        )
        assertTrue(PdfIncrementalUpdatePolicy.isAllowedDssAndTimestampUpdate(base, target))
    }

    @Test
    fun missingNonDssObjectIsRejected() {
        val base = baseSnapshot()
        val target = PdfDocSnapshot(
            pageCount = 1,
            catalogObjNum = 1L,
            catalogNonDssAcroHash = hash(1),
            acroFormNonFieldsHash = hash(2),
            acroFormFieldObjNums = listOf(5L, 7L, 10L),
            infoHash = hash(3),
            dssObjNums = setOf(11L),
            pageObjNums = setOf(3L),
            docTimestampObjNums = setOf(6L, 9L),
            docTimestampWidgetObjNums = setOf(7L, 10L),
            objectHashes = mapOf(
                1L to hash(11),
                2L to hash(20),
                4L to hash(40),
                5L to hash(50),
                6L to hash(60),
                7L to hash(70),
                9L to hash(90),
                10L to hash(100),
                11L to hash(110),
            ),
        )
        assertFalse(PdfIncrementalUpdatePolicy.isAllowedDssAndTimestampUpdate(base, target))
    }

    @Test
    fun mutatedPriorDssObjectStillPresentOutsideTargetDssIsRejected() {
        val base = baseSnapshot()
        val target = PdfDocSnapshot(
            pageCount = 1,
            catalogObjNum = 1L,
            catalogNonDssAcroHash = hash(1),
            acroFormNonFieldsHash = hash(2),
            acroFormFieldObjNums = listOf(5L, 7L, 10L),
            infoHash = hash(3),
            dssObjNums = setOf(11L),
            pageObjNums = setOf(3L),
            docTimestampObjNums = setOf(6L, 9L),
            docTimestampWidgetObjNums = setOf(7L, 10L),
            objectHashes = mapOf(
                1L to hash(11),
                2L to hash(20),
                3L to hash(30),
                4L to hash(40),
                5L to hash(50),
                6L to hash(60),
                7L to hash(70),
                8L to hash(99),
                9L to hash(90),
                10L to hash(100),
                11L to hash(110),
            ),
        )
        assertFalse(PdfIncrementalUpdatePolicy.isAllowedDssAndTimestampUpdate(base, target))
    }

    @Test
    fun shadowAttackReferencingMutatedNonDssObjectFromTargetDssIsRejected() {
        val base = baseSnapshot()
        val target = PdfDocSnapshot(
            pageCount = 1,
            catalogObjNum = 1L,
            catalogNonDssAcroHash = hash(1),
            acroFormNonFieldsHash = hash(2),
            acroFormFieldObjNums = listOf(5L, 7L, 10L),
            infoHash = hash(3),
            dssObjNums = setOf(4L, 11L),
            pageObjNums = setOf(3L),
            docTimestampObjNums = setOf(6L, 9L),
            docTimestampWidgetObjNums = setOf(7L, 10L),
            objectHashes = mapOf(
                1L to hash(11),
                2L to hash(20),
                3L to hash(30),
                4L to hash(99),
                5L to hash(50),
                6L to hash(60),
                7L to hash(70),
                8L to hash(80),
                9L to hash(90),
                10L to hash(100),
                11L to hash(110),
            ),
        )
        assertFalse(PdfIncrementalUpdatePolicy.isAllowedDssAndTimestampUpdate(base, target))
    }
}
