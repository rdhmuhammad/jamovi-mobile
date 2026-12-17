package org.jamovi.mobile.shared

actual fun currentPlatformName(): String = "JVM (${System.getProperty("os.name") ?: "Unknown"})"
