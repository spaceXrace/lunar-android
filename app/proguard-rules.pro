# Keep kotlinx.serialization generated serializers and model metadata.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions, RuntimeVisibleAnnotations
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.lunar.launcher.model.**$$serializer { *; }
-keepclassmembers class dev.lunar.launcher.model.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class dev.lunar.launcher.model.** { *; }

# Accessibility service is instantiated by the Android framework from the manifest.
-keep class dev.lunar.launcher.service.HomeAccessibilityService { *; }
-keep class dev.lunar.launcher.MainActivity { *; }

# Coil reflection / generic loaders.
-keep class coil.** { *; }
-keep interface coil.** { *; }
-dontwarn coil.**

# Compose ships its own consumer rules; keep reflective runtime entry points quiet.
-keepclassmembers class androidx.compose.runtime.** {
    public <init>();
}
-dontwarn androidx.compose.**
