# Keep Room generated code
-keep class * extends androidx.room.RoomDatabase

# Supabase / ktor reflection
-keep class io.github.jan.supabase.** { *; }
-keepclassmembers class io.github.jan.supabase.** { *; }
-dontwarn org.slf4j.**
-dontwarn io.ktor.**

# kotlinx serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keep,includedescriptorclasses class com.blatant.latent.**$$serializer { *; }
-keepclassmembers class com.blatant.latent.** {
    *** Companion;
}
-keepclasseswithmembers class com.blatant.latent.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Crashes are rebuilt from stack traces at report time: keep the line numbers
# R8 would otherwise strip, and let the mapping file retrace file names.
-keepattributes SourceFile,LineNumberTable
# The crash/event posters talk JSON, not reflection, but keep them whole so a
# stack trace mentions the reporter rather than "a.a.a".
-keep class com.blatant.latent.analytics.** { *; }