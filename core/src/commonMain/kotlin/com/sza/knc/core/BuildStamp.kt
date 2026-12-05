package com.sza.knc.core

import com.sza.knc.content.ContentBuildInfo

data class BuildStamp(
    val appVersion: String,
    val rulesVersion: Int = CoreBuildInfo.RULES_VERSION,
    val contentVersion: Int = ContentBuildInfo.CONTENT_VERSION,
    val contentManifestHash: String = ContentBuildInfo.CONTENT_MANIFEST_HASH,
) {
    init {
        require(appVersion.isNotBlank()) { "appVersion must not be blank" }
        require(rulesVersion >= 1) { "rulesVersion must be >= 1" }
        require(contentVersion >= 1) { "contentVersion must be >= 1" }
    }
}
