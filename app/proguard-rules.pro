# Smart Shortcuts (SmartDot) R8 / ProGuard optimization rules

-keepattributes JavascriptInterface,Annotation,Signature,InnerClasses,EnclosingMethod

# Keep WebView JS bridge methods across Floating Mini-Apps
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.example.FloatingMiniApps$ClipboardImageBridge {
    public *;
}
-keepclassmembers class com.example.FloatingMiniApps$SongRecognitionBridge {
    public *;
}

# Keep Room entities, DAOs, and generated database classes
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.example.database.** { *; }

# Keep AndroidManifest entry components and public widgets/helpers
-keep class com.example.MainActivity { *; }
-keep class com.example.FloatingService { *; }
-keep class com.example.SmartDotAccessibilityService { *; }
-keep class com.example.BootReceiver { *; }
-keep class com.example.DataToggleWidget { *; }
-keep class com.example.QrScannerActivity { *; }
-keep class com.example.MediaPermissionActivity { *; }
-keep class com.example.ScreenRecordPermissionActivity { *; }

# Keep Parcelable / Serializable creators
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Suppress harmless R8 missing-class warnings for optional reflection targets
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
