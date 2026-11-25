plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.compose)
}

// 墨云工具箱（原 MoYun-Workbox 应用）以 Android Library 形式并入 Eta Duo，
// 与宿主共用同一 APK / 进程，入口由 Eta Duo 的设置页拉起 com.dlam.work.MainActivity。
android {
    namespace = "com.dlam.work"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 34
        buildConfigField("String", "VERSION_NAME", "\"3.1.7\"")
        buildConfigField("int", "VERSION_CODE", "15")
        consumerProguardFiles("proguard-rules.pro")
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // 与宿主同一 Compose 基线（material3 1.4.0 / compose-ui 1.10.x）
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.material3)
    implementation(libs.material.icons.extended)
    implementation(libs.activity.compose)

    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation(libs.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    implementation(project(":moyun-ui"))
    implementation(project(":noticeflow-sdk"))
}
