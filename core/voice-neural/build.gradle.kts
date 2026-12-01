/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 03:10:00 -03:00
 * ARCHIVO: core/voice-neural/build.gradle.kts
 * ================================================================================
 */

plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.serialization)
}

/*
 * Motor TTS neuronal (Piper VITS + sherpa-onnx) y sus modelos.
 *
 * Solo lo usa la edición `creator`. La app del cliente no depende de este módulo:
 * no lleva el AAR nativo ni los ~79 MB de assets de voz.
 */

android {
    namespace = "com.fenix.studio.core.voice.neural"
    compileSdk = 37

    defaultConfig {
        minSdk = 33
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
    implementation(project(":core:accessibility-engines"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
}
