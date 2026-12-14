-keepattributes *Annotation*, InnerClasses
-dontwarn kotlinx.serialization.**
-keep class com.aarush.vole.engine.** { *; }
-keep class com.aarush.vole.data.db.** { *; }

# Tink references Error Prone annotations that are compile-time only
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi
