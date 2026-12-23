package com.aboadam.downloader

import android.app.Application

/**
 * Keep Application startup lightweight.
 *
 * Native downloader engines are initialized lazily only when the user starts
 * a download or explicitly requests an engine update. A native initialization
 * problem must never prevent the launcher activity from opening.
 */
class AboAdamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.google.android.material.color.DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
