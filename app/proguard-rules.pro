# Keep kotlinx.serialization classes
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.keyguard.vault.**$$serializer { *; }
-keepclassmembers class com.keyguard.vault.** {
    *** Companion;
}

-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
