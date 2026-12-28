package com.daylight.camera.data

import android.content.Context

/**
 * Click-to-Photos capture workflow:
 * - [AUTO_SAVE]: ClickPro applies all automatic photography rules & Google Photos-grade
 *   Lighting/Color model on-device and saves directly to `DCIM/Camera` (instantly backed up
 *   by Google Photos) with zero interruption.
 * - [GOOGLE_PHOTOS_EDIT]: ClickPro captures and saves straight to `DCIM/Camera`, then
 *   immediately launches Google Photos' native Editor (`ACTION_EDIT`) for one-tap editing.
 */
enum class CaptureWorkflow {
    AUTO_SAVE,
    GOOGLE_PHOTOS_EDIT,
}

/**
 * MediaStore destination folder. Defaults to `DCIM/Camera` so Google Photos automatically
 * discovers and backs up every shot on every Android phone.
 */
enum class SaveFolder(val relativePath: String) {
    DCIM_CAMERA("DCIM/Camera"),
    DCIM_CLICKPRO("DCIM/ClickPro"),
}

interface PhotosWorkflowStore {
    fun loadWorkflow(): CaptureWorkflow
    fun saveWorkflow(workflow: CaptureWorkflow)
    fun loadSaveFolder(): SaveFolder
    fun saveSaveFolder(folder: SaveFolder)
}

object PhotosWorkflowCodec {
    fun encodeWorkflow(workflow: CaptureWorkflow): String = workflow.name

    fun decodeWorkflow(raw: String?): CaptureWorkflow {
        if (raw.isNullOrBlank()) return CaptureWorkflow.AUTO_SAVE
        return CaptureWorkflow.entries.firstOrNull { it.name == raw } ?: CaptureWorkflow.AUTO_SAVE
    }

    fun encodeFolder(folder: SaveFolder): String = folder.name

    fun decodeFolder(raw: String?): SaveFolder {
        if (raw.isNullOrBlank()) return SaveFolder.DCIM_CAMERA
        if (raw == "DCIM_DAYLIGHT") return SaveFolder.DCIM_CLICKPRO
        return SaveFolder.entries.firstOrNull { it.name == raw } ?: SaveFolder.DCIM_CAMERA
    }
}

class SharedPreferencesPhotosWorkflowStore(context: Context) : PhotosWorkflowStore {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun loadWorkflow(): CaptureWorkflow {
        return PhotosWorkflowCodec.decodeWorkflow(prefs.getString(KEY_WORKFLOW, null))
    }

    override fun saveWorkflow(workflow: CaptureWorkflow) {
        prefs.edit().putString(KEY_WORKFLOW, PhotosWorkflowCodec.encodeWorkflow(workflow)).apply()
    }

    override fun loadSaveFolder(): SaveFolder {
        return PhotosWorkflowCodec.decodeFolder(prefs.getString(KEY_SAVE_FOLDER, null))
    }

    override fun saveSaveFolder(folder: SaveFolder) {
        prefs.edit().putString(KEY_SAVE_FOLDER, PhotosWorkflowCodec.encodeFolder(folder)).apply()
    }

    companion object {
        private const val PREFS_NAME = "clickpro_photos_workflow_prefs"
        private const val KEY_WORKFLOW = "capture_workflow"
        private const val KEY_SAVE_FOLDER = "save_folder"
    }
}

class InMemoryPhotosWorkflowStore(
    initialWorkflow: CaptureWorkflow = CaptureWorkflow.AUTO_SAVE,
    initialFolder: SaveFolder = SaveFolder.DCIM_CAMERA,
) : PhotosWorkflowStore {
    private var workflowRaw: String = PhotosWorkflowCodec.encodeWorkflow(initialWorkflow)
    private var folderRaw: String = PhotosWorkflowCodec.encodeFolder(initialFolder)

    override fun loadWorkflow(): CaptureWorkflow = PhotosWorkflowCodec.decodeWorkflow(workflowRaw)
    override fun saveWorkflow(workflow: CaptureWorkflow) {
        workflowRaw = PhotosWorkflowCodec.encodeWorkflow(workflow)
    }

    override fun loadSaveFolder(): SaveFolder = PhotosWorkflowCodec.decodeFolder(folderRaw)
    override fun saveSaveFolder(folder: SaveFolder) {
        folderRaw = PhotosWorkflowCodec.encodeFolder(folder)
    }
}
