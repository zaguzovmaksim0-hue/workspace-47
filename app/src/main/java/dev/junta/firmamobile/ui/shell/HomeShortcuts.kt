package dev.junta.firmamobile.ui.shell

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.cobrePress

/** Host-owned navigation, with the same busy guard as a tap in the dock. */
internal val LocalHomeNavigate = staticCompositionLocalOf<((FirmaTab) -> Unit)?> { null }

@Composable
internal fun HomeShortcuts(expanded: Boolean, toggle: () -> Unit, portals: () -> Unit) {
    val navigate = LocalHomeNavigate.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        val stack = maxWidth < 300.dp * LocalDensity.current.fontScale
        val targets: @Composable (Modifier) -> Unit = { modifier ->
            Shortcut(
                R.drawable.cobre_cards, R.string.v15_shell_other_certificates, stack,
                modifier.testTag("shell-saved-certificates").semantics { selected = expanded }, toggle,
            )
            Shortcut(
                R.drawable.cobre_globe, R.string.widget_firma_action_open_catalog, stack,
                modifier.testTag("home-shortcut-portals"), portals,
            )
            if (navigate != null) {
                Shortcut(
                    R.drawable.cobre_pen, R.string.dv_sign, stack, modifier.testTag("home-shortcut-documents"),
                ) { navigate(FirmaTab.Documents) }
            }
        }
        if (stack) {
            Column { targets(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { targets(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Shortcut(
    @DrawableRes art: Int,
    @StringRes title: Int,
    stack: Boolean,
    modifier: Modifier,
    action: () -> Unit,
) {
    val target = modifier.heightIn(min = 48.dp).cobrePress().clip(RoundedCornerShape(20.dp))
        .clickable(role = Role.Button, onClick = action).padding(vertical = 6.dp)
    val style = MaterialTheme.typography.labelLarge
    if (stack) {
        Row(
            target, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(painterResource(art), null, Modifier.size(42.dp))
            Text(stringResource(title), color = JuntaInk, style = style)
        }
    } else {
        Column(
            target, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Image(painterResource(art), null, Modifier.size(60.dp))
            Text(stringResource(title), color = JuntaInk, style = style, textAlign = TextAlign.Center)
        }
    }
}
