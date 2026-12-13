package dev.junta.firmamobile.catalog

import android.content.Context
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogHeroInkTest {
    @get:Rule val rule = createComposeRule()

    @Test @Config(qualifiers = "night")
    fun loadingHeaderDoesNotInheritBlackOnDarkCanvas() = assertTitleInk(Color.Black, null)

    @Test @Config(qualifiers = "notnight")
    fun loadedHeaderDoesNotInheritWhiteOnLightCanvas() = assertTitleInk(Color.White, 193)

    private fun assertTitleInk(ambient: Color, count: Int?) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var expected = Color.Unspecified
        rule.setContent {
            JuntaFirmaTheme {
                expected = MaterialTheme.colorScheme.onSurface
                CompositionLocalProvider(LocalContentColor provides ambient) {
                    CatalogHero("Madrid", count, {}, {})
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(context.getString(R.string.catalog_title))
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertEquals(expected, layouts.single().layoutInput.style.color)
    }
}
