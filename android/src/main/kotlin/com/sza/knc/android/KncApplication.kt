package com.sza.knc.android

import android.app.Application
import com.sza.knc.android.di.KncAppContainer

class KncApplication : Application() {
    val container: KncAppContainer by lazy { KncAppContainer(this) }
}
