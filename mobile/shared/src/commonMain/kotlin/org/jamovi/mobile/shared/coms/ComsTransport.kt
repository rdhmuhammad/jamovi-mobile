package org.jamovi.mobile.shared.coms

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import org.jamovi.mobile.shared.net.JamoviServerConfig

/**
 * Result of closing/ending a WebSocket session.
 */
data class ComsCloseInfo(
    val code: Short?,
    val reason: String?,
    val cause: Throwable? = null,
) {
    /** Matches Tornado `clientconnection.py`: 1000/1001 are clean closes; 1006/null/errors are unclean. */
    val isClean: Boolean
        get() = cause == null && (code == CloseReason.Codes.NORMAL.code || code == CloseReason.Codes.GOING_AWAY.code)
}

/**
 * Bidirectional binary WebSocket session abstraction for production Ktor sockets and deterministic tests.
 */
interface ComsWebSocketSession {
    suspend fun sendBinary(bytes: ByteArray)
    suspend fun receiveBinaryOrNull(): ByteArray?
    suspend fun closeCleanly(reason: String = "Client closed")
    fun forceAbandon(reason: String = "Abandoned")
    suspend fun awaitCloseInfo(): ComsCloseInfo
}

/**
 * Factory opening authenticated `/{instanceId}/coms` WebSocket sessions.
 */
fun interface ComsWebSocketConnector {
    suspend fun connect(instanceId: String): ComsWebSocketSession
}

/**
 * Production Ktor WebSocket connector authenticating with `Authorization: Bearer <jwt>`.
 */
class KtorComsWebSocketConnector(
    private val httpClient: HttpClient,
    private val config: JamoviServerConfig,
) : ComsWebSocketConnector {

    override suspend fun connect(instanceId: String): ComsWebSocketSession {
        val wsUrl = config.webSocketUrl(instanceId)
        val token = config.bearerTokenProvider()
        val session: DefaultClientWebSocketSession = try {
            httpClient.webSocketSession {
                url(wsUrl)
                if (!token.isNullOrBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
                header(HttpHeaders.AcceptLanguage, config.acceptLanguage)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message.orEmpty()
            if (msg.contains("404") || msg.contains("No such instance", ignoreCase = true)) {
                throw NoSuchInstanceException(instanceId, "Instance not found during WS handshake: $msg", t)
            }
            throw ComsDisconnectedException("Failed to open WebSocket to $wsUrl: $msg", t)
        }
        return KtorComsWebSocketSession(session)
    }
}

private class KtorComsWebSocketSession(
    private val session: DefaultClientWebSocketSession,
) : ComsWebSocketSession {

    private var lastThrowable: Throwable? = null

    override suspend fun sendBinary(bytes: ByteArray) {
        session.send(Frame.Binary(true, bytes))
    }

    override suspend fun receiveBinaryOrNull(): ByteArray? {
        try {
            while (true) {
                val frame = session.incoming.receiveCatching().getOrNull() ?: return null
                when (frame) {
                    is Frame.Binary -> return frame.data
                    is Frame.Close -> return null
                    else -> continue
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            lastThrowable = t
            return null
        }
    }

    override suspend fun closeCleanly(reason: String) {
        runCatching {
            session.close(CloseReason(CloseReason.Codes.NORMAL, reason))
        }
    }

    override fun forceAbandon(reason: String) {
        session.cancel(CancellationException(reason))
    }

    override suspend fun awaitCloseInfo(): ComsCloseInfo {
        val closeReason = runCatching { session.closeReason.await() }.getOrNull()
        return ComsCloseInfo(
            code = closeReason?.code,
            reason = closeReason?.message,
            cause = lastThrowable,
        )
    }
}
