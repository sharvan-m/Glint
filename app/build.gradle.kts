import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
// The private signing key is never stored in the project. See keystore.properties.example.
val keys = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
// "-Psplit" makes one small file for each processor type.
val split = providers.gradleProperty("split").isPresent

android {
    namespace = "app.glint"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.glint"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true; buildConfig = true }
    if (split) splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }
    else defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } }
    signingConfigs {
        if (keys.isNotEmpty()) create("own") {
            storeFile = file(keys.getProperty("storeFile")); storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias"); keyPassword = keys.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a private key the release build can still be tested, but must not be shared.
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    // Asked for by other libraries in versions with known problems. Object detection can't start without OkHttp, although Glint never goes online.
    constraints {
        implementation("com.google.guava:guava:33.7.2-android")
        implementation("com.squareup.okhttp3:okhttp:4.12.0")
    }
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    for (m in listOf("core", "camera2", "lifecycle", "view"))
        implementation("androidx.camera:camera-$m:1.7.0")
    // Both models are bundled, so finding faces and subjects works offline.
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:object-detection:17.0.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
