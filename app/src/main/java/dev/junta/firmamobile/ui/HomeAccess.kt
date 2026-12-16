package dev.junta.firmamobile.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.cobrePress

/** Alternative routes belong below the active task and never use a raised primary key. */
@Composable
internal fun HomeAccessLink(
    @StringRes label: Int,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tint = if (enabled) Firma.accentText else Firma.muted
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = JuntaFieldShape,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (enabled) Modifier.cobrePress() else Modifier),
    ) {
        when (icon) {
            R.drawable.ic_ui_globe -> Image(painterResource(R.drawable.cobre_globe), null, Modifier.size(32.dp))
            R.drawable.ic_ui_shield -> Image(painterResource(R.drawable.cobre_key), null, Modifier.size(32.dp))
            else -> Icon(painterResource(icon), null, Modifier.size(21.dp), tint = tint)
        }
        Text(
            stringResource(label),
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            color = if (enabled) JuntaInk else Firma.muted,
            style = MaterialTheme.typography.labelLarge,
        )
        Icon(painterResource(R.drawable.ic_ui_chevron_right), null, Modifier.size(18.dp), tint = tint)
    }
}
