# JNI: the native library looks these methods up by name.
-keep class com.cubaselive.mini.audio.NativeBridge { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep stack traces readable in exported logs.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
