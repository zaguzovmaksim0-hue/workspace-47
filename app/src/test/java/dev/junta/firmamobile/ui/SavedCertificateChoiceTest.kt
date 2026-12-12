package dev.junta.firmamobile.ui

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SavedCertificateChoiceTest {
    @Test
    fun distinguishOnlyRepeatedRenderedLabelsAndPreserveOriginalSpelling() {
        val names = listOf("José", "José Luis", "JOSE\u0301", "José", "José Luis.pdf")
        val result = savedCertificateChoices(names, "%s (%d de %d)")
        assertEquals(names, result.map { it.name })
        assertEquals(listOf(1, 1, 2, 3, 1), result.map { it.number })
        assertEquals(listOf(3, 1, 3, 3, 1), result.map { it.count })
    }

    @Test
    fun everyChoiceMatchesItsPlaceInTheVisibleGroupIncludingAfterReordering() {
        val random = Random(47_036)
        val pool = listOf("María", "Xoán", "Ona", "Ane", "persona.p12", "Test 📄")
        repeat(256) {
            val names = List(random.nextInt(0, 21)) { pool.random(random) }
            for (input in listOf(names, names.shuffled(random), names.drop(1))) {
                val result = savedCertificateChoices(input, "%s (%d de %d)")
                assertEquals(input, result.map { it.name })
                for ((index, name) in input.withIndex()) {
                    assertEquals(input.take(index + 1).count { it == name }, result[index].number)
                    assertEquals(input.count { it == name }, result[index].count)
                }
            }
        }
    }

    @Test
    fun aLiteralFilenameThatLooksNumberedNeverDuplicatesAnActionOrPrompt() {
        val random = Random(47_136)
        for (pattern in listOf("%1\$s (%2\$d de %3\$d)", "%1\$s (%2\$d of %3\$d)", "%1\$s (%2\$d/%3\$d)")) {
            repeat(128) {
                val count = random.nextInt(2, 10)
                val name = listOf("Ane", "Xoán", "Jose\u0301", "Ona", "100% 📄").random(random)
                val literal = SavedCertificateChoice(name, random.nextInt(1, count + 1), count).label(pattern)
                val names = (List(count) { name } + literal + "Otra").shuffled(random)
                val choices = savedCertificateChoices(names, pattern)
                val labels = choices.map { it.label(pattern) }
                assertEquals(names, choices.map { it.name })
                assertEquals(names.size, labels.toSet().size)
                assertEquals((1..names.size).toList(), choices.map { it.number })
                assertEquals(listOf(names.size), choices.map { it.count }.distinct())
            }
        }
    }

    @Test
    fun cannotPresentAnImpossiblePositionOrAnEmptyGroup() {
        for ((number, count) in listOf(0 to 1, 1 to 0, 2 to 1, -1 to -1)) {
            assertThrows(IllegalArgumentException::class.java) { SavedCertificateChoice("Persona", number, count) }
        }
    }
}
