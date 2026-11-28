# Project-specific ProGuard / R8 keep rules for Hotel Pulse

-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-keepattributes SourceFile,LineNumberTable

# Preserve Kotlin metadata for reflection / enum entries
-keep class kotlin.Metadata { *; }

# Keep Firestore-mapped domain models & enums
-keep class com.example.model.** { *; }
-keepclassmembers enum com.example.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Firebase Firestore reflection models & annotations
-keep @androidx.annotation.Keep class * { *; }
-keepnames class com.google.firebase.firestore.** { *; }

# AndroidX Credentials & Google Identity Services
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# org.json (bundled in Android framework, keep safe if referenced)
-dontwarn org.json.**
-keep class org.json.** { *; }
