plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

val releaseKeystore = System.getenv("CASTFLOW_KEYSTORE_FILE")
val releaseStorePassword = System.getenv("CASTFLOW_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("CASTFLOW_KEY_ALIAS")
val releaseKeyPassword = System.getenv("CASTFLOW_KEY_PASSWORD")

android {
    namespace = "dev.podcast.nativeapp"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.podcast.nativeapp"
        minSdk = 29
        targetSdk = 36
        versionCode = 10400
        versionName = "1.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (releaseKeystore != null && releaseStorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null) {
            create("castflowRelease") {
                storeFile = file(releaseKeystore)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.findByName("castflowRelease") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("performance") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            matchingFallbacks += listOf("release")
        }
        create("profileLab") {
            initWith(getByName("performance"))
            applicationIdSuffix = ".profilelab"
            isDebuggable = true // Allow local inspection of the system's private profiling output with run-as.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging {
        jniLibs {
            // Prefer the locally built KleidiAI-free ONNX Runtime on ARM.
            pickFirsts += setOf(
                "lib/arm64-v8a/libonnxruntime.so",
                "lib/armeabi-v7a/libonnxruntime.so"
            )
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.9.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.9.2")
    implementation("dev.chrisbanes.haze:haze:1.3.1")
    implementation("androidx.palette:palette-ktx:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    // Align Lifecycle with the version selected by Activity Compose.
    implementation("androidx.lifecycle:lifecycle-runtime-compose")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("ai.moonshine:moonshine-voice:0.1.5")
}
