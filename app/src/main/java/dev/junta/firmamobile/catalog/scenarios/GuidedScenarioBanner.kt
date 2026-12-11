package dev.junta.firmamobile.catalog.scenarios

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Configuration options for the stateful [GuidedScenarioBanner] overload. */
data class GuidedScenarioBannerOptions(
    val initialStepIndex: Int = 0,
    val initiallyCollapsed: Boolean = false,
    val onFinish: (() -> Unit)? = null,
    val onDismiss: (() -> Unit)? = null,
)

/** Controlled state and callbacks for [GuidedScenarioBanner]. */
data class GuidedScenarioBannerState(
    val currentStepIndex: Int,
    val isCollapsed: Boolean,
    val onStepChange: (Int) -> Unit,
    val onCollapsedChange: (Boolean) -> Unit,
    val onFinish: (() -> Unit)? = null,
    val onDismiss: (() -> Unit)? = null,
)

/**
 * Stateful convenience wrapper for [GuidedScenarioBanner] that preserves step progress
 * and collapsed state across configuration changes for a given [scenario].
 */
@Composable
fun GuidedScenarioBanner(
    scenario: GuidedScenario,
    locale: ScenarioLocale,
    modifier: Modifier = Modifier,
    options: GuidedScenarioBannerOptions = GuidedScenarioBannerOptions(),
) {
    var currentStepIndex by rememberSaveable(scenario.id.value) {
        mutableIntStateOf(options.initialStepIndex.coerceIn(0, scenario.steps.lastIndex))
    }
    var isCollapsed by rememberSaveable(scenario.id.value) {
        mutableStateOf(options.initiallyCollapsed)
    }

    GuidedScenarioBanner(
        scenario = scenario,
        locale = locale,
        state = GuidedScenarioBannerState(
            currentStepIndex = currentStepIndex,
            isCollapsed = isCollapsed,
            onStepChange = { target ->
                currentStepIndex = target.coerceIn(0, scenario.steps.lastIndex)
            },
            onCollapsedChange = { collapsed -> isCollapsed = collapsed },
            onFinish = options.onFinish,
            onDismiss = options.onDismiss,
        ),
        modifier = modifier,
    )
}

/**
 * Compact Jetpack Compose stepper card designed to sit unobtrusively over the in-app browser.
 * Shows the current localized step, the original Spanish portal button label to look for,
 * Next/Prev step controls, and a one-tap collapse/expand toggle.
 */
@Composable
fun GuidedScenarioBanner(
    scenario: GuidedScenario,
    locale: ScenarioLocale,
    state: GuidedScenarioBannerState,
    modifier: Modifier = Modifier,
) {
    val safeIndex = state.currentStepIndex.coerceIn(0, scenario.steps.lastIndex)
    val copy = bannerCopyFor(locale)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("guided-scenario-banner"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            GuidedScenarioHeader(
                scenario = scenario,
                locale = locale,
                safeIndex = safeIndex,
                state = state,
                copy = copy,
            )

            AnimatedVisibility(
                visible = !state.isCollapsed,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                GuidedScenarioStepBody(
                    scenario = scenario,
                    locale = locale,
                    safeIndex = safeIndex,
                    state = state,
                    copy = copy,
                )
            }
        }
    }
}

