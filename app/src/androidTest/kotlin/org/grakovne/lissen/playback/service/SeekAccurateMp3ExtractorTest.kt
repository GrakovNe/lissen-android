package org.grakovne.lissen.playback.service

import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A VBR file in blocks of 10 frames alternating 32 and 256 kbps, with a Xing header whose
 * table of contents marks every 200th frame (as a real encoder writes it). Seeking near a
 * block boundary interpolates across the preceding block, so the frame the seek lands on is
 * over a second ahead of the TOC's estimate for it.
 */
@RunWith(AndroidJUnit4::class)
class SeekAccurateMp3ExtractorTest {
  private val data: ByteArray by lazy { buildMp3() }
  private val frameTimeUs = 1152L * 1_000_000L / 44_100L
  private val seekTargetFrame = 9200
  private val seekTargetUs = seekTargetFrame.toLong() * frameTimeUs

  // the TOC interpolation lands on frame 9220, whose true time is what playback should report
  private val trueTimeUs = 9220L * frameTimeUs

  @Test
  fun the_raw_extractor_reports_the_TOC_estimate_after_a_seek() {
    val firstTime = firstSampleTimeAfterSeek(Mp3Extractor())

    assertTrue("first time was $firstTime, target $seekTargetUs", kotlin.math.abs(firstTime - seekTargetUs) <= 100_000L)
    assertTrue(
      "first time was $firstTime, true time $trueTimeUs",
      kotlin.math.abs(firstTime - trueTimeUs) > 400_000L,
    )
  }

  @Test
  fun the_wrapper_reports_the_true_frame_time_after_a_seek() {
    val firstTime = firstSampleTimeAfterSeek(SeekAccurateMp3Extractor(Mp3Extractor()))

    assertTrue(
      "first time was $firstTime, true time $trueTimeUs",
      kotlin.math.abs(firstTime - trueTimeUs) <= 30_000L,
    )
  }

  // Mirrors ProgressiveMediaExtractor: read once to learn the SeekMap, then reopen the
  // input at the SeekPoint's byte position and seek to the target time.
  private fun firstSampleTimeAfterSeek(extractor: Extractor): Long {
    val input = FakeExtractorInput(data)
    assertTrue(extractor.sniff(input))
    val output = CapturingOutput()
    extractor.init(output)
    val holder = androidx.media3.extractor.PositionHolder()
    while (output.seekMap == null) {
      check(extractor.read(input, holder) != Extractor.RESULT_END_OF_INPUT) { "no seek map produced" }
    }
    val seekPoint = output.seekMap!!.getSeekPoints(seekTargetUs).first
    val reopened = FakeExtractorInput(data, startPosition = seekPoint.position)
    extractor.seek(seekPoint.position, seekTargetUs)
    output.sampleTimes.clear()
    while (output.sampleTimes.isEmpty()) {
      check(extractor.read(reopened, holder) != Extractor.RESULT_END_OF_INPUT) { "no sample produced" }
    }
    return output.sampleTimes.first()
  }

