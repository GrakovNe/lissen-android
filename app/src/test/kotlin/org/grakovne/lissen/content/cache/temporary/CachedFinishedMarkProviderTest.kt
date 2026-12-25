package org.grakovne.lissen.content.cache.temporary

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfChannelProvider
import org.grakovne.lissen.channel.common.MediaChannel
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.domain.FinishedMark
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.FinishedMarkSyncState.PENDING_CREATE
import org.grakovne.lissen.domain.FinishedMarkSyncState.PENDING_DELETE
import org.grakovne.lissen.domain.FinishedMarkSyncState.SYNCED
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Against a server that drops the mark on every position change, as Audiobookshelf does. */
class CachedFinishedMarkProviderTest {
  private val channel = mockk<MediaChannel>()
  private val channelProvider = mockk<AudiobookshelfChannelProvider>()
  private val localCacheRepository = mockk<LocalCacheRepository>(relaxUnitFun = true)

  private val marks = mutableMapOf<String, FinishedMark>()

  private var online = true
  private var serverFinished = false
  private var serverPosition = 0.0
  private var serverUpdate = 1L
  private val finishDates = mutableListOf<Long>()

  /** Moves on with every tap. */
  private var now = 1_000L

  private val item = podcast(id = BOOK).copy(libraryType = LibraryType.LIBRARY)

  private lateinit var provider: CachedFinishedMarkProvider

  @BeforeEach
  fun setUp() {
    every { channelProvider.provideMediaChannel(LibraryType.LIBRARY) } returns channel

    coEvery { channel.createFinishedMark(any(), any()) } answers {
      respond {
        serverFinished = true
        finishDates += secondArg<Long>()
      }
    }
    coEvery { channel.dropFinishedMark(any(), any(), any()) } answers {
      respond {
        serverFinished = false
        serverPosition = secondArg()
      }
    }
    coEvery { channel.fetchProgress(any()) } answers { respond { MediaProgress(serverPosition, serverFinished, serverUpdate) } }

    coEvery { localCacheRepository.hasOfflineSessions(any()) } returns false
    coEvery { localCacheRepository.fetchFinishedMark(any()) } answers { marks[firstArg()] }
    coEvery { localCacheRepository.fetchPendingFinishedMarks() } answers
      { marks.values.filter { it.syncState != SYNCED }.map { it.libraryItemId } }
    coEvery { localCacheRepository.fetchPlayingItemProgress(any()) } returns MediaProgress(42.0, false, 1L)
    coEvery { localCacheRepository.setFinished(any(), any(), any()) } answers {
      mark(if (secondArg()) PENDING_CREATE else PENDING_DELETE, markedAt = now++)
    }
    coEvery { localCacheRepository.updateFinishedMark(any(), any(), any(), any()) } answers {
      val stored = marks[firstArg()]
      val expected = stored?.syncState == secondArg<FinishedMarkSyncState>() && arg<Long?>(3) in listOf(null, stored.markedAt)
      if (stored != null && expected) mark(thirdArg(), stored.markedAt)
      expected
    }
    coEvery { localCacheRepository.dropFinishedMark(any(), any()) } answers {
      (marks[firstArg()]?.syncState == secondArg<FinishedMarkSyncState>()).also { if (it) marks.remove(firstArg()) }
    }

    provider = CachedFinishedMarkProvider(channelProvider, localCacheRepository)
  }

  @Nested
  inner class SetFinished {
    @Test
    fun `a mark reaches the server`() =
      runBlocking {
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()

        assertTrue(serverFinished)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }

    @Test
    fun `a dropped mark leaves the server with the local position`() =
      runBlocking {
        serverFinished = true

        provider.setFinished(item, finished = false, totalPosition = 42.0)
        provider.uploadPending()

        assertFalse(serverFinished)
        assertEquals(42.0, serverPosition)
        assertNull(marks[BOOK])
      }

    @Test
    fun `a dropped mark brings its own position when the local progress is gone`() =
      runBlocking {
        coEvery { localCacheRepository.fetchPlayingItemProgress(BOOK) } returns null
        mark(PENDING_DELETE)

        provider.uploadPending()

        assertEquals(17.0, serverPosition)
      }

    @Test
    fun `a mark dropped here offline does not rewind a book listened to elsewhere since`() =
      runBlocking {
        mark(PENDING_DELETE)
        serverPosition = 500.0
        serverUpdate = 2L

        provider.uploadPending()

        assertEquals(500.0, serverPosition)
        assertNull(marks[BOOK])
        coVerify(exactly = 1) { localCacheRepository.adoptProgress(BOOK, MediaProgress(500.0, false, 2L)) }
      }

    @Test
    fun `a drop interrupted halfway is finished on the next try`() =
      runBlocking {
        mark(PENDING_DELETE)
        serverPosition = 0.0
        serverUpdate = 2L

        provider.uploadPending()

        assertEquals(42.0, serverPosition)
        assertNull(marks[BOOK])
      }

    @Test
    fun `an offline mark stays pending until the server is back`() =
      runBlocking {
        online = false
        provider.setFinished(item, finished = true, totalPosition = 42.0)

        assertEquals(listOf(OperationError.NetworkError), provider.uploadPending())
        assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)

        online = true

        assertEquals(emptyList<OperationError>(), provider.uploadPending())
        assertTrue(serverFinished)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }

