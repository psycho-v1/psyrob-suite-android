import java.util.Properties

plugins {
    id("com.android.application") version "8.13.0"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

// Release signing: keystore path, password file and alias come from signing.properties or the environment (never committed).
val signing = Properties().apply { rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
fun sig(key: String, env: String): String? = signing.getProperty(key) ?: System.getenv(env)

android {
    namespace = "com.psyrob.suite"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.psyrob.suite"
        targetSdk = 35
        versionName = "2.0"
        // pure Kotlin/Java (no native code), so one build runs on 64-bit and 32-bit ARM phones alike
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Two builds from the same code, same app id (one wallet): Android 10+ and Android 7-9. On Google Play both bundles
    // go in the same release and Play gives each phone the right one; the newer build has the higher version code.
    flavorDimensions += "android"
    productFlavors {
        create("modern") {
            dimension = "android"
            minSdk = 29          // Android 10 and newer
            versionCode = 9
        }
        create("legacy") {
            dimension = "android"
            minSdk = 24          // Android 7, 8 and 9
            maxSdk = 28
            versionCode = 8
            versionNameSuffix = " (Android 7-9)"
        }
    }

    // App Bundles for Google Play: Play makes the per-device APKs (screen density, language). No per-phone builds.
    bundle {
        abi { enableSplit = true }
        density { enableSplit = true }
        language { enableSplit = false }   // keep every language in each install, so in-app text never goes missing
    }

    signingConfigs {
        create("release") {
            val store = sig("storeFile", "KEYSTORE")
            if (store != null) {
                storeFile = file(store)
                storePassword = sig("storePasswordFile", "KEYSTORE_PASS_FILE")?.let { file(it).readText().trim() } ?: sig("storePassword", "KEYSTORE_PASS")
                keyAlias = sig("keyAlias", "KEY_ALIAS") ?: "psyminer"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (sig("storeFile", "KEYSTORE") != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") } }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/") } } }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(bom)
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("com.google.zxing:core:3.5.3")

    // screenshot checks of the Compose screens on the JVM (not part of the APK)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
