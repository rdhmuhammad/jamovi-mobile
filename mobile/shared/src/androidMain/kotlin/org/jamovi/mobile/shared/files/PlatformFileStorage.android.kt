package org.jamovi.mobile.shared.files

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import java.util.concurrent.atomic.AtomicReference

private val androidCacheRootOverride = AtomicReference<String?>(null)

/**
 * Initializes the Android cache directory from `Context.cacheDir.absolutePath` during `MainActivity.onCreate`.
 */
fun initAndroidFileStorage(cacheDirPath: String) {
    androidCacheRootOverride.set(cacheDirPath)
}

actual fun platformFileSystem(): FileSystem = FileSystem.SYSTEM

actual fun defaultPlatformCacheRoot(appNamespace: String): Path {
    val base = androidCacheRootOverride.get() ?: System.getProperty("java.io.tmpdir") ?: "/data/local/tmp"
    return base.toPath() / appNamespace
}

actual fun currentEpochMillis(): Long = System.currentTimeMillis()

actual fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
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
