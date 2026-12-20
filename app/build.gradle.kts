import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Secrets and per-device settings live in local.properties (git-ignored), never in source.
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun localProp(key: String, default: String = ""): String =
    (localProps.getProperty(key) ?: default).trim().replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.codaholics.visionstick"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.codaholics.visionstick"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GEMINI_API_KEY", "\"${localProp("GEMINI_API_KEY")}\"")
        buildConfigField("String", "GEMINI_MODEL", "\"${localProp("GEMINI_MODEL", "gemini-flash-latest")}\"")
        buildConfigField("String", "EMERGENCY_PHONE", "\"${localProp("EMERGENCY_PHONE")}\"")
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    androidResources {
        // Keep the TFLite model uncompressed so it can be memory-mapped.
        noCompress += "tflite"
    }
}

dependencies {

    // --- Core Android ---
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.activity)
    implementation(libs.constraintlayout)

    // --- Camera (CameraX) ---
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)

    // --- On-device obstacle detection (TensorFlow Lite) ---
    implementation(libs.tflite.task.vision)
    implementation(libs.tflite.support)

    // --- Scene description (Gemini) ---
    implementation(libs.generativeai)
    implementation(libs.guava)

    // --- Tests ---
    testImplementation(libs.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
}
