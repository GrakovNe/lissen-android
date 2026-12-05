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
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.domain.connection.ServerRequestHeader
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RouteProbeTest {
  private val context = mockk<Context>(relaxed = true)
  private val connection = mockk<ConnectionPreferences>(relaxed = true)
  private val requestHeadersProvider = mockk<RequestHeadersProvider>()

  private val servers = mutableListOf<MockWebServer>()
  private val unansweredRequests = CountDownLatch(1)

  private lateinit var probe: RouteProbe

  @BeforeEach
  fun setUp() {
    every { connection.getSslBypass() } returns true
    every { connection.getClientCertAlias() } returns null
    every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()

    probe = RouteProbe(context, connection, requestHeadersProvider)
  }

  @AfterEach
  fun tearDown() {
    unansweredRequests.countDown()
    servers.forEach { it.close() }
  }

  @Test
  fun `finds nothing when no addresses are configured`() {
    assertNull(firstServing())
  }

  @Test
  fun `finds the address the server answers on`() {
    val server = audiobookshelf()

    assertEquals(localUrl(server), firstServing(localUrl(server)))
  }

  @Test
  fun `finds nothing when nobody is listening`() {
    val dead = LocalUrl(route = "http://127.0.0.1:${unusedPort()}/")

    assertNull(firstServing(dead))
  }

  @Test
  fun `asks the ping endpoint`() {
    val server = audiobookshelf()

    firstServing(localUrl(server))

    assertEquals("/ping", server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
  }

  @Test
  fun `asks the ping endpoint below the base path of the address`() {
    val server = audiobookshelf()
    val route = LocalUrl(route = server.url("/audiobookshelf/").toString())

    assertEquals(route, firstServing(route))
    assertEquals("/audiobookshelf/ping", server.takeRequest(2, TimeUnit.SECONDS)?.url?.encodedPath)
  }

  @Test
  fun `asks with the configured request headers`() {
    every { requestHeadersProvider.fetchRequestHeaders() } returns
      listOf(
        ServerRequestHeader("X-Proxy-Token", "secret"),
        ServerRequestHeader("User-Agent", "Lissen-Test"),
      )
    val server = audiobookshelf()

    firstServing(localUrl(server))

    val request = server.takeRequest(2, TimeUnit.SECONDS)
    assertEquals("secret", request?.headers?.get("X-Proxy-Token"))
    assertEquals("Lissen-Test", request?.headers?.get("User-Agent"))
  }

  @Test
  fun `rejects an error response`() {
    val server = answering(response(code = 401, body = SUCCESS_BODY))

    assertNull(firstServing(localUrl(server)))
  }

  @Test
  fun `rejects a foreign server answering on the same address`() {
    val router = answering(response(body = "<html><title>Router Setup</title></html>"))

    assertNull(firstServing(localUrl(router)))
  }

  @Test
  fun `rejects a redirect even when it leads to a server`() {
    val server = audiobookshelf()
    val portal =
      answering(
        MockResponse
          .Builder()
          .code(302)
          .addHeader("Location", server.url("/ping").toString())
          .build(),
      )

    assertNull(firstServing(localUrl(portal)))
  }

  @Test
  fun `skips an address that is not a url`() {
    val server = audiobookshelf()

    assertNull(firstServing(LocalUrl(route = "http://not a host/")))
    assertEquals(localUrl(server), firstServing(LocalUrl(route = "http://not a host/"), localUrl(server)))
  }

  @Test
  fun `skips an address when a request header is malformed`() {
    every { requestHeadersProvider.fetchRequestHeaders() } returns listOf(ServerRequestHeader("Bad Name\n", "value"))
    val server = audiobookshelf()

    assertNull(firstServing(localUrl(server)))
  }

  @Test
  fun `finds the serving address listed after a foreign one`() {
    val foreign = answering(response(body = "<html>nginx</html>"))
    val server = audiobookshelf()

    assertEquals(localUrl(server), firstServing(localUrl(foreign), localUrl(server)))
  }

  @Test
  fun `does not wait for an address that never answers once another one serves`() {
    probe.timeout = 10.minutes
    val silent = neverAnswering()
    val server = audiobookshelf()

    val chosen =
      assertTimeoutPreemptively<LocalUrl?>(Duration.ofSeconds(5)) {
        firstServing(localUrl(silent), localUrl(server))
      }

    assertEquals(localUrl(server), chosen)
  }

  @Test
  fun `gives up on an address that never answers`() {
    probe.timeout = 200.milliseconds
    val silent = neverAnswering()

    assertNull(firstServing(localUrl(silent)))
  }

  @Test
  fun `answers SERVES for a server`() {
    val server = audiobookshelf()

    assertEquals(RouteProbe.Answer.SERVES, answer(server.url("/").toString()))
  }

  @Test
  fun `answers REFUSED when nobody is listening`() {
    assertEquals(RouteProbe.Answer.REFUSED, answer("http://127.0.0.1:${unusedPort()}/"))
  }

  @Test
  fun `answers REFUSED for a foreign server`() {
    val router = answering(response(body = "<html><title>Router Setup</title></html>"))

    assertEquals(RouteProbe.Answer.REFUSED, answer(router.url("/").toString()))
  }

  @Test
  fun `answers REFUSED when https is asked on a port that speaks plain http`() {
    PlainHttpServer(SUCCESS_BODY).use { server ->
      assertEquals(RouteProbe.Answer.REFUSED, answer("https://127.0.0.1:${server.port}/"))
    }
  }

  @Test
  fun `answers SILENT for an address that never answers`() {
    val silent = neverAnswering()

    assertEquals(RouteProbe.Answer.SILENT, answer(silent.url("/").toString(), timeout = 200.milliseconds))
  }

  @Test
  fun `answers SILENT for an address that is not a url`() {
    assertEquals(RouteProbe.Answer.SILENT, answer("http://not a host/"))
  }

  private fun answer(
    url: String,
    timeout: kotlin.time.Duration = 2.seconds,
  ): RouteProbe.Answer = runBlocking { probe.answer(url, timeout) }

  private fun firstServing(vararg routes: LocalUrl): LocalUrl? = runBlocking { probe.firstServing(routes.toList()) }

  private fun audiobookshelf(): MockWebServer = answering(response(body = SUCCESS_BODY))

  private fun answering(response: MockResponse): MockWebServer =
    started(
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = response
      },
    )

  private fun neverAnswering(): MockWebServer =
    started(
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          unansweredRequests.await()
          return response(code = 503, body = "")
        }
      },
    )

  private fun started(dispatcher: Dispatcher): MockWebServer =
    MockWebServer().apply {
      this.dispatcher = dispatcher
      start()
      servers.add(this)
    }

  private fun response(
    code: Int = 200,
    body: String,
  ): MockResponse =
    MockResponse
      .Builder()
      .code(code)
      .body(body)
      .build()

  private val routes = mutableMapOf<MockWebServer, LocalUrl>()

  private fun localUrl(server: MockWebServer) = routes.getOrPut(server) { LocalUrl(route = server.url("/").toString()) }

  private fun unusedPort(): Int = ServerSocket(0).use { it.localPort }

  companion object {
    private const val SUCCESS_BODY = """{"success":true}"""
  }
}
