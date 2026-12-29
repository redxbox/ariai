plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.google.devtools.ksp")
    id("androidx.room")
    id("io.sentry.android.gradle")
}

val releaseKeystorePath = System.getenv("ARIAI_RELEASE_KEYSTORE_FILE")
val releaseStorePassword = System.getenv("ARIAI_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = System.getenv("ARIAI_RELEASE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("ARIAI_RELEASE_KEY_PASSWORD")
val releaseSigningInputs = listOf(releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val releaseSigningConfigured = releaseSigningInputs.all { !it.isNullOrBlank() }
require(releaseSigningConfigured || releaseSigningInputs.all { it.isNullOrBlank() }) {
    "Release signing requires a keystore path, store password, key alias, and key password together."
}
if (releaseSigningConfigured) {
    require(file(requireNotNull(releaseKeystorePath)).isFile) { "The configured release keystore file does not exist." }
}

// Store builds: -PariaiStore=myket or -PariaiStore=bazaar. Default "github" keeps the existing direct-download build.
val ariaiStore: String = (findProperty("ariaiStore") as String?)?.trim()?.ifBlank { null } ?: "github"
require(ariaiStore in setOf("github", "myket", "bazaar")) { "ariaiStore must be github, myket, or bazaar." }
val storePackage = when (ariaiStore) {
    "myket" -> "ir.mservices.market"
    "bazaar" -> "com.farsitel.bazaar"
    else -> ""
}
val storeUpdateUri = when (ariaiStore) {
    "myket" -> "myket://check-update?id=com.ariai.app"
    "bazaar" -> "bazaar://details?id=com.ariai.app"
    else -> ""
}
// Presence of -PariaiEmulator opts hosted x86_64 AOSP runs into a matching native ABI.
// Ordinary handheld debug builds remain ARM-only; release builds are unchanged.
val emulatorDebugBuild = providers.gradleProperty("ariaiEmulator").isPresent

android {
    namespace = "com.ariai.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ariai.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "2.3.2-stable"
        manifestPlaceholders["appAuthRedirectScheme"] = "com.ariai.app"
        buildConfigField("String", "STORE", "\"$ariaiStore\"")
        buildConfigField("String", "STORE_PACKAGE", "\"$storePackage\"")
        buildConfigField("String", "UPDATE_URI", "\"$storeUpdateUri\"")
        // Crash reporting DSN comes from CI secret SENTRY_DSN. Anything that is not a plain https
        // ingest URL becomes empty, which disables the SDK entirely.
        val sentryDsn = (System.getenv("SENTRY_DSN") ?: "").trim()
            .takeIf { it.startsWith("https://") && it.contains("ingest") && !it.any { c -> c == '"' || c.isWhitespace() } }
            ?: ""
        buildConfigField("String", "SENTRY_DSN", "\"$sentryDsn\"")

        // Crypto donation details come from CI secrets DONATION_CRYPTO_ADDRESS and
        // DONATION_CRYPTO_NETWORK. Empty means the donate option is hidden in the app.
        val donationAddress = (System.getenv("DONATION_CRYPTO_ADDRESS") ?: "").trim()
            .takeIf { it.length in 20..120 && it.all { c -> c.isLetterOrDigit() } }
            ?: ""
        val donationNetwork = (System.getenv("DONATION_CRYPTO_NETWORK") ?: "").trim()
            .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '(' || it == ')' || it == '/' }
            .take(40)
        buildConfigField("String", "DONATION_CRYPTO_ADDRESS", "\"$donationAddress\"")
        buildConfigField("String", "DONATION_CRYPTO_NETWORK", "\"$donationNetwork\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(requireNotNull(releaseKeystorePath))
                storePassword = requireNotNull(releaseStorePassword)
                keyAlias = requireNotNull(releaseKeyAlias)
                keyPassword = requireNotNull(releaseKeyPassword)
            }
        }
    }

    buildTypes {
        release {
            if (releaseSigningConfigured) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            // Keep handheld debug APKs small, but include x86_64 when CI explicitly targets
            // an AOSP emulator (plain AOSP x86_64 images have no ARM translation layer).
            ndk {
                abiFilters += "arm64-v8a"
                if (emulatorDebugBuild) abiFilters += "x86_64"
            }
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
        }
    }
    lint {
        abortOnError = true
    }
}

room {
    // Keep versioned Room schemas available as the migration baseline.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Core
    implementation("androidx.core:core-ktx:1.12.0")
    // Crash reporting. Only starts when SENTRY_DSN is set and the user has turned it on.
    implementation("io.sentry:sentry-android:8.67.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    
    // Compose BOM
    val composeBom = platform("androidx.compose:compose-bom:2026.06.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    
    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.6")
    
    // Lifecycle & ViewModel
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")
    
    // Room
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    
    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.0.0")
    
    // Networking
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    
    // Media3 player for in-app video playback with controls.
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    
    // QR Code: gallery decoding plus live CameraX/ML Kit scanning.
    implementation("com.google.zxing:core:3.5.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    // Local PDF OCR and selectable-text extraction; DOCX parsing uses Android's XML/ZIP APIs.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("net.openid:appauth:0.11.1")
    
    // Type-safe JSON for protocol envelopes and persisted provider/chat models.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    // Android supplies org.json at runtime; this provides its real implementation to JVM unit tests.
    testImplementation("org.json:json:20231013")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Sentry: upload the R8 mapping so release stack traces are readable.
// The upload runs only when SENTRY_AUTH_TOKEN is set (CI release jobs). Without it, the plugin
// only generates the build UUID and nothing leaves the machine.
// The SDK version comes from our own dependency above, so the plugin must not install another one.
sentry {
    val sentryToken = (System.getenv("SENTRY_AUTH_TOKEN") ?: "").trim()
    org.set("ariai-ys")
    projectName.set("ariai")
    authToken.set(sentryToken)
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(sentryToken.isNotEmpty())
    uploadNativeSymbols.set(false)
    includeSourceContext.set(false)
    tracingInstrumentation { enabled.set(false) }
    autoInstallation { enabled.set(false) }
}
