package dev.junta.firmamobile.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.junta.firmamobile.R

// One variable font, local on every supported API. Do not synthesize bold over a regular instance.
@OptIn(ExperimentalTextApi::class)
internal val CobreSans = FontFamily(
    listOf(
        FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold,
        FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black,
    ).map { weight ->
        Font(
            R.font.onest,
            weight = weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
        )
    },
)

internal val CobreSerif = FontFamily(Font(R.font.instrument_serif_italic, style = FontStyle.Italic))
