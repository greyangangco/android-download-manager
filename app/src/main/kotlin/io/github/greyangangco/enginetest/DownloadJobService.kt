package io.github.greyangangco.enginetest

import android.app.job.JobParameters
import android.app.job.JobService
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import io.github.greyangangco.enginetest.engine.ActiveDownload
import io.github.greyangangco.enginetest.engine.LinkException
import io.github.greyangangco.enginetest.engine.Outcome
import io.github.greyangangco.enginetest.engine.startDownload
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Android runs this while a download is in progress, whether or not the app is on screen. */
class DownloadJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        setNotification(
            params,
            Notifications.PROGRESS_ID,
            Notifications.progress(this, DownloadStore.current),
            JOB_END_NOTIFICATION_POLICY_REMOVE,
        )
        Notifications.clearResult(this)
        val transfer = Transfer(this, params)
        running = transfer
        worker.execute(transfer)
        return true
    }

    /** Android needs the job to stop, for example because Wi-Fi was lost. True: run it again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        // Null if the transfer just ended; Android may see this answer before its jobFinished.
        val transfer = running ?: return DownloadStore.current?.status?.isActive == true
        transfer.stop(Stop.BY_SYSTEM)
        return transfer.stop == Stop.BY_SYSTEM
    }

    override fun onNetworkChanged(params: JobParameters) = useNetwork(params)

    /** Keeps the engine on the Wi-Fi this job was given, so it never moves to mobile data. */
    private fun useNetwork(params: JobParameters?) {
        getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(params?.network)
    }

    private enum class Stop { BY_USER, BY_SYSTEM }

    private class Transfer(val service: DownloadJobService, val params: JobParameters) : Runnable {
        @Volatile
        var stop: Stop? = null
            private set

        @Volatile
        private var active: ActiveDownload? = null

        /** The user's choice wins. Returns true if Android had already stopped the job. */
        @Synchronized
        fun stop(reason: Stop): Boolean {
            val alreadyBySystem = stop == Stop.BY_SYSTEM
            if (stop == null || reason == Stop.BY_USER) stop = reason
            active?.requestPause()
            return alreadyBySystem
        }

        override fun run() {
            var tryAgain = false
            try {
                val download = DownloadStore.current
                if (stop == null && download != null && download.status.isActive) {
                    service.useNetwork(params)
                    tryAgain = transfer(download)
                } else if (stop == Stop.BY_USER) {
                    DownloadStore.update { it.copy(status = Status.PAUSED) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Download failed", e)
                DownloadStore.update { it.copy(status = Status.FAILED, message = e.message ?: "$e") }
            } finally {
                service.useNetwork(null)
                DownloadStore.progress = null
                // After onStopJob, Android has already ended this job.
                if (stop != Stop.BY_SYSTEM) service.jobFinished(params, tryAgain)
                // Otherwise Android has already started the job again.
                if (running === this) {
                    Notifications.showResult(service, DownloadStore.current)
                    running = null
                }
            }
        }

        /** Returns true if Android should run the job again later. */
        private fun transfer(download: Download): Boolean {
            download.finishedPath?.let {
                save(File(it))
                return false
            }
            // Without resume data the engine would treat a leftover part as another file's.
            if (download.resumeData == null) Downloads.folder(service).deleteRecursively()
            DownloadStore.update { it.copy(status = Status.RUNNING, message = null) }
            val engine = try {
                startDownload(
                    download.link,
                    Downloads.folder(service).path,
                    CONNECTIONS,
                    download.resumeData,
                )
            } catch (e: LinkException) {
                DownloadStore.update { it.copy(status = Status.FAILED, message = "This is not a web link the app can download.") }
                return false
            }
            return engine.use { follow(it) }
        }

        private fun follow(engine: ActiveDownload): Boolean {
            synchronized(this) {
                active = engine
                if (stop != null) engine.requestPause()
            }
            try {
                var lastSave = SystemClock.elapsedRealtime()
                var toldSize = false
                while (true) {
                    val outcome = engine.awaitOutcome(500u)
                    val progress = engine.progress()
                    DownloadStore.progress = progress
                    if (outcome != null) return finish(engine, outcome)

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastSave >= SAVE_EVERY_MS) {
                        lastSave = now
                        remember(engine, Status.RUNNING)
                        if (stop == null) Notifications.updateProgress(service, DownloadStore.current)
                    }
                    val total = progress.total?.toLong()
                    if (!toldSize && total != null && stop == null) {
                        toldSize = true
                        // The engine has room for the download; saving needs room for a second copy.
                        if (service.filesDir.usableSpace < total) {
                            throw IOException("Not enough free space. This needs about twice the file's size.")
                        }
                        service.updateEstimatedNetworkBytes(params, total, 0)
                    }
                }
            } catch (e: Exception) {
                // Never leave the engine downloading unattended.
                engine.requestPause()
                engine.awaitOutcome(35_000u)
                throw e
            } finally {
                synchronized(this) { active = null }
            }
        }

        private fun finish(engine: ActiveDownload, outcome: Outcome): Boolean {
            when (outcome) {
                is Outcome.Finished -> {
                    val file = File(outcome.path)
                    DownloadStore.update {
                        it.copy(finishedPath = file.path, resumeData = null, downloaded = file.length())
                    }
                    save(file)
                }
                is Outcome.Paused ->
                    remember(engine, if (stop == Stop.BY_SYSTEM) Status.WAITING else Status.PAUSED)
                is Outcome.Failed -> {
                    // Worth another try by itself only if the link has worked before.
                    val workedBefore =
                        engine.progress().downloaded > 0u || DownloadStore.current?.resumeData != null
                    val tryAgain = outcome.canRetry && workedBefore && stop != Stop.BY_USER
                    remember(engine, if (tryAgain) Status.WAITING else Status.FAILED, outcome.reason)
                    return tryAgain
                }
            }
            return false
        }

        /** Saves enough to continue from here if the app is closed at any moment. */
        private fun remember(engine: ActiveDownload, status: Status, message: String? = null) {
            // In this order, so the saved number never exceeds what the resume data can continue from.
            val progress = engine.progress()
            val resumeData = engine.resumeData()
            DownloadStore.update {
                it.copy(
                    status = status,
                    fileName = progress.fileName ?: it.fileName,
                    // Null while still connecting, when the engine also reports 0 bytes.
                    downloaded = if (resumeData == null) it.downloaded else progress.downloaded.toLong(),
                    total = progress.total?.toLong() ?: it.total,
                    resumeData = resumeData ?: it.resumeData,
                    message = message,
                )
            }
        }

        private fun save(file: File) {
            DownloadStore.update { it.copy(status = Status.SAVING, fileName = file.name) }
            if (stop == null) Notifications.updateProgress(service, DownloadStore.current)
            val uri = DownloadsFolder.add(service, file)
            DownloadStore.update {
                it.copy(status = Status.DONE, savedUri = uri.toString(), finishedPath = null, message = null)
            }
            file.delete()
        }
    }

    companion object {
        private const val TAG = "DownloadJob"
        private const val SAVE_EVERY_MS = 2_000L
        private val CONNECTIONS: UByte = 8u

        /** One at a time, so a restarted job waits for the stopped one to finish its last save. */
        private val worker = Executors.newSingleThreadExecutor()

        @Volatile
        private var running: Transfer? = null

        val isRunning get() = running != null

        /** False if there is no running job, so any scheduled one still has to be cancelled. */
        fun pauseRunning(): Boolean {
            val transfer = running ?: return false
            return !transfer.stop(Stop.BY_USER)
        }
    }
}
