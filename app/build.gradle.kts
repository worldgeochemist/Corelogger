import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.coremag.logger"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.coremag.logger"
        minSdk = 26
        targetSdk = 34
        // Every GitHub build gets a new, higher version so each release APK can be uploaded to Bazaar.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        versionCode = if (run != null) 100 + run else 3
        versionName = if (run != null) "1.2.$run" else "1.2.0"
    }
    // Release signing key. Read from keystore.properties in the project root (kept in the private repo),
    // or from CM_KEYSTORE* environment variables (GitHub secrets) when those are set.
    val props = Properties()
    val propsFile = rootProject.file("keystore.properties")
    if (propsFile.exists()) propsFile.inputStream().use { props.load(it) }
    val envKs = System.getenv("CM_KEYSTORE")
    val ksFile = when {
        !envKs.isNullOrBlank() && file(envKs).exists() -> file(envKs)
        props.getProperty("storeFile") != null -> rootProject.file(props.getProperty("storeFile"))
        else -> null
    }
    if (ksFile != null && ksFile.exists()) {
        val fromEnv = !envKs.isNullOrBlank() && file(envKs).exists()
        signingConfigs.create("release") {
            storeFile = ksFile
            storePassword = if (fromEnv) System.getenv("CM_KEYSTORE_PASSWORD") else props.getProperty("storePassword")
            keyAlias = if (fromEnv) System.getenv("CM_KEY_ALIAS") else props.getProperty("keyAlias")
            keyPassword = if (fromEnv) System.getenv("CM_KEY_PASSWORD") else props.getProperty("keyPassword")
            enableV1Signing = true
            enableV2Signing = true
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Cafe Bazaar and other stores reject the debug key, so the release build must use the release key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isDebuggable = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // Cafe Bazaar in-app billing / subscriptions
    implementation("com.github.cafebazaar.Poolakey:poolakey:2.2.0")
}
