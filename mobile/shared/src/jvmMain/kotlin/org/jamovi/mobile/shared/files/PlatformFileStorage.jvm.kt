package org.jamovi.mobile.shared.files

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

actual fun platformFileSystem(): FileSystem = FileSystem.SYSTEM

actual fun defaultPlatformCacheRoot(appNamespace: String): Path {
    val tmp = System.getProperty("java.io.tmpdir") ?: "/tmp"
    return tmp.toPath() / appNamespace
}

actual fun currentEpochMillis(): Long = System.currentTimeMillis()

actual fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                out[entry.name] = zis.readBytes()
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }
    }
    return out
}
