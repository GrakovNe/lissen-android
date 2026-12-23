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
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.playback.autoskip.AutoSkipConfiguration
import org.grakovne.lissen.playback.service.LissenMediaSourceFactory
import org.grakovne.lissen.playback.service.PlaybackService
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File

/**
 * A chapter in the middle of a file, not at its start: chapter 1 spans 6–11 s of an MP3 whose
 * Xing header understates the file at ~10.03 s (real audio ~11.99 s), and a next chapter
 * follows. The chapter must transition at its server length (5 s), not at the extractor's
 * clamped end (4.03 s).
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class MidFileChapterAcceptanceTest : RealPlayerTest() {
  private val directory = File(context.cacheDir, "mid-file-chapter").apply { mkdirs() }

  override val configuration = AutoSkipConfiguration.disabled

  override val item =
    item(
      id = "mid-file-chapter-${System.nanoTime()}",
      chapterSeconds = listOf(6, 5, 6),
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
  fun a_mid_file_chapter_transitions_at_its_server_length() {
    awaitOnMain("the end of the item") { player.playbackState == Player.STATE_ENDED }

    val leftSecond = discontinuities.single { it.fromIndex == 1 && it.toIndex == 2 }
    assertTrue(
      "chapter 1 transitions at its server length of 5 s, not at the Xing-clamped 4.03 s: $leftSecond",
      leftSecond.reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && leftSecond.fromMs in 5_000L..5_500L,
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

      val xing = 36
      data[xing] = 'X'.code.toByte()
      data[xing + 1] = 'i'.code.toByte()
      data[xing + 2] = 'n'.code.toByte()
      data[xing + 3] = 'g'.code.toByte()
      // flags 0x7 = frame count + data size + table of contents. Without a TOC the
      // XingSeeker is not seekable and a clip starting mid-file is rejected by
      // ClippingMediaSource ("not seekable to start").
      putIntBigEndian(data, xing + 4, 0x7)
      putIntBigEndian(data, xing + 8, claimedFrames)
      putIntBigEndian(data, xing + 12, data.size)
      for (entry in 0 until 100) {
        val frameIndex = Math.round(entry * claimedFrames / 100.0).toInt()
        val byteOffset = MP3_FRAME_SIZE + frameIndex * MP3_FRAME_SIZE
        data[xing + 16 + entry] = Math.round(256.0 * byteOffset / data.size).toInt().toByte()
      }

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
