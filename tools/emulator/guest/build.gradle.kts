plugins {
    id("com.android.application") version "8.7.3"
}

android {
    namespace = "com.garrietta.guest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.garrietta.guest"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.autofill:autofill:1.1.0")
}
