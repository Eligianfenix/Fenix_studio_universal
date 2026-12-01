/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 01:15:00 -03:00
 * ARCHIVO: core/export/build.gradle.kts
 * ================================================================================
 */

plugins {
    alias(libs.plugins.kotlin.jvm)
}

/*
 * Escritura de documentos (DOCX/PDF paginado) sin motor de extracción.
 *
 * Es Kotlin puro a propósito: lo usa la app del cliente para exportar material
 * procesado a PDF/DOCX de solo lectura, y no debe arrastrar PDFBox ni ML Kit.
 */

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}
