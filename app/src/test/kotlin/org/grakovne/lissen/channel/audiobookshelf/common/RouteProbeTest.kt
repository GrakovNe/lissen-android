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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The probe is exercised against real HTTP servers rather than a mocked client: whether an address
 * runs the server is decided by sockets, status codes and response bodies, and a mock would only
 * restate the code under test.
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
    assertNull(runBlocking { probe.firstServing(emptyList()) })
  }

  @Test
  fun `finds the address the server answers on`() {
    val server = startServer(ABS_RESPONSE)

    assertEquals(server.url("/").toString(), runBlocking { probe.firstServing(listOf(localUrl(server))) }?.route)
  }

  @Test
  fun `finds nothing when nobody is listening`() {
    val dead = LocalUrl(route = "http://127.0.0.1:${deadPort()}/")

    assertNull(runBlocking { probe.firstServing(listOf(dead)) })
  }

  @Test
  fun `asks the ping endpoint`() {
    val server = startServer(ABS_RESPONSE)

    runBlocking { probe.firstServing(listOf(localUrl(server))) }

    assertEquals("/ping", server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
  }

  @Test
  fun `rejects an error response`() {
    val server = startServer(MockResponse.Builder().code(401).body("""{"success":true}""").build())

    assertNull(runBlocking { probe.firstServing(listOf(localUrl(server))) })
  }

  /**
   * The regression this guards: a private address is probed on whatever network the phone is on, and
   * something is usually listening there. A router admin page or a captive portal answers 200 with its
   * own HTML, and accepting that would send every API call to a host that has no Audiobookshelf.
   */
  @Test
  fun `rejects a foreign server answering on the same address`() {
    val router = startServer(MockResponse.Builder().code(200).body("<html><title>Router Setup</title></html>").build())

    assertNull(runBlocking { probe.firstServing(listOf(localUrl(router))) })
  }

  @Test
  fun `rejects a redirect, the way a captive portal answers`() {
    val portal =
      startServer(
        MockResponse
          .Builder()
          .code(302)
          .addHeader("Location", "http://portal.example/login")
          .build(),
      )

    assertNull(runBlocking { probe.firstServing(listOf(localUrl(portal))) })
  }

  @Test
  fun `prefers the first configured address when several of them serve the server`() {
    val first = startServer(ABS_RESPONSE)
    val second = startServer(ABS_RESPONSE)

    val chosen = runBlocking { probe.firstServing(listOf(localUrl(first), localUrl(second))) }

    assertEquals(first.url("/").toString(), chosen?.route)
  }

  @Test
  fun `falls through to the next address when the first one does not serve`() {
    val foreign = startServer(MockResponse.Builder().code(200).body("<html>nginx</html>").build())
    val server = startServer(ABS_RESPONSE)

    val chosen = runBlocking { probe.firstServing(listOf(localUrl(foreign), localUrl(server))) }

    assertEquals(server.url("/").toString(), chosen?.route)
  }

  /**
   * Each server answers only once it has seen the other one's request, which can happen only if both
   * are asked at the same time. A probe that went through the addresses one after another would block
   * on the first forever and never ask the second, so nothing would be found.
   */
  @Test
  fun `asks every address at the same time`() {
    val arrived = CountDownLatch(2)
    val barrier =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          arrived.countDown()
          arrived.await(5, TimeUnit.SECONDS)
          return ABS_RESPONSE
        }
      }

    val first = MockWebServer().apply { dispatcher = barrier }
    val second = MockWebServer().apply { dispatcher = barrier }
    first.start()
    second.start()
    servers.addAll(listOf(first, second))

    val chosen = runBlocking { probe.firstServing(listOf(localUrl(first), localUrl(second))) }

    assertEquals(first.url("/").toString(), chosen?.route)
  }

  /**
   * The point of cancelling the tail: the second address is slow enough that waiting for it would push
   * the whole probe past the first one's timeout. The answer must arrive without that wait, otherwise
   * the probe costs the slowest address rather than the chosen one.
   */
  @Test
  fun `does not wait for the addresses below the one it chose`() {
    val server = startServer(ABS_RESPONSE)

    val slow =
      MockWebServer().apply {
        dispatcher =
          object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
              MockResponse
                .Builder()
                .code(200)
                .body("""{"success":true}""")
                .headersDelay(10, TimeUnit.SECONDS)
                .build()
          }
        start()
      }
    servers.add(slow)

    val startedAt = System.currentTimeMillis()
    val chosen = runBlocking { probe.firstServing(listOf(localUrl(server), localUrl(slow))) }
    val elapsed = System.currentTimeMillis() - startedAt

    assertEquals(server.url("/").toString(), chosen?.route)
    assertTrue(
      elapsed < TIMEOUT_MILLIS,
      "probe waited for the slow address: took ${elapsed}ms, timeout is ${TIMEOUT_MILLIS}ms",
    )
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

  companion object {
    private const val TIMEOUT_MILLIS = 3_000L

    /** What Audiobookshelf answers on /ping. */
    private val ABS_RESPONSE: MockResponse =
      MockResponse
        .Builder()
        .code(200)
        .body("""{"success":true}""")
        .build()
  }
}