  private fun buildMp3(): ByteArray {
    fun frame(bitrate: Int): ByteArray {
      val size = 144 * bitrate * 1000 / 44_100
      return ByteArray(size).also {
        it[0] = 0xFF.toByte()
        it[1] = 0xFB.toByte()
        it[2] = (BITRATE_INDEX[bitrate]!! shl 4).toByte()
        it[3] = 0x00
      }
    }

    // the first frame is 128 kbps so the Xing header with TOC fits in it
    val frames = listOf(frame(128)) + (1 until 10_000).map { i -> frame(if ((i / 10) % 2 == 0) 32 else 256) }
    val total = frames.sumOf { it.size }
    val bytes = ByteArray(total)
    val frameOffsets = ArrayList<Int>()
    var offset = 0
    frames.forEach {
      frameOffsets.add(offset)
      it.copyInto(bytes, offset)
      offset += it.size
    }

    // Xing header in the first frame: flags 0x7, frame count, data size, 100-entry TOC.
    // Entry j marks the byte offset of the frame at time fraction j/100, as a real
    // encoder writes it; the seeker interpolates linearly between entries.
    val xing = 36
    bytes[xing] = 'X'.code.toByte()
    bytes[xing + 1] = 'i'.code.toByte()
    bytes[xing + 2] = 'n'.code.toByte()
    bytes[xing + 3] = 'g'.code.toByte()
    putIntBigEndian(bytes, xing + 4, 0x7)
    putIntBigEndian(bytes, xing + 8, frames.size)
    putIntBigEndian(bytes, xing + 12, total)
    for (entry in 0 until 100) {
      val frameIndex = Math.round(entry * frames.size / 100.0).toInt()
      bytes[xing + 16 + entry] = Math.round(256.0 * frameOffsets[frameIndex] / total).toInt().toByte()
    }
    return bytes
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

  companion object {
    private val BITRATE_INDEX =
      mapOf(
        32 to 1,
        40 to 2,
        48 to 3,
        56 to 4,
        64 to 5,
        80 to 6,
        96 to 7,
        112 to 8,
        128 to 9,
        160 to 10,
        192 to 11,
        224 to 12,
        256 to 13,
      )
  }

  private class FakeExtractorInput(
    private val data: ByteArray,
    startPosition: Long = 0L,
  ) : ExtractorInput {
    private var readPosition = startPosition
    private var peekPosition = startPosition

    override fun read(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ): Int {
      val remaining = data.size - readPosition
      if (remaining <= 0) return -1
      val toRead = minOf(length.toLong(), remaining).toInt()
      data.copyInto(buffer, offset, readPosition.toInt(), readPosition.toInt() + toRead)
      readPosition += toRead
      peekPosition = readPosition
      return toRead
    }

    override fun readFully(
      buffer: ByteArray,
      offset: Int,
      length: Int,
      allowEndOfInput: Boolean,
    ): Boolean {
      if (data.size - readPosition < length) return allowEndOfInput
      data.copyInto(buffer, offset, readPosition.toInt(), readPosition.toInt() + length)
      readPosition += length
      peekPosition = readPosition
      return true
    }

    override fun readFully(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ) {
      check(readFully(buffer, offset, length, false)) { "unexpected end of input" }
    }

    override fun skip(length: Int): Int {
      val toSkip = minOf(length.toLong(), data.size - readPosition).toInt()
      readPosition += toSkip
      peekPosition = readPosition
      return toSkip
    }

    override fun skipFully(
      length: Int,
      allowEndOfInput: Boolean,
    ): Boolean {
      if (data.size - readPosition < length) return allowEndOfInput
      readPosition += length
      peekPosition = readPosition
      return true
    }

    override fun skipFully(length: Int) {
      check(skipFully(length, false)) { "unexpected end of input" }
    }

    override fun peek(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ): Int {
      val remaining = data.size - peekPosition
      if (remaining <= 0) return -1
      val toRead = minOf(length.toLong(), remaining).toInt()
      data.copyInto(buffer, offset, peekPosition.toInt(), peekPosition.toInt() + toRead)
      peekPosition += toRead
      return toRead
    }

    override fun peekFully(
      buffer: ByteArray,
      offset: Int,
      length: Int,
      allowEndOfInput: Boolean,
    ): Boolean {
      if (data.size - peekPosition < length) return allowEndOfInput
      data.copyInto(buffer, offset, peekPosition.toInt(), peekPosition.toInt() + length)
      peekPosition += length
      return true
    }

    override fun peekFully(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ) {
      check(peekFully(buffer, offset, length, false)) { "unexpected end of input" }
    }

    override fun advancePeekPosition(
      offset: Int,
      allowEndOfInput: Boolean,
    ): Boolean {
      if (peekPosition + offset > data.size) return allowEndOfInput
      peekPosition += offset
      return true
    }

    override fun advancePeekPosition(offset: Int) {
      check(advancePeekPosition(offset, false)) { "unexpected end of input" }
    }

    override fun resetPeekPosition() {
      peekPosition = readPosition
    }

    override fun getPeekPosition(): Long = peekPosition

    override fun getPosition(): Long = readPosition

    override fun getLength(): Long = data.size.toLong()

    override fun <E : Throwable> setRetryPosition(
      position: Long,
      error: E,
    ): Nothing = throw error
  }

  private class CapturingOutput : ExtractorOutput {
    val sampleTimes = ArrayList<Long>()
    var seekMap: SeekMap? = null
    private val trackOutputs = HashMap<Int, TrackOutput>()

    override fun track(
      trackId: Int,
      type: Int,
    ): TrackOutput = trackOutputs.getOrPut(trackId) { CapturingTrackOutput(sampleTimes) }

    override fun endTracks() = Unit

    override fun seekMap(seekMap: SeekMap) {
      this.seekMap = seekMap
    }
  }

  private class CapturingTrackOutput(
    private val sampleTimes: MutableList<Long>,
  ) : TrackOutput {
    override fun format(format: androidx.media3.common.Format) = Unit

    override fun sampleData(
      input: androidx.media3.common.DataReader,
      length: Int,
      allowEndOfInput: Boolean,
      part: Int,
    ): Int {
      val buffer = ByteArray(length)
      var read = 0
      while (read < length) {
        val n = input.read(buffer, read, length - read)
        if (n < 0) break
        read += n
      }
      return read
    }

    override fun sampleData(
      data: androidx.media3.common.util.ParsableByteArray,
      length: Int,
      part: Int,
    ) {
      data.skipBytes(length)
    }

    override fun sampleMetadata(
      timeUs: Long,
      flags: Int,
      size: Int,
      offset: Int,
      cryptoData: TrackOutput.CryptoData?,
    ) {
      sampleTimes.add(timeUs)
    }
  }
}
