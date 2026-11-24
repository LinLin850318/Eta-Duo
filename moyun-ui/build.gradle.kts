plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.moyun.ui"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api("androidx.compose.ui:ui:1.10.3")
    api("androidx.compose.ui:ui-graphics:1.10.3")
    api("androidx.compose.foundation:foundation:1.10.3")
    api(libs.material3)
    api(libs.material.icons.extended)
    api(libs.activity.compose)
    api("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    api("androidx.lifecycle:lifecycle-viewmodel:2.11.0")
    api("androidx.savedstate:savedstate-ktx:1.2.1")
    api(libs.kotlinx.coroutines.android)
}
