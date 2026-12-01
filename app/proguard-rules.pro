# Reglas de ofuscación y reducción (R8) — Fénix Studio
#
# Mantener solo lo que se instancia por reflexión o por nombre de clase.

# --- Kotlin / corrutinas ---
-keepattributes *Annotation*, InnerClasses, Signature, SourceFile, LineNumberTable
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# --- Hilt / Dagger ---
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper
-keep,allowobfuscation @interface dagger.hilt.android.AndroidEntryPoint
-keepclasseswithmembernames class * { @dagger.hilt.android.AndroidEntryPoint <init>(...); }

# --- Room ---
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# --- PDFBox-Android ---
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**

# --- ML Kit OCR ---
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# --- Ktor / CIO ---
-dontwarn org.slf4j.**
-keep class io.ktor.** { *; }

# --- Serialización Kotlin ---
-keepattributes RuntimeVisibleAnnotations
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Modelos del dominio (reflexión de Hilt/Room/serialización) ---
-keep class com.fenix.studio.domain.** { *; }

# --- Crash reporter propio ---
-keep class com.fenix.studio.crash.** { *; }

# --- Ktor: clases de servidor/JVM que no existen en Android ---
# Referenciadas transitivamente por io.ktor.server.*; no se usan en la app.
-dontwarn com.sun.nio.file.SensitivityWatchEventModifier
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
