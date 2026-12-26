package org.grakovne.lissen.playback

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlaybackDecoderKindTest {
  @Test
  fun `ffmpeg decoder names are ffmpeg`() {
    assertEquals("ffmpeg", decoderKind("ffmpegLavc60.3.100-alac"))
    assertEquals("ffmpeg", decoderKind("ffmpegLavc60.3.100-mp3"))
  }

  @Test
  fun `mediacodec component names are platform`() {
    assertEquals("platform", decoderKind("c2.android.mp3.decoder"))
    assertEquals("platform", decoderKind("c2.android.opus.decoder"))
    assertEquals("platform", decoderKind("OMX.google.aac.decoder"))
  }

  @Test
  fun `extension decoder names are extension`() {
    assertEquals("extension", decoderKind("LibopusAudioDecoder"))
    assertEquals("extension", decoderKind("LibflacAudioDecoder"))
  }
}
