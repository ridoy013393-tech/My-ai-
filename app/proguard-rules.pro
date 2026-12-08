# Add project specific ProGuard rules here.
# Keep rules for Llamatik / llama.cpp JNI bridge, Room, and Kotlinx Serialization.

-keep class com.llamatik.** { *; }
-keepinterface com.llamatik.** { *; }
-keep class * implements com.llamatik.library.platform.GenStream { *; }
-keepclassmembers class com.llamatik.** {
    native <methods>;
    *;
}

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.ui.navigation.**$$serializer { *; }
-keepclassmembers class com.example.ui.navigation.** {
    *** Companion;
}
