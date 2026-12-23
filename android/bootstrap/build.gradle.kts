plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.ytlauncher.bootstrap"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mit.ytlauncher.bootstrap"
        minSdk = 29
        targetSdk = 36
        versionCode = 15
        versionName = "0.0.1"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("app/ytlauncher.jks")
            storePassword = "ytlauncher"
            keyAlias = "ytlauncher"
            keyPassword = "ytlauncher"
        }
    }

    buildTypes {
        release {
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
    implementation("androidx.core:core:1.13.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
}

// ---------------------------------------------------------------------------
// The dropper wiring: embed the signed payload APK in this app's assets.
//
// Android 13+ only applies "restricted settings" when an app is installed
// with package source LOCAL_FILE or DOWNLOADED_FILE (file managers,
// browsers). Session-based installs — the method app stores use — are never
// restricted. This app installs the payload through a session, so the
// payload's accessibility toggle is never hidden. (The SecuriDropper
// malware technique, used legitimately.)
// ---------------------------------------------------------------------------
val embedPayload = tasks.register<Copy>("embedPayload") {
    dependsOn(":app:assembleRelease")
    from(project(":app").layout.buildDirectory.file("outputs/apk/release/app-release.apk"))
    into(layout.projectDirectory.dir("src/main/assets"))
    rename { "payload.apk" }
}

afterEvaluate {
    tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }
        .configureEach { dependsOn(embedPayload) }
    // The lint report also reads the assets dir; make the ordering explicit.
    tasks.matching { it.name.contains("LintVital") || it.name == "lintVitalRelease" }
        .configureEach { dependsOn(embedPayload) }
    // Belt and suspenders: any task that consumes src/main/assets.
    tasks.matching { it.name.startsWith("generate") && it.name.endsWith("Resources") }
        .configureEach { dependsOn(embedPayload) }
}
