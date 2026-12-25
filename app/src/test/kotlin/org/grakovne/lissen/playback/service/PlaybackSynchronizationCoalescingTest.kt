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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackSynchronizationCoalescingTest {
  private val scheduler = TestCoroutineScheduler()
  private val player = mockk<ExoPlayer>(relaxed = true)
  private val mediaProvider = mockk<LissenMediaProvider>(relaxed = true)
  private val sessionPreferences = mockk<SessionPreferences>()
  private val syncState = SyncStateStore()
  private val listener = slot<Player.Listener>()
  private val events = mockk<Player.Events>()
  private val clock = AtomicLong(0L)

  private val item = podcast()
  private val session =
    PlaybackSession(sessionId = "s1", itemId = item.id, sessionSource = org.grakovne.lissen.domain.PlaybackSessionSource.REMOTE)

  private lateinit var service: PlaybackSynchronizationService

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher(scheduler))
    mockkStatic(SystemClock::class)
    every { SystemClock.elapsedRealtime() } answers { clock.get() }

    val extras = mockk<Bundle>()
    every { extras.getLong(CHAPTER_START_MS, -1) } returns 0L
    val chapter = MediaItem.Builder().setMediaMetadata(MediaMetadata.Builder().setExtras(extras).build()).build()

    every { player.addListener(capture(listener)) } just Runs
    every { player.currentMediaItem } returns chapter
    every { player.currentMediaItemIndex } returns 0
    every { player.currentPosition } returns 10_000L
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
  fun `a stuck sync still delivers the latest position`() {
    val gate = CompletableDeferred<Unit>()
    val sent = mutableListOf<Double>()
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } coAnswers {
      val progress = invocation.args[3] as PlaybackProgress
      sent += progress.currentTotalTime
      if (sent.size == 1) gate.await()
      OperationResult.Success(Unit)
    }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    every { player.currentPosition } returns 20_000L
    listener.captured.onEvents(player, events)
    every { player.currentPosition } returns 30_000L
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    gate.complete(Unit)
    scheduler.runCurrent()
    scheduler.runCurrent()

    assertEquals(listOf(10.0, 30.0), sent)
  }

  @Test
  fun `pause during a stuck sync sends the final snapshot and releases the local session`() {
    val local = PlaybackSession.local(item.id)
    syncState.update { it.adopt(local, chapterIndex = 0).engage() }
    coEvery { mediaProvider.startPlayback(any(), any(), any(), any(), any()) } returns OperationResult.Success(local)

    val gate = CompletableDeferred<Unit>()
    val sent = mutableListOf<PlaybackProgress>()
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } coAnswers {
      sent += invocation.args[3] as PlaybackProgress
      if (sent.size == 1) gate.await()
      OperationResult.Success(Unit)
    }

    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    every { player.currentPosition } returns 25_000L
    every { player.isPlaying } returns false
    every { player.playWhenReady } returns false
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    gate.complete(Unit)
    scheduler.runCurrent()
    scheduler.runCurrent()

    assertEquals(listOf(10.0, 25.0), sent.map { it.currentTotalTime })
    assertNull(syncState.value.session)
  }

  @Test
  fun `a pause during a finished mark does not count as listening`() {
    val listened = mutableListOf<Double>()
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } coAnswers {
      listened += invocation.args[4] as Double
      OperationResult.Success(Unit)
    }

    clock.set(0L)
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    clock.set(60_000L)
    syncState.update { it.beginMarkingFinished() }
    every { player.isPlaying } returns false
    every { player.playWhenReady } returns false
    listener.captured.onEvents(player, events)
    syncState.update { it.endMarkingFinished() }
    scheduler.runCurrent()

    clock.set(360_000L)
    every { player.isPlaying } returns true
    every { player.playWhenReady } returns true
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    clock.set(420_000L)
    listener.captured.onEvents(player, events)
    scheduler.runCurrent()

    assertEquals(listOf(0.0, 60.0, 0.0, 60.0), listened)
  }
}
