package io.github.greyangangco.enginetest

import android.content.Context

/** Calls into rust/src/lib.rs. */
object NativeEngine {
    init {
        System.loadLibrary("engine_test")
    }

    /** Gives the HTTPS certificate check access to Android. Call once, before [start]. */
    external fun setup(context: Context)

    /** Starts the test download in [dir], or resumes it if progress was saved there. */
    external fun start(dir: String)

    external fun pause()

    /** Forgets the last download, if none is running. */
    external fun reset()

    /** Current progress as JSON. */
    external fun status(): String
}
