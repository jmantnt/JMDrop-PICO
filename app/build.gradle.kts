plugins {
    id("com.android.application")
}

android {
    namespace = "top.jman.jmdrop"
    compileSdk = 35

    defaultConfig {
        applicationId = "top.jman.jmdrop"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // No release signingConfig on purpose: PICO VibeLab signs the APK itself.
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
