plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

android {
    buildFeatures { aidl = true }
    namespace = "io.github.mangi.eta"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    ndkVersion = libs.versions.ndk.get()

    // 从源码构建本地推理原生库：llama.cpp（GGUF 后端）+ libduogguf（JNI 桥）
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    defaultConfig {
        // AI工具箱：全新单模块应用工程（无独立壳、无跨进程拉起旧页面）
        applicationId = "com.dlam.work"
        minSdk = 34
        targetSdk = 37
        versionCode = 17
        versionName = "3.1.9"
        externalNativeBuild {
            cmake {
                // 链接期剥离符号：llama.cpp/ggml 未剥离时单库可达 30MB+
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DCMAKE_SHARED_LINKER_FLAGS_RELEASE=-Wl,--strip-all",
                    "-DCMAKE_SHARED_LINKER_FLAGS_RELWITHDEBINFO=-Wl,--strip-all",
                )
            }
        }
        buildConfigField("String", "VERSION_NAME", "\"3.1.8\"")
        buildConfigField("int", "VERSION_CODE", "16")
        // 本地推理原生库（llama.cpp / libduogguf）仅编 arm64-v8a；ONNX Runtime 由 AAR 覆盖全架构。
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
            // 体积收敛：native 已在链接期剥离符号，这里再开 R8 + 资源压缩（保留类名）
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            isPseudoLocalesEnabled = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        // 【16KB 页大小支持】不压缩/不解压 .so，使 AGP 按 16KB 页对齐 native 库。
        jniLibs {
            useLegacyPackaging = false
            keepDebugSymbols += setOf("**/libproot_exec.so", "**/libproot_loader.so", "**/libeta_pty.so")
            // 工具箱主界面不加载本地大模型推理后端：剔除 ONNX Runtime / llama / omp / safetensors
            // 原生库，对应后端在缺失时由 DuoLocalEngine 的 runCatching 降级为不可用，不影响工具箱功能。
            excludes += setOf(
                "**/libonnxruntime.so",
                "**/libonnxruntime4j_jni.so",
                "**/libllama.so",
                "**/libomp.so",
                "**/libsafetensors.so"
            )
        }
        resources {
            // 合并 Xposed 模块声明，避免 release 裁剪后模块入口失效
            merges += "META-INF/xposed/*"
            // 仅排除会引发打包冲突的签名/版本元数据，避免误伤 Compose 资源
            excludes += "META-INF/*.kotlin_module"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/io.netty.versions.properties"
            // 本地大模型分词器随推理后端一并剔除
            excludes += "assets/tokenizers/**"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(libs.commons.compress)
    implementation(libs.xz)
    // Shizuku：无 Root 时的 shell(adb) 级降级提权（provider 负责接收 Shizuku App 下发的 binder）
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    // JSch：远程主机 SSH 连接（远程 DSH/DSH 引擎主机、远程命令与端口转发）
    implementation(libs.jsch)
    compileOnly(libs.libxposed.api)
    // UI 侧 RemotePreferences 写入桥：通过 XposedService 将配置提交到 LSPosed 数据库；
    // Hook 侧用 XposedInterface.getRemotePreferences 读取当前进程持有的配置缓存。
    implementation(libs.libxposed.service)
    implementation(libs.dexkit)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.material.icons.extended)
    implementation(libs.androidx.navigationevent)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.activity.compose)
    implementation(libs.markdown.renderer)
    implementation(libs.markdown.renderer.m3)
    // markdown-renderer-m3 将 material3 作为 compileOnly，需显式引入以满足运行时依赖
    // 墨云工具箱并入模块（原 MoYun-Workbox 应用）
    implementation(project(":toolbox"))
    implementation(libs.material3)
    // COUI-Kit AAR：与源工程同基线（Compose 1.13.0 / material3 1.5.0 / Kotlin 2.4.21）
    implementation(libs.coui)
    implementation(platform("androidx.compose:compose-bom-alpha:2026.08.01"))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    implementation(libs.compose.animation)
    implementation(libs.hidden.api.bypass)

    // DataStore：Provider / Model 结构化 JSON 与当前选中 ID 等键值
    implementation(libs.datastore.preferences)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // OkHttp：替代 HttpURLConnection，支持 SSE
    implementation(libs.okhttp)
    // Eta Duo：液态玻璃（真实背景模糊，MoYunLog 同款视觉体系）
    implementation(libs.haze)
    // 音乐湖播放内核：Media3 ExoPlayer + MediaSession（后台/锁屏播放）
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    // 大屏 / 折叠屏 / 双屏自适应：窗口尺寸分级 + 折叠姿态（铰链）感知
    implementation("androidx.window:window:1.5.0")
    implementation("androidx.compose.material3:material3-window-size-class:1.5.0")
    implementation(libs.okhttp.sse)

    // Kotlinx Serialization：Provider 设置与运行时配置 JSON
    implementation(libs.kotlinx.serialization.json)

    // ONNX Runtime Mobile：本地推理引擎的 ONNX 后端（覆盖全架构原生库，含 JNI）
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.30.0")

    // Coroutines：显式引入，避免依赖传递版本不确定
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.rx3)

    // ReactiveX(RxJava3)：异步链路响应式化，与协程共存
    implementation(libs.rxjava)
    implementation(libs.rxandroid)
    // 金标联盟 SharedView Kit：一镜到底/无缝动画（免鉴权，运行时按设备能力回退）
    implementation(libs.sharedview.kit)

    // 实况通知（NoticeFlow）对外 SDK：上岛能力桥接（IslandPush）
    implementation(project(":noticeflow-sdk"))

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
}
