package com.sza.knc.wear

import android.app.Application
import com.sza.knc.content.ContentBuildInfo
import com.sza.knc.wear.di.WearAppContainer

class WearKncApplication : Application() {
    lateinit var container: WearAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        check(BuildConfig.CONTENT_MANIFEST_HASH == ContentBuildInfo.CONTENT_MANIFEST_HASH) {
            "Content manifest hash mismatch between BuildConfig and ContentBuildInfo."
        }
        container = WearAppContainer(this)
    }
}
