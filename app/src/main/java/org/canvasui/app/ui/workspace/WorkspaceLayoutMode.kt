package org.canvasui.app.ui.workspace

enum class WorkspaceLayoutMode {
    LANDSCAPE_SIDE_PANELS,
    PORTRAIT_BOTTOM_PANEL,
    COMPACT_TOP_TOOLS_BOTTOM_DOCK
}

data class WorkspaceLayoutSpec(
    val mode: WorkspaceLayoutMode,
    val inspectorColumns: Int,
    val showTopBarLayersButton: Boolean
)

/**
 * Pure-Kotlin DPI- and orientation-aware layout selector using window dimensions in dp.
 */
object WorkspaceLayoutCalculator {
    const val DOCKED_INSPECTOR_MIN_WIDTH_DP = 520
    const val TWO_COLUMN_BOTTOM_MIN_WIDTH_DP = 520
    const val LANDSCAPE_THREE_PANE_MIN_WIDTH_DP = 600

    fun calculate(widthDp: Int, heightDp: Int): WorkspaceLayoutSpec {
        val isPortrait = heightDp > widthDp
        return when {
            !isPortrait && widthDp >= LANDSCAPE_THREE_PANE_MIN_WIDTH_DP -> WorkspaceLayoutSpec(
                mode = WorkspaceLayoutMode.LANDSCAPE_SIDE_PANELS,
                inspectorColumns = 1,
                showTopBarLayersButton = false
            )
            isPortrait && widthDp >= DOCKED_INSPECTOR_MIN_WIDTH_DP -> WorkspaceLayoutSpec(
                mode = WorkspaceLayoutMode.PORTRAIT_BOTTOM_PANEL,
                inspectorColumns = if (widthDp >= TWO_COLUMN_BOTTOM_MIN_WIDTH_DP) 2 else 1,
                showTopBarLayersButton = false
            )
            else -> WorkspaceLayoutSpec(
                mode = WorkspaceLayoutMode.COMPACT_TOP_TOOLS_BOTTOM_DOCK,
                inspectorColumns = 1,
                showTopBarLayersButton = true
            )
        }
    }
}
