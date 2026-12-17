package org.jamovi.mobile.shared.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

actual fun createJamoviHttpClient(
    config: JamoviServerConfig,
    tlsConfig: JamoviTlsConfig,
): HttpClient = HttpClient(OkHttp) {
    configureJamoviClient(config)
    engine {
        config {
            connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
            readTimeout(config.requestTimeoutMs, TimeUnit.MILLISECONDS)
            writeTimeout(config.requestTimeoutMs, TimeUnit.MILLISECONDS)
            pingInterval(config.pingIntervalMs, TimeUnit.MILLISECONDS)

            when {
                tlsConfig.trustAllInDevOnly -> {
                    val trustAll = object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                    }
                    val sslContext = SSLContext.getInstance("TLS").apply {
                        init(null, arrayOf(trustAll), SecureRandom())
                    }
                    sslSocketFactory(SniPreservingSslSocketFactory(sslContext.socketFactory), trustAll)
                    hostnameVerifier { _, _ -> true }
                }

                tlsConfig.customCaPemCertificates.isNotEmpty() -> {
                    val trustManager = buildCombinedTrustManager(tlsConfig.customCaPemCertificates)
                    val sslContext = SSLContext.getInstance("TLS").apply {
                        init(null, arrayOf(trustManager), SecureRandom())
                    }
                    sslSocketFactory(SniPreservingSslSocketFactory(sslContext.socketFactory), trustManager)
                }

                else -> {
                    val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                        init(null as KeyStore?)
                    }
                    val defaultTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
                    val sslContext = SSLContext.getInstance("TLS").apply {
                        init(null, arrayOf(defaultTm), SecureRandom())
                    }
                    sslSocketFactory(SniPreservingSslSocketFactory(sslContext.socketFactory), defaultTm)
                }
            }
        }
    }
}

private class SniPreservingSslSocketFactory(
    private val delegate: SSLSocketFactory,
) : SSLSocketFactory() {
    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        applySni(delegate.createSocket(s, host, port, autoClose), host)

    override fun createSocket(host: String, port: Int): Socket =
        applySni(delegate.createSocket(host, port), host)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        applySni(delegate.createSocket(host, port, localHost, localPort), host)

    override fun createSocket(host: InetAddress, port: Int): Socket =
        delegate.createSocket(host, port)

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        delegate.createSocket(address, port, localAddress, localPort)

    private fun applySni(socket: Socket, host: String): Socket {
        if (socket is SSLSocket && host.isNotBlank() && !isIpLiteral(host)) {
            val params = socket.sslParameters
            if (params.serverNames.isNullOrEmpty()) {
                params.serverNames = listOf(SNIHostName(host))
                socket.sslParameters = params
            }
        }
        return socket
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        return host.all { it.isDigit() || it == '.' }
    }
}

private fun buildCombinedTrustManager(pemCerts: List<String>): X509TrustManager {
    val certFactory = CertificateFactory.getInstance("X.509")
    val customStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
    pemCerts.forEachIndexed { idx, pem ->
        ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8)).use { input ->
            val certs = certFactory.generateCertificates(input)
            certs.forEachIndexed { cIdx, cert ->
                customStore.setCertificateEntry("custom-ca-$idx-$cIdx", cert)
            }
        }
    }

    val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(null as KeyStore?)
    }
    val customTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
        init(customStore)
    }

    val defaultTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    val customTm = customTmf.trustManagers.filterIsInstance<X509TrustManager>().first()

    return object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            try {
                customTm.checkClientTrusted(chain, authType)
            } catch (_: Exception) {
                defaultTm.checkClientTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            try {
                customTm.checkServerTrusted(chain, authType)
            } catch (_: Exception) {
                defaultTm.checkServerTrusted(chain, authType)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            defaultTm.acceptedIssuers + customTm.acceptedIssuers
    }
}
