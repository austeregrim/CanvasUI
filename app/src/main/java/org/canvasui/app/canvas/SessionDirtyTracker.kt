package org.canvasui.app.canvas

enum class AutoSaveStatus {
    IDLE,
    UNSAVED,
    SAVING,
    AUTO_SAVED,
    SAVED
}

/**
 * Pure-Kotlin tracker for unsaved changes, auto-save draft state, and exit warnings.
 */
class SessionDirtyTracker(
    initialProjectId: String = "",
    autoSaveEnabled: Boolean = true
) {
    var trackedProjectId: String = initialProjectId
        private set

    var currentContentVersion: Long = 0L
        private set

    /**
     * Content version that was last explicitly saved or exported by the user.
     * `null` indicates the current state (e.g., a recovered auto-save draft or deleted project)
     * has no explicit saved copy on disk.
     */
    var lastExplicitlySavedVersion: Long? = 0L
        private set

    var lastAutoSavedVersion: Long? = null
        private set

    var hasBeenExplicitlySavedOrLoaded: Boolean = false
        private set

    var isAutoSaving: Boolean = false
        private set

    var autoSaveEnabled: Boolean = autoSaveEnabled
        private set

    val hasUnsavedChanges: Boolean
        get() = lastExplicitlySavedVersion == null || currentContentVersion != lastExplicitlySavedVersion

    val needsAutoSave: Boolean
        get() = hasUnsavedChanges && lastAutoSavedVersion != currentContentVersion

    val shouldClearAutoSaveDraft: Boolean
        get() = !hasUnsavedChanges && lastAutoSavedVersion != null

    val autoSaveStatus: AutoSaveStatus
        get() = when {
            isAutoSaving -> AutoSaveStatus.SAVING
            !hasUnsavedChanges -> if (hasBeenExplicitlySavedOrLoaded) AutoSaveStatus.SAVED else AutoSaveStatus.IDLE
            autoSaveEnabled && !needsAutoSave -> AutoSaveStatus.AUTO_SAVED
            else -> AutoSaveStatus.UNSAVED
        }

    fun resetClean(projectId: String, contentVersion: Long, isSavedProject: Boolean) {
        trackedProjectId = projectId
        currentContentVersion = contentVersion
        lastExplicitlySavedVersion = contentVersion
        lastAutoSavedVersion = null
        hasBeenExplicitlySavedOrLoaded = isSavedProject
        isAutoSaving = false
    }

    fun restoreRecoveredDraft(projectId: String, contentVersion: Long) {
        trackedProjectId = projectId
        currentContentVersion = contentVersion
        lastExplicitlySavedVersion = null
        lastAutoSavedVersion = contentVersion
        hasBeenExplicitlySavedOrLoaded = false
        isAutoSaving = false
    }

    fun onContentChanged(projectId: String, contentVersion: Long) {
        if (projectId != trackedProjectId) {
            trackedProjectId = projectId
            lastExplicitlySavedVersion = 0L
            lastAutoSavedVersion = null
            hasBeenExplicitlySavedOrLoaded = false
        }
        currentContentVersion = contentVersion
    }

    fun onAutoSaveStarted() {
        isAutoSaving = true
    }

    fun onAutoSaveCompleted(projectId: String, savedVersion: Long) {
        isAutoSaving = false
        if (projectId == trackedProjectId) {
            lastAutoSavedVersion = savedVersion
        }
    }

    fun onAutoSaveFailed() {
        isAutoSaving = false
    }

    fun onAutoSaveCleared() {
        lastAutoSavedVersion = null
    }

    fun onExplicitSaveOrExport(projectId: String, savedVersion: Long) {
        isAutoSaving = false
        if (projectId == trackedProjectId) {
            lastExplicitlySavedVersion = savedVersion
            lastAutoSavedVersion = null
            hasBeenExplicitlySavedOrLoaded = true
        }
    }

    fun markCurrentProjectDeleted() {
        lastExplicitlySavedVersion = null
        hasBeenExplicitlySavedOrLoaded = false
    }

    fun setAutoSaveEnabled(enabled: Boolean) {
        autoSaveEnabled = enabled
    }

    fun shouldWarnOnExit(hasUnappliedResults: Boolean, hasActiveJob: Boolean): Boolean {
        return hasUnsavedChanges || hasUnappliedResults || hasActiveJob
    }
}
