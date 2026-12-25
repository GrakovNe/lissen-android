package org.grakovne.lissen.playback

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import org.grakovne.lissen.playback.service.PlaybackSynchronizationService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The synchronization service on a real player: a paused queue is pulled forward to the
 * position fetched on the foreground, and a playing queue is left alone.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ForegroundRefreshAcceptanceTest : RealPlayerTest() {
  override val item = item(id = "foreground-refresh-acceptance-${System.nanoTime()}", chapterSeconds = listOf(30, 40, 50))

  override val mediaSourceFactory: MediaSource.Factory = SilenceFactory()

  private lateinit var foregroundSync: PlaybackSynchronizationService
  private val fetched = AtomicBoolean(false)

  override fun prepareQueue() =
    item.chapters.map { chapter ->
      MediaItem
        .Builder()
        .setMediaId("silence:${(chapter.duration * 1000).toLong()}")
        .setMediaMetadata(
          MediaMetadata
            .Builder()
            .setExtras(Bundle().apply { putLong(CHAPTER_START_MS, (chapter.start * 1000).toLong()) })
            .build(),
        ).build()
    }

  override fun attachServices() {
    val mediaProvider = mockk<LissenMediaProvider>()
    coEvery { mediaProvider.fetchBookFromServer(item.id, any()) } coAnswers {
      fetched.set(true)
      OperationResult.Success(item.copy(progress = MediaProgress(currentTime = 35.0, isFinished = false, lastUpdate = 1L)))
    }
    coEvery { mediaProvider.updateFinished(any()) } returns Unit
    coEvery { mediaProvider.syncProgress(any(), any(), any(), any(), any()) } returns OperationResult.Success(Unit)
    coEvery { mediaProvider.startPlayback(any(), any(), any(), any(), any()) } returns
      OperationResult.Success(PlaybackSession.remote("s1", item.id))

    val sessionPreferences = mockk<SessionPreferences>()
    every { sessionPreferences.getDeviceId() } returns "device"

    foregroundSync = PlaybackSynchronizationService(player, mediaProvider, sessionPreferences, syncState)
  }

  @Test
  fun aPausedBookMovesToTheServerPositionOnForeground() {
    awaitOnMain("chapter 0") {
      inChapter(0, 1_000L..9_000L) { player.pause() }
    }
    onMain { player.seekTo(0, 5_000L) }
    awaitOnMain("paused at 5 s in chapter 0") {
      !player.isPlaying && !player.playWhenReady && player.currentMediaItemIndex == 0 && player.currentPosition in 5_000L..5_100L
    }

    onMain {
      foregroundSync.startPlaybackSynchronization(item)
      foregroundSync.onForeground()
    }

    awaitOnMain("the seek to the server position") {
      discontinuities.any { it.isSeek(from = 0, to = 1 to 5_000L) }
    }
    assertEquals(
      35.0,
      syncState.value.item
        ?.progress
        ?.currentTime,
    )
  }

  @Test
  fun aPlayingBookIsNotRefreshed() {
    awaitOnMain("playing in chapter 0") { inChapter(0, 1_000L..9_000L) { } }

    onMain { foregroundSync.onForeground() }
    Thread.sleep(1_000L)

    assertFalse("no fetch while playing", fetched.get())
  }
}
