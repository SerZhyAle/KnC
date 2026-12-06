import java.io.File
import java.security.MessageDigest
import java.util.Properties
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.bundling.Zip
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    application
}

apply(from = rootProject.file("gradle/build-version-stamp.gradle.kts"))

val stampedAppVersion = extra["kncDesktopVersion"] as String
val stampedPeVersion = extra["kncDesktopPeVersion"] as String
val stampedReleaseTag = extra["kncDesktopReleaseTag"] as String
val stampedRulesVersion = extra["kncRulesVersion"] as Int
val stampedContentVersion = extra["kncContentVersion"] as Int
val stampedContentManifestHash = extra["kncContentManifestHash"] as String
val stampedPublicSurfacesLive = providers.gradleProperty("knc.publicSurfacesLive").orNull.equals("true", ignoreCase = true)
val stampedLeaderboardEnabled = (providers.gradleProperty("knc.desktop.leaderboardEnabled").orNull
    ?: providers.gradleProperty("knc.leaderboardEnabled").orNull).equals("true", ignoreCase = true)
val stampedLeaderboardBaseUrl = (providers.gradleProperty("knc.leaderboardBaseUrl").orNull ?: "").trim()

version = stampedAppVersion

abstract class GenerateDesktopBuildInfoTask : DefaultTask() {
    @get:Input
    abstract val appVersion: Property<String>

