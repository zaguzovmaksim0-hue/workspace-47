package dev.junta.firmamobile.browser

import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPopupStackTest {
    private val stack = BrowserPopupStack()
    private val released = mutableListOf<Pair<UUID, Boolean>>()

    private fun token(id: Int) = UUID(0, id.toLong())

    private fun push(id: Int, owner: UUID? = stack.tokens.lastOrNull()): Boolean =
        stack.push(owner, token(id)) { restore -> released.add(token(id) to restore) }

    @Test
    fun depthLimitAndNonTopOwnersFailClosed() {
        assertTrue(push(1))
        assertFalse(push(1))
        assertFalse(push(2, null))
        assertTrue(push(2))
        assertTrue(push(3))
        assertFalse(push(4))
        assertFalse(push(3))
        assertEquals(listOf(token(1), token(2), token(3)), stack.tokens)
        assertTrue(released.isEmpty())
    }

    @Test
    fun closingMiddleRetiresDependentChildrenBeforeRestoringParent() {
        (1..3).forEach { assertTrue(push(it)) }
        assertTrue(stack.remove(token(2)))
        assertEquals(listOf(token(1)), stack.tokens)
        assertEquals(listOf(token(3) to false, token(2) to true), released)
        assertFalse(stack.remove(token(3)))
        assertFalse(stack.remove(token(2)))
        assertTrue(push(4))
        assertTrue(stack.remove(token(1)))
        assertEquals(listOf(token(3) to false, token(2) to true, token(4) to false, token(1) to true), released)
        assertTrue(stack.tokens.isEmpty())
    }

    @Test
    fun backUsesActiveHistoryThenClosesOnlyTopThenReturnsToRoot() {
        assertEquals(PopupBackAction.EXIT_ROOT, stack.backAction(null, false))
        (1..3).forEach { assertTrue(push(it)) }
        assertEquals(PopupBackAction.IGNORE, stack.backAction(null, true))
        assertEquals(PopupBackAction.IGNORE, stack.backAction(token(2), false))
        for (id in 3 downTo 1) {
            assertEquals(PopupBackAction.HISTORY, stack.backAction(token(id), true))
            assertEquals(PopupBackAction.CLOSE_WINDOW, stack.backAction(token(id), false))
            assertTrue(stack.remove(token(id)))
        }
        assertEquals(PopupBackAction.HISTORY, stack.backAction(null, true))
        assertEquals(PopupBackAction.EXIT_ROOT, stack.backAction(null, false))
        assertEquals((3 downTo 1).map { token(it) to true }, released)
    }

    @Test
    fun sessionResetIsReverseLifoAndIdempotent() {
        (1..3).forEach { assertTrue(push(it)) }
        stack.clear(restoreOwner = false)
        stack.clear()
        assertTrue(stack.tokens.isEmpty())
        assertEquals((3 downTo 1).map { token(it) to false }, released)
        assertTrue(push(4))
        stack.clear()
        assertEquals(token(4) to true, released.last())
    }

    @Test
    fun retiredTokensAreAbsentBeforeCallbacksAndCannotReenterAdmission() {
        assertTrue(stack.push(null, token(1)) {
            assertTrue(stack.tokens.isEmpty())
            assertFalse(stack.remove(token(1)))
            assertFalse(push(2))
        })
        stack.clear()
        assertTrue(push(3))
    }

    @Test
    fun failingReleaseStillRetiresEveryDependentResource() {
        assertTrue(push(1))
        assertTrue(stack.push(token(1), token(2)) { error("release failure") })
        assertTrue(push(3))
        assertEquals("release failure", runCatching { stack.clear() }.exceptionOrNull()?.message)
        assertEquals(listOf(token(3) to false, token(1) to true), released)
        assertTrue(stack.tokens.isEmpty())
        assertTrue(push(4))
    }

    @Test
    fun seededModelChecksOneThousandSequences() {
        val random = Random(0x5A14)
        repeat(1_000) {
            val actual = BrowserPopupStack()
            val expected = mutableListOf<UUID>()
            val accepted = mutableSetOf<UUID>()
            val destroyed = mutableListOf<Pair<UUID, Boolean>>()
            val expectedDestroyed = mutableListOf<Pair<UUID, Boolean>>()
            var nextId = 1
            fun retire(index: Int, restore: Boolean) {
                val removed = expected.subList(index, expected.size).toList().asReversed()
                expected.subList(index, expected.size).clear()
                removed.forEachIndexed { position, id ->
                    expectedDestroyed.add(id to (restore && position == removed.lastIndex))
                }
            }
            repeat(80) {
                val owner = when (random.nextInt(4)) {
                    0 -> null
                    1 -> token(nextId + 1)
                    else -> expected.lastOrNull()
                }
                val restore = random.nextBoolean()
                when (random.nextInt(6)) {
                    0, 1, 2 -> {
                        val id = token(nextId++)
                        val allowed = owner == expected.lastOrNull() && expected.size < MAX_POPUP_DEPTH
                        assertEquals(allowed, actual.push(owner, id) { destroyed.add(id to it) })
                        if (allowed) {
                            expected.add(id)
                            accepted.add(id)
                        }
                    }
                    3 -> {
                        val id = expected.randomOrNull(random)?.takeIf { random.nextBoolean() } ?: token(nextId)
                        val index = expected.indexOf(id)
                        assertEquals(index >= 0, actual.remove(id, restore))
                        if (index >= 0) retire(index, restore)
                    }
                    4 -> {
                        actual.clear(restore)
                        retire(0, restore)
                    }
                    else -> {
                        val history = random.nextBoolean()
                        val action = when {
                            owner != expected.lastOrNull() -> PopupBackAction.IGNORE
                            history -> PopupBackAction.HISTORY
                            owner == null -> PopupBackAction.EXIT_ROOT
                            else -> PopupBackAction.CLOSE_WINDOW
                        }
                        assertEquals(action, actual.backAction(owner, history))
                        if (action == PopupBackAction.CLOSE_WINDOW && owner != null) {
                            assertTrue(actual.remove(owner))
                            retire(expected.lastIndex, true)
                        }
                    }
                }
                assertEquals(expected, actual.tokens)
                assertEquals(expectedDestroyed, destroyed)
                assertEquals(destroyed.size, destroyed.map { it.first }.toSet().size)
            }
            actual.clear()
            retire(0, true)
            assertEquals(expectedDestroyed, destroyed)
            assertEquals(accepted, destroyed.map { it.first }.toSet())
            assertTrue(actual.tokens.isEmpty())
        }
    }

    @Test
    fun delayedClearCannotReleaseNewerPreservationAtAnyDepth() {
        for (depth in 1..MAX_POPUP_DEPTH) {
            val chain = BrowserPopupStack()
            val lease = PopupClearGeneration()
            for (id in 1..depth) {
                assertTrue(chain.push(chain.tokens.lastOrNull(), token(id)) { restore ->
                    if (restore) lease.begin()
                })
            }
            val previous = lease.begin()
            assertTrue(chain.remove(token(depth)))
            val survivor = if (depth == 1) null else token(depth - 1)
            assertTrue(chain.isTop(survivor))
            assertTrue(lease.preserving)
            assertFalse(lease.complete(previous))
            assertTrue(lease.preserving)
            assertTrue(lease.completeCurrent())
            assertFalse(lease.preserving)
            assertFalse(lease.completeCurrent())
        }
    }

    @Test
    fun seededClearCompletionsOnlyReleaseCurrentGeneration() {
        val random = Random(0x656)
        repeat(300) {
            val lease = PopupClearGeneration()
            val generations = List(random.nextInt(2, 20)) { lease.begin() }
            generations.dropLast(1).shuffled(random).forEach {
                assertFalse(lease.complete(it))
                assertTrue(lease.preserving)
            }
            assertTrue(lease.complete(generations.last()))
            assertFalse(lease.preserving)
        }
    }

    @Test
    fun everyCleanupStageRunsEvenWithMultipleFailures() {
        val random = Random(0xC1EA)
        repeat(300) {
            val completed = mutableListOf<Int>()
            val failures = (0..7).filter { random.nextBoolean() }.toSet()
            val stages = (0..7).map { stage ->
                {
                    completed.add(stage)
                    check(stage !in failures) { "stage $stage" }
                }
            }.toTypedArray()
            val failure = runCatching { runPopupCleanup(*stages) }.exceptionOrNull()
            assertEquals((0..7).toList(), completed)
            assertEquals(failures.minOrNull()?.let { "stage $it" }, failure?.message)
        }
    }

    @Test
    fun independentlyReviewedOriginsAtEveryDepthExcludeSharedAndUnknownOrigins() {
        val first = "https://first.example"
        val second = "https://second.example"
        val shared = "https://shared.example"
        val bindings = uniquePopupAdapterOrigins(mapOf(
            "A" to setOf(first, shared),
            "B" to setOf(second, shared),
        ))
        for (depth in 1..MAX_POPUP_DEPTH) {
            val chain = BrowserPopupStack()
            repeat(depth) { index ->
                assertTrue(chain.push(chain.tokens.lastOrNull(), token(index + 1)) {})
            }
            assertTrue(chain.isTop(token(depth)))
            assertEquals(setOf(first), bindings["A"])
            assertEquals(setOf(second), bindings["B"])
            assertFalse(bindings.values.any { shared in it || "https://unknown.example" in it })
            assertTrue(chain.remove(token(depth)))
            assertFalse(chain.isTop(token(depth)))
        }
    }
}
