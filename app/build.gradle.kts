plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.chesslab"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.chesslab"
        minSdk = 26
        targetSdk = 34
        versionCode = 100
        versionName = "2.0"
    }
    signingConfigs {
        // NOT a secret: a fixed key in the repo so each build installs over the last one.
        create("ci") { storeFile = file("ci-signing.jks"); storePassword = "chesslab-ci"; keyAlias = "chesslab"; keyPassword = "chesslab-ci" }
    }
    buildTypes {
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("ci"); ndk { abiFilters += "arm64-v8a" } }
        debug { applicationIdSuffix = ".debug"; signingConfig = signingConfigs.getByName("ci"); ndk { abiFilters += "x86_64" } }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // The networks are read straight out of the APK, so they must not be compressed.
    androidResources { noCompress += "onnx" }
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/libstockfish.so" } }
    testOptions { unitTests.all { it.maxHeapSize = "2g"; it.testLogging { showStandardStreams = true; setExceptionFormat("full") } } }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.22.0")
}
