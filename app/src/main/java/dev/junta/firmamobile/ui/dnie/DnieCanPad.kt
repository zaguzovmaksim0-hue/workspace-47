package dev.junta.firmamobile.ui.dnie

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

private const val DIGITS_PER_ROW = 3

/** A local keypad keeps the entered value out of the IME, clipboard, autofill and accessibility text. */
@Composable
internal fun DnieCanPad(controller: DnieTapController) {
    Text(
        stringResource(R.string.dnie_nfc_count, controller.count),
        modifier = Modifier.testTag("dnie-count").semantics { liveRegion = LiveRegionMode.Polite },
    )
    repeat(DIGITS_PER_ROW) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(DIGITS_PER_ROW) { column ->
                DnieDigit(row * DIGITS_PER_ROW + column + 1, controller, Modifier.weight(1f))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DnieDigit(0, controller, Modifier.weight(1f))
        OutlinedButton(
            onClick = controller::erase,
            enabled = controller.count > 0,
            modifier = Modifier.weight(2f).heightIn(min = 48.dp).testTag("dnie-erase"),
            contentPadding = PaddingValues(4.dp),
        ) { Text(stringResource(R.string.dnie_nfc_erase)) }
    }
}

@Composable
private fun DnieDigit(digit: Int, controller: DnieTapController, modifier: Modifier) {
    OutlinedButton(
        onClick = { controller.enter(digit) },
        enabled = controller.count < DnieTapController.LENGTH,
        modifier = modifier.heightIn(min = 48.dp).testTag("dnie-digit-" + digit),
        contentPadding = PaddingValues(4.dp),
    ) { Text(digit.toString()) }
}
