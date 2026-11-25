# 保留类名/成员名：本应用大量通过反射、Class.forName、Xposed 入口、动态模块加载工作
-dontobfuscate
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# 应用自身与能力模块
-keep class io.github.mangi.eta.** { *; }
-keep class com.dlam.work.** { *; }
-keep class com.eta.workbox.** { *; }
-keep class com.itos.coui.** { *; }

# Kotlin / 协程 / 序列化
-keep class kotlinx.coroutines.** { *; }
-keepclassmembers class kotlinx.serialization.** { *; }
-keep class kotlin.** { *; }
-dontwarn kotlin.**

# Xposed / 热插拔类加载
-keep class de.robv.android.xposed.** { *; }
-keep class io.github.libxposed.** { *; }
-keep class org.lsposed.** { *; }
-keep class com.eta.** { *; }

# Room / SQLite / MMKV / 原生桥
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keepclassmembers class * { @androidx.room.* <methods>; }
-keep class com.tencent.mmkv.** { *; }

# JNI 回调与本地推理
-keepclasseswithmembers class * { native <methods>; }
-keep class com.dlam.duogguf.** { *; }

# AIDL / Parcelable / Serializable
-keep class * implements android.os.Parcelable { *; }
-keepclassmembers class * implements java.io.Serializable { *; }

-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**

# compileOnly 运行时宿主：LSPosed 框架 API、Shizuku、MIUIX 系统接口（打包时不存在属正常）
-dontwarn io.github.libxposed.**
-dontwarn de.robv.android.xposed.**
-dontwarn moe.shizuku.**
-dontwarn android.**
