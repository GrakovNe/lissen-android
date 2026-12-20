package org.grakovne.lissen.channel.audiobookshelf.common.api

import android.content.Context
import com.squareup.moshi.Moshi
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.channel.audiobookshelf.common.client.AudiobookshelfApiClient
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LoginResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.model.MediaProgressResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.bookmark.BookmarksItemResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.bookmark.BookmarksResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.metadata.LibraryResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.UserResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.UserStateResponse
import org.grakovne.lissen.channel.audiobookshelf.library.model.BookResponse
import org.grakovne.lissen.channel.audiobookshelf.podcast.model.PodcastResponse
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

/** The If-None-Match / 304 handshake through the real Retrofit stack against [MockWebServer]. */
class ConditionalCacheIntegrationTest {
  private val server = MockWebServer()

  private val context = mockk<Context>(relaxed = true)
  private val hostProvider = mockk<AudiobookshelfHostProvider>()
  private val session = mockk<SessionPreferences>(relaxed = true)
  private val connection = mockk<ConnectionPreferences>(relaxed = true)
  private val requestHeadersProvider = mockk<RequestHeadersProvider>()
  private val loginResponseConverter = mockk<LoginResponseConverter>(relaxed = true)

  private val cache = ConditionalCache()

  private lateinit var service: AudioBookShelfApiService
  private lateinit var repository: AudioBookshelfRepository

  private val progress = MediaProgressResponse("book-1", null, 42.0, false, 1000L, 0.5)
  private val bookmark = BookmarksItemResponse("book-1", 42.0, "My mark", 2000L)
  private val state = UserStateResponse(listOf(progress), listOf(bookmark))

  private val json =
    """
    {"mediaProgress":[{"libraryItemId":"book-1","episodeId":null,"currentTime":42.0,"isFinished":false,"lastUpdate":1000,"progress":0.5}],
     "bookmarks":[{"libraryItemId":"book-1","time":42.0,"title":"My mark","createdAt":2000}]}
    """.trimIndent()

