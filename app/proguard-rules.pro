-repackageclasses ''
-allowaccessmodification

# Kotlin serialization.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class dev.mainstein.tunelace.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Release builds carry no debug or verbose logging.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# WorkManager (used by the widget) creates its Room database by reflection.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
