package com.nbbot

/**
 * Converts a per-cell brightness ratio into a conservative current-visibility mask.
 * Brightness is a visual heuristic, not proof of line-of-sight or walkability.
 */
object MinimapSemanticClassifier {
    const val DEFAULT_MIN_VISIBLE_RATIO = 0.50

    fun visibleMaskRows(
        exploredMaskRows: List<String>,
        brightRatios: List<List<Double>>,
        minVisibleRatio: Double = DEFAULT_MIN_VISIBLE_RATIO
    ): List<String> {
        require(exploredMaskRows.isNotEmpty()) { "explored_mask_empty" }
        require(minVisibleRatio.isFinite() && minVisibleRatio in 0.0..1.0) {
            "min_visible_ratio_out_of_range"
        }
        val width = exploredMaskRows.first().length
        require(width > 0 && exploredMaskRows.all { row ->
            row.length == width && row.all { it == '0' || it == '1' }
        }) { "explored_mask_malformed" }
        require(brightRatios.size == exploredMaskRows.size &&
            brightRatios.all { it.size == width }
        ) { "brightness_grid_dimensions_mismatch" }
        require(brightRatios.all { row ->
            row.all { it.isFinite() && it in 0.0..1.0 }
        }) { "brightness_ratio_out_of_range" }

        return exploredMaskRows.mapIndexed { y, exploredRow ->
            buildString(width) {
                for (x in 0 until width) {
                    val visible = exploredRow[x] == '1' && brightRatios[y][x] >= minVisibleRatio
                    append(if (visible) '1' else '0')
                }
            }
        }
    }
}
