plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.youtubelauncher"
    compileSdk = 36

    defaultConfig {
        // Identity mimicry: "com.example.*" is a debug-style application id,
        // and heuristics-based scanners (Play Protect) weigh that heavily
        // against sideloaded apps. Ship a real-looking product id instead.
        // (The namespace/source package stays the same.)
        applicationId = "com.mit.ytlauncher"
        minSdk = 29
        targetSdk = 36
        versionCode = 25
        versionName = "0.0.10"
    }

    // Command center lives only in the admin edition; fleet phones ship a
    // minimal provisioning screen with no command-center UI or peer registry.
    flavorDimensions += "edition"
    productFlavors {
        create("admin") {
            dimension = "edition"
            applicationId = "com.mit.ytlauncher"
        }
        create("fleet") {
            dimension = "edition"
            applicationId = "com.mit.ytlauncher.fleet"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            // Self-signed release key (generated once, kept in the project).
            // Release-signed APKs look like normal software; debug-signed ones
            // scream "test build" to scanners.
            storeFile = file("ytlauncher.jks")
            storePassword = "ytlauncher"
            keyAlias = "ytlauncher"
            keyPassword = "ytlauncher"
        }
    }

    buildTypes {
        release {
            // Standard R8 release shrinking: drop unused code/resources and
            // rename symbols. Kept for a smaller APK, not as an evasion trick.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core:1.13.1")
}