@Composable
private fun GuidedScenarioHeader(
    scenario: GuidedScenario,
    locale: ScenarioLocale,
    safeIndex: Int,
    state: GuidedScenarioBannerState,
    copy: GuidedScenarioBannerCopy,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Text(
                text = "${safeIndex + 1}/${scenario.steps.size}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("guided-scenario-step-counter"),
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = scenario.titleFor(locale),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("guided-scenario-title"),
            )
            if (!state.isCollapsed) {
                Text(
                    text = scenario.authority,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        TextButton(
            onClick = { state.onCollapsedChange(!state.isCollapsed) },
            modifier = Modifier
                .heightIn(min = 36.dp)
                .testTag("guided-scenario-toggle-collapse"),
        ) {
            Text(
                text = if (state.isCollapsed) copy.expand else copy.collapse,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun GuidedScenarioStepBody(
    scenario: GuidedScenario,
    locale: ScenarioLocale,
    safeIndex: Int,
    state: GuidedScenarioBannerState,
    copy: GuidedScenarioBannerCopy,
) {
    val step = scenario.steps[safeIndex]
    val totalSteps = scenario.steps.size
    val isFirstStep = safeIndex == 0
    val isLastStep = safeIndex == scenario.steps.lastIndex

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        LinearProgressIndicator(
            progress = { (safeIndex + 1).toFloat() / totalSteps.toFloat() },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .testTag("guided-scenario-progress"),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = step.instructionFor(locale),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("guided-scenario-step-instruction"),
        )
        step.originalButtonLabel?.takeIf(String::isNotBlank)?.let { buttonLabel ->
            Spacer(modifier = Modifier.height(6.dp))
            PortalButtonBadge(hint = copy.portalButtonHint, buttonLabel = buttonLabel)
        }
        Spacer(modifier = Modifier.height(8.dp))
        GuidedScenarioNavigationRow(
            safeIndex = safeIndex,
            isFirstStep = isFirstStep,
            isLastStep = isLastStep,
            state = state,
            copy = copy,
        )
    }
}

@Composable
private fun PortalButtonBadge(hint: String, buttonLabel: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Text(
                text = buttonLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("guided-scenario-button-label"),
            )
        }
    }
}

@Composable
private fun GuidedScenarioNavigationRow(
    safeIndex: Int,
    isFirstStep: Boolean,
    isLastStep: Boolean,
    state: GuidedScenarioBannerState,
    copy: GuidedScenarioBannerCopy,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { state.onStepChange(safeIndex - 1) },
                enabled = !isFirstStep,
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .testTag("guided-scenario-prev"),
            ) {
                Text(copy.previous)
            }
            if (state.onDismiss != null) {
                Spacer(modifier = Modifier.width(4.dp))
                TextButton(
                    onClick = state.onDismiss,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .testTag("guided-scenario-dismiss"),
                ) {
                    Text(copy.close)
                }
            }
        }

        FilledTonalButton(
            onClick = {
                if (isLastStep) {
                    state.onFinish?.invoke() ?: state.onCollapsedChange(true)
                } else {
                    state.onStepChange(safeIndex + 1)
                }
            },
            modifier = Modifier
                .heightIn(min = 36.dp)
                .testTag("guided-scenario-next"),
        ) {
            Text(if (isLastStep) copy.done else copy.next)
        }
    }
}

private data class GuidedScenarioBannerCopy(
    val previous: String,
    val next: String,
    val done: String,
    val collapse: String,
    val expand: String,
    val close: String,
    val portalButtonHint: String,
)

private fun bannerCopyFor(locale: ScenarioLocale): GuidedScenarioBannerCopy = when (locale) {
    ScenarioLocale.ES -> GuidedScenarioBannerCopy(
        previous = "Anterior",
        next = "Siguiente",
        done = "Listo",
        collapse = "Ocultar",
        expand = "Ver guía",
        close = "Cerrar",
        portalButtonHint = "Botón en la web:",
    )
    ScenarioLocale.EN -> GuidedScenarioBannerCopy(
        previous = "Prev",
        next = "Next",
        done = "Done",
        collapse = "Collapse",
        expand = "Guide",
        close = "Close",
        portalButtonHint = "Portal button:",
    )
    ScenarioLocale.RU -> GuidedScenarioBannerCopy(
        previous = "Назад",
        next = "Далее",
        done = "Готово",
        collapse = "Свернуть",
        expand = "Гид",
        close = "Закрыть",
        portalButtonHint = "Кнопка на сайте:",
    )
}
