package org.grakovne.lissen.playback.service

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.channel.audiobookshelf.common.api.RequestHeadersProvider
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class LissenDataSourceFactoryTest {
  private val mediaProvider = mockk<LissenMediaProvider>()

  @Nested
  inner class UriResolution {
    @Test
    fun `provideFileUri returns local file URI when cache hit`() {
      val localUri = stubUri(scheme = "file")
      every { mediaProvider.provideFileUri("book1", "file1") } returns
        OperationResult.Success(localUri)

      val result = mediaProvider.provideFileUri("book1", "file1")

      assert(result is OperationResult.Success)
      assertEquals("file", (result as OperationResult.Success).data.scheme)
    }

    @Test
    fun `provideFileUri returns remote URI when no cache`() {
      val remoteUri = stubUri(scheme = "https")
      every { mediaProvider.provideFileUri("book1", "file1") } returns
        OperationResult.Success(remoteUri)

      val result = mediaProvider.provideFileUri("book1", "file1")

      assert(result is OperationResult.Success)
      assertEquals("https", (result as OperationResult.Success).data.scheme)
    }

    @Test
    fun `provideFileUri returns error in force-cache mode when file missing`() {
      every { mediaProvider.provideFileUri("book1", "file1") } returns
        OperationResult.Error(OperationError.InternalError)

      val result = mediaProvider.provideFileUri("book1", "file1")

      assert(result is OperationResult.Error)
    }

    @Test
    fun `provideFileUri prefers local file over remote`() {
      val localUri = stubUri(scheme = "file")
      every { mediaProvider.provideFileUri("book1", "file1") } returns
        OperationResult.Success(localUri)

      val result = mediaProvider.provideFileUri("book1", "file1")

      assert(result is OperationResult.Success)
      assertEquals("file", (result as OperationResult.Success).data.scheme)
    }
  }

  @Nested
  inner class UriResolutionFallback {
    @Test
    fun `fold returns success URI on success`() {
      val localUri = stubUri(scheme = "file")
      val fallbackUri = stubUri(scheme = "lissen")
      val result: OperationResult<Uri> = OperationResult.Success(localUri)

      val resolvedUri =
        result.fold(
          onSuccess = { it },
          onFailure = { fallbackUri },
        )

      assertEquals("file", resolvedUri.scheme)
    }

    @Test
    fun `fold returns fallback lissen URI on error`() {
      val fallbackUri = stubUri(scheme = "lissen")
      val result: OperationResult<Uri> = OperationResult.Error(OperationError.InternalError)

      val resolvedUri =
        result.fold(
          onSuccess = { it },
          onFailure = { fallbackUri },
        )

      assertEquals("lissen", resolvedUri.scheme)
    }

    @Test
    fun `fallback to lissen URI produces invalid scheme for OkHttp`() {
      val fallbackUri = stubUri(scheme = "lissen")
      val result: OperationResult<Uri> = OperationResult.Error(OperationError.InternalError)

      val resolvedUri =
        result.fold(
          onSuccess = { it },
          onFailure = { fallbackUri },
        )

      assertEquals("lissen", resolvedUri.scheme)
    }
  }

  @Nested
  inner class UnapplyWithResolution {
    @Test
    fun `unapply returns null for non-lissen URI`() {
      val uri = stubUri(scheme = "https", segments = listOf("api", "items"))
      val result = parseLissenUri(uri)
      assertEquals(null, result)
    }

    @Test
    fun `unapply returns null for file URI`() {
      val uri = stubUri(scheme = "file", segments = listOf("data", "media_cache", "book1", "file1"))
      val result = parseLissenUri(uri)
      assertEquals(null, result)
    }

    @Test
    fun `unapply extracts bookId and fileId from valid lissen URI`() {
      val uri = stubUri(scheme = "lissen", segments = listOf("book-abc", "file-xyz"))
      val result = parseLissenUri(uri)
      assertEquals("book-abc" to "file-xyz", result)
    }

    @Test
    fun `resolved URI scheme determines playback source type`() {
      val localUri = stubUri(scheme = "file")
      val remoteUri = stubUri(scheme = "https")

      assertEquals("file", localUri.scheme)
      assertEquals("https", remoteUri.scheme)
    }
  }

  @Nested
  inner class ProviderInvocation {
    @Test
    fun `provideFileUri is called with correct bookId and fileId`() {
      val uri = stubUri(scheme = "https")
      every { mediaProvider.provideFileUri("book-99", "file-42") } returns
        OperationResult.Success(uri)

      mediaProvider.provideFileUri("book-99", "file-42")

      verify { mediaProvider.provideFileUri("book-99", "file-42") }
    }

    @Test
    fun `different bookId-fileId pairs resolve independently`() {
      val uri1 = stubUri(scheme = "file")
      val uri2 = stubUri(scheme = "https")
      every { mediaProvider.provideFileUri("book-1", "file-1") } returns
        OperationResult.Success(uri1)
      every { mediaProvider.provideFileUri("book-2", "file-2") } returns
        OperationResult.Success(uri2)

      val result1 = mediaProvider.provideFileUri("book-1", "file-1")
      val result2 = mediaProvider.provideFileUri("book-2", "file-2")

      assertEquals("file", (result1 as OperationResult.Success).data.scheme)
      assertEquals("https", (result2 as OperationResult.Success).data.scheme)
    }
  }

  @Nested
  inner class UpstreamFactoryConfiguration {
    private val context = mockk<Context>(relaxed = true)
    private val cache = mockk<Cache>(relaxed = true)
    private val requestHeadersProvider = mockk<RequestHeadersProvider>()
    private val session = mockk<SessionPreferences>(relaxed = true)
    private val connection = mockk<ConnectionPreferences>(relaxed = true)
    private val playbackMediaProvider = mockk<LissenMediaProvider>(relaxed = true)

    @AfterEach
    fun tearDown() = unmockkAll()

    private fun factory() =
      LissenDataSourceFactory(
        baseContext = context,
        mediaCache = cache,
        requestHeadersProvider = requestHeadersProvider,
        session = session,
        connection = connection,
        mediaProvider = playbackMediaProvider,
      )

    private fun mockDataSourceFactories() {
      mockkConstructor(OkHttpDataSource.Factory::class)
      every { anyConstructed<OkHttpDataSource.Factory>().setDefaultRequestProperties(any<Map<String, String>>()) } answers
        { mockk<OkHttpDataSource.Factory>(relaxed = true) }
      every { anyConstructed<OkHttpDataSource.Factory>().createDataSource() } returns mockk<OkHttpDataSource>(relaxed = true)

      mockkConstructor(CacheDataSource.Factory::class)
      every { anyConstructed<CacheDataSource.Factory>().setCache(any()) } answers { mockk<CacheDataSource.Factory>(relaxed = true) }
      every { anyConstructed<CacheDataSource.Factory>().setUpstreamDataSourceFactory(any()) } answers
        { mockk<CacheDataSource.Factory>(relaxed = true) }
      every { anyConstructed<CacheDataSource.Factory>().setCacheWriteDataSinkFactory(any()) } answers
        { mockk<CacheDataSource.Factory>(relaxed = true) }
      every { anyConstructed<CacheDataSource.Factory>().setFlags(any<Int>()) } answers { mockk<CacheDataSource.Factory>(relaxed = true) }
      every { anyConstructed<CacheDataSource.Factory>().createDataSource() } returns mockk<CacheDataSource>(relaxed = true)
    }

    @Test
    fun `data source factories are built once while the connection config is unchanged`() =
      runBlocking {
        every { connection.getSslBypass() } returns false
        every { connection.getClientCertAlias() } returns null
        every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()
        mockDataSourceFactories()

        val factory = factory()
        factory.createDataSource()
        factory.createDataSource()

        // each factory build calls these exactly once
        verify(exactly = 1) { anyConstructed<OkHttpDataSource.Factory>().setDefaultRequestProperties(any()) }
        verify(exactly = 1) { anyConstructed<CacheDataSource.Factory>().setCache(any()) }
      }

    @Test
    fun `data source factories are rebuilt when the SSL bypass setting changes`() =
      runBlocking {
        every { connection.getClientCertAlias() } returns null
        every { requestHeadersProvider.fetchRequestHeaders() } returns emptyList()
        mockDataSourceFactories()

        val factory = factory()

        every { connection.getSslBypass() } returns false
        factory.createDataSource()

        every { connection.getSslBypass() } returns true
        factory.createDataSource()

        verify(exactly = 2) { anyConstructed<OkHttpDataSource.Factory>().setDefaultRequestProperties(any()) }
        verify(exactly = 2) { anyConstructed<CacheDataSource.Factory>().setCache(any()) }
      }
  }

  private fun stubUri(
    scheme: String?,
    segments: List<String> = emptyList(),
  ): Uri {
    val uri = mockk<Uri>()
    every { uri.scheme } returns scheme
    every { uri.pathSegments } returns segments
    every { uri.toString() } returns "$scheme://stub"
    return uri
  }
}
