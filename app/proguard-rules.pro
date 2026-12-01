# CardTrack R8 / ProGuard rules.
# Goal: obfuscate our own code, keep what the frameworks reflect on.

# Keep source file names out of stack traces but keep line numbers useful for crash reports.
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable

# Room reflects on entity and DAO classes by name.
-keep class com.cardtrack.data.** { *; }
-keep @androidx.room.Entity class * { *; }

# Enums restored from the database by name (Category, TxnType, Channel, EventKind, PayMethod).
-keepclassmembers enum com.cardtrack.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Kotlin metadata, coroutines and Compose carry their own consumer rules via AndroidX;
# nothing extra needed here for them.

# Drop Android log calls from the release build.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
