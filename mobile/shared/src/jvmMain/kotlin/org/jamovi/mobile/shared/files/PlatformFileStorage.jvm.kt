package org.jamovi.mobile.shared.files

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

actual fun platformFileSystem(): FileSystem = FileSystem.SYSTEM

actual fun defaultPlatformCacheRoot(appNamespace: String): Path {
    val tmp = System.getProperty("java.io.tmpdir") ?: "/tmp"
    return tmp.toPath() / appNamespace
}

actual fun currentEpochMillis(): Long = System.currentTimeMillis()
