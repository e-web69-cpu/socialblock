plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.socialblock"
    compileSdk = 36

    defaultConfig {
        applicationId = "hu.socialock.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 38
        versionName = "1.14.0-beta"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            // v1.13: a release AAB aláíratlanul épül; a feltöltőkulcs nincs a repóban, az aláírás külön történik.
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    // v1.14: QR-beolvasás a Google Play-szolgáltatások beépített felületével (kameraengedély nélkül)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // v1.14: frissítés felajánlása megnyitáskor (Play In-App Updates)
    implementation("com.google.android.play:app-update:2.1.0")
}
