package org.grakovne.lissen.content.cache.persistent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.content.cache.persistent.api.CachedBookRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedFinishedMarkRepository
import org.grakovne.lissen.content.cache.persistent.dao.CachedFinishedMarkDao
import org.grakovne.lissen.content.cache.persistent.entity.CachedFinishedMarkEntity
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlayingChapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The user taps the toggle right after a sync has read the mark and before it stores the progress. */
@RunWith(AndroidJUnit4::class)
class FinishedMarkTransactionTest {
  private lateinit var db: LocalCacheStorage
  private lateinit var repository: LocalCacheRepository

  private var onMarkRead: suspend () -> Unit = {}

  @Before
  fun setup() {
    db =
      Room
        .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LocalCacheStorage::class.java)
        .build()

    val dao = db.cachedFinishedMarkDao()
    val observedDao =
      object : CachedFinishedMarkDao by dao {
        override suspend fun fetchByLibraryItemId(libraryItemId: String): CachedFinishedMarkEntity? =
          dao.fetchByLibraryItemId(libraryItemId).also { onMarkRead() }
      }

    repository =
      LocalCacheRepository(
        storage = db,
        cachedBookRepository =
          CachedBookRepository(
            bookDao = db.cachedBookDao(),
            properties = mockk(),
            cachedBookEntityConverter = mockk(),
            cachedBookEntityDetailedConverter = mockk(),
            cachedBookEntityRecentConverter = mockk(),
            mediaProgressEntityConverter = mockk(),
            cachedLibraryRepository = mockk(),
            preferences = mockk(),
          ),
        cachedLibraryRepository = mockk(),
        cachedBookmarkRepository = mockk(),
        cachedFinishedMarkRepository = CachedFinishedMarkRepository(observedDao),
        offlineSessionRepository = mockk(),
      )
  }

  @After
  fun teardown() = db.close()

  @Test
  fun aBookMarkedWhileASyncIsStoredStaysFinished() =
    runBlocking {
      syncWithATap(finished = true)

      assertEquals(FinishedMarkSyncState.PENDING_CREATE, db.cachedFinishedMarkDao().fetchByLibraryItemId(BOOK)?.syncState)
      assertEquals(true, db.cachedBookDao().fetchMediaProgress(BOOK)?.isFinished)
    }

  @Test
  fun aMarkDroppedWhileASyncIsStoredStaysDropped() =
    runBlocking {
      repository.setFinished(book, finished = true, totalPosition = 10.0)

      syncWithATap(finished = false)

      assertEquals(FinishedMarkSyncState.PENDING_DELETE, db.cachedFinishedMarkDao().fetchByLibraryItemId(BOOK)?.syncState)
      assertEquals(false, db.cachedBookDao().fetchMediaProgress(BOOK)?.isFinished)
    }

  @Test
  fun aMarkDroppedAtTheVeryEndLeavesTheBookUnfinished() =
    runBlocking {
      repository.setFinished(book, finished = false, totalPosition = 99.5)
      assertEquals(false, db.cachedBookDao().fetchMediaProgress(BOOK)?.isFinished)

      syncAt(100.0)
      assertEquals(FinishedMarkSyncState.PENDING_DELETE, db.cachedFinishedMarkDao().fetchByLibraryItemId(BOOK)?.syncState)
      assertEquals(false, db.cachedBookDao().fetchMediaProgress(BOOK)?.isFinished)
      assertEquals(false, repository.finishedFlow(BOOK).first())
    }

  @Test
  fun aBookListenedToTheEndAgainAfterTheDropIsFinished() =
    runBlocking {
      repository.setFinished(book, finished = false, totalPosition = 100.0)

      syncAt(20.0)
      syncAt(100.0)

      assertEquals(null, db.cachedFinishedMarkDao().fetchByLibraryItemId(BOOK))
      assertEquals(true, repository.finishedFlow(BOOK).first())
    }

  private suspend fun syncAt(position: Double) =
    repository.syncProgress(book, PlaybackProgress(currentChapterTime = position, currentTotalTime = position))

  @Test
  fun aBookMarkedWhileTheServerProgressIsAdoptedStaysFinished() =
    runBlocking {
      withATap(finished = true) { repository.adoptProgress(BOOK, MediaProgress(currentTime = 5.0, isFinished = false, lastUpdate = 1L)) }

      assertEquals(true, db.cachedBookDao().fetchMediaProgress(BOOK)?.isFinished)
    }

  private suspend fun syncWithATap(finished: Boolean) = withATap(finished) { syncAt(11.0) }

  private suspend fun withATap(
    finished: Boolean,
    action: suspend () -> Unit,
  ) = coroutineScope {
    var tap: Job? = null
    onMarkRead = {
      tap = this@coroutineScope.launch(Dispatchers.IO) { repository.setFinished(book, finished, totalPosition = 10.0) }
      // long enough for the tap to be stored first if nothing holds it
      delay(TAP_MS)
    }

    action()
    tap?.join()
  }

  private val book =
    DetailedItem(
      id = BOOK,
      title = BOOK,
      subtitle = null,
      author = null,
      narrator = null,
      publisher = null,
      series = emptyList(),
      year = null,
      abstract = null,
      files = emptyList(),
      chapters =
        listOf(
          PlayingChapter(
            id = "chapter",
            title = "chapter",
            start = 0.0,
            end = 100.0,
            duration = 100.0,
            available = true,
            podcastEpisodeState = null,
          ),
        ),
      progress = null,
      libraryId = null,
      libraryType = LibraryType.LIBRARY,
      localProvided = false,
      createdAt = 0,
      updatedAt = 0,
    )

  private companion object {
    private const val BOOK = "book"
    private const val TAP_MS = 500L
  }
}
