plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.convoy.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.convoy.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // One fixed key so every new build installs over the previous one.
    // Make your own private key before publishing on the Play Store.
    signingConfigs {
        create("convoy") {
            storeFile = file("convoy.keystore")
            storePassword = "convoy123"
            keyAlias = "convoy"
            keyPassword = "convoy123"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("convoy") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("convoy")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-common:2.8.7")
}
