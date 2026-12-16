package dev.junta.firmamobile.catalog.scenarios

import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress

private const val VISTA_RATIO = 2.06f
private const val VISTA_COPY = 0.55f
private const val VISTA_ZOOM = 1.068f
private const val CITY_HEIGHT = 0.37f
private const val DAY_INK = 0xFF351D21
private const val NIGHT_INK = 0xFFFFEFD3
private const val DAY_SKY = 0xFFFFE5B3
private const val NIGHT_SKY = 0xFF292747
private const val DAY_ACTION = 0xDBFFF9E9
private const val NIGHT_ACTION = 0xFFFFDEA5
private const val NIGHT_ACTION_INK = 0xFF2B1B16

@Composable
internal fun ScenarioPoster(modifier: Modifier, onClick: () -> Unit) {
    val dark = JuntaPaper.luminance() < JuntaInk.luminance()
    val sky = Color(if (dark) NIGHT_SKY else DAY_SKY)
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = Modifier.fillMaxWidth().cobrePress(),
        color = sky,
        shape = RoundedCornerShape(26.dp),
        shadowElevation = 2.dp,
    ) {
        BoxWithConstraints(
            modifier.fillMaxWidth().clickable(interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.CenterStart,
        ) {
            val scale = LocalDensity.current.fontScale
            val stack = maxWidth < 320.dp * scale
            val art = if (stack) {
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().aspectRatio(VISTA_RATIO)
            } else {
                Modifier.matchParentSize()
            }
            val pressed by interaction.collectIsPressedAsState()
            val zoom = if (LocalReduceMotion.current) null else animateFloatAsState(
                if (pressed) VISTA_ZOOM else 1f, label = "guide-city",
            )
            VistaImage(dark, art.graphicsLayer {
                scaleX = zoom?.value ?: 1f
                scaleY = scaleX
            })
            if (stack) Box(art.background(Brush.verticalGradient(listOf(sky, sky.copy(alpha = 0f)))))
            val copy = if (stack) {
                Modifier.padding(bottom = maxWidth * CITY_HEIGHT)
            } else {
                Modifier.widthIn(max = (maxWidth * VISTA_COPY).coerceAtMost(214.dp * scale))
                    .heightIn(min = (maxWidth / VISTA_RATIO).coerceIn(169.dp, 240.dp))
            }
            PosterCopy(dark, copy)
        }
    }
}

/** The app theme can override Android's night mode. Resolve the illustration in the same palette as its ink. */
@Composable
private fun VistaImage(dark: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val themed = remember(context, configuration, dark) {
        val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        context.createConfigurationContext(Configuration(configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        })
    }
    key(dark) {
        CompositionLocalProvider(LocalContext provides themed, LocalResources provides themed.resources) {
            Image(
                painterResource(R.drawable.cobre_vista), contentDescription = null, modifier = modifier,
                contentScale = ContentScale.Crop, alignment = Alignment.CenterStart,
            )
        }
    }
}

@Composable
private fun PosterCopy(dark: Boolean, modifier: Modifier) {
    Column(
        modifier.padding(start = 21.dp, top = 20.dp, end = 8.dp, bottom = 19.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(R.string.v15_portal_guides),
            modifier = Modifier.fillMaxWidth(),
            color = Color(if (dark) NIGHT_INK else DAY_INK),
            style = MaterialTheme.typography.headlineMedium.copy(lineBreak = LineBreak.Heading),
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 28.sp,
            letterSpacing = (-1.2).sp,
        )
        Row(
            Modifier.background(Color(if (dark) NIGHT_ACTION else DAY_ACTION), CircleShape)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val ink = Color(if (dark) NIGHT_ACTION_INK else DAY_INK)
            Text(
                stringResource(R.string.cobre_portals_guides),
                modifier = Modifier.weight(1f, fill = false),
                color = ink,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(painterResource(R.drawable.ic_ui_arrow_forward), null, Modifier.size(17.dp), tint = ink)
        }
    }
}
