package org.grakovne.lissen.viewmodel

import android.content.Context
import android.content.Intent
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.cache.persistent.CacheState
import org.grakovne.lissen.content.cache.persistent.CachingSessionRegistry
import org.grakovne.lissen.content.cache.persistent.ContentCachingManager
import org.grakovne.lissen.content.cache.persistent.ContentCachingProgress
import org.grakovne.lissen.content.cache.persistent.ContentCachingService
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.content.cache.temporary.CachedCoverProvider
import org.grakovne.lissen.content.cache.temporary.GroupCoverProvider
import org.grakovne.lissen.domain.AllItemsDownloadOption
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.BookChapterState
import org.grakovne.lissen.domain.BookSeries
import org.grakovne.lissen.domain.CacheStatus
import org.grakovne.lissen.domain.ContentCachingTask
import org.grakovne.lissen.domain.CurrentItemDownloadOption
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PlayingChapter
import org.grakovne.lissen.persistence.preferences.DownloadPreferences
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.Serializable

@OptIn(ExperimentalCoroutinesApi::class)
class CachingModelViewTest {
  private val testDispatcher = UnconfinedTestDispatcher()
  private val context = mockk<Context>(relaxed = true)
  private val localCacheRepository = mockk<LocalCacheRepository>(relaxed = true)
  private val contentCachingProgress = mockk<ContentCachingProgress>(relaxed = true)
  private val contentCachingManager = mockk<ContentCachingManager>(relaxed = true)
  private val cachingSessionRegistry = mockk<CachingSessionRegistry>(relaxed = true)
  private val libraryPreferences = mockk<LibraryPreferences>(relaxed = true)
  private val downloadPreferences = mockk<DownloadPreferences>(relaxed = true)
  private val cachedCoverProvider = mockk<CachedCoverProvider>(relaxed = true)
  private val groupCoverProvider = mockk<GroupCoverProvider>(relaxed = true)
  private val mediaProvider = mockk<LissenMediaProvider>(relaxed = true)

  private val statusFlow = MutableSharedFlow<Pair<String, CacheState>>(replay = 1)

  private lateinit var viewModel: CachingModelView

  @BeforeEach
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { contentCachingProgress.statusFlow } returns statusFlow
    every { libraryPreferences.forceCacheFlow } returns flowOf(false)

