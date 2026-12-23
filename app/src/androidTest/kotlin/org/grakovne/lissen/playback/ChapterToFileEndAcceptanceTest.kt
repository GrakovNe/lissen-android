package org.grakovne.lissen.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.playback.autoskip.AutoSkipConfiguration
import org.grakovne.lissen.playback.service.LissenMediaSourceFactory
import org.grakovne.lissen.playback.service.PlaybackService
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Chapters inside one file, where the server understates the file: the server says the file
 * holds 10 s, it holds 12. The last chapter starts mid-file and runs to the file end, so it
 * must play its 6 s of real audio, not stop at the server's 4 s.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ChapterToFileEndAcceptanceTest : RealPlayerTest() {
  private val directory = File(context.cacheDir, "chapter-to-file-end").apply { mkdirs() }

  override val configuration = AutoSkipConfiguration.disabled

  override val item =
    item(
      id = "chapter-to-file-end-${System.nanoTime()}",
      chapterSeconds = listOf(6, 4),
      files =
        listOf(
          BookFile(id = "f0", name = "f0.wav", duration = 10.0, size = null, mimeType = "audio/wav"),
        ),
    )

  override val mediaSourceFactory: MediaSource.Factory =
    LissenMediaSourceFactory(
      DefaultMediaSourceFactory(
        ResolvingDataSource.Factory(FileDataSource.Factory()) { spec ->
          spec.withUri(Uri.fromFile(File(directory, "${spec.uri.lastPathSegment}.wav")))
        },
      ),
    )

  override fun prepareQueue(): List<MediaItem> {
    writeSilence(File(directory, "f0.wav"), seconds = 12)

    return PlaybackService.bookToChapterMediaItems(item).mediaItems
  }

  @After
  fun deleteFiles() {
    directory.deleteRecursively()
  }

  @Test
  fun a_chapter_to_the_file_end_plays_past_the_server_duration() {
    awaitOnMain("chapter 1 past its server duration") {
      player.currentMediaItemIndex == 1 && player.currentPosition >= 5_500L
    }
    awaitOnMain("the end of the item") { player.playbackState == Player.STATE_ENDED }

    val leftFirst = discontinuities.single { it.fromIndex == 0 && it.toIndex == 1 }
    assertTrue(
      "the first chapter keeps its exact boundary: $leftFirst",
      leftFirst.reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && leftFirst.fromMs in 5_500L..6_500L,
    )
  }

  private companion object {
    const val SAMPLE_RATE = 8_000

    /** 16-bit mono PCM of zeros. */
    fun writeSilence(
      file: File,
      seconds: Int,
    ) {
      val dataSize = SAMPLE_RATE * 2 * seconds
      val header =
        ByteBuffer
          .allocate(44)
          .order(ByteOrder.LITTLE_ENDIAN)
          .put("RIFF".toByteArray())
          .putInt(36 + dataSize)
          .put("WAVEfmt ".toByteArray())
          .putInt(16)
          .putShort(1)
          .putShort(1)
          .putInt(SAMPLE_RATE)
          .putInt(SAMPLE_RATE * 2)
          .putShort(2)
          .putShort(16)
          .put("data".toByteArray())
          .putInt(dataSize)

      file.writeBytes(header.array() + ByteArray(dataSize))
    }
  }
}
