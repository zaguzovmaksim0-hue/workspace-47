package dev.junta.firmamobile.scaleaudit

/**
 * Audits a measured state, not a prediction of how text might reflow. For a scrolling screen, bring each
 * action into view and audit those peers together; an offscreen result only describes that scroll position.
 */
internal object ScaleAudit {
    private const val MAX_PEERS = 256
    private const val MAX_LINES = 4096
    private const val MAX_TAG_LENGTH = 128

    fun inspect(
        frame: ScaleFrame,
        elements: Collection<ScaleElement>,
        requiredActions: Set<String> = emptySet(),
    ): ScaleReport {
        require(elements.isNotEmpty() || requiredActions.isNotEmpty())
        require(elements.size <= MAX_PEERS && requiredActions.size <= MAX_PEERS)
        require(elements.sumOf { it.text?.lines?.size?.toLong() ?: 0L } <= MAX_LINES)
        val peers = elements.associateBy { it.tag }
        require(peers.size == elements.size) { "Each measured peer needs a distinct stable tag" }
        require((peers.keys + requiredActions).all { it.length <= MAX_TAG_LENGTH && it.isNotBlank() })
        val audit = FrameAudit(frame)
        for (tag in requiredActions.sorted()) {
            if (peers[tag]?.target == null) audit.violations.add(UnavailableAction(tag))
        }
        val visible = peers.toSortedMap().values.map { audit.measure(it) }
        audit.checkPairs(visible)
        return audit.report(requiredActions)
    }
}

private data class VisiblePeer(val tag: String, val visual: PxBounds, val touch: PxBounds?)

private class FrameAudit(private val frame: ScaleFrame) {
    val violations = mutableListOf<ScaleViolation>()
    private val hints = mutableListOf<String>()

    fun measure(item: ScaleElement): VisiblePeer {
        val clip = item.ancestorClip?.intersect(frame.viewport) ?: frame.viewport
        val visual = visiblePart(item.tag, Area.VISUAL, item.bounds, clip)
        item.text?.let { checkLabel(item.tag, it, visual) }
        val touch = item.target?.let { checkTouch(item.tag, it, clip) }
        return VisiblePeer(item.tag, visual, touch)
    }

    private fun checkLabel(tag: String, text: MeasuredText, clip: PxBounds) {
        val before = violations.size
        if (text.lines.isEmpty()) violations.add(Cut(tag, Area.TEXT, hidden = true))
        text.lines.forEachIndexed { index, line -> visiblePart(tag, Area.TEXT, line, clip, index) }
        if (text.ellipsized || text.omittedTail) {
            violations.add(Truncated(tag, text.ellipsized, text.omittedTail))
        }
        if (text.hasVisualOverflow && before == violations.size) hints.add(tag)
    }

    private fun checkTouch(tag: String, target: PxBounds, clip: PxBounds): PxBounds {
        val visible = visiblePart(tag, Area.TOUCH, target, clip)
        // Use Android's Float dp-to-px boundary. A Double round trip can turn exactly 48dp into 47.999998dp.
        val minimumPx = MIN_TOUCH_DP * frame.density
        if (visible.widthPx < minimumPx || visible.heightPx < minimumPx) {
            violations.add(SmallTarget(tag, visible.widthPx / frame.density, visible.heightPx / frame.density))
        }
        return visible
    }

    private fun visiblePart(
        tag: String,
        area: Area,
        raw: PxBounds,
        clip: PxBounds,
        line: Int? = null,
    ): PxBounds {
        val visible = raw.intersect(clip)
        if (!visible.hasArea || !clip.contains(raw)) {
            violations.add(Cut(tag, area, hidden = !visible.hasArea, lineIndex = line))
        }
        return visible
    }

    fun checkPairs(peers: List<VisiblePeer>) {
        for ((index, first) in peers.withIndex()) {
            for (other in index + 1 until peers.size) {
                val second = peers[other]
                if (first.visual.intersect(second.visual).hasArea) {
                    violations.add(Overlap(first.tag, second.tag, Area.VISUAL))
                }
                if (first.touch != null && second.touch != null && first.touch.intersect(second.touch).hasArea) {
                    violations.add(Overlap(first.tag, second.tag, Area.TOUCH))
                }
            }
        }
    }

    fun report(requiredActions: Set<String>): ScaleReport {
        val failed = mutableSetOf<String>()
        for (issue in violations) {
            if (issue.tag in requiredActions) failed.add(issue.tag)
            if (issue is Overlap && issue.other in requiredActions) failed.add(issue.other)
        }
        return ScaleReport(frame, violations, hints, failed)
    }

    private companion object {
        const val MIN_TOUCH_DP = 48f
    }
}
