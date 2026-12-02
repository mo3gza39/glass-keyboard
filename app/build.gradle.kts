import java.util.Properties

val versions = Properties().apply { rootProject.file("versions.properties").inputStream().use { load(it) } }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.glass.keyboard"
    compileSdk = 35
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.glass.keyboard"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // GIF search key: from local.properties (git-ignored) or the GIPHY_API_KEY environment variable; never committed.
        val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
        val giphyKey = localProps.getProperty("giphy.key") ?: System.getenv("GIPHY_API_KEY") ?: ""
        buildConfigField("String", "GIPHY_KEY", "\"$giphyKey\"")
    }
    signingConfigs {
        // One fixed key so every build (local or GitHub) installs over the previous one.
        create("glass") {
            storeFile = file("glass.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // Two editions of the same keyboard; they install side by side.
    flavorDimensions += "edition"
    productFlavors {
        create("v2") {
            dimension = "edition"
            versionCode = versions.getProperty("v2Code").toInt()
            versionName = versions.getProperty("v2Name")
        }
        create("public") {
            dimension = "edition"
            applicationIdSuffix = ".build"
            versionCode = versions.getProperty("buildNumber").toInt()
            versionName = "Build " + versions.getProperty("buildNumber")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("glass")
        }
    }
    androidResources { noCompress += listOf("txt", "json") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.mlkit:translate:17.0.3")
    // styles for the autofill service's inline suggestions (passwords, cards, addresses) shown in the keyboard
    implementation("androidx.autofill:autofill:1.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
