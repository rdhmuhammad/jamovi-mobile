package org.jamovi.mobile.shared.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException

/**
 * Reads and writes Android Storage Access Framework (`Uri`) streams cleanly using Okio-safe streaming (`JM-204`).
 */
object AndroidSafDocumentBridge {

    fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun readPickedDocument(
        contentResolver: ContentResolver,
        uri: Uri,
        maxBytes: Long = 100L * 1024L * 1024L,
    ): PickedDocument {
        val displayName = queryDisplayName(contentResolver, uri)?.takeIf { it.isNotBlank() }
            ?: "dataset.csv"
        val mimeType = contentResolver.getType(uri)
        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to open input stream for SAF URI: $uri")

        val bytes = input.use { stream ->
            val raw = stream.readBytes()
            if (raw.size.toLong() > maxBytes) {
                throw IOException("Selected file '$displayName' (${raw.size} bytes) exceeds $maxBytes byte limit")
            }
            raw
        }

        return PickedDocument(
            fileName = displayName,
            bytes = bytes,
            mimeType = mimeType,
            sourceUriString = uri.toString(),
        )
    }

    fun writeDocument(
        contentResolver: ContentResolver,
        uri: Uri,
        bytes: ByteArray,
    ) {
        val output = contentResolver.openOutputStream(uri, "wt")
            ?: contentResolver.openOutputStream(uri)
            ?: throw IOException("Unable to open output stream for SAF URI: $uri")

        output.use { stream ->
            stream.write(bytes)
            stream.flush()
        }
    }
}
