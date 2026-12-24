package org.grakovne.lissen.playback.service

import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.Runs
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.domain.PlaybackSessionSource
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS

@OptIn(ExperimentalCoroutinesApi::class)
class MarkFinishedSyncGuardTest {
  private val scheduler = TestCoroutineScheduler()
  private val player = mockk<ExoPlayer>(relaxed = true)
  private val mediaProvider = mockk<LissenMediaProvider>()
  private val sessionPreferences = mockk<SessionPreferences>()
  private val syncState = SyncStateStore()
  private val listener = slot<Player.Listener>()
  private val events = mockk<Player.Events>()

  private val item = podcast()
  private val session = PlaybackSession(sessionId = "s1", itemId = item.id, sessionSource = PlaybackSessionSource.REMOTE)

  private lateinit var service: PlaybackSynchronizationService

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    mockkStatic(SystemClock::class)
    every { SystemClock.elapsedRealtime() } returns 0L

    val extras = mockk<Bundle>()
    every { extras.getLong(CHAPTER_START_MS, -1) } returns 0L
    val chapter = MediaItem.Builder().setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build()).build()

    every { player.addListener(capture(listener)) } just Runs
    every { player.currentMediaItem } returns chapter
    every { player.currentPosition } returns 30_000L
    every { player.isPlaying } returns true
    every { player.playWhenReady } returns true
    every { events.contains(any()) } returns true

    every { sessionPreferences.getDeviceId() } returns "device"
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } returns OperationResult.Success(Unit)
    coEvery { mediaProvider.startPlayback(any(), any(), any(), any(), any()) } returns OperationResult.Success(session)

    service =
      PlaybackSynchronizationService(player, mediaProvider, sessionPreferences, syncState).apply {
        ioDispatcher = StandardTestDispatcher(scheduler)
      }
    service.startPlaybackSynchronization(item)
    syncState.update { it.adopt(session, chapterIndex = 0).engage() }
  }

  @AfterEach
  fun tearDown() {
    service.cancelSynchronization()
    unmockkStatic(SystemClock::class)
    Dispatchers.resetMain()
  }

  @Test
  fun `sync is skipped while a finished mark is in flight`() {
    syncState.update { it.beginMarkingFinished() }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    coVerify(exactly = 0) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }
  }

  @Test
  fun `sync is absorbed while parked at the marked position`() {
    syncState.update { it.park(0 to 30_000L) }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    coVerify(exactly = 0) { mediaProvider.syncProgress(any(), any(), any(), any(), any()) }
    assertEquals(0 to 30_000L, syncState.value.parkedPosition)
  }

  @Test
  fun `sync resumes once the player leaves the parked position`() {
    syncState.update { it.park(0 to 10_000L) }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    coVerify(exactly = 1) { mediaProvider.syncProgress(session, item, 1, any(), any()) }
    assertEquals(null, syncState.value.parkedPosition)
  }

  @Test
  fun `sync runs again once the mark has settled`() {
    syncState.update { it.beginMarkingFinished() }.let { syncState.update { it.endMarkingFinished() } }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    coVerify(exactly = 1) { mediaProvider.syncProgress(session, item, 1, any(), any()) }
  }
}
