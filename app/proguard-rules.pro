# Release builds are shrunk with R8 to keep the APK small. The app's own classes and osmdroid stay whole.

# Claude: the Anthropic SDK ships its own rules for Jackson and Kotlin reflection (META-INF/proguard in the jar).
-dontwarn com.fasterxml.jackson.**
-dontwarn com.anthropic.**

# Our own @Serializable classes and anything the accessibility/MCP layers look up by name.
-keep class com.phoneuse.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations

# Map tiles.
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# Shizuku (v0.0.79): its provider is named in the manifest and the Shizuku server loads it and the user service
# (ShizukuShellService, kept with com.phoneuse.** above) by class name from the APK.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**

-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn org.jetbrains.annotations.**

# Compile-time only references in the SDK's dependencies (OpenTelemetry, the JSON schema generator).
-dontwarn com.google.auto.value.**
-dontwarn java.lang.reflect.AnnotatedParameterizedType
-dontwarn java.lang.reflect.AnnotatedType

# sherpa-onnx: the native side calls into these classes by the names the JNI registration holds, so R8 must not
# rename or drop them; the model configs are read through their getters from C++.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# kotlinx.serialization: a serializer is found by reflection through its class's Companion and the generated
# `$$serializer`, which no static reference names.
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}

# okhttp: the platform class (TLS provider, Android version) is chosen at runtime by name; okio sits under it.
-dontwarn okhttp3.**
-dontwarn okio.**
-keepclassmembers class okhttp3.internal.platform.** { *; }

# retrofit: only the annotations on its interfaces are read, at runtime, so they must survive shrinking.
-dontwarn retrofit2.**
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# Compose: the compiler keeps the @Composable entry points and its own runtime rules ship with the libraries; the
# annotations below are the only ones read back at runtime.
-keepattributes *Annotation*, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-dontwarn androidx.compose.**
