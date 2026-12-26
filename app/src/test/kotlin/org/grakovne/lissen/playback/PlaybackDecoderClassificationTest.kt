package org.grakovne.lissen.playback

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackDecoderClassificationTest {
  @Test
  fun `ffmpeg decoder names are software`() {
    assertTrue(isSoftwareDecoder("ffmpegLavc60.3.100-alac"))
    assertTrue(isSoftwareDecoder("ffmpegLavc60.3.100-mp3"))
  }

  @Test
  fun `mediacodec component names are hardware`() {
    assertFalse(isSoftwareDecoder("c2.android.mp3.decoder"))
    assertFalse(isSoftwareDecoder("c2.android.opus.decoder"))
    assertFalse(isSoftwareDecoder("OMX.google.aac.decoder"))
  }

  @Test
  fun `extension decoder names are software`() {
    assertTrue(isSoftwareDecoder("LibopusAudioDecoder"))
    assertTrue(isSoftwareDecoder("LibflacAudioDecoder"))
  }
}
