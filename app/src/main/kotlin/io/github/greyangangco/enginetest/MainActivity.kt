package io.github.greyangangco.enginetest

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.text.InputType
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** A plain test screen; the real one comes later. */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var link: EditText
    private lateinit var startButton: Button
    private lateinit var pauseButton: Button
    private lateinit var resumeButton: Button
    private lateinit var clearButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var text: TextView

    private val refresh = object : Runnable {
        override fun run() {
            show()
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        link = EditText(this).apply {
            hint = "Paste a download link here"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        startButton = button("Download") {
            Downloads.start(this, link.text.toString().trim())
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        pauseButton = button("Pause") { Downloads.pause(this) }
        resumeButton = button("Resume") { Downloads.resume(this) }
        clearButton = button("Clear") { Downloads.clear(this) }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        text = TextView(this).apply {
            textSize = 16f
            setTextIsSelectable(true)
        }

        val padding = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(link)
            addView(button("Use the 1 GB test file") { link.setText(TEST_LINK) })
            addView(startButton)
            addView(pauseButton)
            addView(resumeButton)
            addView(clearButton)
            addView(button("Phone settings for this app") {
                startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            })
            addView(progress)
            addView(text)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
        window.insetsController?.setSystemBarsAppearance(APPEARANCE_LIGHT_STATUS_BARS, APPEARANCE_LIGHT_STATUS_BARS)
    }

    override fun onStart() {
        super.onStart()
        Downloads.reconcile(this)
        main.post(refresh)
    }

    override fun onStop() {
        main.removeCallbacks(refresh)
        super.onStop()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener {
            onClick()
            show()
        }
    }

    private fun show() {
        val download = DownloadStore.current
        val live = DownloadStore.progress
        val status = download?.status
        val stopped = status?.isActive != true && !DownloadJobService.isRunning
        startButton.isEnabled = stopped
        pauseButton.isEnabled = status == Status.WAITING || status == Status.RUNNING
        resumeButton.isEnabled = stopped && (status == Status.PAUSED || status == Status.FAILED)
        clearButton.isEnabled = stopped && download != null

        val downloaded = live?.downloaded?.toLong() ?: download?.downloaded ?: 0L
        val total = live?.total?.toLong() ?: download?.total ?: 0L
        progress.progress = if (total > 0) (downloaded * 1000 / total).toInt() else 0

        text.text = if (download == null) "Nothing downloading. Works on Wi-Fi only." else buildString {
            appendLine(
                when (download.status) {
                    Status.WAITING -> "Waiting. It continues by itself once Wi-Fi is ready."
                    Status.RUNNING -> "Downloading"
                    Status.SAVING -> "Saving to Downloads"
                    Status.PAUSED -> "Paused"
                    Status.DONE -> "Done. Saved in your Downloads folder."
                    Status.FAILED -> "Failed"
                }
            )
            (live?.fileName ?: download.fileName)?.let { appendLine(it) }
            appendLine("${megabytes(downloaded)} of ${if (total > 0) megabytes(total) else "unknown size"}")
            if (live != null) appendLine("${megabytes(live.speed.toLong())}/s, ${live.connections} connections")
            download.message?.let { appendLine("\n$it") }
            download.lastClosed?.let {
                appendLine("\nYour phone shut the app down, which stopped the download until you came back ($it).")
            }
        }
    }

    private fun megabytes(bytes: Long) = "%.1f MB".format(bytes / 1_000_000.0)

    private companion object {
        /** A public speed-test file in Singapore. */
        const val TEST_LINK = "https://sin-speed.hetzner.com/1GB.bin"
    }
}
