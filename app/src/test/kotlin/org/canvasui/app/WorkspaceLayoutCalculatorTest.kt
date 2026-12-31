package org.canvasui.app

import org.canvasui.app.ui.workspace.WorkspaceLayoutCalculator
import org.canvasui.app.ui.workspace.WorkspaceLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceLayoutCalculatorTest {

    @Test
    fun tabletLandscapeUsesSidePanels() {
        listOf(1280 to 800, 960 to 600).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.LANDSCAPE_SIDE_PANELS, spec.mode)
            assertEquals(1, spec.inspectorColumns)
            assertFalse(spec.showTopBarLayersButton)
        }
    }

    @Test
    fun tabletPortraitUsesTwoColumnBottomPanel() {
        listOf(800 to 1280, 600 to 960).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.PORTRAIT_BOTTOM_PANEL, spec.mode)
            assertEquals(2, spec.inspectorColumns)
            assertFalse(spec.showTopBarLayersButton)
        }
    }

    @Test
    fun highDpiWidePhoneOrFoldablePortraitUsesTwoColumnBottomPanel() {
        listOf(540 to 960, 520 to 900).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.PORTRAIT_BOTTOM_PANEL, spec.mode)
            assertEquals(2, spec.inspectorColumns)
            assertFalse(spec.showTopBarLayersButton)
        }
    }

    @Test
    fun standardPhonePortraitUsesCompactTopToolsBottomDock() {
        listOf(360 to 800, 412 to 915, 480 to 854).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.COMPACT_TOP_TOOLS_BOTTOM_DOCK, spec.mode)
            assertEquals(1, spec.inspectorColumns)
            assertTrue(spec.showTopBarLayersButton)
        }
    }

    @Test
    fun phoneLandscapeUsesSidePanels() {
        listOf(800 to 390, 915 to 412).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.LANDSCAPE_SIDE_PANELS, spec.mode)
            assertEquals(1, spec.inspectorColumns)
            assertFalse(spec.showTopBarLayersButton)
        }
    }

    @Test
    fun narrowSplitScreenOrSquareUsesCompactTopToolsBottomDock() {
        listOf(450 to 450, 500 to 400).forEach { (w, h) ->
            val spec = WorkspaceLayoutCalculator.calculate(w, h)
            assertEquals(WorkspaceLayoutMode.COMPACT_TOP_TOOLS_BOTTOM_DOCK, spec.mode)
            assertEquals(1, spec.inspectorColumns)
            assertTrue(spec.showTopBarLayersButton)
        }
    }
}
