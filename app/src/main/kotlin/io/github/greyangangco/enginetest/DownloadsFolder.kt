package io.github.greyangangco.enginetest

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore.Downloads
import java.io.File
import java.io.IOException

/** The phone's shared Downloads folder. */
object DownloadsFolder {
    /** Copies [file] there. Other apps only see it once it is complete. */
    fun add(context: Context, file: File): Uri {
        val resolver = context.contentResolver
        val details = ContentValues().apply {
            put(Downloads.DISPLAY_NAME, file.name)
            put(Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(Downloads.EXTERNAL_CONTENT_URI, details)
            ?: throw IOException("Could not create the file in Downloads.")
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("Could not write to Downloads.")
            output.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 20) } }
            resolver.update(uri, ContentValues().apply { put(Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
