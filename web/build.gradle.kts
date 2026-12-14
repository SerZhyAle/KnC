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

abstract class GenerateWebServiceWorkerTask : DefaultTask() {
    @get:Input
    abstract val appVersion: Property<String>

    @get:Input
    abstract val contentManifestHash: Property<String>

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val staticResourcesDir: DirectoryProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val contentResourcesDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val outDir = outputDir.get().asFile
        outDir.mkdirs()

        val staticRoot = staticResourcesDir.get().asFile
        val contentRoot = contentResourcesDir.get().asFile

        val precache = linkedSetOf("./", "web.js")
        staticRoot.walkTopDown()
            .filter { it.isFile && it.name != "sw.js" && !it.name.endsWith(".map") }
            .map { it.relativeTo(staticRoot).invariantSeparatorsPath }
            .sorted()
            .forEach { precache.add(it) }

        contentRoot.walkTopDown()
            .filter { it.isFile && it.name != ".gitkeep" && !it.name.endsWith(".map") }
            .map { it.relativeTo(contentRoot).invariantSeparatorsPath }
            .sorted()
            .forEach { precache.add(it) }

        val cacheName = "knc-web-${appVersion.get()}-${contentManifestHash.get().take(8)}"
        val urlsJson = precache.joinToString(",\n    ") { "\"$it\"" }

        val swScript = """
            // Generated by :web:generateWebServiceWorker. Do not edit by hand.
            const CACHE_NAME = "$cacheName";
            const CACHE_PREFIX = "knc-web-";
            const PRECACHE_URLS = [
                $urlsJson
            ];

            self.addEventListener("install", (event) => {
                event.waitUntil(
                    caches.open(CACHE_NAME).then((cache) => cache.addAll(PRECACHE_URLS))
                );
            });

            self.addEventListener("activate", (event) => {
                event.waitUntil(
                    caches.keys()
                        .then((keys) => Promise.all(
                            keys
                                .filter((key) => key.startsWith(CACHE_PREFIX) && key !== CACHE_NAME)
                                .map((key) => caches.delete(key))
                        ))
                        .then(() => self.clients.claim())
                );
            });

            self.addEventListener("message", (event) => {
                if (event.data && event.data.type === "SKIP_WAITING") {
                    self.skipWaiting();
                }
            });

            self.addEventListener("fetch", (event) => {
                const request = event.request;
                if (request.method !== "GET") {
                    return;
                }
                const url = new URL(request.url);
                if (url.origin !== self.location.origin) {
                    return;
                }
                const scope = self.registration.scope;
                if (!url.href.startsWith(scope)) {
                    return;
                }

                if (request.mode === "navigate") {
                    const indexUrl = new URL("index.html", scope).href;
                    event.respondWith(
                        caches.match(indexUrl, { ignoreSearch: true })
                            .then((cached) => cached || caches.match(scope, { ignoreSearch: true }))
                            .then((cached) => cached || fetch(request))
                    );
                    return;
                }

                event.respondWith(
                    caches.match(request, { ignoreSearch: true }).then((cached) => {
                        if (cached) {
                            return cached;
                        }
                        return fetch(request).then((response) => {
                            if (response && response.ok && response.type === "basic") {
                                const copy = response.clone();
                                caches.open(CACHE_NAME).then((cache) => cache.put(request, copy)).catch(() => {});
                            }
                            return response;
                        });
                    })
                );
            });
        """.trimIndent() + "\n"

        outDir.resolve("sw.js").writeText(swScript)
    }
}

val generateWebServiceWorker = tasks.register<GenerateWebServiceWorkerTask>("generateWebServiceWorker") {
    appVersion.set(stampedAppVersion)
    contentManifestHash.set(stampedContentManifestHash)
    staticResourcesDir.set(layout.projectDirectory.dir("src/jsMain/resources"))
    contentResourcesDir.set(layout.dir(syncWebContentResources.map { it.destinationDir }))
    outputDir.set(layout.buildDirectory.dir("generated/kncWebSw/jsMain/resources"))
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
            resources.srcDir(generateWebServiceWorker.flatMap { it.outputDir })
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
