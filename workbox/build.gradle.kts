plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

android {
    namespace = "com.eta.workbox"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        // 新应用：与旧 Eta Duo 包隔离，可并存安装
        applicationId = "com.eta.workbox.dlam"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.2.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("release") {
            storeFile = project.file("../MOYUN.jks")
            storePassword = "DLAM For 2026"
            keyAlias = "moyun by dlam"
            keyPassword = "DLAM For 2026"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            // 体积收敛：R8 收缩 + 资源压缩（保留类名，避免反射/动态加载被改名破坏）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
        resources {
            merges += "META-INF/xposed/*"
            excludes += "META-INF/*.kotlin_module"
        }
    }

    lint {
        // release 打包不因 lint 阻断，也避免 lintVital 长任务
        checkReleaseBuilds = false
        abortOnError = false
    }

    androidResources {
        localeFilters += listOf("en", "b+zh+Hans", "b+zh+Hant")
    }
}

dependencies {
    // 全部核心能力（对话 / 模型 / 终端 / 提权 / 语音 / QQ 机器人 / 工具集）
    implementation(project(":eta-core"))
    implementation(project(":toolbox"))
    implementation(project(":moyun-ui"))

    // COUI-Kit：直接引用 Maven Central AAR，底栏/主题/文字全部走官方组件
    implementation(libs.coui)
    implementation(platform("androidx.compose:compose-bom-alpha:2026.08.01"))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    implementation(libs.compose.animation)
    implementation(libs.material3)
    implementation(libs.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
