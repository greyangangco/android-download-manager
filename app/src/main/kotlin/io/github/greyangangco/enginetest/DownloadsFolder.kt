package io.github.greyangangco.enginetest

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Downloads
import java.io.File
import java.io.IOException

/** The phone's shared Downloads folder. */
object DownloadsFolder {
    /** Copies [file] there. Other apps only see it once it is complete. */
    fun add(context: Context, file: File): Uri {
        val resolver = context.contentResolver
        deleteHalfCopies(context)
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

    /** Removes what is left if the app was closed during an earlier copy. */
    private fun deleteHalfCopies(context: Context) {
        context.contentResolver.delete(Downloads.EXTERNAL_CONTENT_URI, Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${Downloads.IS_PENDING} = 1 AND ${Downloads.OWNER_PACKAGE_NAME} = ?",
            )
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(context.packageName))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        })
    }
}
