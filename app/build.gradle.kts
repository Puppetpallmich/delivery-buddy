import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Where updates come from: "owner/name" of a public GitHub repository, set in gradle.properties. Blank means off.
val updateRepo = (findProperty("updateRepo") as String?).orEmpty().trim()
require(updateRepo.isEmpty() || Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(updateRepo)) { "updateRepo must look like owner/name" }
val feed = if (updateRepo.isEmpty()) "" else "https://api.github.com/repos/$updateRepo/releases/latest"

android {
    namespace = "app.deliverybuddy"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.deliverybuddy"
        minSdk = 26
        targetSdk = 35
        versionCode = (findProperty("vCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("vName") as String?) ?: "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        buildConfigField("String", "UPDATE_FEED", "\"$feed\"")
        buildConfigField("String", "MATRIX_URL", "\"https://api.heigit.org/openrouteservice/v2/matrix/driving-car\"")
    }

    // Release signing: the key lives outside the source, in ../signing. Never put it in git.
    val keystoreProps = rootProject.file("../signing/keystore.properties")
    signingConfigs {
        if (keystoreProps.exists()) {
            create("release") {
                val p = Properties().apply { keystoreProps.inputStream().use { load(it) } }
                storeFile = keystoreProps.resolveSibling(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
        // Only for testing on the emulator: same key, but reads a fake release and fake drive times from this computer.
        create("updateTest") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("String", "UPDATE_FEED", "\"http://10.0.2.2:8765/latest.json\"")
            buildConfigField("String", "MATRIX_URL", "\"http://10.0.2.2:8765/matrix\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.compose.material:material-icons-core")
    // On-device OCR for scanning address lists from photos (bundled model, works offline).
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
}
