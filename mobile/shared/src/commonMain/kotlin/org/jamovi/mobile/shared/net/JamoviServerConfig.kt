package org.jamovi.mobile.shared.net

/**
 * Connection configuration for communicating with the hardened Jamovi HTTPS/WSS gateway.
 */
data class JamoviServerConfig(
    val baseUrl: String,
    val bearerTokenProvider: suspend () -> String?,
    val acceptLanguage: String = "en",
    val connectTimeoutMs: Long = 15_000L,
    val requestTimeoutMs: Long = 60_000L,
    val pingIntervalMs: Long = 20_000L,
    val maxUploadBytes: Long = 100L * 1024L * 1024L,
) {
    val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')

    fun endpointUrl(path: String): String {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return "$normalizedBaseUrl$cleanPath"
    }

    fun webSocketUrl(instanceId: String): String {
        val wsBase = when {
            normalizedBaseUrl.startsWith("https://") -> "wss://" + normalizedBaseUrl.removePrefix("https://")
            normalizedBaseUrl.startsWith("http://") -> "ws://" + normalizedBaseUrl.removePrefix("http://")
            else -> normalizedBaseUrl
        }
        return "$wsBase/$instanceId/coms"
    }
}

/**
 * TLS trust customization for development/staging certificates (e.g. Caddy `tls internal`).
 */
data class JamoviTlsConfig(
    val customCaPemCertificates: List<String> = emptyList(),
    val trustAllInDevOnly: Boolean = false,
)
