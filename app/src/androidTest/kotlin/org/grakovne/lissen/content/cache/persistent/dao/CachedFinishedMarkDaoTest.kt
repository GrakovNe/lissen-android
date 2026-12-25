package org.grakovne.lissen.content.cache.persistent.dao

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.content.cache.persistent.LocalCacheStorage
import org.grakovne.lissen.content.cache.persistent.entity.CachedFinishedMarkEntity
import org.grakovne.lissen.content.cache.persistent.entity.MediaProgressEntity
import org.grakovne.lissen.content.cache.persistent.entity.OfflineSessionEntity
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.FinishedMarkSyncState.PENDING_CREATE
import org.grakovne.lissen.domain.FinishedMarkSyncState.PENDING_DELETE
import org.grakovne.lissen.domain.FinishedMarkSyncState.SYNCED
import org.grakovne.lissen.domain.LibraryType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CachedFinishedMarkDaoTest {
  private lateinit var db: LocalCacheStorage
  private lateinit var dao: CachedFinishedMarkDao
  private lateinit var bookDao: CachedBookDao

  @Before
  fun setup() {
    db =
      Room
        .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LocalCacheStorage::class.java)
        .build()
    dao = db.cachedFinishedMarkDao()
    bookDao = db.cachedBookDao()
  }

  @After
  fun teardown() = db.close()

  @Test
  fun anUnknownBookIsNotFinished() =
    runBlocking {
      assertFalse(dao.finishedFlow(BOOK).first())
    }

  @Test
  fun withoutAMarkTheProgressDecides() =
    runBlocking {
      bookDao.upsertMediaProgress(progress(finished = true))
      assertTrue(dao.finishedFlow(BOOK).first())

      bookDao.upsertMediaProgress(progress(finished = false))
      assertFalse(dao.finishedFlow(BOOK).first())
    }

  @Test
  fun theMarkOverridesTheProgress() =
    runBlocking {
      bookDao.upsertMediaProgress(progress(finished = false))
      dao.upsert(mark(PENDING_CREATE))
      assertTrue(dao.finishedFlow(BOOK).first())
      dao.upsert(mark(SYNCED))
      assertTrue(dao.finishedFlow(BOOK).first())

      bookDao.upsertMediaProgress(progress(finished = true))
      dao.upsert(mark(PENDING_DELETE))
      assertFalse(dao.finishedFlow(BOOK).first())
    }

  @Test
  fun onlyTheExpectedStateIsUpdatedOrDeleted() =
    runBlocking {
      dao.upsert(mark(PENDING_DELETE))

      dao.updateSyncState(BOOK, from = PENDING_CREATE, to = SYNCED)
      assertEquals(0, dao.delete(BOOK, SYNCED))
      assertEquals(PENDING_DELETE, dao.fetchByLibraryItemId(BOOK)?.syncState)

      assertEquals(1, dao.delete(BOOK, PENDING_DELETE))
      assertNull(dao.fetchByLibraryItemId(BOOK))
    }

  @Test
  fun aMarkSetAgainIsNotTakenForTheUploadedOne() =
    runBlocking {
      dao.upsert(mark(PENDING_CREATE))

      dao.updateSyncState(BOOK, from = PENDING_CREATE, to = SYNCED, markedAt = 6L)
      assertEquals(PENDING_CREATE, dao.fetchByLibraryItemId(BOOK)?.syncState)

      dao.updateSyncState(BOOK, from = PENDING_CREATE, to = SYNCED, markedAt = 7L)
      assertEquals(mark(SYNCED), dao.fetchByLibraryItemId(BOOK))
    }

  @Test
  fun onlyUnsyncedMarksArePending() =
    runBlocking {
      dao.upsert(mark(SYNCED, id = "synced"))
      dao.upsert(mark(PENDING_CREATE, id = "created"))
      dao.upsert(mark(PENDING_DELETE, id = "deleted"))

      assertEquals(setOf("created", "deleted"), dao.fetchPendingIds().toSet())
      assertEquals(setOf("synced", "created"), dao.fetchMarkedIds().toSet())
    }

  @Test
  fun aMarkWaitsForTheOfflineSessionsOfItsBook() =
    runBlocking {
      dao.upsert(mark(PENDING_CREATE))
      db.offlineSessionDao().upsert(offlineSession())
      assertEquals(emptyList<String>(), dao.fetchPendingIds())
      assertTrue(db.offlineSessionDao().existsForLibraryItem(BOOK))

      db.offlineSessionDao().deleteAll()
      assertEquals(listOf(BOOK), dao.fetchPendingIds())
      assertFalse(db.offlineSessionDao().existsForLibraryItem(BOOK))
    }

  @Test
  fun theServerDecidesWhetherTheBookIsFinishedButOnlyANewerPositionIsTaken() =
    runBlocking {
      bookDao.adoptMediaProgress(progress(finished = false, lastUpdate = 1L))
      assertNull("a book never played here gets no row", bookDao.fetchMediaProgress(BOOK))

      bookDao.adoptMediaProgress(progress(finished = true, lastUpdate = 2L))
      assertEquals(progress(finished = true, lastUpdate = 2L), bookDao.fetchMediaProgress(BOOK))

      bookDao.adoptMediaProgress(progress(finished = false, lastUpdate = 1L).copy(currentTime = 5.0))
      assertEquals(progress(finished = false, lastUpdate = 2L), bookDao.fetchMediaProgress(BOOK))

      bookDao.adoptMediaProgress(progress(finished = false, lastUpdate = 3L).copy(currentTime = 5.0))
      assertEquals(5.0, bookDao.fetchMediaProgress(BOOK)?.currentTime)
    }

  private fun mark(
    syncState: FinishedMarkSyncState,
    id: String = BOOK,
  ) = CachedFinishedMarkEntity(libraryItemId = id, currentTime = 10.0, duration = 100.0, markedAt = 7L, syncState = syncState)

  private fun offlineSession() =
    OfflineSessionEntity(
      id = "session",
      libraryItemId = BOOK,
      episodeId = null,
      libraryType = LibraryType.LIBRARY,
      displayTitle = "Title",
      displayAuthor = null,
      duration = 100.0,
      startTime = 0.0,
      currentTime = 10.0,
      timeListening = 10.0,
      startedAt = 1L,
      updatedAt = 2L,
    )

  private fun progress(
    finished: Boolean,
    lastUpdate: Long = 1L,
  ) = MediaProgressEntity(bookId = BOOK, currentTime = 10.0, isFinished = finished, lastUpdate = lastUpdate)

  private companion object {
    private const val BOOK = "book"
  }
}
