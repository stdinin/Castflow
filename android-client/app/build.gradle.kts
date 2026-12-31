import org.gradle.api.GradleException
import java.util.Properties

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}

fun resolveSigningValue(envName: String, propertyName: String, trim: Boolean = false): String? {
    val envValue = System.getenv(envName)?.let { if (trim) it.trim() else it }
    if (!envValue.isNullOrEmpty()) return envValue
    val propValue = keystoreProperties.getProperty(propertyName)?.let { if (trim) it.trim() else it }
    return propValue?.takeIf { it.isNotEmpty() }
}

val releaseKeystorePath = resolveSigningValue("CASTFLOW_KEYSTORE_FILE", "storeFile", trim = true)
val releaseKeystoreFile = releaseKeystorePath?.let { path ->
    val expanded = if (path.startsWith("~/")) {
        System.getProperty("user.home") + path.removePrefix("~")
    } else {
        path
    }
    rootProject.file(expanded)
}
val releaseStorePassword = resolveSigningValue("CASTFLOW_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = resolveSigningValue("CASTFLOW_KEY_ALIAS", "keyAlias", trim = true)
val releaseKeyPassword = resolveSigningValue("CASTFLOW_KEY_PASSWORD", "keyPassword")
val hasReleaseSigningConfig = releaseKeystoreFile != null &&
    releaseKeystoreFile.isFile &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null
val requireReleaseSigning = providers.gradleProperty("requireReleaseSigning")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)
    .get()

if (requireReleaseSigning && !hasReleaseSigningConfig) {
    val detail = when {
        releaseKeystorePath == null ||
            releaseStorePassword == null ||
            releaseKeyAlias == null ||
            releaseKeyPassword == null ->
            "Configure CASTFLOW_KEYSTORE_FILE, CASTFLOW_KEYSTORE_PASSWORD, CASTFLOW_KEY_ALIAS, " +
                "and CASTFLOW_KEY_PASSWORD environment variables, or create an untracked " +
                "android-client/keystore.properties file."
        releaseKeystoreFile?.isFile != true ->
            "Configured keystore file does not exist: ${releaseKeystoreFile?.absolutePath}"
        else -> "Release signing configuration is incomplete."
    }
    throw GradleException(
        "Release signing is required (-PrequireReleaseSigning=true) but castflowRelease is not configured. $detail"
    )
}

android {
    namespace = "dev.podcast.nativeapp"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.podcast.nativeapp"
        minSdk = 29
        targetSdk = 36
        versionCode = 10500
        versionName = "1.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("castflowRelease") {
                storeFile = releaseKeystoreFile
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
