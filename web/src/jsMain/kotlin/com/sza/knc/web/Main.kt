package com.sza.knc.web

import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.content.ContentStrings
import com.sza.knc.core.BuildStamp
import kotlinx.browser.document

fun main() {
    check(WebBuildInfo.CONTENT_MANIFEST_HASH == ContentBuildInfo.CONTENT_MANIFEST_HASH) {
        "Content manifest hash mismatch between WebBuildInfo and ContentBuildInfo."
    }
    val stamp = BuildStamp(
        appVersion = WebBuildInfo.APP_VERSION,
        rulesVersion = WebBuildInfo.RULES_VERSION,
        contentVersion = WebBuildInfo.CONTENT_VERSION,
        contentManifestHash = WebBuildInfo.CONTENT_MANIFEST_HASH,
    )
    val title = ContentStrings.getOrKey("game_title")
    val banner = "$title Web ${stamp.appVersion} (r${stamp.rulesVersion}/c${stamp.contentVersion} ${stamp.contentManifestHash.take(8)})"
    println(banner)

    val log = WebSessionLog()
    log.append(banner)

    val boot = {
        WebAppController(stamp = stamp, log = log).start()
    }
    if (document.readyState.asDynamic() == "loading") {
        document.addEventListener("DOMContentLoaded", { boot() })
    } else {
        boot()
    }
}
