package io.github.greyangangco.enginetest

import android.Manifest
import android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
import android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

/** Real downloads on an emulator. Run by scripts/emulator-test.sh, one test at a time, in order. */
@RunWith(AndroidJUnit4::class)
class DownloadTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val current get() = DownloadStore.current!!

    @Before
    fun openApp() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.POST_NOTIFICATIONS,
        )
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)
    }

    @Test
    fun downloadsWithScreenOffAndSaves() {
        Downloads.start(context, SMALL_FILE)
        waitFor("start", 60) { current.status != Status.WAITING }
        leaveAppAndTurnScreenOff()
        val power = context.getSystemService(PowerManager::class.java)
        waitFor("screen off", 10) { !power.isInteractive }
        assertEquals("still downloading with the screen off", Status.RUNNING, current.status)
        waitFor("finish", 300) { stopped() }
        assertEquals(current.message, Status.DONE, current.status)
        assertFalse("screen stayed off", power.isInteractive)

        val saved = Uri.parse(current.savedUri)
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(saved)!!.use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        assertEquals(SMALL_FILE_SHA256, digest.digest().joinToString("") { "%02x".format(it) })
        assertEquals("no leftovers", 0, Downloads.folder(context).listFiles().orEmpty().size)
        context.contentResolver.delete(saved, null, null)
    }

    @Test
    fun pausesAndResumes() {
        Downloads.start(context, LARGE_FILE)
        waitFor("some data", 60) { liveBytes() > 5_000_000 }
        Downloads.pause(context)
        waitFor("pause", 30) { stopped() }
        assertEquals(current.message, Status.PAUSED, current.status)
        val before = current.downloaded
        assertTrue("kept $before bytes", before > 5_000_000)

        Downloads.resume(context)
        waitFor("resume", 60) { liveBytes() > 0 }
        assertTrue("continued from $before", liveBytes() >= before)
        Downloads.pause(context)
        waitFor("second pause", 30) { stopped() }
        assertEquals(current.message, Status.PAUSED, current.status)
    }

    @Test
    fun pausesFromNotification() {
        Downloads.resume(context)
        waitFor("some data", 60) { liveBytes() > 0 }
        val manager = context.getSystemService(NotificationManager::class.java)
        fun shown() = manager.activeNotifications.firstOrNull { it.id == Notifications.PROGRESS_ID }
        waitFor("notification", 15) { shown() != null }
        shown()!!.notification.actions.single { it.title == "Pause" }.actionIntent.send()
        waitFor("pause", 30) { stopped() }
        assertEquals(current.message, Status.PAUSED, current.status)
    }

    @Test
    fun continuesAfterLosingWifi() {
        Downloads.resume(context)
        waitFor("some data", 60) { liveBytes() > 0 }
        try {
            shell("svc wifi disable")
            waitFor("waiting", 60) { current.status == Status.WAITING && !DownloadJobService.isRunning }
            val before = current.downloaded
            SystemClock.sleep(10_000)
            assertEquals("must not use mobile data", Status.WAITING, current.status)
            assertEquals(before, current.downloaded)
            shell("svc wifi enable")
            waitFor("continue by itself", 180) { liveBytes() > before }
        } finally {
            shell("svc wifi enable")
        }
        Downloads.pause(context)
        waitFor("pause", 30) { stopped() }
        assertEquals(current.message, Status.PAUSED, current.status)
    }

    /** Ends while downloading. scripts/emulator-test.sh then kills and force-stops the app. */
    @Test
    fun keepsProgressPart1() {
        val before = current.downloaded
        Downloads.resume(context)
        waitFor("a save on the way", 60) { current.status == Status.RUNNING && current.downloaded > before }
        assertEquals(Status.RUNNING, current.status)
    }

    @Test
    fun keepsProgressPart2() {
        waitFor("the app to notice", 10) { current.status == Status.PAUSED }
        val before = current.downloaded
        assertTrue("kept $before bytes", before > 5_000_000)
        Downloads.resume(context)
        waitFor("resume", 60) { liveBytes() > 0 }
        assertTrue("continued from $before", liveBytes() >= before)
        waitFor("finish", 600) { stopped() }
        assertEquals(current.message, Status.DONE, current.status)
        val size = context.contentResolver.openFileDescriptor(Uri.parse(current.savedUri), "r")!!.use { it.statSize }
        assertEquals(LARGE_FILE_SIZE, size)
    }

    private fun stopped() = !current.status.isActive && !DownloadJobService.isRunning

    private fun liveBytes() = DownloadStore.progress?.downloaded?.toLong() ?: 0L

    private fun leaveAppAndTurnScreenOff() {
        instrumentation.uiAutomation.performGlobalAction(GLOBAL_ACTION_HOME)
        instrumentation.uiAutomation.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }

    private fun shell(command: String) =
        instrumentation.uiAutomation.executeShellCommand(command).use { pipe ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).readBytes()
        }

    private fun waitFor(what: String, seconds: Int, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000L
        while (!condition()) {
            if (SystemClock.elapsedRealtime() > end) throw AssertionError("Timed out waiting for: $what. $current")
            SystemClock.sleep(50)
        }
    }

    private companion object {
        const val SMALL_FILE = "https://github.com/FortoGraphy/prism-download-manager/releases/download/v1.4.3/Prism_1.4.3_amd64.AppImage"
        const val SMALL_FILE_SHA256 = "8cdf74ad03c975d1dcc271be703744dfc2fbe863c3e693295a41919d1700a277"
        const val LARGE_FILE = "https://ash-speed.hetzner.com/1GB.bin"
        const val LARGE_FILE_SIZE = 1_073_741_824L
    }
}
