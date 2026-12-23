package io.github.greyangangco.enginetest

import android.app.Application
import android.content.Context

class DownloadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        System.loadLibrary("engine_test")
        setUpHttps(this)
        DownloadStore.load(this)
        Notifications.createChannel(this)
    }

    /** In rust/src/lib.rs. Gives the HTTPS certificate check access to Android. */
    private external fun setUpHttps(context: Context)
}
