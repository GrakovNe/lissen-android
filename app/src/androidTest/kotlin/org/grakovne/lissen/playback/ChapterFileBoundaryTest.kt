package org.grakovne.lissen.playback

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.playback.autoskip.AutoSkipConfiguration
import org.grakovne.lissen.playback.service.LissenMediaSourceFactory
import org.grakovne.lissen.playback.service.PlaybackService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ChapterFileBoundaryTest : RealPlayerTest() {
  override val configuration = AutoSkipConfiguration.disabled

  override val item =
    item(
      id = "file-boundary-${System.nanoTime()}",
      chapterSeconds = listOf(4, 2, 2),
      files =
        listOf(
          BookFile(id = "a", name = "a.mp3", duration = 4.0, size = null, mimeType = "audio/mpeg"),
          BookFile(id = "b", name = "b.mp3", duration = 4.0, size = null, mimeType = "audio/mpeg"),
        ),
    )

  // Model samples extending two seconds past the server's file duration, as after a VBR seek (#595).
  override val mediaSourceFactory =
    LissenMediaSourceFactory(
      mockk<DefaultMediaSourceFactory> {
        every { createMediaSource(any()) } answers { SilenceMediaSource(6_000_000L) }
      },
    )

  override fun prepareQueue() = PlaybackService.bookToChapterMediaItems(item).mediaItems

  @Test
  fun playsToFileEndButKeepsTheBoundaryBetweenChaptersSharingAFile() {
    awaitOnMain("end of the second file") { player.playbackState == Player.STATE_ENDED }

    val transitions = discontinuities.filter { it.reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION }
    assertEquals(listOf(6_000L, 2_000L), transitions.map { it.fromMs })
    onMain {
      assertEquals(2, player.currentMediaItemIndex)
      assertEquals(4_000L, player.duration)
    }
  }
}
