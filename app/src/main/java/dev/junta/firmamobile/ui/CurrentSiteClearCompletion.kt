package dev.junta.firmamobile.ui

import dev.junta.firmamobile.browser.SiteClearResult

/** Publish the actual outcome before any navigation; failed deletion never reloads the portal. */
internal fun completeCurrentSiteClear(
    clear: () -> SiteClearResult,
    publish: (SiteClearResult) -> Unit,
    reload: () -> Unit,
    onFailure: () -> Unit,
) {
    val result = runCatching(clear).getOrDefault(SiteClearResult.FAILED)
    publish(result)
    if (result == SiteClearResult.FAILED) onFailure() else reload()
}
