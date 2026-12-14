plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rimupixel.ordis"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.rimupixel.ordis"
        minSdk = 26
        targetSdk = 34
        versionCode = 24
        versionName = "0.12.4"
    }

    // Llave fija: cada build del CI sale firmada igual, así se actualiza encima sin desinstalar.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/ordis-debug.p12")
            storePassword = "ordisdebug"
            keyAlias = "ordis"
            keyPassword = "ordisdebug"
            storeType = "pkcs12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.activity:activity-ktx:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
