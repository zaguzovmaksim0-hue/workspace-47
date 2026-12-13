package dev.junta.firmamobile.scaleaudit

internal enum class Area { VISUAL, TEXT, TOUCH }

internal sealed interface ScaleViolation {
    val tag: String
}

internal data class UnavailableAction(override val tag: String) : ScaleViolation

/** Zero-based [lineIndex] when an individual line was measured. A hidden region has no visible area. */
internal data class Cut(
    override val tag: String,
    val area: Area,
    val hidden: Boolean,
    val lineIndex: Int? = null,
) : ScaleViolation

internal data class Truncated(
    override val tag: String,
    val ellipsized: Boolean,
    val omittedTail: Boolean,
) : ScaleViolation

internal data class SmallTarget(
    override val tag: String,
    val widthDp: Double,
    val heightDp: Double,
) : ScaleViolation

internal data class Overlap(override val tag: String, val other: String, val area: Area) : ScaleViolation

/** [overflowHints] are uncorroborated renderer flags, never proof of a cut or a failed action. */
internal data class ScaleReport(
    val frame: ScaleFrame,
    val violations: List<ScaleViolation>,
    val overflowHints: List<String>,
    val failedActions: Set<String>,
)
