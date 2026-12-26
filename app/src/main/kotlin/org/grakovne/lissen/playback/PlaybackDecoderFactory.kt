package org.grakovne.lissen.playback

import android.content.Context
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import org.grakovne.lissen.R
import timber.log.Timber

@OptIn(UnstableApi::class)
fun createPlaybackRenderersFactory(context: Context): DefaultRenderersFactory =
  DefaultRenderersFactory(context)
    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    .setEnableDecoderFallback(true)

fun isSoftwareDecoder(decoderName: String): Boolean =
  decoderName.startsWith("ffmpeg", ignoreCase = true) || decoderName.startsWith("Lib", ignoreCase = true)

@UnstableApi
class PlaybackDecoderListener(
  private val context: Context,
  private val onDecoderInitialized: (decoderName: String, software: Boolean) -> Unit = { _, _ -> },
) : AnalyticsListener {
  override fun onAudioDecoderInitialized(
    eventTime: AnalyticsListener.EventTime,
    decoderName: String,
    initializedTimestampMs: Long,
    initializationDurationMs: Long,
  ) {
    val software = isSoftwareDecoder(decoderName)
    Timber.d("Audio decoder initialized: $decoderName (${if (software) "software" else "hardware"})")
    onDecoderInitialized(decoderName, software)
  }

  override fun onAudioCodecError(
    eventTime: AnalyticsListener.EventTime,
    audioCodecError: Exception,
  ) {
    Timber.w(audioCodecError, "Audio codec error")
    Toast
      .makeText(
        context,
        context.getString(R.string.codes_not_supported_warning_toast),
        Toast.LENGTH_SHORT,
      ).show()
  }
}
