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
