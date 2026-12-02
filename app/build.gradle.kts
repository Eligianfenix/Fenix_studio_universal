/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: app/build.gradle.kts
 * ================================================================================
 */

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.fenix.studio"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.fenix.studio"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = project.findProperty("VERSION_NAME") as String? ?: "3.0.0"

        ndk {
            // Los teléfonos objetivo son arm64 (Redmi 14C y Moto G77).
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Dos ediciones del mismo código:
    // - student: app pública del cliente. NO incluye el motor de procesamiento.
    // - creator: app privada de la creadora. Incluye motor, procesador y precios.
    flavorDimensions += "edition"
    productFlavors {
        create("student") {
            dimension = "edition"
            applicationId = "com.fenix.studio"
            resValue("string", "app_name", "Fénix Studio")
        }
        create("creator") {
            dimension = "edition"
            applicationId = "com.fenix.studio.creator"
            resValue("string", "app_name", "Fénix Studio Taller")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            isMinifyEnabled = false
        }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
        resValues = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/LICENSE.md"
            excludes += "/META-INF/LICENSE-notice.md"
        }
    }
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
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:security-vault"))
    implementation(project(":core:network-ai"))
    implementation(project(":core:accessibility-engines"))
    implementation(project(":core:mcp-sandbox"))
    implementation(project(":domain"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:home-chat"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:classrooms"))
    implementation(project(":feature:fenix-docs"))
    implementation(project(":feature:community"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.navigation)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)

    // El motor y el procesador existen SOLO en la edición de la creadora.
    // La edición student no los ve ni los empaqueta: la ausencia es la protección.
    "creatorImplementation"(project(":core:document-engine"))
    "creatorImplementation"(project(":feature:processor"))
    "creatorImplementation"(project(":core:voice-neural"))
    // WorkManager solo existe en la edición creadora (cola de procesamiento).
    "creatorImplementation"(libs.androidx.work.runtime.ktx)

    // Room es supertipo de FenixDatabase: el código de la app toca la base directamente
    // en P-06, así que necesita el runtime en el classpath de compilación.
    implementation(libs.room.runtime)

    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter.api)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
}
