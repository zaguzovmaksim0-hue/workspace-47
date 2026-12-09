package dev.junta.firmamobile.browser.download

internal class DownloadPresentation(
    val state: DocumentDownloadState,
    val received: Long,
    val problem: DocumentDownloadProblem? = null,
    val fileName: String? = null,
    saved: SavedDownloadActions? = null,
) {
    val saved = saved.takeIf { state == DocumentDownloadState.SAVED }
}
