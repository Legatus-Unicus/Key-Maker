plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.keymaker"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.keymaker"
        minSdk = 24
        targetSdk = 34
        versionCode = 53
        versionName = "7.1"
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
