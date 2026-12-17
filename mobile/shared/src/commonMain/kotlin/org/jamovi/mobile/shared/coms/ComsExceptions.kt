package org.jamovi.mobile.shared.coms

/**
 * Base exception for errors over Jamovi's binary WebSocket Coms channel (`JM-202`).
 */
sealed class ComsException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Server-side ComsMessage error reply (`Status.ERROR`).
 */
class ComsRpcException(
    val errorMessage: String,
    val errorCause: String = "",
    val comsMessageId: Int = 0,
) : ComsException(
    if (errorCause.isNotBlank()) "$errorMessage: $errorCause" else errorMessage,
)

/**
 * Raised when the server reports the requested instance no longer exists (`No such instance` or 404).
 */
class NoSuchInstanceException(
    val instanceId: String,
    val errorMessage: String = "No such instance: $instanceId",
    cause: Throwable? = null,
) : ComsException(errorMessage, cause)

/**
 * Raised when the WebSocket transport closes or fails before an in-flight RPC completes.
 */
class ComsDisconnectedException(
    message: String,
    cause: Throwable? = null,
) : ComsException(message, cause)

/**
 * Raised when an RPC (such as `verifyConnection`) exceeds its response deadline.
 */
class ComsTimeoutException(
    message: String,
) : ComsException(message)
