// 可移植版 noticeflow-sdk 模块构建脚本（不依赖版本目录 libs.*，任意工程可直接 include）
// 注意：compileSdk 跟随本工程（仅安装 android-37 平台），不低于 33。
plugins {
    id("com.android.library")
    // AGP 9 已内置 Kotlin 支持，无需（也不再允许）显式应用 org.jetbrains.kotlin.android
    id("org.jetbrains.kotlin.plugin.parcelize")
}

android {
    namespace = "com.spark.noticeflow.sdk"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 34
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures { aidl = true }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
