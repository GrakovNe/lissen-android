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

/**
 * An MP3 whose Xing header understates the frame count: the extractor's duration estimate
 * (~10.03 s) falls short of the real audio (~11.99 s), while the server duration (11 s) sits
 * between them. ExoPlayer advances to the next period at the current period's timeline
 * duration, so the chapter must transition at the server duration, not at the Xing estimate.
 * A WAV fixture cannot reproduce this, because its duration is exact.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class UnderstatedXingAcceptanceTest : RealPlayerTest() {
  private val directory = File(context.cacheDir, "understated-xing").apply { mkdirs() }

  override val configuration = AutoSkipConfiguration.disabled

  override val item =
    item(
      id = "understated-xing-${System.nanoTime()}",
      chapterSeconds = listOf(11, 6),
      files =
        listOf(
          BookFile(id = "f0", name = "f0.mp3", duration = 11.0, size = null, mimeType = "audio/mpeg"),
          BookFile(id = "f1", name = "f1.wav", duration = 6.0, size = null, mimeType = "audio/wav"),
        ),
    )

  override val mediaSourceFactory: MediaSource.Factory =
    LissenMediaSourceFactory(
      DefaultMediaSourceFactory(
        ResolvingDataSource.Factory(FileDataSource.Factory()) { spec ->
          spec.withUri(
            Uri.fromFile(File(directory, "${spec.uri.lastPathSegment}.${if (spec.uri.lastPathSegment == "f0") "mp3" else "wav"}")),
          )
        },
      ),
    )

  override fun prepareQueue(): List<MediaItem> {
    writeMp3(File(directory, "f0.mp3"), totalFrames = 459, claimedFrames = 384)
    writeSilence(File(directory, "f1.wav"), seconds = 6)

    return PlaybackService.bookToChapterMediaItems(item).mediaItems
  }

  @After
  fun deleteFiles() {
    directory.deleteRecursively()
  }

  @Test
  fun a_chapter_transitions_at_the_server_duration_not_the_xing_estimate() {
    awaitOnMain("ready") { player.playbackState == Player.STATE_READY }
    var duration = -1L
    onMain { duration = player.duration }
    assertTrue("the reported duration is the server duration, not the Xing estimate: $duration", duration == 11_000L)

    awaitOnMain("the end of the item") { player.playbackState == Player.STATE_ENDED }

    val leftFirst = discontinuities.single { it.fromIndex == 0 && it.toIndex == 1 }
    assertTrue(
      "the chapter transitions at its server duration, past the Xing estimate: $leftFirst",
      leftFirst.reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && leftFirst.fromMs in 11_000L..11_500L,
    )
  }

  private companion object {
    const val SAMPLE_RATE = 8_000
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

    /** 16-bit mono PCM of zeros. */
    fun writeSilence(
      file: File,
      seconds: Int,
    ) {
      val dataSize = SAMPLE_RATE * 2 * seconds
      val header =
        java.nio.ByteBuffer
          .allocate(44)
          .order(java.nio.ByteOrder.LITTLE_ENDIAN)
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