  @BeforeEach
  fun setup() {
    server.start()

    coEvery { hostProvider.resolveHost() } returns Host.external(server.url("/").toString())
    every { hostProvider.invalidateInternalHost() } just Runs
    every { session.getAccessToken() } returns "token"
    every { connection.getSslBypass() } returns false
    every { connection.getClientCertAlias() } returns null
    every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()

    service =
      AudioBookShelfApiService(
        context = context,
        hostProvider = hostProvider,
        session = session,
        connection = connection,
        requestHeadersProvider = requestHeadersProvider,
        loginResponseConverter = loginResponseConverter,
        conditionalCache = cache,
      )

    val http =
      OkHttpClient
        .Builder()
        .addInterceptor(ConditionalCacheInterceptor(cache))
        .build()

    val api =
      Retrofit
        .Builder()
        .baseUrl(server.url("/"))
        .client(http)
        .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build()))
        .build()
        .create(AudiobookshelfApiClient::class.java)

    service.clientFactory = { _ -> AudioBookShelfApiService.ChannelClients(api = api, http = http) }

    repository = AudioBookshelfRepository(context, service)
  }

  @AfterEach
  fun tearDown() {
    runCatching { server.close() }
  }

  private suspend fun fetchUserState() = service.makeRequest { it.fetchUserState() }

  private fun ok(
    body: String,
    etag: String,
  ) = MockResponse
    .Builder()
    .code(200)
    .body(body)
    .addHeader("Content-Type", "application/json")
    .addHeader("ETag", etag)
    .build()

  private fun notModified(etag: String) =
    MockResponse
      .Builder()
      .code(304)
      .addHeader("ETag", etag)
      .build()

  @Test
  fun `retrofit deserializes the whole user state object`() =
    runTest {
      server.enqueue(ok(json, "\"v1\""))

      val result = fetchUserState()

      assertTrue(result is OperationResult.Success)
      assertEquals(state, (result as OperationResult.Success).data)

      val request = server.takeRequest()
      assertEquals("GET", request.method)
      assertNull(request.headers["If-None-Match"])
    }

  @Test
  fun `revalidates with If-None-Match and serves the cached object on 304 without re-downloading`() =
    runTest {
      server.enqueue(ok(json, "\"v1\""))
      fetchUserState()
      server.takeRequest()

      server.enqueue(notModified("\"v1\""))
      val result = fetchUserState()

      assertEquals(OperationResult.Success(state), result)

      val second = server.takeRequest()
      assertEquals("\"v1\"", second.headers["If-None-Match"])
      assertEquals(2, server.requestCount)
    }

  @Test
  fun `the user state is downloaded once and only revalidated afterwards`() =
    runTest {
      server.enqueue(ok(json, "\"v1\""))
      server.enqueue(notModified("\"v1\""))

      val user = repository.fetchUserInfoResponse()
      val again = fetchUserState()

      assertEquals(OperationResult.Success(UserResponse(listOf(progress))), user)
      assertEquals(OperationResult.Success(state), again)

      // only the first read transfers the body
      assertNull(server.takeRequest().headers["If-None-Match"])
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

  @Test
  fun `bookmarks come from the per-item endpoint, not the cached user state`() =
    runTest {
      server.enqueue(
        ok(
          """{"bookmarks":[{"libraryItemId":"book-1","time":42.0,"title":"My mark","createdAt":2000}]}""",
          "\"v1\"",
        ),
      )

      val bookmarks = repository.fetchBookmarks("book-1")

      assertEquals(OperationResult.Success(BookmarksResponse(listOf(bookmark))), bookmarks)

      val request = server.takeRequest()
      assertEquals("/api/me/bookmarks/book-1", request.url.encodedPath)
      assertNull(request.headers["If-None-Match"])
    }

  @Test
  fun `a changed payload replaces the cached object`() =
    runTest {
      server.enqueue(ok(json, "\"v1\""))
      fetchUserState()
      server.takeRequest()

      val changed =
        """
        {"mediaProgress":[],"bookmarks":[]}
        """.trimIndent()
      server.enqueue(ok(changed, "\"v2\""))

      val result = fetchUserState()

      assertEquals(OperationResult.Success(UserStateResponse(emptyList(), emptyList())), result)
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

  @Test
  fun `invalidateAll drops the etag so the next read fetches unconditionally`() =
    runTest {
      server.enqueue(ok(json, "\"v1\""))
      fetchUserState()
      server.takeRequest()

      cache.invalidateAll()

      server.enqueue(ok(json, "\"v2\""))
      fetchUserState()

      assertNull(server.takeRequest().headers["If-None-Match"])
    }

  @Test
  fun `a tagged endpoint with path and query params revalidates too`() =
    runTest {
      val libraryJson =
        """
        {"library":{"id":"lib1","name":"Audio","mediaType":"book","displayOrder":null},
         "filterdata":{"authors":[],"genres":[],"tags":[],"series":[]}}
        """.trimIndent()

      server.enqueue(ok(libraryJson, "\"v1\""))
      val first = repository.fetchLibrary("lib1")
      assertTrue(first is OperationResult.Success)
      val firstRequest = server.takeRequest()
      assertEquals("/api/libraries/lib1", firstRequest.url.encodedPath)
      assertNull(firstRequest.headers["If-None-Match"])

      server.enqueue(notModified("\"v1\""))
      val second = repository.fetchLibrary("lib1")

      // served from the cache, with the validator in the request
      assertEquals(first, second)
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

  @Test
  fun `a book and a podcast read from the same url never answer for each other`() =
    runTest {
      // a real server: the same payload and validator for every client type
      server.dispatcher = revalidatingServer(itemJson, etag = "\"v1\"")

      val podcast = service.makeRequest { it.fetchPodcastEpisode(itemId = "item-1") }
      // the podcast's validator must not be sent for the book: a 304 would serve the podcast as a book
      val book = service.makeRequest { it.fetchLibraryItem(itemId = "item-1") }

      assertInstanceOf(PodcastResponse::class.java, (podcast as OperationResult.Success).data)
      assertInstanceOf(BookResponse::class.java, (book as OperationResult.Success).data)
      assertNull(server.takeRequest().headers["If-None-Match"])
      assertNull(server.takeRequest().headers["If-None-Match"])

      // each type revalidates its own entry
      val podcastAgain = service.makeRequest { it.fetchPodcastEpisode(itemId = "item-1") }
      val bookAgain = service.makeRequest { it.fetchLibraryItem(itemId = "item-1") }

      assertInstanceOf(PodcastResponse::class.java, (podcastAgain as OperationResult.Success).data)
      assertInstanceOf(BookResponse::class.java, (bookAgain as OperationResult.Success).data)
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

  @Test
  fun `personalized feed revalidates with If-None-Match and serves the cached shelves on 304`() =
    runTest {
      val feedJson =
        """
        [{"id":"continue-listening","labelStringKey":"LabelContinueListening",
          "entities":[{"id":"item-1","libraryId":"lib1",
            "media":{"id":"media-1","metadata":{"title":"Book","subtitle":null,"authorName":"Author","author":null}}}]}]
        """.trimIndent()

      server.enqueue(ok(feedJson, "\"v1\""))
      val first = repository.fetchPersonalizedFeed("lib1")
      assertTrue(first is OperationResult.Success)
      assertNull(server.takeRequest().headers["If-None-Match"])

      server.enqueue(notModified("\"v1\""))
      val second = repository.fetchPersonalizedFeed("lib1")

      assertEquals(first, second)
      assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
    }

  private val itemJson =
    """
    {"id":"item-1","ino":"1","libraryId":"library-1","media":{"metadata":{"title":"Item"}},"addedAt":0,"ctimeMs":0}
    """.trimIndent()

  private fun revalidatingServer(
    body: String,
    etag: String,
  ) = object : Dispatcher() {
    override fun dispatch(request: RecordedRequest): MockResponse =
      when (request.headers["If-None-Match"]) {
        etag -> notModified(etag)
        else -> ok(body, etag)
      }
  }
}
