import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Properties

// Clock-derived version stamping following PACKAGE-VERSIONING (0.11).
// Uses a ValueSource so configuration caching never replays a stale timestamp.
abstract class KncBuildClockValueSource : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHHmm"))
}

val kncSentinelInstant = "2611300000"

fun kncValidateInstant(raw: String): String {
    if (!Regex("^\\d{10}$").matches(raw)) {
        throw GradleException("Invalid -Pknc.stamp='$raw': expected 10 digits yyMMddHHmm.")
    }
    try {
        val formatter = DateTimeFormatter.ofPattern("uuuuMMddHHmm")
            .withResolverStyle(ResolverStyle.STRICT)
        LocalDateTime.parse("20$raw", formatter)
    } catch (ex: Exception) {
        throw GradleException("Invalid calendar instant in -Pknc.stamp='$raw': ${ex.message}", ex)
    }
    return raw
}

fun kncAndroidVersionName(raw: String): String {
    val yy = raw.substring(0, 2)
    val mon = raw.substring(2, 4)
    val dd = raw.substring(4, 6)
    val hh = raw.substring(6, 8)
    val mm = raw.substring(8, 10)
    return "${yy[0]}.${yy[1]}${mon[0]}.${mon[1]}$dd${hh[0]}.${hh[1]}$mm"
}

fun kncAndroidVersionCode(raw: String): Int =
    raw.substring(0, 8).toInt() * 10 + raw.substring(8, 10).toInt() / 10

fun kncWearVersionCode(raw: String): Int =
    raw.substring(0, 8).toInt() * 10 + 6 + raw.substring(8, 10).toInt() / 15

fun kncDottedVersion(raw: String): String {
    val yy = raw.substring(0, 2)
    val mon = raw.substring(2, 4)
    val dd = raw.substring(4, 6)
    val hh = raw.substring(6, 8)
    val mm = raw.substring(8, 10)
    return "$yy.$mon$dd.$hh$mm"
}

// Release tag shapes: the base product (Android) takes the bare 'v', the other editions carry
// the prefixes declared in the stamp's versionShape.editionTagPrefixes. Parity: scripts/utils/build-version-stamp.ps1.
fun kncReleaseTag(prefix: String, raw: String): String = "$prefix${kncDottedVersion(raw)}"

fun kncPeFileVersion(raw: String): String {
    val yy = raw.substring(0, 2).toInt()
    val mmdd = raw.substring(2, 6).toInt()
    val hhmm = raw.substring(6, 10).toInt()
    return "$yy.$mmdd.$hhmm.0"
}

val kncRequestedTasks: List<String> = gradle.startParameter.taskNames.filter { requested ->
    !requested.startsWith("-") &&
        !requested.contains("*") && !requested.contains(".") && !requested.contains("#")
}

val kncPackagingRequested: Boolean = kncRequestedTasks.any { requested ->
    val name = requested.lowercase()
    if (name.contains("uninstall")) {
        false
    } else {
        name.contains("assemble") ||
            name.contains("bundle") ||
            name.contains("install") ||
            name.contains("package") ||
            name.contains("distributable") ||
            name.contains("appimage") ||
            name.contains("distzip") ||
            name.contains("disttar") ||
            name.contains("installdist") ||
            name.contains("browserdistribution") ||
            name.contains("productionwebpack")
    }
}

val kncPassedStamp = providers.gradleProperty("knc.stamp").orNull
val kncPassedVersionName = providers.gradleProperty("knc.versionName").orNull
val kncPassedVersionCode = providers.gradleProperty("knc.versionCode").orNull

if ((kncPassedVersionName == null) != (kncPassedVersionCode == null)) {
    throw GradleException(
        "PACKAGE-VERSIONING rule 5: pass -Pknc.versionName and -Pknc.versionCode together or neither. " +
            "Got versionName=${kncPassedVersionName ?: "<absent>"}, versionCode=${kncPassedVersionCode ?: "<absent>"}."
    )
}

val kncStableVersionRequested: Boolean =
    providers.gradleProperty("knc.stableVersion").orNull.equals("true", ignoreCase = true)

val kncResolvedInstant: String = when {
    kncPassedStamp != null -> kncValidateInstant(kncPassedStamp)
    kncPackagingRequested && !kncStableVersionRequested -> {
        if (rootProject.extra.has("kncRawBuildStamp")) {
            rootProject.extra["kncRawBuildStamp"] as String
        } else {
            val obtained = providers.of(KncBuildClockValueSource::class.java) { }.get()
            rootProject.extra["kncRawBuildStamp"] = obtained
            obtained
        }
    }
    else -> kncSentinelInstant
}

val kncAndroidCodeOverride: Int? = kncPassedVersionCode?.let { raw ->
    raw.toIntOrNull() ?: throw GradleException("Invalid -Pknc.versionCode value: '$raw'")
}

extra["kncStampInstant"] = kncResolvedInstant
extra["kncAndroidVersionName"] = kncPassedVersionName ?: kncAndroidVersionName(kncResolvedInstant)
extra["kncAndroidVersionCode"] = kncAndroidCodeOverride ?: kncAndroidVersionCode(kncResolvedInstant)
extra["kncWearVersionCode"] = kncAndroidCodeOverride ?: kncWearVersionCode(kncResolvedInstant)
extra["kncDesktopVersion"] = kncDottedVersion(kncResolvedInstant)
extra["kncDesktopPeVersion"] = kncPeFileVersion(kncResolvedInstant)
extra["kncAndroidReleaseTag"] = kncReleaseTag("v", kncResolvedInstant)
extra["kncWearReleaseTag"] = kncReleaseTag("wear-v", kncResolvedInstant)
extra["kncDesktopReleaseTag"] = kncReleaseTag("desktop-v", kncResolvedInstant)
extra["kncWebVersion"] = kncDottedVersion(kncResolvedInstant)
extra["kncWebReleaseTag"] = kncReleaseTag("web-v", kncResolvedInstant)
extra["kncRulesVersion"] =
    providers.gradleProperty("knc.rulesVersion").orNull?.toIntOrNull()
        ?: throw GradleException("knc.rulesVersion must be an integer property.")
val kncResolvedContentVersion =
    providers.gradleProperty("knc.contentVersion").orNull?.toIntOrNull()
        ?: throw GradleException("knc.contentVersion must be an integer property.")
extra["kncContentVersion"] = kncResolvedContentVersion

val kncContentPropsFile = rootProject.file("content/content-version.properties")
val kncContentProps = Properties().apply {
    kncContentPropsFile.inputStream().use(::load)
}
val kncFileContentVersion = kncContentProps.getProperty("contentVersion")?.toIntOrNull()
    ?: throw GradleException("content/content-version.properties must declare an integer contentVersion.")
if (kncFileContentVersion != kncResolvedContentVersion) {
    throw GradleException(
        "knc.contentVersion ($kncResolvedContentVersion) disagrees with content/content-version.properties ($kncFileContentVersion)."
    )
}
val kncManifestHash = kncContentProps.getProperty("manifestHash")?.trim()?.takeIf { it.isNotBlank() }
    ?: throw GradleException("content/content-version.properties must declare a non-blank manifestHash.")
if (!Regex("^[0-9a-f]{64}$").matches(kncManifestHash)) {
    throw GradleException("content/content-version.properties manifestHash must be 64 lowercase hex chars.")
}
extra["kncContentManifestHash"] = kncManifestHash
