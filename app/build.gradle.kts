plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-parcelize")
    // id("com.google.gms.google-services") // enable only if you actually use it
}

android {
    namespace = "com.example.quincyedgepaced"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.quincyedgepaced"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        // If you only deploy to modern phones (S24/S25). Remove if you need x86/emulators.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        release {
            // Dev toggle OFF in release (read via BuildConfig.DEV_FEATURES)
            buildConfigField("boolean", "DEV_FEATURES", "false")

            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Dev toggle ON in debug
            buildConfigField("boolean", "DEV_FEATURES", "true")
            isMinifyEnabled = false
        }
    }

    // AGP 8.x → Java 17
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // If you use java.time on API < 26, uncomment and add desugar dependency below:
        // isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }

    // Keep TFLite files uncompressed so mmap works; Kotlin DSL accepts String or Iterable
    androidResources { noCompress += listOf("tflite", "lite") }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
        // If you see duplicate .so packaging issues, uncomment:
        // jniLibs { useLegacyPackaging = true }
    }

    lint {
        warningsAsErrors = false
        abortOnError = false
    }
}

dependencies {
    // ---- AndroidX / UI ----
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.6")

    // ---- CameraX ----
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-extensions:$camerax") // optional

    // Needed for ProcessCameraProvider.await()
    implementation("androidx.concurrent:concurrent-futures-ktx:1.2.0")

    // ---- Coroutines / Work ----
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // ---- TensorFlow Lite (YOLO runtime) ----
    implementation("org.tensorflow:tensorflow-lite:2.14.0")
    implementation("org.tensorflow:tensorflow-lite-support:0.4.4") // TensorImage, etc.
    implementation("org.tensorflow:tensorflow-lite-gpu:2.14.0")    // optional GPU delegate
    // If you hit “Custom op not found”, uncomment:
    // implementation("org.tensorflow:tensorflow-lite-select-tf-ops:2.14.0")

    // ---- ML Kit (optional) ----
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:barcode-scanning:17.2.0")

    // ---- Google Sign-In / Drive (optional, remove if unused) ----
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("com.google.api-client:google-api-client-android:1.33.2")
    implementation("com.google.api-client:google-api-client-gson:1.33.2")
    implementation("com.google.http-client:google-http-client-android:1.43.3")
    implementation("com.google.http-client:google-http-client-gson:1.43.3")
    implementation("com.google.apis:google-api-services-drive:v3-rev20230815-2.0.0")

    // ---- HTTP stack ----
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.okio:okio:3.9.0")

    // ---- Media (ExoPlayer classic) ----
    implementation("com.google.android.exoplayer:exoplayer:2.19.1")

    // ---- (Optional) Media3 migration (replaces ExoPlayer above) ----
    // val media3 = "1.4.1"
    // implementation("androidx.media3:media3-exoplayer:$media3")
    // implementation("androidx.media3:media3-ui:$media3")

    // // If you enabled coreLibraryDesugaring above:
    // coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    // ---- Tests ----
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