    viewModel =
      CachingModelView(
        context,
        localCacheRepository,
        contentCachingProgress,
        contentCachingManager,
        cachingSessionRegistry,
        libraryPreferences,
        downloadPreferences,
        cachedCoverProvider,
        groupCoverProvider,
        mediaProvider,
      )
  }

  @AfterEach
  fun teardown() {
    Dispatchers.resetMain()
    unmockkAll()
  }

  @Nested
  inner class TotalCount {
    @Test
    fun `totalCount is initially 0`() {
      assertEquals(0, viewModel.totalCount.value)
    }
  }

  @Nested
  inner class CacheProgress {
    @Test
    fun `getProgress returns Idle for unknown book`() {
      val progress = viewModel.getProgress("unknown-book")
      assertEquals(CacheStatus.Idle, progress.value.status)
    }

    @Test
    fun `getProgress returns same flow for same book id`() {
      val first = viewModel.getProgress("book-1")
      val second = viewModel.getProgress("book-1")
      assertTrue(first === second)
    }

    @Test
    fun `progress updates from contentCachingProgress`() =
      runTest(testDispatcher) {
        val state = CacheState(CacheStatus.Caching, 0.5)

        statusFlow.emit("book-1" to state)

        val progress = viewModel.getProgress("book-1")
        assertEquals(CacheStatus.Caching, progress.value.status)
        assertEquals(0.5, progress.value.progress)
      }
  }

  @Nested
  inner class ProvideCacheState {
    @Test
    fun `provideCacheState delegates to contentCachingManager`() {
      every { contentCachingManager.hasMetadataCached("book-1") } returns flowOf(true)

      val flow = viewModel.provideCacheState("book-1")

      verify { contentCachingManager.hasMetadataCached("book-1") }
    }

    @Test
    fun `provideCacheState with chapter delegates to contentCachingManager`() {
      every { contentCachingManager.hasMetadataCached("book-1", "ch-1") } returns flowOf(false)

      val flow = viewModel.provideCacheState("book-1", "ch-1")

      verify { contentCachingManager.hasMetadataCached("book-1", "ch-1") }
    }
  }

  @Nested
  inner class CacheForce {
    @Test
    fun `toggleCacheForce enables when currently disabled`() {
      every { libraryPreferences.isForceCache() } returns false

      viewModel.toggleCacheForce()

      verify { libraryPreferences.enableForceCache() }
    }

    @Test
    fun `toggleCacheForce disables when currently enabled`() {
      every { libraryPreferences.isForceCache() } returns true

      viewModel.toggleCacheForce()

      verify { libraryPreferences.disableForceCache() }
    }

    @Test
    fun `localCacheUsing delegates to preferences`() {
      every { libraryPreferences.isForceCache() } returns true
      assertTrue(viewModel.localCacheUsing())

      every { libraryPreferences.isForceCache() } returns false
      assertFalse(viewModel.localCacheUsing())
    }
  }

  @Nested
  inner class StopCaching {
    @Test
    fun `stopCaching cancels the caching session in process`() =
      runTest(testDispatcher) {
        val item = detailedItem(id = "book-1")

        viewModel.stopCaching(item)

        verify { cachingSessionRegistry.cancel("book-1") }
      }

    @Test
    fun `stopCaching emits Idle state for the item`() =
      runTest(testDispatcher) {
        val item = detailedItem(id = "book-1")

        viewModel.stopCaching(item)

        coVerify { contentCachingProgress.emit("book-1", CacheState(CacheStatus.Idle)) }
      }

    @Test
    fun `stopCaching does not start any service`() =
      runTest(testDispatcher) {
        val item = detailedItem(id = "book-1")

        viewModel.stopCaching(item)

        verify(exactly = 0) { context.startForegroundService(any()) }
        verify(exactly = 0) { context.startService(any()) }
      }
  }

  @Nested
  inner class DropCache {
    @Test
    fun `dropCache by id delegates to contentCachingManager`() =
      runTest(testDispatcher) {
        viewModel.dropCache("book-1")
        coVerify { contentCachingManager.dropCache("book-1") }
      }

    @Test
    fun `dropCache by item and chapter delegates to contentCachingManager`() =
      runTest(testDispatcher) {
        val item = detailedItem(id = "book-1")
        val chapter = playingChapter(id = "ch-1")

        viewModel.dropCache(item, chapter)

        coVerify { contentCachingManager.dropCache(item, chapter) }
      }
  }

  @Nested
  inner class ClearCache {
    @Test
    fun `clearShortTermCache delegates to cachedCoverProvider`() =
      runTest(testDispatcher) {
        viewModel.clearShortTermCache()
        coVerify { cachedCoverProvider.clearCache() }
      }
  }

  @Nested
  inner class FetchLatestUpdate {
    @Test
    fun `fetchLatestUpdate delegates to localCacheRepository`() =
      runTest(testDispatcher) {
        coEvery { localCacheRepository.fetchLatestUpdate("lib-1") } returns 12345L

        val result = viewModel.fetchLatestUpdate("lib-1")

        assertEquals(12345L, result)
      }
  }

  @Nested
  inner class DownloadChaptersCount {
    @Test
    fun `getDownloadChaptersCount delegates to preferences`() {
      every { downloadPreferences.getDownloadChaptersCount() } returns 5

      assertEquals(5, viewModel.getDownloadChaptersCount())
    }

    @Test
    fun `saveDownloadChaptersCount delegates to preferences`() {
      viewModel.saveDownloadChaptersCount(7)

      verify { downloadPreferences.saveDownloadChaptersCount(7) }
    }
  }

  @Nested
  inner class CacheSeries {
    private val enqueued = mutableListOf<ContentCachingTask>()

    @BeforeEach
    fun stubService() {
      mockkConstructor(Intent::class)
      every { anyConstructed<Intent>().setAction(any()) } answers { self as Intent }

      val task = slot<Serializable>()
      every { anyConstructed<Intent>().putExtra(any<String>(), capture(task)) } answers {
        enqueued += task.captured as ContentCachingTask
        self as Intent
      }

      mockkObject(ContentCachingService.Companion)
      every { ContentCachingService.requestStart(any(), any()) } returns true
    }

    @Test
    fun `enqueues every book of the series in series order, in full, as one series`() {
      coEvery {
        mediaProvider.fetchSeriesItems("lib-1", "series-1", LibraryType.LIBRARY, includeFinished = true)
      } returns OperationResult.Success(listOf(book("book-3", "Saga #3"), book("book-1", "Saga #1"), book("book-2", "Saga #2")))

      viewModel.cacheSeries(detailedItem(series = listOf(BookSeries("1", "Saga", "series-1"))))

      assertEquals(listOf("book-1", "book-2", "book-3"), enqueued.map { it.itemId })
      assertTrue(enqueued.all { it.options == AllItemsDownloadOption })
      assertTrue(enqueued.all { it.seriesId == "series-1" })
      assertTrue(enqueued.all { it.libraryType == LibraryType.LIBRARY })
    }

    @Test
    fun `skips finished books except the open one`() {
      coEvery { mediaProvider.fetchSeriesItems(any(), any(), any(), any()) } returns
        OperationResult.Success(listOf(book("book-1", "Saga #1"), book("book-2", "Saga #2")))

      viewModel.cacheSeries(detailedItem(id = "book-2", series = listOf(BookSeries("2", "Saga", "series-1"))))

      assertEquals(mapOf("book-1" to true, "book-2" to false), enqueued.associate { it.itemId to it.skipFinished })
    }

    @Test
    fun `stops queuing and reports once when the download service cannot start`() =
      runTest(testDispatcher) {
        every { ContentCachingService.requestStart(any(), any()) } returns false
        coEvery { mediaProvider.fetchSeriesItems(any(), any(), any(), any()) } returns
          OperationResult.Success(listOf(book("book-1", "Saga #1"), book("book-2", "Saga #2")))

        viewModel.cacheSeries(detailedItem(id = "book-2", series = listOf(BookSeries("2", "Saga", "series-1"))))

        assertEquals(listOf("book-1"), enqueued.map { it.itemId })
        coVerify(exactly = 1) { contentCachingProgress.emit(any(), CacheState(CacheStatus.Error)) }
        coVerify { contentCachingProgress.emit("book-2", CacheState(CacheStatus.Error)) }
      }

    @Test
    fun `stopping the open book stops the rest of its series`() =
      runTest(testDispatcher) {
        every { cachingSessionRegistry.cancelSeries("series-1") } returns listOf("book-1", "book-2", "book-3")

        viewModel.stopCaching(detailedItem(series = listOf(BookSeries("1", "Saga", "series-1"))))

        verify { cachingSessionRegistry.cancel("book-1") }
        verify { cachingSessionRegistry.cancelSeries("series-1") }
        listOf("book-1", "book-2", "book-3").forEach {
          coVerify(exactly = 1) { contentCachingProgress.emit(it, CacheState(CacheStatus.Idle)) }
        }
      }

    @Test
    fun `series caching state follows the registry`() =
      runTest(testDispatcher) {
        every { cachingSessionRegistry.activeSeries } returns MutableStateFlow(setOf("series-1"))

        assertTrue(viewModel.provideSeriesCachingState("series-1").first())
        assertFalse(viewModel.provideSeriesCachingState("series-2").first())
      }

    @Test
    fun `does nothing for a book outside any series`() {
      viewModel.cacheSeries(detailedItem(series = emptyList()))

      coVerify(exactly = 0) { mediaProvider.fetchSeriesItems(any(), any(), any(), any()) }
      assertTrue(enqueued.isEmpty())
    }

    @Test
    fun `does nothing when the series has no server id`() {
      viewModel.cacheSeries(detailedItem(series = listOf(BookSeries("1", "Saga", null))))

      coVerify(exactly = 0) { mediaProvider.fetchSeriesItems(any(), any(), any(), any()) }
      assertTrue(enqueued.isEmpty())
    }

    @Test
    fun `reports an error on the playing book when the series cannot be fetched`() =
      runTest(testDispatcher) {
        coEvery { mediaProvider.fetchSeriesItems(any(), any(), any(), any()) } returns
          OperationResult.Error(OperationError.NetworkError)

        viewModel.cacheSeries(detailedItem(series = listOf(BookSeries("1", "Saga", "series-1"))))

        assertTrue(enqueued.isEmpty())
        coVerify { contentCachingProgress.emit("book-1", CacheState(CacheStatus.Error)) }
      }

    @Test
    fun `single book downloads are not series downloads`() {
      viewModel.cache(detailedItem(), 0.0, CurrentItemDownloadOption)

      assertEquals(1, enqueued.size)
      assertNull(enqueued.single().seriesId)
    }

    private fun book(
      id: String,
      series: String,
    ) = Book(id = id, subtitle = null, series = series, title = id, author = null)
  }

  private fun detailedItem(
    id: String = "book-1",
    series: List<BookSeries> = emptyList(),
  ) = DetailedItem(
    id = id,
    title = "Test Book",
    subtitle = null,
    author = "Author",
    narrator = null,
    publisher = null,
    series = series,
    year = null,
    abstract = null,
    files = emptyList(),
    chapters = emptyList(),
    progress = null,
    libraryId = "lib-1",
    localProvided = false,
    createdAt = 0L,
    updatedAt = 0L,
    libraryType = LibraryType.LIBRARY,
  )

  private fun playingChapter(id: String = "ch-1") =
    PlayingChapter(
      id = id,
      title = "Chapter 1",
      start = 0.0,
      end = 100.0,
      duration = 100.0,
      available = true,
      podcastEpisodeState = BookChapterState.FINISHED,
    )
}
