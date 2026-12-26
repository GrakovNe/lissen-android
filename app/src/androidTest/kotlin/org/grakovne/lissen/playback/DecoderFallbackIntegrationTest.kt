package org.grakovne.lissen.playback

import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import timber.log.Timber
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class DecoderFallbackIntegrationTest {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context: Context = instrumentation.targetContext

  private val players = mutableListOf<ExoPlayer>()
  private val decoderLogLines = CopyOnWriteArrayList<String>()

  private val logCollector =
    object : Timber.Tree() {
      override fun log(
        priority: Int,
        tag: String?,
        message: String,
        t: Throwable?,
      ) {
        if (message.startsWith("Audio decoder initialized:")) decoderLogLines += message
      }
    }

  @Before
  fun plantLogCollector() {
    decoderLogLines.clear()
    Timber.plant(logCollector)
  }

  @After
  fun releasePlayers() {
    Timber.uproot(logCollector)
    onMain { players.forEach { it.release() } }
    players.clear()
  }

  private fun assertDecoderLogged(decoders: List<RecordedDecoder>) {
    assertTrue(
      "decoder initialization must be logged, got $decoderLogLines",
      decoderLogLines.isNotEmpty(),
    )
    decoders.forEach { decoder ->
      assertTrue(
        "log must name the decoder and its kind (${decoder.kind}): $decoderLogLines",
        decoderLogLines.any { it.contains(decoder.name) && it.contains("(${decoder.kind})") },
      )
    }
  }

  @Test
  fun mp3PrefersPlatformDecoderWhenSupported() {
    val result = play(ASSET_MP3, createPlaybackRenderersFactory(context))

    assertTrue("mp3 must play: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    if (hasPlatformDecoder(MimeTypes.AUDIO_MPEG)) {
      assertTrue(
        "expected platform decoder for mp3, got ${result.decoders}",
        result.decoders.all { it.kind == "platform" },
      )
    } else {
      assertTrue(
        "expected ffmpeg fallback for mp3, got ${result.decoders}",
        result.decoders.all { it.kind == "ffmpeg" },
      )
    }
  }

  @Test
  fun alacFallsBackToFfmpegWhenNoPlatformDecoder() {
    assumeFalse("device has a platform ALAC decoder, fallback branch not exercised", hasPlatformDecoder(MimeTypes.AUDIO_ALAC))

    val result = play(ASSET_ALAC, createPlaybackRenderersFactory(context))

    assertTrue("alac must play via ffmpeg fallback: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    assertTrue(
      "expected ffmpeg decoder for alac, got ${result.decoders}",
      result.decoders.all { it.kind == "ffmpeg" && it.name.startsWith("ffmpeg", ignoreCase = true) },
    )
  }

  @Test
  fun alacUsesPlatformDecoderWhenSupported() {
    assumeTrue("device has no platform ALAC decoder, platform branch not exercised", hasPlatformDecoder(MimeTypes.AUDIO_ALAC))

    val result = play(ASSET_ALAC, createPlaybackRenderersFactory(context))

    assertTrue("alac must play: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    assertTrue(
      "expected platform decoder for alac, got ${result.decoders}",
      result.decoders.all { it.kind == "platform" },
    )
  }

  @Test
  fun hardwareOnlyFactoryCannotDecodeUnsupportedCodec() {
    assumeFalse("device has a platform ALAC decoder, control branch not exercised", hasPlatformDecoder(MimeTypes.AUDIO_ALAC))

    val platformOnly =
      DefaultRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
    val result = play(ASSET_ALAC, platformOnly)

    assertTrue(
      "platform-only player must reach the end of the 2s clip without a decoder",
      result.awaitStateEnded(),
    )
    assertTrue(
      "platform-only factory must not initialize any decoder for alac, got ${result.decoders}",
      result.decoders.isEmpty(),
    )
  }

  @Test
  fun decoderInitFailureFallsBackToFfmpeg() {
    assumeTrue("ffmpeg must support mp3 for the fallback branch", FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_MPEG))

    val fallback = DecoderFallbackController()
    val selector = BogusPlatformSelector(MimeTypes.AUDIO_MPEG, fallback.mediaCodecSelector)
    val result =
      playWithFallbackController(ASSET_MP3, createPlaybackRenderersFactory(context, selector), fallback)

    assertTrue("mp3 must play after the platform decoder fails to initialize: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    assertTrue(
      "expected ffmpeg decoder after platform init failure, got ${result.decoders}",
      result.decoders.all { it.kind == "ffmpeg" },
    )
  }

  @Test
  fun fallbackControllerRetriesOnceForFfmpegSupportedMime() {
    assumeTrue("ffmpeg must support mp3 for the retry branch", FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_MPEG))

    val controller = DecoderFallbackController()
    controller.onAudioInputFormatChanged(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_MPEG).build())
    val player = mockk<ExoPlayer>(relaxed = true)

    assertTrue(
      "decoder init failure on an ffmpeg-supported mime must schedule a retry",
      controller.onPlayerError(player, PlaybackException("init failed", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)),
    )
    verify(exactly = 1) { player.prepare() }

    assertFalse(
      "the same mime must not be retried twice",
      controller.onPlayerError(player, PlaybackException("init failed again", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)),
    )
    verify(exactly = 1) { player.prepare() }
  }

  @Test
  fun fallbackControllerIgnoresNonRetryableAndUnsupportedErrors() {
    val controller = DecoderFallbackController()
    val player = mockk<ExoPlayer>(relaxed = true)

    controller.onAudioInputFormatChanged(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_OPUS).build())
    assertFalse(
      "opus has no ffmpeg decoder in this build, no retry expected",
      controller.onPlayerError(player, PlaybackException("init failed", null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)),
    )

    controller.onAudioInputFormatChanged(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_MPEG).build())
    assertFalse(
      "network errors must not trigger a decoder retry",
      controller
        .onPlayerError(player, PlaybackException("network failed", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)),
    )
    verify(exactly = 0) { player.prepare() }
  }

  private fun play(
    asset: String,
    renderersFactory: DefaultRenderersFactory,
  ): PlayResult = playWithFallbackController(asset, renderersFactory, DecoderFallbackController())

  private fun playWithFallbackController(
    asset: String,
    renderersFactory: DefaultRenderersFactory,
    fallback: DecoderFallbackController,
  ): PlayResult {
    val decoders = CopyOnWriteArrayList<RecordedDecoder>()
    val errors = CopyOnWriteArrayList<Exception>()
    val listener =
      PlaybackDecoderListener(
        onDecoderInitialized = { decoderName, kind -> decoders += RecordedDecoder(decoderName, kind) },
        onAudioInputFormatChanged = fallback::onAudioInputFormatChanged,
      )
    var player: ExoPlayer? = null
    onMain {
      player =
        ExoPlayer
          .Builder(context)
          .setRenderersFactory(renderersFactory)
          .build()
          .also { built ->
            built.addAnalyticsListener(listener)
            built.addListener(
              object : Player.Listener {
                override fun onPlayerErrorChanged(error: PlaybackException?) {
                  if (error == null) return
                  errors += error
                  fallback.onPlayerError(built, error)
                }
              },
            )
            built.setMediaItem(MediaItem.fromUri(Uri.fromFile(copyAsset(asset))))
            built.prepare()
            built.play()
          }
    }
    val builtPlayer = requireNotNull(player)
    players += builtPlayer
    return PlayResult(builtPlayer, decoders, errors, ::onMain)
  }

  private fun copyAsset(asset: String): File {
    val target = File(File(context.cacheDir, "decoder-fallback"), asset)
    target.parentFile?.mkdirs()
    instrumentation.context.assets
      .open(asset)
      .use { input -> target.outputStream().use { input.copyTo(it) } }
    return target
  }

  private fun hasPlatformDecoder(mimeType: String): Boolean =
    MediaCodecList(MediaCodecList.ALL_CODECS)
      .codecInfos
      .filter { !it.isEncoder }
      .any { it.supportedTypes.contains(mimeType) }

  private fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)

  private companion object {
    const val ASSET_MP3 = "decoder-fallback-hardware.mp3"
    const val ASSET_ALAC = "decoder-fallback-software.m4a"
    const val TIMEOUT_MS = 20_000L
  }

  private data class RecordedDecoder(
    val name: String,
    val kind: String,
  )

  private class PlayResult(
    val player: ExoPlayer,
    val decoders: List<RecordedDecoder>,
    val errors: List<Exception>,
    private val onMain: (() -> Unit) -> Unit,
  ) {
    fun awaitPlaying(timeoutMs: Long = TIMEOUT_MS): Boolean = waitUntil(timeoutMs) { player.isPlaying }

    fun awaitStateEnded(timeoutMs: Long = TIMEOUT_MS): Boolean = waitUntil(timeoutMs) { player.playbackState == Player.STATE_ENDED }

    private fun waitUntil(
      timeoutMs: Long,
      condition: () -> Boolean,
    ): Boolean {
      val deadline = SystemClock.elapsedRealtime() + timeoutMs
      while (SystemClock.elapsedRealtime() < deadline) {
        var met = false
        onMain { met = condition() }
        if (met) return true
        Thread.sleep(50L)
      }
      var met = false
      onMain { met = condition() }
      return met
    }
  }

  /** Reports a bogus platform decoder for [brokenMimeType] so its initialization fails. */
  private class BogusPlatformSelector(
    private val brokenMimeType: String,
    private val delegate: MediaCodecSelector,
  ) : MediaCodecSelector {
    override fun getDecoderInfos(
      mimeType: String,
      requiresSecure: Boolean,
      tunnelMode: Boolean,
    ): List<MediaCodecInfo> {
      // Delegate first: once the mime is marked failed the delegate returns empty and
      // the bogus decoder must not come back.
      val infos = delegate.getDecoderInfos(mimeType, requiresSecure, tunnelMode)
      if (mimeType != brokenMimeType || infos.isEmpty()) return infos

      val real = infos.first()
      return listOf(
        MediaCodecInfo.newInstance(
          "test.bogus.decoder",
          real.mimeType,
          real.codecMimeType,
          real.capabilities,
          real.adaptive,
          real.tunneling,
          real.secure,
          real.hardwareAccelerated,
          real.softwareOnly,
        ),
      )
    }
  }
}
