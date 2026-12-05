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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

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

    assertEquals(localUrl(server).route, firstServing(localUrl(server)))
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

    assertEquals(route.route, firstServing(route))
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
    assertEquals(localUrl(server).route, firstServing(LocalUrl(route = "http://not a host/"), localUrl(server)))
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

    assertEquals(localUrl(server).route, firstServing(localUrl(foreign), localUrl(server)))
  }

  @Test
  fun `gives up on an address that never answers`() {
    probe.localTimeout = 200.milliseconds
    val silent = neverAnswering()

    assertNull(firstServing(localUrl(silent)))
  }

  @Test
  fun `answers with the address it reached for an address without a scheme`() {
    val plain = audiobookshelf()
    val bare = LocalUrl(route = plain.url("/").toString().removePrefix("http://"))

    assertEquals("http://localhost:${plain.port}/", firstServing(bare))
    assertEquals("/ping", lastPath(plain))
  }

  @Test
  fun `asks every address at once instead of one after another`() {
    probe.localTimeout = 10.minutes
    val slow = neverAnswering()
    val fast = audiobookshelf()

    // both addresses are asked at the same time, so the silent one does not add its timeout
    val chosen =
      firstServingAddress(localUrl(slow).route, localUrl(fast).route)

    assertEquals(localUrl(fast).route, chosen)
  }

  @Test
  fun `asks the unprotected variant only once the protected one is out of the way`() {
    val plain = audiobookshelf()
    val bare = LocalUrl(route = "localhost:${plain.port}")

    // https is asked first and gives up on its own, so http only comes after that
    assertEquals("http://localhost:${plain.port}/", firstServing(bare))
    assertEquals("/ping", lastPath(plain))
  }

  private fun firstServing(vararg routes: LocalUrl): String? = runBlocking { probe.firstServing(routes.toList()) }

  private fun firstServingAddress(vararg urls: String): String? =
    runBlocking { probe.firstServingAddress(urls.toList(), timeout = probe.localTimeout) }

  // the ping of the last request the server got, a failed https probe leaves its own behind
  private fun lastPath(server: MockWebServer): String? {
    var path: String? = null

    generateSequence(server.takeRequest(2, TimeUnit.SECONDS)) { server.takeRequest(2, TimeUnit.SECONDS) }
      .forEach { path = it.url.encodedPath }

    return path
  }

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
