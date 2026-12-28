# ClickPro Release R8 / ProGuard Rules

# CameraX & Camera2 service discovery
-keep class androidx.camera.camera2.Camera2Config$DefaultProvider { *; }
-keep class * implements androidx.camera.core.impl.Quirk
-keep class * extends androidx.camera.core.impl.CameraFactory$Provider
-keep class * extends androidx.camera.core.impl.CameraDeviceSurfaceManager$Provider
-keep class * extends androidx.camera.core.impl.UseCaseConfigFactory$Provider

# ViewModel & Lifecycle constructors invoked reflectively by AndroidX
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# ExifInterface & Coroutines safety
-keepclassmembers class androidx.exifinterface.media.ExifInterface { *; }
-dontwarn kotlinx.coroutines.**

# Preserve pure-JVM color engine public API & shader spec constants
-keep class com.daylight.colorengine.** { *; }
