package org.jamovi.mobile.shared.files

import okio.FileSystem
import okio.Path

/**
 * Multiplatform filesystem + cache path provider for Okio-backed local `.omv` and response caching (`JM-204`).
 */
expect fun platformFileSystem(): FileSystem

expect fun defaultPlatformCacheRoot(appNamespace: String = "jamovi-mobile"): Path

expect fun currentEpochMillis(): Long

expect fun readZipEntries(bytes: ByteArray): Map<String, ByteArray>
