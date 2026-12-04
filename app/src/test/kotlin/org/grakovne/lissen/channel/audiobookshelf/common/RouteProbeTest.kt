package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The probe is exercised against real HTTP servers rather than a mocked client: whether an address is
 * usable is decided by sockets and timeouts, and a mock would only restate the code under test.
 */
class RouteProbeTest {
  private val context = mockk<Context>(relaxed = true)
  private val connection = mockk<ConnectionPreferences>(relaxed = true)

  private val servers = mutableListOf<MockWebServer>()
  private lateinit var probe: RouteProbe

  @BeforeEach
  fun setUp() {
    every { connection.getSslBypass() } returns true
    every { connection.getClientCertAlias() } returns null

    probe = RouteProbe(context, connection)
  }

  @AfterEach
  fun tearDown() {
    servers.forEach { it.close() }
  }

  @Test
  fun `finds nothing when no addresses are configured`() {
    assertNull(runBlocking { probe.firstAnswering(emptyList()) })
  }

  @Test
  fun `finds the address the server answers on`() {
    val server = startServer(MockResponse.Builder().code(200).build())

    assertEquals(server.url("/").toString(), runBlocking { probe.firstAnswering(listOf(localUrl(server))) }?.route)
  }

  @Test
  fun `finds nothing when nobody is listening`() {
    val dead = LocalUrl(route = "http://127.0.0.1:${deadPort()}/")

    assertNull(runBlocking { probe.firstAnswering(listOf(dead)) })
  }

  @Test
  fun `counts an error response as an answer because the server is what is being tested`() {
    val server = startServer(MockResponse.Builder().code(401).build())

    assertEquals(server.url("/").toString(), runBlocking { probe.firstAnswering(listOf(localUrl(server))) }?.route)
  }

  @Test
  fun `asks the ping endpoint`() {
    val server = startServer(MockResponse.Builder().code(200).build())

    runBlocking { probe.firstAnswering(listOf(localUrl(server))) }

    assertEquals("/ping", server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
  }

  @Test
  fun `prefers the first configured address when several of them answer`() {
    val first = startServer(MockResponse.Builder().code(200).build())
    val second = startServer(MockResponse.Builder().code(200).build())

    val chosen = runBlocking { probe.firstAnswering(listOf(localUrl(first), localUrl(second))) }

    assertEquals(first.url("/").toString(), chosen?.route)
  }

  @Test
  fun `falls through to the next address when the first one does not answer`() {
    val dead = LocalUrl(route = "http://127.0.0.1:${deadPort()}/")
    val alive = startServer(MockResponse.Builder().code(200).build())

    val chosen = runBlocking { probe.firstAnswering(listOf(dead, localUrl(alive))) }

    assertEquals(alive.url("/").toString(), chosen?.route)
  }

  /**
   * Each server answers only once it has seen the other one's request, which can happen only if both
   * are asked at the same time. A probe that went through the addresses one after another would block
   * on the first one forever and never ask the second, so nothing would be found.
   */
  @Test
  fun `asks every address at the same time`() {
    val arrived = CountDownLatch(2)
    val barrier =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          arrived.countDown()
          arrived.await(5, TimeUnit.SECONDS)
          return MockResponse.Builder().code(200).build()
        }
      }

    val first = MockWebServer().apply { dispatcher = barrier }
    val second = MockWebServer().apply { dispatcher = barrier }
    first.start()
    second.start()
    servers.addAll(listOf(first, second))

    val chosen = runBlocking { probe.firstAnswering(listOf(localUrl(first), localUrl(second))) }

    assertEquals(first.url("/").toString(), chosen?.route)
  }

  private fun startServer(response: MockResponse): MockWebServer =
    MockWebServer().apply {
      enqueue(response)
      start()
      servers.add(this)
    }

  private fun localUrl(server: MockWebServer) = LocalUrl(route = server.url("/").toString())

  /** A port the OS hands out and immediately releases, so nothing is listening on it. */
  private fun deadPort(): Int = ServerSocket(0).use { it.localPort }
}
