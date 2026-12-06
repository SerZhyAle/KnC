import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

apply(from = rootProject.file("gradle/build-version-stamp.gradle.kts"))

val stampedVersionName = extra["kncAndroidVersionName"] as String
val stampedVersionCode = extra["kncAndroidVersionCode"] as Int
val stampedRulesVersion = extra["kncRulesVersion"] as Int
val stampedContentVersion = extra["kncContentVersion"] as Int
val stampedContentManifestHash = extra["kncContentManifestHash"] as String
val publicSurfacesLive = providers.gradleProperty("knc.publicSurfacesLive").orNull.equals("true", ignoreCase = true)
val leaderboardEnabled = (providers.gradleProperty("knc.android.leaderboardEnabled").orNull
    ?: providers.gradleProperty("knc.leaderboardEnabled").orNull).equals("true", ignoreCase = true)
val leaderboardBaseUrl = (providers.gradleProperty("knc.leaderboardBaseUrl").orNull ?: "").trim()

val externalSigningPropsPath = providers.gradleProperty("knc.signingProperties").orNull
    ?: System.getenv("KNC_SIGNING_PROPERTIES")

android {
    namespace = "com.sza.knc.android"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.sza.knc"
        minSdk = libs.versions.minSdkAndroid.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = stampedVersionCode
        versionName = stampedVersionName

        buildConfigField("int", "RULES_VERSION", stampedRulesVersion.toString())
        buildConfigField("int", "CONTENT_VERSION", stampedContentVersion.toString())
        buildConfigField("String", "CONTENT_MANIFEST_HASH", "\"$stampedContentManifestHash\"")
        buildConfigField("boolean", "PUBLIC_SURFACES_LIVE", publicSurfacesLive.toString())
        buildConfigField("boolean", "LEADERBOARD_ENABLED", leaderboardEnabled.toString())
        buildConfigField("String", "LEADERBOARD_BASE_URL", "\"$leaderboardBaseUrl\"")
    }

    signingConfigs {
        if (!externalSigningPropsPath.isNullOrBlank()) {
            val propsFile = File(externalSigningPropsPath).canonicalFile
            val repoRoot = rootProject.projectDir.canonicalFile
            val secretsDir = File(repoRoot, ".secrets").canonicalFile
            val insideRepo = propsFile.path.startsWith(repoRoot.path + File.separator)
            val insideSecrets = propsFile.path.startsWith(secretsDir.path + File.separator)
            if (insideRepo && !insideSecrets) {
                throw GradleException("Signing properties must stay outside tracked repo tree: ${propsFile.path}")
            }
            if (!propsFile.isFile) {
                throw GradleException("Signing properties file not found: ${propsFile.path}")
            }
            val signingProps = Properties().apply { propsFile.inputStream().use(::load) }
            val requiredKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
            val missing = requiredKeys.filter { signingProps.getProperty(it).isNullOrBlank() }
            if (missing.isNotEmpty()) {
                throw GradleException("Signing properties missing keys: ${missing.joinToString(", ")}")
            }
            create("release") {
                storeFile = File(signingProps.getProperty("storeFile").trim())
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias").trim()
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".android.dev"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":content"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.google.material)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
