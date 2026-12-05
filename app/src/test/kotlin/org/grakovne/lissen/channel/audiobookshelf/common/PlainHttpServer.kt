package org.grakovne.lissen.channel.audiobookshelf.common

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A plain http server that turns a TLS handshake down with 400 and closes the connection, the way
 * Node and nginx do, and answers every http request with [body]. Counts the requests by scheme.
 */
class PlainHttpServer(
  private val body: String,
) : Closeable {
  private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

  val port: Int = socket.localPort
  val tlsAttempts = AtomicInteger()
  val httpRequests = AtomicInteger()

  init {
    thread(isDaemon = true) {
      while (!socket.isClosed) {
        val client = runCatching { socket.accept() }.getOrNull() ?: break
        thread(isDaemon = true) { client.use { serve(it) } }
      }
    }
  }

  private fun serve(client: Socket) {
    val input = client.getInputStream()
    val first = input.read()

    if (first == TLS_HANDSHAKE) {
      tlsAttempts.incrementAndGet()
      client.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n".toByteArray())
      return
    }

    val head = StringBuilder().append(first.toChar())
    while (!head.endsWith("\r\n\r\n")) {
      val next = input.read()
      if (next < 0) return
      head.append(next.toChar())
    }

    httpRequests.incrementAndGet()
    client.getOutputStream().write(
      "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
    )
  }

  override fun close() = socket.close()

  private companion object {
    const val TLS_HANDSHAKE = 0x16
  }
}
