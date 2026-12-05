pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

val isWindowsHost = System.getProperty("os.name")
    ?.startsWith("Windows", ignoreCase = true) == true

buildCache {
    local {
        // Gradle 9.x can fail while packing local build cache entries on Windows.
        isEnabled = !isWindowsHost
    }
}

dependencyResolutionManagement {
    // Kotlin/JS adds Node and Yarn distribution repositories per project at configuration time.
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "KnC"
include(":core")
include(":content")
include(":android")
include(":wear")
include(":desktop")
include(":web")
include(":server")
