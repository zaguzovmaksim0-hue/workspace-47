package dev.junta.firmamobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma

internal data class CompactValidityFacts(val status: String, val expiry: String, val days: Long)

@Suppress("FunctionNaming")
@Composable
internal fun CompactValidityBar(
    facts: CompactValidityFacts,
    presentation: HomeLocalePresentation,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val (status, expiry, days) = facts
    val quantity = days.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val remaining = presentation.quantity(R.plurals.home_days_remaining, quantity, days)
    val until = presentation.text(R.string.display_until)
    val collapsed = presentation.text(R.string.wave23_saved_details_collapsed)
    Row(
        modifier = modifier.fillMaxWidth().firmaDisplay(FirmaDisplayShape)
            .heightIn(min = 48.dp).testTag("certificate-validity-display")
            .clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { stateDescription = collapsed }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(status, color = Firma.displayText, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("certificate-validity-status"))
            Text("$remaining · $until $expiry", color = Firma.displayMuted,
                style = MaterialTheme.typography.bodySmall)
        }
        Text("⌄", color = Firma.displayText, style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.clearAndSetSemantics {})
    }
}
