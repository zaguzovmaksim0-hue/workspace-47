package dev.junta.firmamobile.firstsign

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeTransitionsTest {
    private val progress = listOf(Answer.CHECK_ROLE, Answer.KEEP_PRIVATE, Route.MATCH, Action.SignSample)
    private val actions = buildList {
        addAll(Answer.entries)
        addAll(Route.entries)
        add(Action.SignSample)
        add(Action.Back)
        add(Action.Restart)
        for (item in Check.entries) {
            add(Action.Mark(item, true))
            add(Action.Mark(item, false))
        }
    }

    @Test
    fun everyActionAtEveryStepCanAdvanceOnlyOnePageAndOnlyByExplicitChoice() {
        for (step in Step.entries) {
            for (action in actions) {
                val session = FirstSign()
                progress.take(step.ordinal).forEach { session.submit(session.page, it) }
                val before = session.page
                assertEquals(step, before.step)
                val index = step.ordinal
                val expected = when (action) {
                    Action.Restart -> 0
                    Action.Back -> maxOf(0, index - 1)
                    progress.getOrNull(index) -> index + 1
                    else -> index
                }
                val after = session.submit(before, action)
                assertEquals("$step + $action", Step.entries[expected], after.step)
                assertPageInvariants(after)
                if (before !== after) {
                    assertSame(after, session.submit(before, Action.Restart))
                }
            }
        }
    }

    @Test
    fun seededAttemptsCannotCarryAnswersOrSignaturesIntoAReplacementReview() {
        val random = Random(0x7740)
        repeat(40) {
            val session = FirstSign()
            var expected = 0
            val marks = mutableSetOf<Check>()
            repeat(36) {
                val before = session.page
                val action = when (random.nextInt(4)) {
                    0, 1 -> progress.getOrNull(expected) ?: Action.Mark(Check.entries.random(random), true)
                    else -> actions.random(random)
                }
                when (action) {
                    Action.Back -> expected = maxOf(0, expected - 1)
                    Action.Restart -> expected = 0
                    progress.getOrNull(expected) -> expected++
                    is Action.Mark -> if (expected == progress.size) {
                        if (action.checked) marks.add(action.item) else marks.remove(action.item)
                    }
                    else -> Unit
                }
                if (expected < progress.size) marks.clear()
                val after = session.submit(before, action)
                assertEquals(expected, after.step.ordinal)
                assertEquals(marks, Check.entries.filter(after::isChecked).toSet())
                assertEquals(marks.size == Check.entries.size, after.practiceComplete)
                assertPageInvariants(after)
            }
        }
    }

    @Test
    fun eachCheckIsNecessaryRegardlessOfSelectionOrder() {
        val session = FirstSign()
        progress.forEach { session.submit(session.page, it) }
        val random = Random(401)
        for (mask in 0 until (1 shl Check.entries.size)) {
            for (item in Check.entries.shuffled(random)) {
                session.submit(session.page, Action.Mark(item, mask and (1 shl item.ordinal) != 0))
            }
            assertEquals(mask == (1 shl Check.entries.size) - 1, session.page.practiceComplete)
            assertPageInvariants(session.page)
        }
        assertTrue(session.page.practiceComplete)
        val reset = session.submit(session.page, Action.Restart)
        assertFalse(reset.practiceComplete)
        assertFalse(Check.entries.any(reset::isChecked))
    }

    private fun assertPageInvariants(page: PracticePage) {
        assertEquals(page.step == Step.CHECKLIST, page.proof != null)
        assertEquals(page.step == Step.SAMPLE, page.confirmation == Cue.SIGN_SAMPLE)
        assertEquals(page.step == Step.DESTINATION, page.routes == Route.entries)
        assertEquals(page.step >= Step.DESTINATION, page.document != null)
        assertEquals(page.practiceComplete, page.prompt == Cue.COMPLETE)
        assertTrue(page.answers.all { it.step == page.step })
        assertTrue(page.routes.all { it.host.endsWith(".invalid") })
        if (page.proof == null) assertFalse(Check.entries.any(page::isChecked))
    }
}
