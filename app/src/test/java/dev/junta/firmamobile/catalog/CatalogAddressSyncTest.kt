package dev.junta.firmamobile.catalog

import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogAddressSyncTest {
    private fun initial(text: String = "") = CatalogAddressSync.initial(CatalogSearchUpdate(text, 0, true))

    @Test fun delayedRepeatedAndCoalescedEchoesCannotReplaceDraft() {
        var state = initial()
        val updates = mutableListOf<CatalogSearchUpdate>()
        repeat(64) { index ->
            val next = state.edit(if (index % 2 == 0) "same" else "other", index + 1L)
            updates += requireNotNull(next.search)
            state = next.state
        }
        val url = "https://portal.example/path?token=" + "a".repeat(300)
        val address = state.edit(url, 65)
        assertEquals("", address.search!!.text)
        state = address.state
        for (echo in (updates + address.search).reversed()) {
            assertSame(state, state.receive(echo))
        }
        assertEquals(url, state.input.text)
        val reset = state.receive(CatalogSearchUpdate("https://portal", 66, true))
        assertEquals("https://portal", reset.input.text)
        assertEquals("", reset.receive(CatalogSearchUpdate("", 67, true)).input.text)
    }

    @Test fun addressOnlyEditsAdvanceWatermarkWithoutPublishingPrivateUrl() {
        val first = initial("search").edit("https://portal.example/one", 1)
        assertEquals("", first.search!!.text)
        val second = first.state.edit("https://portal.example/two?token=private", 2)
        assertNull(second.search)
        assertEquals(2L, second.state.revision)
        assertSame(second.state, second.state.receive(first.search))
        val third = second.state.paste("https://portal.example/three", 3)
        assertNull(third.search)
        assertEquals(3L, third.state.revision)
        // Even a reset generated before the address-only paste cannot replace it.
        assertSame(third.state, third.state.receive(CatalogSearchUpdate("", 2, true)))
        val reset = third.state.receive(CatalogSearchUpdate("", 4, true))
        assertEquals("", reset.input.text)
        val later = reset.edit("https://portal.example/four", 5).state
        assertEquals("", later.receive(CatalogSearchUpdate("", 6, true)).input.text)
    }

    @Test fun resetCanRepeatValueAndRearmOneShotSubmission() {
        val url = "https://portal.example/path"
        val first = initial().edit(url, 1).state.submit(2)
        assertEquals(URI(url), first.destination)
        assertNull(first.state.submit(3).destination)
        val reset = first.state.receive(CatalogSearchUpdate(url, 4, true))
        assertFalse(reset.input.opening)
        assertEquals(URI(url), reset.submit(5).destination)
        assertEquals("", first.state.receive(CatalogSearchUpdate("", 6, true)).input.text)
    }

    @Test fun limitsAndFailedSubmissionPermitCorrectionWithoutTruncation() {
        val prefix = "https://portal.example/"
        val exact = prefix + "x".repeat(8192 - prefix.length)
        val search = initial().edit("a".repeat(161), 1)
        assertEquals(160, search.search!!.text.length)
        assertEquals(161, search.state.input.text.length)
        val typed = search.state.edit(exact, 2)
        assertEquals("", typed.search!!.text)
        assertEquals(exact, typed.state.input.text)
        val oversized = typed.state.edit(exact + "x", 3)
        assertEquals(exact, oversized.state.input.text)
        assertEquals(CatalogAddressInput.Error.TOO_LONG, oversized.state.input.error)
        assertNull(oversized.state.submit(4).destination)
        val fixed = oversized.state.edit(exact, 5).state.submit(6)
        assertEquals(URI(exact), fixed.destination)
        assertNull(fixed.state.submit(7).destination)
        val truncated = initial(exact.take(160))
        assertTrue(truncated.suppressAddressOpening)
        assertNull(truncated.submit(1).destination)
        assertEquals(URI(exact.take(160)), truncated.edit(exact.take(160), 2).state.submit(3).destination)
    }

    @Test fun filterResetPreservesManualDraftButExternalBlankWins() {
        val raw = "https://portal.example/a?token=secret"
        val local = initial("search").edit(raw, 1).state
        val reset = local.resetSearch(2)
        assertEquals(raw, reset.state.input.text)
        assertEquals("", reset.search!!.text)
        assertSame(reset.state, reset.state.receive(reset.search))
        assertEquals("", reset.state.receive(CatalogSearchUpdate("", 3, true)).input.text)
    }

    @Test fun recreatedCompositionHydratesNewerSearchAndRejectsOldLocalRevisions() {
        val state = initial("old").receive(CatalogSearchUpdate("latest", 20, false))
        assertEquals("latest", state.input.text)
        assertSame(state, state.edit("stale", 19).state)
        assertSame(state, state.paste("portal.example", 20).state)
        assertSame(state, state.clear(20).state)
        assertSame(state, state.resetSearch(19).state)
        assertSame(state, state.submit(20).state)
        assertSame(state, state.receive(CatalogSearchUpdate("", 19, true)))
        assertEquals("", state.receive(CatalogSearchUpdate("", 21, true)).input.text)
    }

    @Test fun seededThousandCasesCoverOrderingBoundariesResetsAndOneShotSubmit() {
        val random = Random(20261207)
        val lengths = listOf(0, 159, 160, 161, 8191, 8192, 8193)
        val prefix = "https://portal.example/"
        repeat(1000) { case ->
            var revision = 0L
            var state = initial()
            val echoes = mutableListOf<CatalogSearchUpdate>()
            // More than the old queue limit, with repeated values and arbitrary delivery order.
            repeat(41 + random.nextInt(24)) {
                val text = listOf("", "m", "ma", "madrid")[random.nextInt(4)]
                val edit = state.edit(text, ++revision)
                state = edit.state
                echoes += requireNotNull(edit.search)
                assertEquals(text, state.input.text)
            }
            val length = lengths[case % lengths.size]
            val raw = if (length >= prefix.length && case % 2 == 0) {
                prefix + "a".repeat(length - prefix.length)
            } else "x".repeat(length)
            val previous = state.input.text
            val change = if (case % 3 == 0 && raw.isNotEmpty()) state.paste(raw, ++revision)
                else state.edit(raw, ++revision)
            state = change.state
            change.search?.let { echoes += it }
            val expected = if (length > 8192) previous else raw
            assertEquals("case $case", expected, state.input.text)
            assertEquals(revision, state.revision)
            if (change.search != null) {
                assertTrue(change.search.text.length <= 160)
                assertFalse(change.search.text.startsWith(prefix))
            }
            // Coalescing drops some events; duplicates and reversed events can still arrive.
            val delivery = echoes.shuffled(random).take(random.nextInt(echoes.size + 1))
            for (echo in delivery + echoes.first() + echoes.last()) {
                assertSame(state, state.receive(echo))
            }
            val resetText = if (case % 2 == 0) expected.take(random.nextInt(expected.length + 1)).take(160) else ""
            val reset = CatalogSearchUpdate(resetText, ++revision, true)
            state = state.receive(reset)
            assertEquals(resetText, state.input.text)
            assertSame(state, state.receive(echoes.last()))
            assertSame(state, state.receive(reset))
            val invalid = state.edit("http://portal.example", ++revision).state.submit(++revision)
            assertNull(invalid.destination)
            val valid = invalid.state.edit("https://portal.example/$case", ++revision).state
            val submitted = valid.submit(++revision)
            assertEquals(URI("https://portal.example/$case"), submitted.destination)
            assertNull(submitted.state.submit(++revision).destination)
            assertSame(submitted.state, submitted.state.receive(echoes.first()))
            assertEquals("", submitted.state.receive(CatalogSearchUpdate("", ++revision, true)).input.text)
        }
    }
}
