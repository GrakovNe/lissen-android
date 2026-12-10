package org.grakovne.lissen.content.cache.persistent

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.grakovne.lissen.channel.common.MediaChannel
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.content.cache.persistent.api.CachedBookRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedLibraryRepository
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityConverter
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityDetailedConverter
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityRecentConverter
import org.grakovne.lissen.content.cache.persistent.converter.CachedLibraryEntityConverter
import org.grakovne.lissen.content.cache.persistent.converter.MediaProgressEntityConverter
import org.grakovne.lissen.domain.AllItemsDownloadOption
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.domain.CacheStatus
import org.grakovne.lissen.domain.CurrentItemDownloadOption
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PlayingChapter
import org.grakovne.lissen.domain.RemainingItemsDownloadOption
import org.grakovne.lissen.domain.StoragePath
import org.grakovne.lissen.persistence.preferences.DownloadPreferences
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections
import java.util.UUID

/**
 * Reproduces the ContentCachingManager rollback defects against a real Room database and a
 * simulated MediaChannel: a failing incidental fetchLibraries() must not delete audio that was
 * downloaded successfully, a failed download must not leave a "cached" book with zero cached
 * chapters, and a failed download must not delete files an already-cached chapter still needs.
 * Every assertion encodes the CORRECT behavior, so they are red on the pre-fix code.
 */
@RunWith(AndroidJUnit4::class)
class ContentCachingRollbackIntegrationTest {
  private lateinit var context: Context
  private lateinit var db: LocalCacheStorage
  private lateinit var properties: OfflineBookStorageProperties
  private lateinit var bookRepository: CachedBookRepository
  private lateinit var manager: ContentCachingManager
  private lateinit var channel: MediaChannel

  private val servedFileIds: MutableList<String> = Collections.synchronizedList(mutableListOf())

  private val audioContent =
    mapOf(
      "f0" to "bytes-f0".toByteArray(),
      "f1" to "bytes-f1".toByteArray(),
    )

  private val chapters =
    listOf(
      PlayingChapter(true, null, 10.0, 0.0, 10.0, "Chapter 1", "c0"),
      PlayingChapter(true, null, 10.0, 10.0, 20.0, "Chapter 2", "c1"),
    )

  private val book =
    DetailedItem(
      id = "book",
      title = "Book",
      subtitle = null,
      author = null,
      narrator = null,
      publisher = null,
      series = emptyList(),
      year = null,
      abstract = null,
      files =
        listOf(
          BookFile("f0", "f0.mp3", 10.0, 100, "audio/mpeg"),
          BookFile("f1", "f1.mp3", 10.0, 100, "audio/mpeg"),
        ),
      chapters = chapters,
      progress = null,
      libraryId = "lib1",
      libraryType = LibraryType.LIBRARY,
      localProvided = false,
      createdAt = 0L,
      updatedAt = 0L,
    )

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room
        .inMemoryDatabaseBuilder(context, LocalCacheStorage::class.java)
        .allowMainThreadQueries()
        .build()

    val storageDir = File(context.cacheDir, "caching-rollback-${UUID.randomUUID()}")
    val downloadPreferences =
      mockk<DownloadPreferences> {
        every { getDownloadStoragePath() } returns StoragePath(storageDir.absolutePath, "test")
      }
    properties = OfflineBookStorageProperties(context, downloadPreferences)

    val libraryRepository = CachedLibraryRepository(db.cachedLibraryDao(), CachedLibraryEntityConverter())

    val libraryPreferences =
      mockk<LibraryPreferences>(relaxed = true).also {
        every { it.getLibraryOrdering() } returns LibraryOrderingConfiguration.default
        every { it.getHideCompleted() } returns false
      }

    bookRepository =
      CachedBookRepository(
        bookDao = db.cachedBookDao(),
        properties = properties,
        cachedBookEntityConverter = CachedBookEntityConverter(),
        cachedBookEntityDetailedConverter = CachedBookEntityDetailedConverter(MediaProgressEntityConverter()),
        cachedBookEntityRecentConverter = CachedBookEntityRecentConverter(),
        mediaProgressEntityConverter = MediaProgressEntityConverter(),
        cachedLibraryRepository = libraryRepository,
        preferences = libraryPreferences,
      )

    manager =
      ContentCachingManager(
        context = context,
        bookRepository = bookRepository,
        libraryRepository = libraryRepository,
        properties = properties,
        registry = CachingSessionRegistry(),
        progress = ContentCachingProgress(),
      )

    channel = simulatedChannel()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun downloadedAudioSurvivesFailingLibrariesRefresh() =
    runBlocking {
      val states =
        manager
          .cacheMediaItem(book, AllItemsDownloadOption, channel, 0.0)
          .toList()

      assertEquals(listOf("f0", "f1"), servedFileIds)
      assertEquals(
        "an incidental failure must not turn a successful download into an error",
        CacheState(CacheStatus.Completed),
        states.last(),
      )

      assertTrue(
        "a failed fetchLibraries() is incidental and must not delete audio that was downloaded successfully",
        properties.provideMediaCachePatch(book.id, "f0").exists() &&
          properties.provideMediaCachePatch(book.id, "f1").exists(),
      )
    }

