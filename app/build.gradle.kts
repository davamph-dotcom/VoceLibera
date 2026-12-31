import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Firma stabile propria, fuori dal sorgente: keystore + proprietà fuori dal repository
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.davide.vocelibera"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "com.davide.vocelibera"
        minSdk = 26
        targetSdk = 35
        versionCode = 30
        versionName = "2.6.2"
        // Solo arm64: telefoni reali di Davide, APK molto più leggero (ONNX Runtime nativo).
        ndk { abiFilters += "arm64-v8a" }
    }
    flavorDimensions += "edition"
    productFlavors {
        create("pubblica") {
            dimension = "edition"
        }
        create("personale") {
            dimension = "edition"
            // Stessa package/firma: aggiorna sopra la pubblica senza perdere
            // libreria/modelli. OTA GitHub disattivato in questa edizione.
            versionNameSuffix = "-personale"
            // Personale sempre sopra la pubblica: un aggiornamento
            // pubblico da hub/GitHub (vc30) non puo' sovrascriverla e
            // far perdere Strumenti.
            versionCode = 31
        }
    }
    signingConfigs {
        create("stable") {
            storeFile = rootProject.file(signingProps.getProperty("storeFile", "keystore.jks"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("stable") }
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("stable")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Lint non disponibile offline in questo ambiente: build release senza lint vital.
    lint { checkReleaseBuilds = false; abortOnError = false }
    packaging {
        jniLibs { useLegacyPackaging = false }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // Motore IA locale: ONNX Runtime Android (CPU/XNNPACK/NNAPI), MIT.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // QR configurazione server (generazione + lettura da foto/galleria), Apache 2.0.
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
