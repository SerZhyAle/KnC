import org.gradle.api.tasks.JavaExec
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// The leaderboard server uses the JDK built-in HTTP server (com.sun.net.httpserver) and the
// shared JVM rules from :core; it adds no external HTTP or serialization dependency.

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":core"))
    testImplementation(kotlin("test"))
}

tasks.register<JavaExec>("exportRung2Transcripts") {
    group = "verification"
    description = "Exports deterministic GAME-LEADERBOARD 0.1 rung-2 engine replay transcripts, server verdicts, manifest.json, and PROVENANCE.txt."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.sza.knc.server.Rung2TranscriptExporterKt")
    val defaultOutDir = layout.buildDirectory.dir("game-leaderboard/v1-rung2").get().asFile.absolutePath
    val outDir = providers.gradleProperty("knc.rung2Out").orElse(defaultOutDir).get()
    args("--out", outDir, "--command", "./gradlew :server:exportRung2Transcripts")
}
