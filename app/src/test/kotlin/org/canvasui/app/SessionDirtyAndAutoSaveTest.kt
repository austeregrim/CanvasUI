package org.canvasui.app

import org.canvasui.app.canvas.AtomicFileWriter
import org.canvasui.app.canvas.AutoSaveStatus
import org.canvasui.app.canvas.SessionDirtyTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class SessionDirtyAndAutoSaveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun freshBlankCanvasStartsCleanAndIdle() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        assertFalse(tracker.hasUnsavedChanges)
        assertFalse(tracker.needsAutoSave)
        assertFalse(tracker.shouldClearAutoSaveDraft)
        assertFalse(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertEquals(AutoSaveStatus.IDLE, tracker.autoSaveStatus)
    }

    @Test
    fun editMarksDirtyAndUndoBackToSavedMarksClean() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.resetClean(projectId = "p1", contentVersion = 0L, isSavedProject = true)
        assertEquals(AutoSaveStatus.SAVED, tracker.autoSaveStatus)

        tracker.onContentChanged(projectId = "p1", contentVersion = 1L)
        assertTrue(tracker.hasUnsavedChanges)
        assertTrue(tracker.needsAutoSave)
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertEquals(AutoSaveStatus.UNSAVED, tracker.autoSaveStatus)

        // Simulate auto-save finishing
        tracker.onAutoSaveStarted()
        assertEquals(AutoSaveStatus.SAVING, tracker.autoSaveStatus)
        tracker.onAutoSaveCompleted(projectId = "p1", savedVersion = 1L)
        assertEquals(AutoSaveStatus.AUTO_SAVED, tracker.autoSaveStatus)
        assertFalse(tracker.needsAutoSave)
        assertTrue(tracker.hasUnsavedChanges)
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))

        // Undo back to saved version
        tracker.onContentChanged(projectId = "p1", contentVersion = 0L)
        assertFalse(tracker.hasUnsavedChanges)
        assertFalse(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertTrue(tracker.shouldClearAutoSaveDraft)
        assertEquals(AutoSaveStatus.SAVED, tracker.autoSaveStatus)

        tracker.onAutoSaveCleared()
        assertFalse(tracker.shouldClearAutoSaveDraft)

        // Redo marks dirty again
        tracker.onContentChanged(projectId = "p1", contentVersion = 1L)
        assertTrue(tracker.hasUnsavedChanges)
        assertTrue(tracker.needsAutoSave)
        assertEquals(AutoSaveStatus.UNSAVED, tracker.autoSaveStatus)
    }

    @Test
    fun editDuringInFlightAutoSaveStaysNeedsAutoSave() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.onContentChanged(projectId = "p1", contentVersion = 1L)
        tracker.onAutoSaveStarted()
        assertEquals(AutoSaveStatus.SAVING, tracker.autoSaveStatus)

        // User makes another edit while version 1 is being saved
        tracker.onContentChanged(projectId = "p1", contentVersion = 2L)
        tracker.onAutoSaveCompleted(projectId = "p1", savedVersion = 1L)

        assertTrue(tracker.hasUnsavedChanges)
        assertTrue(tracker.needsAutoSave)
        assertEquals(AutoSaveStatus.UNSAVED, tracker.autoSaveStatus)
    }

    @Test
    fun explicitSaveOrExportMarksClean() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.onContentChanged(projectId = "p1", contentVersion = 3L)
        tracker.onAutoSaveCompleted(projectId = "p1", savedVersion = 3L)
        assertTrue(tracker.hasUnsavedChanges)

        tracker.onExplicitSaveOrExport(projectId = "p1", savedVersion = 3L)
        assertFalse(tracker.hasUnsavedChanges)
        assertFalse(tracker.needsAutoSave)
        assertFalse(tracker.shouldClearAutoSaveDraft)
        assertFalse(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertEquals(AutoSaveStatus.SAVED, tracker.autoSaveStatus)
    }

    @Test
    fun recoveredDraftWarnsOnExitUntilExplicitlySaved() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.restoreRecoveredDraft(projectId = "draft-1", contentVersion = 0L)

        assertTrue(tracker.hasUnsavedChanges)
        assertFalse(tracker.needsAutoSave)
        assertEquals(AutoSaveStatus.AUTO_SAVED, tracker.autoSaveStatus)
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))

        tracker.onExplicitSaveOrExport(projectId = "draft-1", savedVersion = 0L)
        assertFalse(tracker.hasUnsavedChanges)
        assertFalse(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertEquals(AutoSaveStatus.SAVED, tracker.autoSaveStatus)
    }

    @Test
    fun unappliedResultsOrActiveJobTriggerExitWarningWhenClean() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.resetClean(projectId = "p1", contentVersion = 0L, isSavedProject = true)

        assertFalse(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = true, hasActiveJob = false))
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = true))
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = true, hasActiveJob = true))
    }

    @Test
    fun autoSaveDisabledStillTracksUnsavedAndWarnsOnExit() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = false)
        tracker.onContentChanged(projectId = "p1", contentVersion = 1L)

        assertTrue(tracker.hasUnsavedChanges)
        assertTrue(tracker.needsAutoSave)
        assertEquals(AutoSaveStatus.UNSAVED, tracker.autoSaveStatus)
        assertTrue(tracker.shouldWarnOnExit(hasUnappliedResults = false, hasActiveJob = false))
    }

    @Test
    fun deleteCurrentProjectMarksUnsaved() {
        val tracker = SessionDirtyTracker(initialProjectId = "p1", autoSaveEnabled = true)
        tracker.resetClean(projectId = "p1", contentVersion = 2L, isSavedProject = true)
        assertFalse(tracker.hasUnsavedChanges)

        tracker.markCurrentProjectDeleted()
        assertTrue(tracker.hasUnsavedChanges)
        assertEquals(AutoSaveStatus.UNSAVED, tracker.autoSaveStatus)
    }

    @Test
    fun atomicFileWriterWritesNewAndOverwritesExistingWithoutLeavingTmp() {
        val dir = tempFolder.newFolder("atomic")
        val target = dir.resolve("project.json")

        AtomicFileWriter.writeText(target, """{"v":1}""")
        assertEquals("""{"v":1}""", target.readText())
        assertFalse(dir.resolve("project.json.tmp").exists())

        AtomicFileWriter.writeText(target, """{"v":2}""")
        assertEquals("""{"v":2}""", target.readText())
        assertFalse(dir.resolve("project.json.tmp").exists())
    }

    @Test
    fun atomicFileWriterPreservesOriginalOnFailureAndCleansUpTmp() {
        val dir = tempFolder.newFolder("atomic_fail")
        val target = dir.resolve("project.json")
        AtomicFileWriter.writeText(target, """{"v":1}""")

        val threw = try {
            AtomicFileWriter.writeBytes(target) { out ->
                out.write("""{"v":corrupt""".toByteArray())
                throw IOException("Simulated disk failure")
            }
            false
        } catch (_: IOException) {
            true
        }

        assertTrue(threw)
        assertEquals("""{"v":1}""", target.readText())
        assertFalse(dir.resolve("project.json.tmp").exists())
    }
}
