import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.aviatorpredictor"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aviatorpredictorbot"
        minSdk = 24
        targetSdk = 35
        versionCode = 19
        versionName = "RNGV12"
    }

    buildTypes {
        // Use Android Gradle Plugin's automatically generated debug keystore.
        debug {
            // No custom signingConfig: avoids depending on a missing project keystore.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
}
