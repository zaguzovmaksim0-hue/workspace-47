package dev.junta.firmamobile.scaleaudit

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScalePixelOracleTest {
    private val frame = ScaleFrame(PxBounds(3f, 5f, 43f, 41f), density = 0.5f, fontScale = 2f)

    @Test fun seededOccupancyOracleChecksCropsTargetsAndPairsWithoutRectangleArithmetic() {
        val random = Random(0x37_0320)
        repeat(600) { index ->
            val a = random.peer("a")
            val b = random.peer("b")
            val first = raster(a)
            val second = raster(b)
            val predicted = first.issues + second.issues + collisions(first, second)
            val report = ScaleAudit.inspect(frame, listOf(b, a), setOf("a", "b"))
            assertEquals("sample $index: $a $b", predicted, report.violations)
            val affected = predicted.flatMap {
                if (it is Overlap) listOf(it.tag, it.other) else listOf(it.tag)
            }.toSet()
            assertEquals(affected, report.failedActions)
        }
    }

    @Test fun contactAtOnlyAnEdgeAndOverlapOutsideTheVisibleClipsAreSafe() {
        val a = PxBounds(0f, 0f, 150f, 60f)
        val b = PxBounds(90f, 0f, 200f, 60f)
        val left = ScaleElement("a", a, ancestorClip = PxBounds(0f, 0f, 100f, 60f), target = a)
        val right = ScaleElement("b", b, ancestorClip = PxBounds(100f, 0f, 200f, 60f), target = b)
        val viewport = ScaleFrame(PxBounds(0f, 0f, 320f, 640f), 1f, 2f)
        val report = ScaleAudit.inspect(viewport, listOf(left, right))
        assertEquals(emptyList<Overlap>(), report.violations.filterIsInstance<Overlap>())
        val visible = ScaleAudit.inspect(viewport, listOf(left.copy(ancestorClip = null), right))
        assertEquals(
            listOf(Overlap("a", "b", Area.VISUAL), Overlap("a", "b", Area.TOUCH)),
            visible.violations.filterIsInstance<Overlap>(),
        )
    }

    @Test fun tooMuchWorkOrAmbiguousIdentifiersFailBeforePairEnumeration() {
        val element = ScaleElement("a", frame.viewport)
        val tooMany = List(257) { element.copy(tag = "test-tag-$it") }
        val tooLong = element.copy(text = MeasuredText(List(4097) { frame.viewport }))
        assertThrows(IllegalArgumentException::class.java) { ScaleAudit.inspect(frame, tooMany) }
        assertThrows(IllegalArgumentException::class.java) { ScaleAudit.inspect(frame, listOf(tooLong)) }
        assertThrows(IllegalArgumentException::class.java) { ScaleAudit.inspect(frame, emptyList(), setOf(" ")) }
        val missing = ScaleAudit.inspect(frame, emptyList(), setOf("sign"))
        assertEquals(listOf(UnavailableAction("sign")), missing.violations)
    }

    private fun Random.peer(tag: String): ScaleElement {
        val body = box()
        val clip = if (nextBoolean()) box() else null
        val target = if (nextBoolean()) body else box()
        val text = MeasuredText(listOf(if (nextBoolean()) body else box()))
        return ScaleElement(tag, body, clip, target, text)
    }

    private fun Random.box(): PxBounds {
        val x = nextInt(-6, 44)
        val y = nextInt(-6, 42)
        return PxBounds(x.toFloat(), y.toFloat(), x + nextInt(42).toFloat(), y + nextInt(42).toFloat())
    }

    private data class Pixel(val x: Int, val y: Int)

    private data class Painted(
        val visual: Set<Pixel>,
        val target: Set<Pixel>,
        val issues: List<ScaleViolation>,
    )

    private fun pixels(rect: PxBounds): Set<Pixel> = buildSet {
        for (y in rect.top.toInt() until rect.bottom.toInt()) {
            for (x in rect.left.toInt() until rect.right.toInt()) add(Pixel(x, y))
        }
    }

    private fun raster(item: ScaleElement): Painted {
        val issues = mutableListOf<ScaleViolation>()
        val available = pixels(frame.viewport)
        val within = item.ancestorClip?.let { available.intersect(pixels(it)) } ?: available
        fun paint(rect: PxBounds, area: Area, mask: Set<Pixel>, line: Int? = null): Set<Pixel> {
            val requested = pixels(rect)
            val actual = requested.intersect(mask)
            if (actual.isEmpty() || requested != actual) issues.add(Cut(item.tag, area, actual.isEmpty(), line))
            return actual
        }
        val body = paint(item.bounds, Area.VISUAL, within)
        paint(requireNotNull(item.text).lines.single(), Area.TEXT, body, line = 0)
        val target = paint(requireNotNull(item.target), Area.TOUCH, within)
        val width = target.map { it.x }.toSet().size * 2.0
        val height = target.map { it.y }.toSet().size * 2.0
        if (width < 48 || height < 48) issues.add(SmallTarget(item.tag, width, height))
        return Painted(body, target, issues)
    }

    private fun collisions(a: Painted, b: Painted): List<Overlap> = buildList {
        if (a.visual.any { it in b.visual }) add(Overlap("a", "b", Area.VISUAL))
        if (a.target.any { it in b.target }) add(Overlap("a", "b", Area.TOUCH))
    }
}
