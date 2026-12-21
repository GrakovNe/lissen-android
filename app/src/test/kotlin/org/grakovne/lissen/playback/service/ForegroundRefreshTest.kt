package org.grakovne.lissen.playback.service

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.PlaybackFixtures.chapter
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.grakovne.lissen.playback.PlaybackFixtures.progress
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
  private var playing = false
  private var playWhenReady = false

  private lateinit var service: PlaybackSynchronizationService

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))

    val extras = mockk<Bundle>()
    every { extras.getLong(CHAPTER_START_MS, -1) } returns 0L
    val chapterItem =
      MediaItem
        .Builder()
        .setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build())
        .build()

    every { player.currentMediaItem } returns chapterItem
    every { player.currentMediaItemIndex } returns 0
    every { player.currentPosition } answers { positionMs }
    every { player.isPlaying } answers { playing }
    every { player.playWhenReady } answers { playWhenReady }

    service =
      PlaybackSynchronizationService(player, mediaProvider, sessionPreferences, syncState).apply {
        ioDispatcher = StandardTestDispatcher(scheduler)
      }
    service.startPlaybackSynchronization(podcast())
  }

  @AfterEach
  fun tearDown() {
    service.cancelSynchronization()
    Dispatchers.resetMain()
  }

  @Test
  fun `a paused book moves to the newer server position`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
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
  fun `a playing book is not refreshed`() {
    playing = true

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBook(any(), any()) }
    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a book meant to be played is not refreshed`() {
    playWhenReady = true

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBook(any(), any()) }
  }

  @Test
  fun `a position within the threshold does not seek`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(11.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
    assertNull(syncState.value.item?.progress)
  }

  @Test
  fun `a failed fetch keeps the current position`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
      OperationResult.Error(OperationError.NetworkError)

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `a book without a server progress does not seek`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
      OperationResult.Success(podcast(progress = null))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
  }

  @Test
  fun `no queue means nothing to refresh`() {
    service.cancelSynchronization()
    coEvery { mediaProvider.fetchBook(any(), any()) } returns
      OperationResult.Success(podcast(progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    coVerify(exactly = 0) { mediaProvider.fetchBook(any(), any()) }
  }

  @Test
  fun `a seek during the fetch is not overwritten`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } coAnswers {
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
    coEvery { mediaProvider.fetchBook("podcast", any()) } coAnswers {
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
    coEvery { mediaProvider.fetchBook("podcast", any()) } coAnswers {
      gate.await()
      OperationResult.Success(podcast(progress = progress(100.0)))
    }

    service.onForeground()
    service.onForeground()
    scheduler.runCurrent()

    coVerify(exactly = 1) { mediaProvider.fetchBook(any(), any()) }

    gate.complete(Unit)
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 30_000L) }
  }

  @Test
  fun `going to the background cancels an in-flight refresh`() {
    val gate = CompletableDeferred<Unit>()
    coEvery { mediaProvider.fetchBook("podcast", any()) } coAnswers {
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
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
      OperationResult.Success(podcast(progress = progress(50.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 1) { player.seekTo(2, 0L) }
  }

  @Test
  fun `a refreshed position is only adopted from a fetch of the same book`() {
    coEvery { mediaProvider.fetchBook("podcast", any()) } returns
      OperationResult.Success(podcast(id = "other", progress = progress(100.0)))

    service.onForeground()
    scheduler.advanceUntilIdle()

    verify(exactly = 0) { player.seekTo(any(), any()) }
    assertNull(syncState.value.item?.progress)
  }
}
