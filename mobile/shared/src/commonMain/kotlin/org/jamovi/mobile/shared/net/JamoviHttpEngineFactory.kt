package org.jamovi.mobile.shared.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

expect fun createJamoviHttpClient(
    config: JamoviServerConfig,
    tlsConfig: JamoviTlsConfig = JamoviTlsConfig(),
): HttpClient

internal fun HttpClientConfig<*>.configureJamoviClient(config: JamoviServerConfig) {
    expectSuccess = false

    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            },
        )
    }

    install(HttpTimeout) {
        connectTimeoutMillis = config.connectTimeoutMs
        requestTimeoutMillis = config.requestTimeoutMs
        socketTimeoutMillis = config.requestTimeoutMs
    }

    install(WebSockets) {
        pingIntervalMillis = config.pingIntervalMs
    }

    defaultRequest {
        header(HttpHeaders.AcceptLanguage, config.acceptLanguage)
    }
}