    @Test
    fun `a decision reversed while its upload runs is uploaded next`() =
      runBlocking {
        mark(PENDING_CREATE)
        coEvery { channel.createFinishedMark(BOOK, any()) } answers {
          serverFinished = true
          mark(PENDING_DELETE)
          OperationResult.Success(Unit)
        }

        provider.uploadPending()
        assertEquals(PENDING_DELETE, marks[BOOK]?.syncState)

        provider.uploadPending()
        assertFalse(serverFinished)
        assertNull(marks[BOOK])
      }
  }

  @Nested
  inner class FinishDate {
    @Test
    fun `every sync restores the mark with the same finish date`() =
      runBlocking {
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()

        repeat(3) {
          provider.keepingMark(BOOK) { movePosition() }
          provider.uploadPending()
        }

        assertTrue(serverFinished)
        assertEquals(4, finishDates.size)
        assertEquals(setOf(1_000L), finishDates.toSet())
      }

    @Test
    fun `an offline mark uploaded later carries the time of the tap`() =
      runBlocking {
        online = false
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()
        now = 9_000L

        online = true
        provider.uploadPending()

        assertEquals(listOf(1_000L), finishDates.distinct())
      }

    @Test
    fun `a mark dropped and set again has a new finish date`() =
      runBlocking {
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()
        provider.setFinished(item, finished = false, totalPosition = 42.0)
        provider.uploadPending()
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()

        assertEquals(listOf(1_000L, 1_002L), finishDates)
      }

    @Test
    fun `a mark set again while the previous one is uploaded still reaches the server`() =
      runBlocking {
        mark(PENDING_CREATE)
        coEvery { channel.createFinishedMark(BOOK, 7L) } answers {
          mark(PENDING_CREATE, markedAt = 8L)
          OperationResult.Success(Unit)
        }

        provider.uploadPending()
        assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)

        provider.uploadPending()
        assertEquals(listOf(8L), finishDates)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }
  }

  @Nested
  inner class Changes {
    @Test
    fun `a tap counts at once and again when it reaches the server`() =
      runBlocking {
        online = false
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        provider.uploadPending()
        assertEquals(1L, provider.changes.value)

        online = true
        provider.uploadPending()
        assertChanges(2L)

        provider.setFinished(item, finished = false, totalPosition = 42.0)
        provider.uploadPending()
        assertChanges(4L)
      }

    @Test
    fun `syncs of a marked book do not count`() =
      runBlocking {
        mark(SYNCED)

        repeat(3) {
          provider.keepingMark(BOOK) { movePosition() }
          provider.uploadPending()
        }

        assertTrue(serverFinished)
        assertEquals(0L, provider.changes.value)
      }

    @Test
    fun `a tap still counts after a sync that has not restored the mark yet`() =
      runBlocking {
        mark(SYNCED)
        provider.keepingMark(BOOK) { movePosition().also { online = false } }

        provider.setFinished(item, finished = true, totalPosition = 42.0)
        online = true
        provider.uploadPending()

        assertChanges(2L)
      }
  }

  // the upload launched by the tap may be the one that succeeds
  private suspend fun assertChanges(expected: Long) {
    withTimeoutOrNull(1_000) { provider.changes.first { it >= expected } }
    assertEquals(expected, provider.changes.value)
  }

  @Nested
  inner class RegularSync {
    @Test
    fun `the mark survives a sync that moves the position`() =
      runBlocking {
        mark(SYNCED)
        serverFinished = true

        provider.keepingMark(BOOK) { movePosition() }
        provider.uploadPending()

        assertTrue(serverFinished)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }

    @Test
    fun `the mark is already pending while the sync runs, so a killed process still restores it`() =
      runBlocking {
        mark(SYNCED)

        provider.keepingMark(BOOK) {
          assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)
          movePosition()
        }
        Unit
      }

    @Test
    fun `the mark comes back on its own after a sync cancelled on its way`() =
      runBlocking {
        mark(SYNCED)
        serverFinished = true
        val reached = CompletableDeferred<Unit>()

        val sync =
          launch {
            provider.keepingMark<Unit>(BOOK) {
              movePosition()
              reached.complete(Unit)
              awaitCancellation()
            }
          }
        reached.await()
        sync.cancelAndJoin()

        coVerify(timeout = 1_000, exactly = 1) { channel.createFinishedMark(BOOK, any()) }
      }

    @Test
    fun `a failed sync keeps the mark pending and its error`() =
      runBlocking {
        mark(SYNCED)

        val result = provider.keepingMark(BOOK) { OperationResult.Error<Unit>(OperationError.NotFoundError) }

        assertEquals(OperationError.NotFoundError, (result as OperationResult.Error).code)
        assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)
        coVerify(exactly = 0) { channel.createFinishedMark(any(), any()) }
      }

    @Test
    fun `a failed mark upload does not fail the sync`() =
      runBlocking {
        mark(SYNCED)

        val result =
          provider.keepingMark(BOOK) {
            movePosition().also { online = false }
          }

        assertEquals(OperationResult.Success(Unit), result)
        assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)
      }

    @Test
    fun `a book without the user's mark is left as the sync made it`() =
      runBlocking {
        serverFinished = true

        provider.keepingMark(BOOK) { movePosition() }

        assertFalse(serverFinished)
        coVerify(exactly = 0) { channel.createFinishedMark(any(), any()) }
        coVerify(exactly = 0) { channel.dropFinishedMark(any(), any(), any()) }
      }

    @Test
    fun `a mark set while a sync runs waits for it and stays`() =
      runBlocking {
        val syncStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val sync =
          launch {
            provider.keepingMark(BOOK) {
              syncStarted.complete(Unit)
              release.await()
              movePosition()
            }
          }
        syncStarted.await()
        provider.setFinished(item, finished = true, totalPosition = 42.0)
        yield()
        assertFalse(serverFinished)

        release.complete(Unit)
        sync.join()
        provider.uploadPending()

        assertTrue(serverFinished)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }
  }

  @Nested
  inner class Refresh {
    @Test
    fun `the server progress is adopted`() =
      runBlocking {
        serverFinished = true

        provider.refresh(BOOK)

        coVerify(exactly = 1) { localCacheRepository.adoptProgress(BOOK, MediaProgress(0.0, true, 1L)) }
        assertNull(marks[BOOK])
      }

    @Test
    fun `a synced mark dropped elsewhere is dropped here`() =
      runBlocking {
        mark(SYNCED)

        provider.refresh(BOOK)
        assertNull(marks[BOOK])
        assertEquals(1L, provider.changes.value)

        provider.refresh(BOOK)
        assertEquals(1L, provider.changes.value)
      }

    @Test
    fun `a synced mark confirmed by the server is not a change`() =
      runBlocking {
        mark(SYNCED)
        serverFinished = true

        provider.refresh(BOOK)

        assertEquals(SYNCED, marks[BOOK]?.syncState)
        assertEquals(0L, provider.changes.value)
      }

    @Test
    fun `a synced mark of a book whose progress was removed is dropped`() =
      runBlocking {
        mark(SYNCED)
        coEvery { channel.fetchProgress(BOOK) } returns OperationResult.Success(null)

        provider.refresh(BOOK)

        assertNull(marks[BOOK])
        coVerify(exactly = 1) { localCacheRepository.adoptProgress(BOOK, null) }
      }

    @Test
    fun `nothing is uploaded or adopted while the book has unsent offline sessions`() =
      runBlocking {
        mark(PENDING_CREATE)
        coEvery { localCacheRepository.hasOfflineSessions(BOOK) } returns true

        provider.refresh(BOOK)
        provider.keepingMark(BOOK) { movePosition() }

        assertFalse(serverFinished)
        assertEquals(PENDING_CREATE, marks[BOOK]?.syncState)
        coVerify(exactly = 0) { localCacheRepository.adoptProgress(any(), any()) }
      }

    @Test
    fun `a pending mark is uploaded before the server is asked`() =
      runBlocking {
        mark(PENDING_CREATE)

        provider.refresh(BOOK)

        assertTrue(serverFinished)
        assertEquals(SYNCED, marks[BOOK]?.syncState)
      }

    @Test
    fun `an unreachable server changes nothing`() =
      runBlocking {
        mark(PENDING_DELETE)
        online = false

        provider.refresh(BOOK)

        assertEquals(PENDING_DELETE, marks[BOOK]?.syncState)
        coVerify(exactly = 0) { localCacheRepository.adoptProgress(any(), any()) }
      }
  }

  private fun mark(
    syncState: FinishedMarkSyncState,
    markedAt: Long = 7L,
  ) {
    marks[BOOK] = FinishedMark(BOOK, currentTime = 17.0, duration = 1_000.0, markedAt = markedAt, syncState = syncState)
  }

  private fun movePosition(): OperationResult<Unit> =
    respond {
      serverPosition += 5
      serverFinished = false
    }

  private fun <T> respond(action: () -> T): OperationResult<T> =
    when (online) {
      true -> OperationResult.Success(action())
      false -> OperationResult.Error(OperationError.NetworkError)
    }

  private companion object {
    private const val BOOK = "book"
  }
}
