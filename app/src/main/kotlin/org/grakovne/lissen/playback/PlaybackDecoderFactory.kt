package org.grakovne.lissen.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap

@OptIn(UnstableApi::class)
fun createPlaybackRenderersFactory(
  context: Context,
  mediaCodecSelector: MediaCodecSelector = MediaCodecSelector.DEFAULT,
): DefaultRenderersFactory =
  DefaultRenderersFactory(context)
    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    .setEnableDecoderFallback(true)
    .setMediaCodecSelector(mediaCodecSelector)

fun decoderKind(decoderName: String): String =
  when {
    decoderName.startsWith("ffmpeg", ignoreCase = true) -> "ffmpeg"
    decoderName.startsWith("Lib", ignoreCase = true) -> "extension"
    else -> "platform"
  }

@UnstableApi
class PlaybackDecoderListener(
  private val onDecoderInitialized: (decoderName: String, kind: String) -> Unit = { _, _ -> },
  private val onAudioInputFormatChanged: (Format) -> Unit = {},
) : AnalyticsListener {
  override fun onAudioDecoderInitialized(
    eventTime: AnalyticsListener.EventTime,
    decoderName: String,
    initializedTimestampMs: Long,
    initializationDurationMs: Long,
  ) {
    Timber.d("Audio decoder initialized: $decoderName (${decoderKind(decoderName)})")
    onDecoderInitialized(decoderName, decoderKind(decoderName))
  }

  override fun onAudioInputFormatChanged(
    eventTime: AnalyticsListener.EventTime,
    format: Format,
    decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
  ) {
    onAudioInputFormatChanged(format)
  }

  override fun onAudioCodecError(
    eventTime: AnalyticsListener.EventTime,
    audioCodecError: Exception,
  ) {
    Timber.w(audioCodecError, "Audio codec error")
  }
}

@UnstableApi
class DecoderFallbackController {
  private val failedMimeTypes = ConcurrentHashMap.newKeySet<String>()

  @Volatile
  private var currentAudioMime: String? = null

  val mediaCodecSelector: MediaCodecSelector =
    MediaCodecSelector { mimeType, requiresSecure, tunnelMode ->
      if (mimeType in failedMimeTypes) {
        emptyList()
      } else {
        MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecure, tunnelMode)
      }
    }

  fun onAudioInputFormatChanged(format: Format) {
    currentAudioMime = format.sampleMimeType
  }

  fun onPlayerError(
    player: ExoPlayer,
    error: PlaybackException,
  ): Boolean {
    if (error.errorCode !in RETRYABLE_ERROR_CODES) return false

    val mimeType = extractMimeType(error, player) ?: return false
    if (!FfmpegLibrary.supportsFormat(mimeType)) return false
    if (!failedMimeTypes.add(mimeType)) return false

    val mediaItemIndex = player.currentMediaItemIndex
    val positionMs = player.currentPosition
    player.prepare()
    if (mediaItemIndex >= 0 && positionMs > 0) {
      player.seekTo(mediaItemIndex, positionMs)
    }
    return true
  }

  private fun extractMimeType(
    error: PlaybackException,
    player: ExoPlayer,
  ): String? =
    (error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat?.sampleMimeType
      ?: generateSequence(error.cause) { it.cause }
        .filterIsInstance<androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException>()
        .firstNotNullOfOrNull { it.mimeType }
      ?: currentAudioMime
      ?: player.currentMediaItem?.localConfiguration?.mimeType

  private companion object {
    val RETRYABLE_ERROR_CODES =
      setOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED)
  }
}
