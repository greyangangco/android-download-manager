package io.github.greyangangco.enginetest

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import io.github.greyangangco.enginetest.engine.Progress
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

enum class Status {
    WAITING, RUNNING, SAVING, PAUSED, DONE, FAILED;

    /** Android has, or should have, a background job for it. */
    val isActive get() = this == WAITING || this == RUNNING || this == SAVING
}

data class Download(
    val link: String,
    val status: Status = Status.WAITING,
    val fileName: String? = null,
    val downloaded: Long = 0,
    val total: Long? = null,
    /** What the engine needs to continue. */
    val resumeData: String? = null,
    /** Set once everything is downloaded, until it has been copied to Downloads. */
    val finishedPath: String? = null,
    /** Where it is in Downloads. */
    val savedUri: String? = null,
    val message: String? = null,
    /** Why the phone last shut the app down mid-download, as Android reports it. */
    val lastClosed: String? = null,
)

/** The one download this version handles. Saved to disk on every change. */
object DownloadStore {
    private lateinit var file: AtomicFile

    @Volatile
    var current: Download? = null
        private set

    /** Live numbers while a download runs; not saved. */
    @Volatile
    var progress: Progress? = null

    fun load(context: Context) {
        file = AtomicFile(File(context.filesDir, "download.json"))
        current = runCatching { decode(JSONObject(String(file.readFully()))) }.getOrNull()
    }

    @Synchronized
    fun set(download: Download?) {
        current = download
        if (download == null) {
            file.delete()
            return
        }
        var stream: FileOutputStream? = null
        try {
            stream = file.startWrite()
            stream.write(encode(download).toString().toByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            // Most likely full storage. Carry on with what is in memory rather than crash.
            file.failWrite(stream)
            Log.e("DownloadStore", "Could not save", e)
        }
    }

    @Synchronized
    fun update(change: (Download) -> Download) {
        current?.let { set(change(it)) }
    }

    private fun encode(d: Download) = JSONObject().apply {
        put("link", d.link)
        put("status", d.status.name)
        put("fileName", d.fileName)
        put("downloaded", d.downloaded)
        put("total", d.total)
        put("resumeData", d.resumeData)
        put("finishedPath", d.finishedPath)
        put("savedUri", d.savedUri)
        put("message", d.message)
        put("lastClosed", d.lastClosed)
    }

    private fun decode(json: JSONObject): Download {
        fun text(key: String) = if (json.has(key)) json.getString(key) else null
        return Download(
            link = json.getString("link"),
            status = Status.valueOf(json.getString("status")),
            fileName = text("fileName"),
            downloaded = json.getLong("downloaded"),
            total = if (json.has("total")) json.getLong("total") else null,
            resumeData = text("resumeData"),
            finishedPath = text("finishedPath"),
            savedUri = text("savedUri"),
            message = text("message"),
            lastClosed = text("lastClosed"),
        )
    }
}
