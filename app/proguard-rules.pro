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