  @Test
  fun failedDownloadLeavesNoPhantomEntryOnDownloadedScreen() =
    runBlocking {
      val states =
        manager
          .cacheMediaItem(book, AllItemsDownloadOption, channel, 0.0)
          .toList()

      assertEquals(CacheState(CacheStatus.Completed), states.last())

      val bookMarkedCached = bookRepository.provideCacheState(book.id).first()
      val cachedChapterIds = bookRepository.provideCachedChapterIds(book.id).first()
      val phantomOnDownloadedScreen =
        bookRepository
          .fetchCachedItems()
          .any { item -> item.id == book.id && item.chapters.none { it.available } }

      assertTrue(
        "a book marked as cached must have at least one cached chapter, " +
          "otherwise it is a phantom the Downloaded screen lists with nothing to play",
        bookMarkedCached.not() || cachedChapterIds.isNotEmpty(),
      )
      assertFalse(
        "the Downloaded screen must not list a book with zero cached chapters",
        phantomOnDownloadedScreen,
      )
    }

  @Test
  fun failedMediaDownloadWritesNoBookRow() =
    runBlocking {
      val states =
        manager
          .cacheMediaItem(book, AllItemsDownloadOption, simulatedChannel(failingFileIds = setOf("f0")), 0.0)
          .toList()

      assertEquals(listOf("f0"), servedFileIds)
      assertEquals(CacheState(CacheStatus.Error), states.last())

      assertFalse(
        "a failed download must not insert a book row: it would show as downloaded with nothing to play",
        bookRepository.provideCacheState(book.id).first(),
      )
      assertTrue(bookRepository.provideCachedChapterIds(book.id).first().isEmpty())
      assertTrue(bookRepository.fetchCachedItems().isEmpty())
      assertFalse(properties.provideMediaCachePatch(book.id, "f0").exists())
      assertTrue(properties.provideBookCache(book.id).walkTopDown().none { it.name.endsWith(".tmp") })
    }

  @Test
  fun failedRollbackKeepsAFileSharedWithACachedChapter() =
    runBlocking {
      val sharedFileBook =
        book.copy(
          files = listOf(BookFile("f0", "f0.mp3", 40.0, 100, "audio/mpeg")),
          chapters =
            listOf(
              PlayingChapter(true, null, 20.0, 0.0, 20.0, "Chapter 1", "c0"),
              PlayingChapter(true, null, 20.0, 20.0, 40.0, "Chapter 2", "c1"),
            ),
        )

      manager
        .cacheMediaItem(sharedFileBook, CurrentItemDownloadOption, channel, 0.0)
        .toList()

      assertEquals(listOf("c0"), bookRepository.provideCachedChapterIds(book.id).first())

      val failingChannel = simulatedChannel(failingFileIds = setOf("f0"))

      val states =
        manager
          .cacheMediaItem(sharedFileBook, RemainingItemsDownloadOption, failingChannel, 25.0)
          .toList()

      assertEquals(CacheState(CacheStatus.Error), states.last())
      assertTrue(
        "a failed download must not delete a file the cached chapter c0 still needs",
        properties.provideMediaCachePatch(book.id, "f0").exists(),
      )
      assertEquals(listOf("c0"), bookRepository.provideCachedChapterIds(book.id).first())
    }

  private fun simulatedChannel(failingFileIds: Set<String> = emptySet()): MediaChannel {
    val client =
      OkHttpClient
        .Builder()
        .addInterceptor { chain ->
          val request = chain.request()
          val fileId = request.url.pathSegments.last()
          val bytes = audioContent[fileId]

          servedFileIds.add(fileId)

          when {
            bytes == null -> {
              Response
                .Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not Found")
                .body("".toResponseBody(null))
                .build()
            }

            fileId in failingFileIds -> {
              Response
                .Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(500)
                .message("Server Error")
                .body("".toResponseBody(null))
                .build()
            }

            else -> {
              Response
                .Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(bytes.toResponseBody("audio/mpeg".toMediaType()))
                .build()
            }
          }
        }.build()

    return mockk<MediaChannel>(relaxed = true).also {
      coEvery { it.provideDownloadClient() } returns client
      every { it.provideFileUri(any(), any()) } answers {
        Uri.parse("https://simulated.lissen/${firstArg<String>()}/${secondArg<String>()}")
      }
      coEvery { it.fetchBookCover(any(), any()) } returns OperationResult.Error(OperationError.NetworkError)
      coEvery { it.fetchLibraries() } returns OperationResult.Error(OperationError.NetworkError)
    }
  }
}
