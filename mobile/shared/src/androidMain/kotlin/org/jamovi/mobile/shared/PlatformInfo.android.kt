package org.jamovi.mobile.shared

import android.os.Build

actual fun currentPlatformName(): String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
