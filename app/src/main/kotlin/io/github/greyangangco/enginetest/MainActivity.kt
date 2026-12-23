package io.github.greyangangco.enginetest

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var folder: File
    private lateinit var progress: ProgressBar
    private lateinit var text: TextView
    private lateinit var startButton: Button
    private lateinit var pauseButton: Button
    private lateinit var clearButton: Button

    private var mostConnections = 0
    private var fileCheck: String? = null

    private val refresh = object : Runnable {
        override fun run() {
            show(JSONObject(NativeEngine.status()))
            main.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        folder = File(filesDir, "test").apply { mkdirs() }
        NativeEngine.setup(applicationContext)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        text = TextView(this).apply {
            textSize = 16f
            setTextIsSelectable(true)
        }
        startButton = button("Start or resume") {
            fileCheck = null
            NativeEngine.start(folder.path)
        }
        pauseButton = button("Pause") { NativeEngine.pause() }
        clearButton = button("Delete test file") {
            NativeEngine.reset()
            folder.listFiles()?.forEach { it.delete() }
            mostConnections = 0
            fileCheck = null
        }

        val padding = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(TextView(context).apply {
                textSize = 18f
                setText("Downloads a 99 MB file over HTTPS with Prism's engine. Use Wi-Fi, and keep this app open.")
            })
            addView(startButton)
            addView(pauseButton)
            addView(clearButton)
            addView(progress)
            addView(text)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
    }

    override fun onStart() {
        super.onStart()
        main.post(refresh)
    }

    override fun onStop() {
        main.removeCallbacks(refresh)
        super.onStop()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun show(status: JSONObject) {
        val state = status.getString("state")
        val running = status.getBoolean("running")
        val downloaded = status.getLong("downloaded")
        val total = status.getLong("total")
        val connections = status.getInt("connections")
        mostConnections = maxOf(mostConnections, connections)

        startButton.isEnabled = !running
        pauseButton.isEnabled = running
        clearButton.isEnabled = !running
        progress.progress = if (total > 0) (downloaded * 1000 / total).toInt() else 0

        if (state == "completed" && fileCheck == null) {
            fileCheck = "checking…"
            checkFile(File(status.getString("path")), status.getString("expected_sha256"))
        }

        text.text = buildString {
            appendLine("State: $state")
            appendLine("Downloaded: ${megabytes(downloaded)} of ${megabytes(total)}")
            appendLine("Speed: ${megabytes(status.getLong("speed"))}/s")
            appendLine("Connections: $connections (most: $mostConnections)")
            appendLine("Resumed from: ${megabytes(status.getLong("resumed_from"))}")
            appendLine("File check: ${fileCheck ?: "not finished"}")
            val note = status.getString("note")
            if (note.isNotEmpty()) appendLine("\n$note")
        }
    }

    /** Checks the finished file with Android's own SHA-256, separately from the engine. */
    private fun checkFile(file: File, expected: String) = thread {
        val result = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual == expected) "PASSED" else "FAILED, the file is damaged"
        }.getOrElse { "FAILED, $it" }
        main.post { fileCheck = result }
    }

    private fun megabytes(bytes: Long) = "%.1f MB".format(bytes / 1_000_000.0)
}
