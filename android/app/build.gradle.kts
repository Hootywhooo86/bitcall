plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.bitcall"
    compileSdk = 35
    ndkVersion = "27.3.13750724"

    defaultConfig {
        applicationId = "app.bitcall"
        minSdk = 30 // Android 11+: phones from 2020 on; microphone foreground service type
        targetSdk = 35
        versionCode = (System.getenv("BITCALL_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("BITCALL_VERSION_NAME") ?: "0.1.0-pre"

        // On-device AI engine (llama.cpp + whisper.cpp). 64-bit ARM covers every phone from 2020 on.
        // -PskipNative leaves it out: quick builds that also install on x86_64 emulators.
        if (!project.hasProperty("skipNative")) ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DANDROID_STL=c++_shared", // several .so files share C++ objects (std::string, exceptions)
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DGGML_NATIVE=OFF",
                    // One CPU backend per Arm generation; the best one for the phone is picked at runtime.
                    "-DGGML_BACKEND_DL=ON",
                    "-DGGML_CPU_ALL_VARIANTS=ON",
                )
            }
        }
    }

    if (!project.hasProperty("skipNative")) externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    packaging {
        // ggml dlopen()s its CPU backend variants from the native lib folder, so they must be extracted.
        jniLibs.useLegacyPackaging = true
    }

    // Release signing comes from CI secrets (see .github/workflows/android-prerelease.yml).
    // Without them the release build falls back to the debug key, which is fine for local testing.
    val keystore = System.getenv("BITCALL_KEYSTORE_PATH")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("BITCALL_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("BITCALL_KEY_ALIAS")
            keyPassword = System.getenv("BITCALL_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // This check reports every produceState written "value = withContext(...) { ... }", which does assign the value.
    lint { disable += "ProduceStateDoesNotAssignValue" }

    buildFeatures { compose = true; aidl = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Hearing calls without the speaker, for people who set up Shizuku. Does nothing without it.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Has Android compile the app's code ahead of time (src/main/baseline-prof.txt), so it's smooth from the start.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // the real thing; android.jar only has stubs
}
