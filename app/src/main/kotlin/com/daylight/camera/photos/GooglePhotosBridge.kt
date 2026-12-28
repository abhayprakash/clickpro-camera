package com.daylight.camera.photos

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.daylight.camera.R

/**
 * Pure JVM-verifiable intent specification for Google Photos EDIT / VIEW handoff.
 */
data class PhotosIntentSpec(
    val action: String,
    val uriString: String,
    val mimeType: String,
    val targetPackage: String?,
    val grantReadUriPermission: Boolean,
    val grantWriteUriPermission: Boolean,
    val wrapInChooser: Boolean,
)

enum class PhotosLaunchOutcome {
    OPENED_GOOGLE_PHOTOS,
    OPENED_FALLBACK_APP,
    NO_APP_AVAILABLE,
}

/**
 * Native bridge connecting Daylight captures directly to Google Photos' Editor (`ACTION_EDIT`)
 * and Viewer (`ACTION_VIEW`) with graceful fallback when Google Photos is not installed.
 */
object GooglePhotosBridge {

    const val GOOGLE_PHOTOS_PACKAGE: String = "com.google.android.apps.photos"
    const val MIME_JPEG: String = "image/jpeg"

    fun isGooglePhotosInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(GOOGLE_PHOTOS_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(GOOGLE_PHOTOS_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun buildEditSpec(uriString: String, photosInstalled: Boolean): PhotosIntentSpec {
        return PhotosIntentSpec(
            action = Intent.ACTION_EDIT,
            uriString = uriString,
            mimeType = MIME_JPEG,
            targetPackage = if (photosInstalled) GOOGLE_PHOTOS_PACKAGE else null,
            grantReadUriPermission = true,
            grantWriteUriPermission = true,
            wrapInChooser = !photosInstalled,
        )
    }

    fun buildViewSpec(uriString: String, photosInstalled: Boolean): PhotosIntentSpec {
        return PhotosIntentSpec(
            action = Intent.ACTION_VIEW,
            uriString = uriString,
            mimeType = MIME_JPEG,
            targetPackage = if (photosInstalled) GOOGLE_PHOTOS_PACKAGE else null,
            grantReadUriPermission = true,
            grantWriteUriPermission = false,
            wrapInChooser = !photosInstalled,
        )
    }

    fun createEditInGooglePhotosIntent(uri: Uri, photosInstalled: Boolean): Intent {
        val spec = buildEditSpec(uri.toString(), photosInstalled)
        return Intent(spec.action).apply {
            setDataAndType(uri, spec.mimeType)
            if (spec.grantReadUriPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (spec.grantWriteUriPermission) addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if (spec.targetPackage != null) setPackage(spec.targetPackage)
        }
    }

    fun createViewInGooglePhotosIntent(uri: Uri, photosInstalled: Boolean): Intent {
        val spec = buildViewSpec(uri.toString(), photosInstalled)
        return Intent(spec.action).apply {
            setDataAndType(uri, spec.mimeType)
            if (spec.grantReadUriPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (spec.targetPackage != null) setPackage(spec.targetPackage)
        }
    }

    fun launchEditInGooglePhotos(context: Context, uri: Uri): PhotosLaunchOutcome {
        val installed = isGooglePhotosInstalled(context)
        if (installed) {
            val direct = createEditInGooglePhotosIntent(uri, photosInstalled = true)
            if (tryStartActivity(context, direct)) {
                return PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS
            }
        }
        val fallback = createEditInGooglePhotosIntent(uri, photosInstalled = false)
        val chooser = Intent.createChooser(fallback, context.getString(R.string.review_edit_in_photos))
        return if (tryStartActivity(context, chooser)) {
            PhotosLaunchOutcome.OPENED_FALLBACK_APP
        } else {
            PhotosLaunchOutcome.NO_APP_AVAILABLE
        }
    }

    fun launchViewInGooglePhotos(context: Context, uri: Uri): PhotosLaunchOutcome {
        val installed = isGooglePhotosInstalled(context)
        if (installed) {
            val direct = createViewInGooglePhotosIntent(uri, photosInstalled = true)
            if (tryStartActivity(context, direct)) {
                return PhotosLaunchOutcome.OPENED_GOOGLE_PHOTOS
            }
        }
        val fallback = createViewInGooglePhotosIntent(uri, photosInstalled = false)
        val chooser = Intent.createChooser(fallback, context.getString(R.string.review_view_in_photos))
        return if (tryStartActivity(context, chooser)) {
            PhotosLaunchOutcome.OPENED_FALLBACK_APP
        } else {
            PhotosLaunchOutcome.NO_APP_AVAILABLE
        }
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
