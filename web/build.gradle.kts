import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

apply(from = rootProject.file("gradle/build-version-stamp.gradle.kts"))

val stampedAppVersion = extra["kncWebVersion"] as String
val stampedReleaseTag = extra["kncWebReleaseTag"] as String
val stampedRulesVersion = extra["kncRulesVersion"] as Int
val stampedContentVersion = extra["kncContentVersion"] as Int
val stampedContentManifestHash = extra["kncContentManifestHash"] as String
val stampedPublicSurfacesLive = providers.gradleProperty("knc.publicSurfacesLive").orNull.equals("true", ignoreCase = true)
val stampedLeaderboardEnabled = (providers.gradleProperty("knc.web.leaderboardEnabled").orNull
    ?: providers.gradleProperty("knc.leaderboardEnabled").orNull).equals("true", ignoreCase = true)
val stampedLeaderboardBaseUrl = (providers.gradleProperty("knc.leaderboardBaseUrl").orNull ?: "").trim()

version = stampedAppVersion

abstract class GenerateWebBuildInfoTask : DefaultTask() {
    @get:Input
    abstract val appVersion: Property<String>

    @get:Input
    abstract val releaseTag: Property<String>

    @get:Input
    abstract val rulesVersion: Property<Int>

    @get:Input
    abstract val contentVersion: Property<Int>

    @get:Input
    abstract val contentManifestHash: Property<String>

    @get:Input
    abstract val publicSurfacesLive: Property<Boolean>

    @get:Input
    abstract val leaderboardEnabled: Property<Boolean>

    @get:Input
    abstract val leaderboardBaseUrl: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val pkgDir = outputDir.get().asFile.resolve("com/sza/knc/web")
        pkgDir.mkdirs()
        pkgDir.resolve("WebBuildInfo.kt").writeText(
            """
            package com.sza.knc.web

            object WebBuildInfo {
                const val APP_VERSION: String = "${appVersion.get()}"
                const val RELEASE_TAG: String = "${releaseTag.get()}"
                const val RULES_VERSION: Int = ${rulesVersion.get()}
                const val CONTENT_VERSION: Int = ${contentVersion.get()}
                const val CONTENT_MANIFEST_HASH: String = "${contentManifestHash.get()}"
                const val PUBLIC_SURFACES_LIVE: Boolean = ${publicSurfacesLive.get()}
                const val LEADERBOARD_ENABLED: Boolean = ${leaderboardEnabled.get()}
                const val LEADERBOARD_BASE_URL: String = "${leaderboardBaseUrl.get()}"
            }
            """.trimIndent() + "\n"
        )
    }
}

val generateWebBuildInfo = tasks.register<GenerateWebBuildInfoTask>("generateWebBuildInfo") {
    appVersion.set(stampedAppVersion)
    releaseTag.set(stampedReleaseTag)
    rulesVersion.set(stampedRulesVersion)
    contentVersion.set(stampedContentVersion)
    contentManifestHash.set(stampedContentManifestHash)
    publicSurfacesLive.set(stampedPublicSurfacesLive)
    leaderboardEnabled.set(stampedLeaderboardEnabled)
    leaderboardBaseUrl.set(stampedLeaderboardBaseUrl)
    outputDir.set(layout.buildDirectory.dir("generated/kncWeb/jsMain/kotlin"))
}

val kncWebContentResources by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    add("kncWebContentResources", project(path = ":content", configuration = "kncWebContentResources"))
}

val syncWebContentResources = tasks.register<Sync>("syncWebContentResources") {
    from(kncWebContentResources)
    into(layout.buildDirectory.dir("generated/kncContent/jsMain/resources"))
}

kotlin {
    js {
        browser()
        binaries.executable()
    }

    sourceSets {
        jsMain {
            kotlin.srcDir(generateWebBuildInfo.flatMap { it.outputDir })
            resources.srcDir(syncWebContentResources.map { it.destinationDir })
            dependencies {
                implementation(project(":core"))
                implementation(project(":content"))
            }
        }
        jsTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}
