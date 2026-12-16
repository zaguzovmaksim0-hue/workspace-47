package dev.junta.firmamobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk

private val GlobeSize = 17.dp
private val GlobeGap = 9.dp
private val AddressInset = 15.dp

/** Decorative globe only when the entire site-first label fits after all fixed toolbar actions. */
@Composable
internal fun BrowserAddressPill(host: String, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    BoxWithConstraints(modifier.shadow(1.dp, shape, clip = false).background(Firma.surface, shape)) {
        val style = MaterialTheme.typography.titleSmall
        val label = rememberTextMeasurer().measure(host, style, softWrap = false, maxLines = 1)
        val decoration = with(LocalDensity.current) {
            GlobeSize.roundToPx() + GlobeGap.roundToPx() + 2 * AddressInset.roundToPx()
        }
        val showGlobe = label.size.width <= constraints.maxWidth - decoration
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .padding(horizontal = if (showGlobe) AddressInset else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(GlobeGap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showGlobe) {
                Icon(
                    painter = painterResource(R.drawable.ic_ui_globe),
                    contentDescription = null,
                    tint = Firma.accentText,
                    modifier = Modifier.size(GlobeSize),
                )
            }
            Text(
                text = host,
                color = JuntaInk,
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(BROWSER_ADDRESS_LABEL_TAG),
            )
        }
    }
}
