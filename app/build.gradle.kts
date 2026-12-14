import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("wuling.vendor-sdk")
}

android {
    namespace = "dev.wuling.essentials"
    compileSdk = 33
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "dev.wuling.essentials"
        minSdk = 24
        targetSdk = 33
        versionCode = 5
        versionName = "0.5.0-debug"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("tools/debug.keystore")
            storePassword = "android"
            keyAlias = "wuling-debug"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    buildFeatures {
        buildConfig = false
    }
    packaging {
        jniLibs.useLegacyPackaging = false
        jniLibs.keepDebugSymbols += "**/*.so"
    }
}

// This migration preserves the existing development-signed product. Do not
// silently publish a debug-key-signed "release" of the extracted proprietary SDK.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_1_8) }
}

dependencies {
    // Runtime annotation classes are already retained in the pinned SDK DEX.
    compileOnly("androidx.annotation:annotation:1.7.1")
    testImplementation("junit:junit:4.13.2")
}
