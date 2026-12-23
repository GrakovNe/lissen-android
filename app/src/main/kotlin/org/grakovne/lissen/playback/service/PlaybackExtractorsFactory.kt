package org.grakovne.lissen.playback.service

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.Mp4Extractor

/**
 * Extractors for the playback pipeline.
 *
 * Lissen never shows artwork embedded in MP4/M4B files: covers always come from the server
 * through `ExternalCoverProvider`, and the session only ever sees that cover URI. If the
 * extractor were left enabled, media3 would still keep a copy of the embedded picture in every
 * chapter's track format and one more in the player's internal media metadata. A
 * multi-megabyte cover then pushes the heap over the limit on every chapter switch and
 * playback stops with an OutOfMemoryError (#534), so MP4 artwork parsing is disabled.
 */
@UnstableApi
fun playbackExtractorsFactory(): ExtractorsFactory {
  val base = DefaultExtractorsFactory().setMp4ExtractorFlags(Mp4Extractor.FLAG_DISABLE_ARTWORK_METADATA)

  return object : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = wrap(base.createExtractors())

    override fun createExtractors(
      uri: Uri,
      headers: Map<String, List<String>>,
    ): Array<Extractor> = wrap(base.createExtractors(uri, headers))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
      extractors.map { if (it is Mp3Extractor) SeekAccurateMp3Extractor(it) else it }.toTypedArray()
  }
}
