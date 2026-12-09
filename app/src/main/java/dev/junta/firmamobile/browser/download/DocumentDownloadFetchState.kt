package dev.junta.firmamobile.browser.download

import kotlinx.coroutines.Job

internal fun isCurrentFetch(state: DocumentDownloadState, current: Job?, candidate: Job): Boolean =
    state == DocumentDownloadState.FETCHING && current === candidate && candidate.isActive
