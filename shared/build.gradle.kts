/**
 * 跨平台共享模块：存放与平台无关的纯 Kotlin 业务逻辑（领域模型、txt 分章、
 * 书中搜索、分页排版算法），Android 端通过 project(":shared") 依赖，
 * 后续可按需增加 iOS / Desktop 等目标。
 */
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    android {
        namespace = "com.tangjx.ebook.shared"
        compileSdk = 35
        minSdk = 24
        withHostTest {}
    }
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
        }
        // HTML 解析（Jsoup）与字符编码解码均为 JVM 系能力，androidMain/jvmMain 共用
        val jvmAndAndroidMain by creating {
            dependsOn(getByName("commonMain"))
            dependencies {
                implementation("org.jsoup:jsoup:1.15.4")
            }
        }
        getByName("androidMain").dependsOn(jvmAndAndroidMain)
        getByName("jvmMain").dependsOn(jvmAndAndroidMain)
    }
}
