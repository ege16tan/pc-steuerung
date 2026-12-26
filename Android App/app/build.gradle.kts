import java.io.FileInputStream
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProperties = Properties()
val keystorePropertiesFile = file("keystore.properties")
if (keystorePropertiesFile.exists()) {
    FileInputStream(keystorePropertiesFile).use { keystoreProperties.load(it) }
}
// Opt-in fuer Debug-Builds mit dem Release-Schluessel (z. B. Preview-APK als
// Update ueber die Release-App installieren): -PdebugWithReleaseKey=true.
// Ohne die Property bleibt der Standard-Debug-Schluessel aktiv.
val debugWithReleaseKey =
    (project.findProperty("debugWithReleaseKey") as String?)?.toBoolean() == true

android {
    namespace = "com.example.pcsteuerung"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.pcsteuerung"
        minSdk = 26
        targetSdk = 36
        versionCode = 33
        versionName = "0.22.0"
    }

    signingConfigs {
        create("release") {
            if (keystoreProperties.containsKey("storeFile")) {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            // Nur mit -PdebugWithReleaseKey=true mit dem Release-Schluessel signieren
            // (Preview-APK als Update ueber die Release-App). Standard bleibt Debug-Key.
            if (debugWithReleaseKey && keystoreProperties.containsKey("storeFile")) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
        }
        release {
            // R8-Minifikation + ungenutzte Ressourcen entfernen: kleinere APK,
            // weniger Speicher. Regeln in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3:1.5.0-alpha06")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("com.google.code.gson:gson:2.11.0")
    // QR-Scanner: CameraX + ML Kit. Die alte zxing-CaptureActivity nutzt die
    // Camera1-API, die auf Android 17 (Samsung) nicht mehr zuverlaessig laeuft.
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Lifecycle: Status-Polling nur im Vordergrund (repeatOnLifecycle).
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
