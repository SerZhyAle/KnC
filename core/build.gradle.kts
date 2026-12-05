import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

val declaredRulesVersion = providers.gradleProperty("knc.rulesVersion").orNull?.toIntOrNull() ?: 1
val declaredContentVersion = providers.gradleProperty("knc.contentVersion").orNull?.toIntOrNull() ?: 1

abstract class GenerateCoreBuildInfoTask : DefaultTask() {
    @get:Input
    abstract val rulesVersion: Property<Int>

    @get:Input
    abstract val contentVersion: Property<Int>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkgDir = outputDir.get().asFile.resolve("com/sza/knc/core")
        pkgDir.mkdirs()
        pkgDir.resolve("CoreBuildInfo.kt").writeText(
            """
            package com.sza.knc.core

            object CoreBuildInfo {
                const val RULES_VERSION: Int = ${rulesVersion.get()}
                const val CONTENT_VERSION: Int = ${contentVersion.get()}
            }
            """.trimIndent() + "\n"
        )
    }
}

val generateCoreBuildInfo = tasks.register<GenerateCoreBuildInfoTask>("generateCoreBuildInfo") {
    rulesVersion.set(declaredRulesVersion)
    contentVersion.set(declaredContentVersion)
    outputDir.set(layout.buildDirectory.dir("generated/kncCore/commonMain/kotlin"))
}

kotlin {
    android {
        namespace = "com.sza.knc.core"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdkAndroid.get().toInt()
        withHostTest {}

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    js {
        browser()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateCoreBuildInfo.flatMap { it.outputDir })
            dependencies {
                api(project(":content"))
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
