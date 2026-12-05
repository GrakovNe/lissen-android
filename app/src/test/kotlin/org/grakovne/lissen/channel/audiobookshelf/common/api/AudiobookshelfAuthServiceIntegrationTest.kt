package org.grakovne.lissen.channel.audiobookshelf.common.api

import android.content.Context
import android.net.Uri
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.channel.audiobookshelf.common.converter.AuthMethodResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LoginResponseConverter
import org.grakovne.lissen.channel.common.AuthData
import org.grakovne.lissen.channel.common.AuthMethod
import org.grakovne.lissen.channel.common.Authorized
import org.grakovne.lissen.channel.common.AuthorizedAuthData
import org.grakovne.lissen.channel.common.HostResolver
import org.grakovne.lissen.channel.common.OAuthContextCache
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.channel.common.Pkce
import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real Retrofit stack against [MockWebServer]. The OAuth browser round trip is out of scope. */
class AudiobookshelfAuthServiceIntegrationTest {
  private val server = MockWebServer()

  private val context = mockk<Context>(relaxed = true)
  private val session = mockk<SessionPreferences>(relaxed = true)
  private val connection = mockk<ConnectionPreferences>(relaxed = true)
  private val requestHeadersProvider = mockk<RequestHeadersProvider>()
  private val contextCache = mockk<OAuthContextCache>(relaxed = true)
  private val hostResolver = mockk<HostResolver>(relaxed = true)

  private lateinit var service: AudiobookshelfAuthService

  private val loggedUser =
    """
    {"user":{"id":"u1","token":"tok","refreshToken":"rtok","accessToken":"atok","username":"demo"},
     "userDefaultLibraryId":"lib1"}
    """.trimIndent()

  @BeforeEach
  fun setUp() {
    server.start()

    val base = server.url("").toString()
    val routeProbe =
      mockk<RouteProbe>(relaxed = true).also { probe ->
        coEvery { probe.firstServingAddress(any(), any()) } coAnswers {
          firstArg<List<String>>()
            .firstOrNull { candidate -> candidate.startsWith(base) }
        }
      }

    val resolver = HostResolver(routeProbe)
    coEvery { hostResolver.resolve(any()) } coAnswers { resolver.resolve(firstArg()) }

    every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()
    every { connection.getSslBypass() } returns false
    every { connection.getClientCertAlias() } returns null
    every { connection.getCustomHeaders() } returns emptyList()

    service =
      AudiobookshelfAuthService(
        context = context,
        loginResponseConverter = LoginResponseConverter(),
        requestHeadersProvider = requestHeadersProvider,
        session = session,
        connection = connection,
        contextCache = contextCache,
        authMethodResponseConverter = AuthMethodResponseConverter(),
        hostResolver = hostResolver,
      )
  }

  @AfterEach
  fun tearDown() {
    runCatching { server.close() }
    unmockkAll()
  }

  @Test
  fun `authorize posts credentials and maps the logged user`() =
    runBlocking {
      server.enqueue(json(loggedUser))

      var callback: Authorized? = null
      val result = service.authorize(server.url("").toString(), "demo", "secret") { callback = it }

      val request = server.takeRequest()
      assertEquals("/login", request.url.encodedPath)
      assertTrue(request.body?.utf8()?.contains("\"demo\"") == true)

      val expected = UserAccount(token = "tok", accessToken = "atok", refreshToken = "rtok", username = "demo", preferredLibraryId = "lib1")
      assertEquals(OperationResult.Success(expected), result)
      assertEquals(expected, callback?.account)
      assertEquals(server.url("").toString(), callback?.host)
    }

  @Test
  fun `authorize reports the address it reached, not the one that was typed`() =
    runBlocking {
      server.enqueue(json(loggedUser))

      var callback: Authorized? = null
      val bare = server.url("").toString().removePrefix("http://")

      service.authorize(bare, "demo", "secret") { callback = it }

      assertEquals(server.url("").toString(), callback?.host)
    }

  @Test
  fun `authorize rejects a malformed host without touching the network`() =
    runBlocking {
      val result = service.authorize("not a host", "demo", "secret") { }

      assertEquals(OperationResult.Error<UserAccount>(OperationError.InvalidCredentialsHost), result)
      assertEquals(0, server.requestCount)
    }

