plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.gms.google-services")
}

android {
    namespace = "it.mmaps.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "it.mmaps.app"
        minSdk = 26          // Android 8 o più nuovo (il Samsung A12 ha Android 11-13)
        targetSdk = 36
        versionCode = 20
        versionName = "0.9.9"
        // Solo 32 bit: è quello che usa il Samsung A12 (SM-A125F) e funziona anche sui telefoni a 64 bit.
        // Per provare sul telefono finto del Mac (solo 64 bit): ./gradlew assembleRelease -Pabi=arm64-v8a
        ndk { abiFilters += listOf((project.findProperty("abi") as String?) ?: "armeabi-v7a") }
    }

    buildTypes {
        release {
            // Toglie il codice che l'app non usa: l'app pesa meno.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "regole-r8.pro")
            signingConfig = signingConfigs.getByName("debug")
            // Solo per le prove sul Mac (./gradlew assembleRelease -Pprova): permette la "modalità prova".
            isDebuggable = project.hasProperty("prova")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Le voci (.onnx) non vanno compresse: si leggono più in fretta.
    androidResources { noCompress += listOf("onnx") }
    // I programmi interni (.so) compressi: l'app da scaricare pesa meno.
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    // Schermate
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    // Database (Supabase): accesso e percorsi
    implementation(platform("io.github.jan-tennert.supabase:bom:3.9.0"))
    implementation("io.github.jan-tennert.supabase:auth-kt")
    implementation("io.github.jan-tennert.supabase:postgrest-kt")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")

    // Mappa (MapLibre, con OpenStreetMap)
    implementation("org.maplibre.gl:android-sdk:13.8.0")

    // Notifiche (Firebase)
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")

    // Voce Piper (sherpa-onnx 1.13.8: l'ultima versione con espeak-ng, che serve per l'italiano)
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
}
