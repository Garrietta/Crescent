import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The build number is what the in-app updater compares. Builds of main count up by themselves;
// a preview names the build it sits on, so either can be installed over the other.
val preview = System.getenv("CRESCENT_PREVIEW") != null
val buildNumber = (System.getenv("CRESCENT_BUILD") ?: System.getenv("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 1

android {
    namespace = "com.garrietta.crescent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.garrietta.crescent"
        minSdk = 31
        targetSdk = 35
        versionCode = buildNumber
        versionName = if (preview) "0.2.$buildNumber-preview" else "0.2.$buildNumber"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // One fixed signing key for sideloaded builds, so every new APK installs over the last one.
    // It is public, which is a known weakness: see docs/redesign/AUDIT.md, C1.
    signingConfigs {
        create("sideload") {
            storeFile = file("crescent-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("sideload")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.autofill:autofill:1.1.0")
    // Hands src/main/baseline-prof.txt to Android after a sideload, so the keyboard is compiled
    // ahead of time instead of warming up on every cold start.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    testImplementation("junit:junit:4.13.2")
    // Emulator tests: the real keyboard driven by touch (see tools/emulator/run.sh)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
