package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.grakovne.lissen.channel.audiobookshelf.common.api.RequestHeadersProvider
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SchemeResolverTest {
  private val context = mockk<Context>(relaxed = true)
  private val connection = mockk<ConnectionPreferences>(relaxed = true)
  private val requestHeadersProvider = mockk<RequestHeadersProvider>()

  private val servers = mutableListOf<MockWebServer>()
  private val sockets = mutableListOf<ServerSocket>()

  private lateinit var resolver: SchemeResolver

  @BeforeEach
  fun setUp() {
    every { connection.getSslBypass() } returns true
    every { connection.getClientCertAlias() } returns null
    every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()

    resolver = SchemeResolver(RouteProbe(context, connection, requestHeadersProvider))
  }

  @AfterEach
  fun tearDown() {
    servers.forEach { it.close() }
    sockets.forEach { it.close() }
  }

  @Test
  fun `keeps an address with http as it is without asking the network`() {
    val server = audiobookshelf()

    assertEquals("http://sitename.org", resolve("http://sitename.org"))
    assertEquals(0, server.requestCount)
  }

  @Test
  fun `keeps an address with https as it is without asking the network`() {
    assertEquals("HTTPS://sitename.org/abs", resolve("  HTTPS://sitename.org/abs "))
  }

  @Test
  fun `gives nothing for an address with a scheme that is not http`() {
    assertNull(resolve("ftp://sitename.org"))
  }

  @Test
  fun `gives nothing for an empty address`() {
    assertNull(resolve("   "))
  }

  @Test
  fun `falls back to http when the port does not speak https`() {
    PlainHttpServer(SUCCESS_BODY).use { server ->
      assertEquals("http://127.0.0.1:${server.port}", resolve("127.0.0.1:${server.port}"))
      assertEquals(1, server.tlsAttempts.get())
      assertEquals(1, server.httpRequests.get())
    }
  }

  @Test
  fun `keeps the base path of an address`() {
    PlainHttpServer(SUCCESS_BODY).use { server ->
      assertEquals("http://127.0.0.1:${server.port}/abs/", resolve("127.0.0.1:${server.port}/abs/"))
    }
  }

  @Test
  fun `gives nothing when the http answer is not from a server`() {
    PlainHttpServer("<html>nginx</html>").use { server ->
      assertNull(resolve("127.0.0.1:${server.port}"))
    }
  }

  @Test
  fun `gives nothing when nobody is listening`() {
    val port = ServerSocket(0).use { it.localPort }

    assertNull(resolve("127.0.0.1:$port"))
  }

  @Test
  fun `does not fall back to http when https stays silent`() {
    val connections = AtomicInteger()
    val silent = silentSocket(connections)

    assertNull(resolve("127.0.0.1:${silent.localPort}", timeout = 300.milliseconds))
    assertEquals(1, connections.get())
  }

  private fun resolve(
    input: String,
    timeout: kotlin.time.Duration = 2.seconds,
  ): String? = runBlocking { resolver.resolve(input, timeout) }

  private fun audiobookshelf(): MockWebServer = answering(MockResponse.Builder().body(SUCCESS_BODY).build())

  private fun answering(response: MockResponse): MockWebServer =
    MockWebServer().apply {
      dispatcher =
        object : Dispatcher() {
          override fun dispatch(request: RecordedRequest): MockResponse = response
        }
      start()
      servers.add(this)
    }

  // accepts connections and never writes a byte, so a TLS handshake waits until it times out
  private fun silentSocket(connections: AtomicInteger): ServerSocket =
    ServerSocket(0).also { socket ->
      sockets.add(socket)
      thread(isDaemon = true) {
        val accepted = mutableListOf<java.net.Socket>()
        runCatching {
          while (!socket.isClosed) {
            accepted.add(socket.accept())
            connections.incrementAndGet()
          }
        }
        accepted.forEach { runCatching { it.close() } }
      }
    }

  private companion object {
    const val SUCCESS_BODY = """{"success":true}"""
  }
}