    @get:Input
    abstract val peFileVersion: Property<String>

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
        val pkgDir = outputDir.get().asFile.resolve("com/sza/knc/desktop")
        pkgDir.mkdirs()
        pkgDir.resolve("DesktopBuildInfo.kt").writeText(
            """
            package com.sza.knc.desktop

            object DesktopBuildInfo {
                const val APP_VERSION: String = "${appVersion.get()}"
                const val PE_FILE_VERSION: String = "${peFileVersion.get()}"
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

val generateDesktopBuildInfo = tasks.register<GenerateDesktopBuildInfoTask>("generateDesktopBuildInfo") {
    appVersion.set(stampedAppVersion)
    peFileVersion.set(stampedPeVersion)
    releaseTag.set(stampedReleaseTag)
    rulesVersion.set(stampedRulesVersion)
    contentVersion.set(stampedContentVersion)
    contentManifestHash.set(stampedContentManifestHash)
    publicSurfacesLive.set(stampedPublicSurfacesLive)
    leaderboardEnabled.set(stampedLeaderboardEnabled)
    leaderboardBaseUrl.set(stampedLeaderboardBaseUrl)
    outputDir.set(layout.buildDirectory.dir("generated/kncDesktop/kotlin"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

sourceSets {
    main {
        kotlin.srcDir(generateDesktopBuildInfo.flatMap { it.outputDir })
    }
}

application {
    mainClass.set("com.sza.knc.desktop.MainKt")
    applicationName = "knc-desktop"
}

configurations.named("runtimeClasspath") {
    exclude(group = "org.jetbrains.skiko", module = "skiko-awt-runtime-all")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":content"))
    implementation(libs.compose.desktop.windows.x64)
    // Row, Column and PaddingValues: foundation and material keep foundation-layout off their API variant.
    implementation(libs.compose.foundation.layout)
    implementation(libs.jna)
    implementation(libs.jna.platform)
    runtimeOnly(libs.skiko.awt.runtime.windows.x64)
    testImplementation(kotlin("test"))
}

abstract class PackageDesktopAppImageTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    @get:InputDirectory
    abstract val inputDir: DirectoryProperty

    @get:InputFile
    abstract val mainJarFile: RegularFileProperty

    @get:InputFile
    abstract val iconFile: RegularFileProperty

    @get:InputFile
    abstract val noticesFile: RegularFileProperty

    @get:InputFile
    @get:Optional
    abstract val licenseFile: RegularFileProperty

    @get:Input
    abstract val appName: Property<String>

    @get:Input
    abstract val peVersion: Property<String>

    @get:Input
    abstract val mainClassName: Property<String>

    @get:Input
    abstract val appDescription: Property<String>

    @get:Input
    abstract val vendorName: Property<String>

    @get:Input
    @get:Optional
    abstract val configuredJdkHome: Property<String>

    @get:Input
    abstract val jlinkModules: ListProperty<String>

    @get:OutputDirectory
    abstract val outputRootDir: DirectoryProperty

    private fun readReleaseImplementor(releaseFile: File): String {
        if (!releaseFile.isFile) {
            throw GradleException("JDK release file not found: ${releaseFile.absolutePath}")
        }
        val props = Properties().apply {
            releaseFile.bufferedReader(Charsets.UTF_8).use(::load)
        }
        return props.getProperty("IMPLEMENTOR")?.trim()?.removeSurrounding("\"")
            ?: throw GradleException("Missing IMPLEMENTOR in ${releaseFile.absolutePath}")
    }

    // jlink writes only JAVA_VERSION and MODULES into runtime/release (seen with the Oracle and JetBrains JDK 21 jlink, and
    // in the CI app-image of the Temurin 21 runner). The vendor gates of the zip and the MSIX read IMPLEMENTOR back from
    // that file, so the vendor of the already validated source JDK, which the runtime was linked from, is recorded there.
    private fun ensureBundledImplementor(bundledRelease: File, sourceRelease: File) {
        if (!bundledRelease.isFile) {
            throw GradleException("Bundled runtime/release not found: ${bundledRelease.absolutePath}")
        }
        val props = Properties().apply {
            bundledRelease.bufferedReader(Charsets.UTF_8).use(::load)
        }
        if (!props.getProperty("IMPLEMENTOR").isNullOrBlank()) {
            return
        }
        val implementor = readReleaseImplementor(sourceRelease)
        val body = bundledRelease.readText(Charsets.UTF_8)
        val lineEnd = if (body.contains("\r\n")) "\r\n" else "\n"
        val separator = if (body.isEmpty() || body.endsWith("\n")) "" else lineEnd
        bundledRelease.appendText("${separator}IMPLEMENTOR=\"$implementor\"$lineEnd", Charsets.UTF_8)
    }

    private fun validateOpenJdkHome(candidate: File, source: String): File {
        if (!candidate.isDirectory) {
            throw GradleException("Desktop packaging JDK ($source) does not exist: ${candidate.absolutePath}")
        }
        val implementor = readReleaseImplementor(candidate.resolve("release"))
        if (implementor.isBlank() || implementor.contains("Oracle", ignoreCase = true)) {
            throw GradleException(
                "Refusing Oracle JDK ($source: '$implementor') at ${candidate.absolutePath}. " +
                    "Use a non-Oracle OpenJDK 21+ build (for example JetBrains Runtime 21) via -Pknc.desktop.jdk or KNC_DESKTOP_JDK."
            )
        }
        val jpackageExe = candidate.resolve("bin/jpackage.exe")
        if (!jpackageExe.isFile) {
            throw GradleException("Missing bin/jpackage.exe in $source JDK: ${candidate.absolutePath}")
        }
        val jmodsDir = candidate.resolve("jmods")
        if (!jmodsDir.isDirectory) {
            throw GradleException("Missing jmods directory in $source JDK: ${candidate.absolutePath}")
        }
        return candidate
    }

    private fun resolveNonOracleOpenJdk(): File {
        val propertyHome = configuredJdkHome.orNull?.trim()?.takeIf { it.isNotEmpty() }
        if (propertyHome != null) {
            return validateOpenJdkHome(File(propertyHome), "-Pknc.desktop.jdk")
        }
        val envHome = System.getenv("KNC_DESKTOP_JDK")?.trim()?.takeIf { it.isNotEmpty() }
        if (envHome != null) {
            return validateOpenJdkHome(File(envHome), "KNC_DESKTOP_JDK")
        }

        val candidates = mutableListOf<Pair<String, File>>()
        val userJdks = File(System.getProperty("user.home"), ".jdks")
        if (userJdks.isDirectory) {
            userJdks.listFiles { file -> file.isDirectory && file.name.startsWith("jbr-21") }
                ?.sortedByDescending { it.name }
                ?.forEach { candidates += ("user .jdks jbr-21" to it) }
            userJdks.listFiles { file -> file.isDirectory && file.name.contains("21") && !file.name.startsWith("jbr-21") }
                ?.sortedByDescending { it.name }
                ?.forEach { candidates += ("user .jdks 21" to it) }
        }
        listOf(
            "Adoptium" to File("C:\\Program Files\\Eclipse Adoptium"),
            "Microsoft" to File("C:\\Program Files\\Microsoft"),
            "Zulu" to File("C:\\Program Files\\Zulu"),
        ).forEach { (label, root) ->
            if (root.isDirectory) {
                root.listFiles { file -> file.isDirectory && file.name.contains("21") }
                    ?.sortedByDescending { it.name }
                    ?.forEach { candidates += (label to it) }
            }
        }
        System.getenv("JAVA_HOME")?.trim()?.takeIf { it.isNotEmpty() }?.let {
            candidates += ("JAVA_HOME" to File(it))
        }

        val errors = mutableListOf<String>()
        for ((source, dir) in candidates) {
            try {
                return validateOpenJdkHome(dir, source)
            } catch (ex: GradleException) {
                errors += ex.message ?: dir.absolutePath
            }
        }
        throw GradleException(
            "No non-Oracle OpenJDK 21+ with jpackage and jmods found. Checked: ${errors.joinToString("; ")}"
        )
    }

    @TaskAction
    fun packageImage() {
        val jdkHome = resolveNonOracleOpenJdk()
        val jpackageExe = jdkHome.resolve("bin/jpackage.exe")
        val name = appName.get()
        val destRoot = outputRootDir.get().asFile
        val appImageDir = destRoot.resolve(name)
        if (appImageDir.exists() && !appImageDir.deleteRecursively()) {
            throw GradleException("Could not clean previous app-image directory: ${appImageDir.absolutePath}")
        }
        destRoot.mkdirs()

        val stagedMainJar = inputDir.get().asFile.resolve(mainJarFile.get().asFile.name)
        if (!stagedMainJar.isFile) {
            throw GradleException("Staged main jar missing: ${stagedMainJar.absolutePath}")
        }

        execOperations.exec {
            commandLine(
                jpackageExe.absolutePath,
                "--type", "app-image",
                "--dest", destRoot.absolutePath,
                "--input", inputDir.get().asFile.absolutePath,
                "--name", name,
                "--app-version", peVersion.get(),
                "--vendor", vendorName.get(),
                "--description", appDescription.get(),
                "--main-jar", stagedMainJar.name,
                "--main-class", mainClassName.get(),
                "--icon", iconFile.get().asFile.absolutePath,
                "--add-modules", jlinkModules.get().joinToString(","),
                "--jlink-options", "--strip-debug --no-man-pages --no-header-files",
            )
        }

        val launcherExe = appImageDir.resolve("$name.exe")
        if (!launcherExe.isFile) {
            throw GradleException("Expected jpackage launcher missing: ${launcherExe.absolutePath}")
        }
        val bundledRelease = appImageDir.resolve("runtime/release")
        ensureBundledImplementor(bundledRelease, jdkHome.resolve("release"))
        val bundledImplementor = readReleaseImplementor(bundledRelease)
        if (bundledImplementor.isBlank() || bundledImplementor.contains("Oracle", ignoreCase = true)) {
            throw GradleException("Bundled runtime/release has invalid IMPLEMENTOR='$bundledImplementor'.")
        }

        noticesFile.get().asFile.copyTo(appImageDir.resolve("THIRD-PARTY-NOTICES.txt"), overwrite = true)
        if (licenseFile.isPresent) {
            val sourceLicense = licenseFile.get().asFile
            if (sourceLicense.isFile) {
                sourceLicense.copyTo(appImageDir.resolve("LICENSE.txt"), overwrite = true)
            }
        }
    }
}

val desktopAppName = providers.gradleProperty("knc.desktop.appName").orElse("KnC")

val runtimeJarsManifest = layout.buildDirectory.file("packaging/runtime-jars.txt")

val stageDesktopRuntimeJars = tasks.register<Sync>("stageDesktopRuntimeJars") {
    duplicatesStrategy = DuplicatesStrategy.FAIL
    val runtimeClasspathConfig = configurations.named("runtimeClasspath")
    val collisionRenameByPath = mutableMapOf<String, String>()
    from(tasks.named<Jar>("jar"))
    from(runtimeClasspathConfig) {
        eachFile {
            val key = file.toPath().toAbsolutePath().normalize().toString()
            collisionRenameByPath[key]?.let { renamed -> name = renamed }
        }
    }
    into(layout.buildDirectory.dir("packaging/input"))
    outputs.file(runtimeJarsManifest)
    doFirst {
        collisionRenameByPath.clear()
        val artifacts = runtimeClasspathConfig.get().incoming.artifacts.artifacts
        val byFileName = artifacts.groupBy { it.file.name }
        val usedNames = byFileName.filterValues { it.size == 1 }.keys.toMutableSet()
        for ((baseName, group) in byFileName) {
            if (group.size <= 1) continue
            group.forEachIndexed { idx, artifact ->
                val rawPrefix = when (val comp = artifact.id.componentIdentifier) {
                    is ModuleComponentIdentifier -> comp.group
                    is ProjectComponentIdentifier -> comp.projectPath.trim(':').replace(':', '-')
                    else -> "dep"
                }
                val safePrefix = rawPrefix.replace(Regex("[^A-Za-z0-9._-]"), "-").ifBlank { "dep" }
                var candidate = "$safePrefix-$baseName"
                if (!usedNames.add(candidate)) {
                    candidate = "$safePrefix-$idx-$baseName"
                    usedNames.add(candidate)
                }
                val key = artifact.file.toPath().toAbsolutePath().normalize().toString()
                collisionRenameByPath[key] = candidate
            }
        }
    }
    doLast {
        val jarList = destinationDir.listFiles { file -> file.isFile && file.extension.equals("jar", ignoreCase = true) }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
        val listFile = runtimeJarsManifest.get().asFile
        listFile.parentFile.mkdirs()
        listFile.writeText(jarList.joinToString(separator = "\n", postfix = "\n"), Charsets.UTF_8)
    }
}

val packageDesktopAppImage = tasks.register<PackageDesktopAppImageTask>("packageDesktopAppImage") {
    dependsOn(stageDesktopRuntimeJars)
    inputDir.set(layout.buildDirectory.dir("packaging/input"))
    mainJarFile.set(tasks.named<Jar>("jar").flatMap { it.archiveFile })
    iconFile.set(rootProject.layout.projectDirectory.file("assets/identity/knc-desktop.ico"))
    noticesFile.set(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES.txt"))
    val rootLicense = rootProject.layout.projectDirectory.file("LICENSE")
    if (rootLicense.asFile.isFile) {
        licenseFile.set(rootLicense)
    }
    appName.set(desktopAppName)
    peVersion.set(stampedPeVersion)
    mainClassName.set("com.sza.knc.desktop.MainKt")
    appDescription.set("KnC: Kryvavitsa and the Monster - turn-based survival puzzle game")
    vendorName.set("SZA")
    configuredJdkHome.set(providers.gradleProperty("knc.desktop.jdk"))
    jlinkModules.set(
        listOf(
            "java.base",
            "java.desktop",
            "java.logging",
            "java.prefs",
            "java.xml",
            "jdk.localedata",
            "jdk.unsupported",
        )
    )
    outputRootDir.set(layout.buildDirectory.dir("packaging/app-image"))
}

tasks.register<Zip>("packageDesktopPortableZip") {
    dependsOn(packageDesktopAppImage)
    from(packageDesktopAppImage.flatMap { task -> task.outputRootDir.dir(desktopAppName) })
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    archiveFileName.set(desktopAppName.map { name -> "$name-$stampedAppVersion-windows-x64.zip" })
    isReproducibleFileOrder = true
    isPreserveFileTimestamps = false
    doLast {
        val zipFile = archiveFile.get().asFile
        val digest = MessageDigest.getInstance("SHA-256")
        zipFile.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val hex = digest.digest().joinToString(separator = "") { "%02x".format(it) }
        val shaFile = File(zipFile.parentFile, "${zipFile.name}.sha256")
        shaFile.writeText("$hex  ${zipFile.name}\n", Charsets.US_ASCII)
    }
}
