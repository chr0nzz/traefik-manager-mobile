package dev.chr0nzz.traefikmanager.data.repo

import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object RestartDrop {

    private val proxyCodes = setOf(502, 504)

    fun proxyReply(code: Int, serverMessage: String?): Boolean = code in proxyCodes && serverMessage.isNullOrBlank()

    fun dropped(error: Throwable): Boolean = lost(error) || error.suppressed.any(::lost)

    private fun lost(error: Throwable): Boolean = when (error) {
        is ConnectException, is NoRouteToHostException, is PortUnreachableException,
        is UnknownHostException, is SocketTimeoutException, is SSLException -> false
        is EOFException, is SocketException -> true
        is IOException -> error.cause is EOFException ||
            error.message.orEmpty().startsWith("unexpected end of stream") ||
            error.javaClass.name == "okhttp3.internal.http2.StreamResetException"
        else -> false
    }
}
