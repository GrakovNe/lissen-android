package org.grakovne.lissen.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import org.grakovne.lissen.content.ExternalCoverProvider
import org.grakovne.lissen.playback.service.DurationRaisedMediaSource
import org.grakovne.lissen.playback.service.FileClip
import org.grakovne.lissen.playback.service.LissenMediaSourceFactory
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import org.grakovne.lissen.playback.service.PlaybackService.Companion.FILE_SEGMENTS
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LissenMediaSourceFactoryTest {
  private lateinit var mediaSourceFactory: DefaultMediaSourceFactory
  private lateinit var lissenMediaSourceFactory: LissenMediaSourceFactory

  @Before
  fun setUp() {
    mediaSourceFactory = mockk(relaxed = true)
    lissenMediaSourceFactory = LissenMediaSourceFactory(mediaSourceFactory)
  }

  @Test
  fun no_exception_thrown_if_no_files() {
    val mediaSource =
      lissenMediaSourceFactory.createMediaSource(
        MediaItem
          .Builder()
          .setMediaId(LissenMediaSourceFactory.MediaId("book-id", 5).toString())
          .setRequestMetadata(
            MediaItem.RequestMetadata
              .Builder()
              .setExtras(Bundle().apply { putParcelableArrayList(FILE_SEGMENTS, arrayListOf<FileClip>()) })
              .build(),
          ).setMediaMetadata(
            MediaMetadata
              .Builder()
              .setAlbumTitle("title")
              .setTitle("chapter")
              .setArtist("book")
              .setIsBrowsable(false)
              .setIsPlayable(true)
              .setArtworkUri(ExternalCoverProvider.bookCoverUri("book-id"))
              .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
              .setExtras(Bundle().apply { putLong(CHAPTER_START_MS, (500 * 1000).toLong()) })
              .build(),
          ).build(),
      )
    assertNotNull(mediaSource)
  }

  @Test
  fun a_clip_starting_mid_file_and_running_to_the_file_end_builds_a_clipping_source() {
    every { mediaSourceFactory.createMediaSource(any()) } returns SilenceMediaSource(60_000_000L)

    val mediaSource =
      lissenMediaSourceFactory.createMediaSource(
        MediaItem
          .Builder()
          .setMediaId(LissenMediaSourceFactory.MediaId("book-id", 1).toString())
          .setRequestMetadata(
            MediaItem.RequestMetadata
              .Builder()
              .setExtras(
                Bundle().apply {
                  putParcelableArrayList(
                    FILE_SEGMENTS,
                    arrayListOf(FileClip(fileId = "file-1", clipStart = 2.5, clipEnd = 60.0, toFileEnd = true)),
                  )
                },
              ).build(),
          ).setMediaMetadata(
            MediaMetadata
              .Builder()
              .setAlbumTitle("title")
              .setTitle("chapter")
              .setArtist("book")
              .setIsBrowsable(false)
              .setIsPlayable(true)
              .setArtworkUri(ExternalCoverProvider.bookCoverUri("book-id"))
              .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
              .setExtras(Bundle().apply { putLong(CHAPTER_START_MS, (30 * 1000).toLong()) })
              .build(),
          ).build(),
      )

    assertTrue(
      "expected a duration-raised source over a ClippingMediaSource, got $mediaSource",
      mediaSource is DurationRaisedMediaSource && mediaSource.childSource is ClippingMediaSource,
    )
  }
}