  @Test
  fun `authorize maps wrong credentials to unauthorized`() =
    runBlocking {
      server.enqueue(MockResponse.Builder().code(401).build())

      val result = service.authorize(server.url("").toString(), "demo", "wrong") { }

      assertEquals(OperationResult.Error<UserAccount>(OperationError.Unauthorized), result)
    }

  @Test
  fun `fetchAuthMethods reads the status endpoint`() =
    runBlocking {
      stubUriParsing()
      server.enqueue(json("""{"authMethods":["local","openid","saml"],"authFormData":{"authOpenIDButtonText":"Continue with SSO"}}"""))

      val result = service.fetchAuthMethods(server.url("").toString())

      assertEquals("/status", server.takeRequest().url.encodedPath)
      assertEquals(
        OperationResult.Success(
          AuthorizedAuthData(
            AuthData(
              methods = listOf(AuthMethod.CREDENTIALS, AuthMethod.O_AUTH),
              oauthLoginText = "Continue with SSO",
            ),
            server.url("").toString(),
          ),
        ),
        result,
      )
    }

  @Test
  fun `fetchAuthMethods falls back to empty data when the server fails`() =
    runBlocking {
      stubUriParsing()
      server.enqueue(MockResponse.Builder().code(500).build())

      val result = service.fetchAuthMethods(server.url("").toString())

      assertEquals(
        OperationResult.Success(AuthorizedAuthData(AuthData.empty, server.url("").toString())),
        result,
      )
    }

  @Test
  fun `fetchAuthMethods reports the address it reached for a bare one`() =
    runBlocking {
      stubUriParsing()
      server.enqueue(json("""{"authMethods":["local"],"authFormData":{}}"""))

      val bare = server.url("").toString().removePrefix("http://")
      val result = service.fetchAuthMethods(bare)

      assertEquals(server.url("").toString(), (result as OperationResult.Success).data.host)
    }

  @Test
  fun `exchangeToken talks to the server the flow started on and reports it back`() =
    runBlocking {
      stubUriParsing()
      server.enqueue(json(loggedUser))
      stubOauthContext(server.url("").toString())

      val answered = CountDownLatch(1)
      var authorized: Authorized? = null
      service.exchangeToken(
        "the-code",
        onSuccess = {
          authorized = it
          answered.countDown()
        },
        onFailure = { answered.countDown() },
      )

      val request = server.takeRequest()
      assertEquals("/auth/openid/callback", request.url.encodedPath)
      assertEquals("the-code", request.url.queryParameter("code"))
      assertTrue(answered.await(5, TimeUnit.SECONDS))
      assertEquals("demo", authorized?.account?.username)
      assertEquals(server.url("").toString(), authorized?.host)
    }

  @Test
  fun `exchangeToken asks for nothing when no server was started on`() =
    runBlocking {
      stubUriParsing()

      var failure: String? = null
      service.exchangeToken("the-code", onSuccess = { }, onFailure = { failure = it })

      assertEquals("invalid_host", failure)
      assertEquals(0, server.requestCount)
    }

  private fun stubOauthContext(host: String) {
    every { contextCache.readHost() } returns host
    every { contextCache.readPkce() } returns Pkce("verifier", "challenge", "state")
    every { contextCache.readCookies() } returns "session=abc"
  }

  private fun json(body: String) =
    MockResponse
      .Builder()
      .code(200)
      .body(body)
      .addHeader("Content-Type", "application/json")
      .build()

  private fun stubUriParsing() {
    mockkStatic(Uri::class)

    every { Uri.parse(any()) } answers {
      val path = mutableListOf(firstArg<String>().trimEnd('/'))
      val query = mutableListOf<String>()

      val uri = mockk<Uri>()
      val builder = mockk<Uri.Builder>()
      every { uri.buildUpon() } returns builder
      every { builder.appendPath(any()) } answers {
        path.add("/" + firstArg<String>())
        builder
      }
      every { builder.appendEncodedPath(any()) } answers {
        path.add("/" + firstArg<String>())
        builder
      }
      every { builder.appendQueryParameter(any(), any()) } answers {
        query.add("${firstArg<String>()}=${secondArg<String>()}")
        builder
      }
      every { builder.build() } answers {
        val suffix = if (query.isEmpty()) "" else "?${query.joinToString("&")}"
        val built = mockk<Uri>()
        every { built.toString() } returns path.joinToString("") + suffix
        built
      }

      uri
    }
  }
}
