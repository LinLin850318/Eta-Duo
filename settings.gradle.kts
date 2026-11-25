pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("/tmp/eta-m2") }
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
        // 金标联盟 SharedView Kit（一镜到底/无缝动画）公开 Nexus，免鉴权；仅收纳 gsai.sdk 组
        maven {
            url = uri("http://nexus.itgsa.com:5566/repository/sharedViewKit/")
            setAllowInsecureProtocol(true)
            content { includeGroup("gsai.sdk") }
        }
    }
}

rootProject.name = "Eta"
include(":eta-core")
include(":workbox")
include(":noticeflow-sdk")
include(":toolbox")
include(":moyun-ui")
