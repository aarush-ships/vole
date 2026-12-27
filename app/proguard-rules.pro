-keepattributes *Annotation*, InnerClasses
-dontwarn kotlinx.serialization.**
-keep class com.aarush.vole.engine.** { *; }
-keep class com.aarush.vole.data.db.** { *; }
-keep class com.aarush.vole.tools.UiRect** { *; }
-keep class com.aarush.vole.tools.UiNodeSnapshot** { *; }
-keep class com.aarush.vole.tools.UiWindowSnapshot** { *; }
-keep class com.aarush.vole.tools.UiWindowBundle** { *; }

# Tink references Error Prone annotations that are compile-time only
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.CheckReturnValue
-dontwarn com.google.errorprone.annotations.Immutable
-dontwarn com.google.errorprone.annotations.RestrictedApi
