package org.grakovne.lissen.playback.service

import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.domain.PlaybackSessionSource
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.PlaybackFixtures.chapter
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.grakovne.lissen.playback.PlaybackFixtures.progress
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundRefreshTest {
  private val scheduler = TestCoroutineScheduler()
  private val player = mockk<ExoPlayer>(relaxed = true)
  private val mediaProvider = mockk<LissenMediaProvider>()
  private val sessionPreferences = mockk<SessionPreferences>()
  private val syncState = SyncStateStore()

  private var positionMs = 10_000L
  private var mediaItemIndex = 0
  private var playing = false
  private var playWhenReady = false

  private val listener = slot<Player.Listener>()
  private val events = mockk<Player.Events>()
  private val item = podcast()
  private val session =
    PlaybackSession(sessionId = "s1", itemId = item.id, sessionSource = PlaybackSessionSource.REMOTE)

  private lateinit var service: PlaybackSynchronizationService

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    mockkStatic(SystemClock::class)
    every { SystemClock.elapsedRealtime() } returns 0L

    val extras = mockk<Bundle>()
    every { extras.getLong(CHAPTER_START_MS, -1) } returns 0L
    val chapterItem =
      MediaItem
        .Builder()
        .setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build())
        .build()

    every { player.addListener(capture(listener)) } just Runs
    every { player.currentMediaItem } returns chapterItem
    every { player.currentMediaItemIndex } answers { mediaItemIndex }
    every { player.currentPosition } answers { positionMs }
    every { events.contains(any()) } returns true
    every { player.isPlaying } answers { playing }
    every { player.playWhenReady } answers { playWhenReady }

    every { sessionPreferences.getDeviceId() } returns "device"
    coEvery { mediaProvider.updateFinished(any()) } returns Unit
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } returns OperationResult.Success(Unit)
    coEvery { mediaProvider.startPlayback(any(), any(), any(), any(), any()) } returns OperationResult.Success(session)

    service =
      PlaybackSynchronizationService(player, mediaProvider, sessionPreferences, syncState).apply {
        ioDispatcher = StandardTestDispatcher(scheduler)
      }
    service.startPlaybackSynchronization(podcast())
  }

  @AfterEach
  fun tearDown() {
    service.cancelSynchronization()
    unmockkStatic(SystemClock::class)
    Dispatchers.resetMain()
  }

  @Test
  fun `a paused book moves to the newer server position`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 30_000L) }
    assertEquals(
      100.0,
      syncState.value.item
        ?.progress
        ?.currentTime,
    )
  }

  @Test
  fun `the finished mark is refreshed on every return to the foreground`() {
    playing = true

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 1) { mediaProvider.updateFinished(item) }
  }

  @Test
  fun `a playing book is not refreshed`() {
    playing = true

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBookFromServer(any(), any()) }
    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a book meant to be played is not refreshed`() {
    playWhenReady = true

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBookFromServer(any(), any()) }
  }

  @Test
  fun `a position within the threshold does not seek`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(11.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
    assertNull(syncState.value.item?.progress)
  }

  @Test
  fun `a failed fetch keeps the current position`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Error(OperationError.NetworkError)

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a book without a server progress does not seek`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = null))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `no queue means nothing to refresh`() {
    service.cancelSynchronization()
    coEvery { mediaProvider.fetchBookFromServer(any(), any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBookFromServer(any(), any()) }
  }

  @Test
  fun `a seek during the fetch is not overwritten`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } coAnswers {
      positionMs = 42_000L
      OperationResult.Success(podcast(progress = progress(100.0)))
    }

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `an item that changed during the fetch is not sought`() {
    val other: DetailedItem = podcast(id = "other")
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } coAnswers {
      syncState.update { it.start(other) }
      OperationResult.Success(podcast(progress = progress(100.0)))
    }

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a second foreground while a refresh is in flight does not fetch twice`() {
    val gate = CompletableDeferred<Unit>()
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } coAnswers {
      gate.await()
      OperationResult.Success(podcast(progress = progress(100.0)))
    }

    service.onForeground()
    service.onForeground()
    scheduler.runCurrent()

    coVerify(exactly = 1) { mediaProvider.fetchBookFromServer(any(), any()) }

    gate.complete(Unit)
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 30_000L) }
  }

  @Test
  fun `going to the background cancels an in-flight refresh`() {
    val gate = CompletableDeferred<Unit>()
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } coAnswers {
      gate.await()
      OperationResult.Success(podcast(progress = progress(100.0)))
    }

    service.onForeground()
    scheduler.runCurrent()
    service.onBackground()
    gate.complete(Unit)
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a refreshed position in an unavailable chapter moves to the nearest available one`() {
    val item =
      podcast(
        chapters =
          listOf(
            chapter(id = "c0", index = 0, duration = 30.0, publishedAt = 1L),
            chapter(id = "c1", index = 1, duration = 40.0, publishedAt = 2L, available = false),
            chapter(id = "c2", index = 2, duration = 50.0, publishedAt = 3L),
          ),
      )
    service.startPlaybackSynchronization(item)
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(50.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 0L) }
  }

  @Test
  fun `a refreshed position is only adopted from a fetch of the same book`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(id = "other", progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
    assertNull(syncState.value.item?.progress)
  }

  @Test
  fun `a server position behind the player never rewinds it`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(5.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
    assertNull(syncState.value.item?.progress)
  }

  @Test
  fun `the seek made by the refresh itself is not synced back`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 30_000L) }

    discontinuity(toIndex = 2, toMs = 30_000L)
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.startPlayback(any(), any(), any(), any(), any()) }
    coVerify(exactly = 0) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }
  }

  @Test
  fun `a seek to another place after the refresh still engages the sync`() {
    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    discontinuity(toIndex = 1, toMs = 5_000L)
    scheduler.advanceUntilIdle()

    check(syncState.value.engaged) { "engaged after a user seek: ${syncState.value}" }
    coVerify(exactly = 1) {
      mediaProvider.syncProgress(session, any(), 0, PlaybackProgress(5.0, 5.0), any())
    }
  }

  @Test
  fun `events raised by the refresh seek do not sync it back after listening in this session`() {
    engageByUserSeek()
    coVerify(exactly = 1) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }

    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))
    service.onForeground()
    scheduler.advanceUntilIdle()
    discontinuity(toIndex = 2, toMs = 30_000L)
    playerEvent()

    coVerify(exactly = 1) { mediaProvider.startPlayback(any(), any(), any(), any(), any()) }
    coVerify(exactly = 1) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }
  }

  @Test
  fun `events before the refresh seek lands do not sync the stale position`() {
    engageByUserSeek()
    coVerify(exactly = 1) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }

    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))
    service.onForeground()
    scheduler.advanceUntilIdle()
    playerEvent()

    coVerify(exactly = 1) { mediaProvider.startPlayback(any(), any(), any(), any(), any()) }
    coVerify(exactly = 1) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }
  }

  @Test
  fun `leaving the adopted position resumes syncing`() {
    engageByUserSeek()

    coEvery { mediaProvider.fetchBookFromServer("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))
    service.onForeground()
    scheduler.advanceUntilIdle()
    discontinuity(toIndex = 2, toMs = 30_000L)
    playerEvent()
    coVerify(exactly = 1) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }

    mediaItemIndex = 2
    positionMs = 32_000L
    playerEvent()

    coVerify(exactly = 1) {
      mediaProvider.syncProgress(session, any(), 1, PlaybackProgress(32.0, 32.0), any())
    }
  }

  private fun engageByUserSeek() {
    discontinuity(toIndex = 0, toMs = 10_000L)
    scheduler.advanceUntilIdle()
  }

  private fun discontinuity(
    toIndex: Int,
    toMs: Long,
  ) {
    val from = position(index = mediaItemIndex, positionMs = positionMs)
    mediaItemIndex = toIndex
    positionMs = toMs
    listener.captured.onPositionDiscontinuity(from, position(index = toIndex, positionMs = toMs), Player.DISCONTINUITY_REASON_SEEK)
  }

  private fun playerEvent() {
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()
  }

  private fun position(
    index: Int,
    positionMs: Long,
  ) = Player.PositionInfo(null, index, null, null, index, positionMs, positionMs, -1, -1)
}
