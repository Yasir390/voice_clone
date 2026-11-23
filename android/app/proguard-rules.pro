# sherpa-onnx: the native layer reads/writes these Kotlin classes via JNI
# reflection (field names, constructors, callbacks). Never rename or strip them.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }
-keep class kotlin.jvm.functions.Function1 { *; }
# Our JNI callback: native code calls invoke([F)Ljava/lang/Integer; by name.
-keep class app.voxly.engine.ChunkCallback { *; }

# Keep native method names.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Flutter deferred components are not used; silence Play Core warnings.
-dontwarn com.google.android.play.core.**
