plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.retype.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.retype.keyboard"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"
    }

    // A throwaway key, so builds from Android Studio or GitHub install over the APK that came with this
    // project. Create your own private key before publishing.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "retype123"
            keyAlias = "retype"
            keyPassword = "retype123"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    // Keeps the language model uncompressed so it can be memory-mapped instead of loaded into RAM.
    androidResources { noCompress += "lm" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Google Play needs a newer target than this; see README before publishing.
    lint { disable += "ExpiredTargetSdkVersion" }
}

// The app itself uses no third-party libraries.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
