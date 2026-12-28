package com.daylight.camera.capture

import androidx.camera.core.CameraUnavailableException
import com.daylight.camera.R
import java.io.IOException

/**
 * Translates camera, storage, permission, and memory throwables into calm,
 * jargon-free single-line human messages from `strings.xml`.
 */
object CameraErrorMapper {

    fun mapBindError(error: Throwable): Int {
        return when {
            error is SecurityException -> R.string.error_permission_needed
            error is CameraUnavailableException -> R.string.error_camera_busy
            hasMessageHint(error, "in use", "busy", "camera_in_use", "max_cameras") ->
                R.string.error_camera_busy
            hasMessageHint(error, "permission") -> R.string.error_permission_needed
            else -> R.string.error_camera_unavailable
        }
    }

    fun mapCaptureOrSaveError(error: Throwable, isSaveStage: Boolean): Int {
        return when {
            error is OutOfMemoryError -> R.string.error_memory_low
            error is SecurityException -> R.string.error_permission_needed
            isStorageFull(error) -> R.string.error_storage_full
            hasMessageHint(error, "busy", "in use") -> R.string.error_camera_busy
            isSaveStage -> R.string.error_save_failed
            else -> R.string.error_capture_failed
        }
    }

    private fun isStorageFull(error: Throwable): Boolean {
        if (error is IOException && hasMessageHint(error, "enospc", "no space", "disk full", "storage full")) {
            return true
        }
        val cause = error.cause
        return cause != null && cause !== error && isStorageFull(cause)
    }

    private fun hasMessageHint(error: Throwable, vararg hints: String): Boolean {
        val msg = error.message?.lowercase().orEmpty()
        if (hints.any { msg.contains(it) }) return true
        val cause = error.cause
        return cause != null && cause !== error && hasMessageHint(cause, *hints)
    }
}
