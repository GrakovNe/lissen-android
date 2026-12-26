package org.grakovne.lissen.playback

import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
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
      val kind = if (decoder.software) "software" else "hardware"
      assertTrue(
        "log must name the decoder and its kind ($kind): $decoderLogLines",
        decoderLogLines.any { it.contains(decoder.name) && it.contains("($kind)") },
      )
    }
  }

  @Test
  fun mp3PrefersHardwareDecoderWhenSupported() {
    val result = play(ASSET_MP3, createPlaybackRenderersFactory(context))

    assertTrue("mp3 must play: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    if (hasHardwareDecoder(MimeTypes.AUDIO_MPEG)) {
      assertTrue(
        "expected hardware decoder for mp3, got ${result.decoders}",
        result.decoders.all { !it.software },
      )
    } else {
      assertTrue(
        "expected software fallback for mp3, got ${result.decoders}",
        result.decoders.all { it.software },
      )
    }
  }

  @Test
  fun alacFallsBackToSoftwareDecoderWhenHardwareUnsupported() {
    assumeFalse("device has a hardware ALAC decoder, fallback branch not exercised", hasHardwareDecoder(MimeTypes.AUDIO_ALAC))

    val result = play(ASSET_ALAC, createPlaybackRenderersFactory(context))

    assertTrue("alac must play via software fallback: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    assertTrue(
      "expected FFmpeg software decoder for alac, got ${result.decoders}",
      result.decoders.all { it.software && it.name.startsWith("ffmpeg", ignoreCase = true) },
    )
  }

  @Test
  fun alacUsesHardwareDecoderWhenSupported() {
    assumeTrue("device has no hardware ALAC decoder, hardware branch not exercised", hasHardwareDecoder(MimeTypes.AUDIO_ALAC))

    val result = play(ASSET_ALAC, createPlaybackRenderersFactory(context))

    assertTrue("alac must play: ${result.errors}", result.awaitPlaying())
    assertTrue("a decoder must have initialized", result.decoders.isNotEmpty())
    assertDecoderLogged(result.decoders)
    assertTrue(
      "expected hardware decoder for alac, got ${result.decoders}",
      result.decoders.all { !it.software },
    )
  }

  @Test
  fun hardwareOnlyFactoryCannotDecodeUnsupportedCodec() {
    assumeFalse("device has a hardware ALAC decoder, control branch not exercised", hasHardwareDecoder(MimeTypes.AUDIO_ALAC))

    val hardwareOnly =
      DefaultRenderersFactory(context).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
    val result = play(ASSET_ALAC, hardwareOnly)

    // Media3 never initializes a decoder for an unsupported track, so the player stalls
    // instead of playing - what distinguishes the control is that no decoder ever
    // initializes, unlike the fallback factory above.
    Thread.sleep(10_000L)
    var playing = false
    onMain { playing = result.player.isPlaying }
    assertFalse("hardware-only factory must not play alac, got ${result.decoders}", playing)
    assertTrue(
      "hardware-only factory must not initialize any decoder for alac, got ${result.decoders}",
      result.decoders.isEmpty(),
    )
  }

  private fun play(
    asset: String,
    renderersFactory: DefaultRenderersFactory,
  ): PlayResult {
    val decoders = CopyOnWriteArrayList<RecordedDecoder>()
    val errors = CopyOnWriteArrayList<Exception>()
    val listener =
      PlaybackDecoderListener(context) { decoderName, software ->
        decoders += RecordedDecoder(decoderName, software)
      }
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
                override fun onPlayerError(error: PlaybackException) {
                  errors += error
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

  private fun hasHardwareDecoder(mimeType: String): Boolean =
    MediaCodecList(MediaCodecList.ALL_CODECS)
      .codecInfos
      .filter { !it.isEncoder && !it.isAlias }
      .any { it.supportedTypes.contains(mimeType) }

  private fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)

  private companion object {
    const val ASSET_MP3 = "decoder-fallback-hardware.mp3"
    const val ASSET_ALAC = "decoder-fallback-software.m4a"
    const val TIMEOUT_MS = 20_000L
  }

  private data class RecordedDecoder(
    val name: String,
    val software: Boolean,
  )

  private class PlayResult(
    val player: ExoPlayer,
    val decoders: List<RecordedDecoder>,
    val errors: List<Exception>,
    private val onMain: (() -> Unit) -> Unit,
  ) {
    fun awaitPlaying(timeoutMs: Long = TIMEOUT_MS): Boolean = waitUntil(timeoutMs) { player.isPlaying }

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
}
