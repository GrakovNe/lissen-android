package org.grakovne.lissen.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * An MP3 whose Xing header understates the frame count: the extractor's duration estimate
 * (~10.03 s) falls short of the real audio (~11.99 s), while the server duration (11 s) sits
 * between them. A clip to the file end must not be capped at the server end, so the single
 * chapter plays to the real end of the audio. A WAV fixture cannot reproduce this, because
 * its duration is exact.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class UnderstatedXingAcceptanceTest : RealPlayerTest() {
  private val directory = File(context.cacheDir, "understated-xing").apply { mkdirs() }

  override val configuration = AutoSkipConfiguration.disabled

  override val item =
    item(
      id = "understated-xing-${System.nanoTime()}",
      chapterSeconds = listOf(11),
      files =
        listOf(
          BookFile(id = "f0", name = "f0.mp3", duration = 11.0, size = null, mimeType = "audio/mpeg"),
        ),
    )

  override val mediaSourceFactory: MediaSource.Factory =
    LissenMediaSourceFactory(
      DefaultMediaSourceFactory(
        ResolvingDataSource.Factory(FileDataSource.Factory()) { spec ->
          spec.withUri(Uri.fromFile(File(directory, "${spec.uri.lastPathSegment}.mp3")))
        },
      ),
    )

  override fun prepareQueue(): List<MediaItem> {
    writeMp3(File(directory, "f0.mp3"), totalFrames = 459, claimedFrames = 384)

    return PlaybackService.bookToChapterMediaItems(item).mediaItems
  }

  @After
  fun deleteFiles() {
    directory.deleteRecursively()
  }

  @Test
  fun a_clip_to_the_file_end_plays_past_the_server_duration() {
    awaitOnMain("chapter 0 past the server duration") {
      player.currentMediaItemIndex == 0 && player.currentPosition >= 11_500L
    }
    awaitOnMain("the end of the item") { player.playbackState == androidx.media3.common.Player.STATE_ENDED }
  }

  private companion object {
    const val MP3_FRAME_SIZE = 417

    /** MPEG1 Layer III, 128 kbps, 44100 Hz, stereo, zero payload: frames of silence. */
    fun writeMp3(
      file: File,
      totalFrames: Int,
      claimedFrames: Int,
    ) {
      val data = ByteArray(totalFrames * MP3_FRAME_SIZE)
      for (frame in 0 until totalFrames) {
        val offset = frame * MP3_FRAME_SIZE
        data[offset] = 0xFF.toByte()
        data[offset + 1] = 0xFB.toByte()
        data[offset + 2] = 0x90.toByte()
        data[offset + 3] = 0x00
      }

      // Xing header in the first frame: MPEG1 stereo side info is 32 bytes, so the
      // identifier sits at 36; flags 0x3 = frame count + data size, both big-endian.
      val xing = 36
      data[xing] = 'X'.code.toByte()
      data[xing + 1] = 'i'.code.toByte()
      data[xing + 2] = 'n'.code.toByte()
      data[xing + 3] = 'g'.code.toByte()
      putIntBigEndian(data, xing + 4, 0x3)
      putIntBigEndian(data, xing + 8, claimedFrames)
      putIntBigEndian(data, xing + 12, data.size)

      file.writeBytes(data)
    }

    private fun putIntBigEndian(
      data: ByteArray,
      offset: Int,
      value: Int,
    ) {
      data[offset] = (value ushr 24).toByte()
      data[offset + 1] = (value ushr 16).toByte()
      data[offset + 2] = (value ushr 8).toByte()
      data[offset + 3] = value.toByte()
    }
  }
}
