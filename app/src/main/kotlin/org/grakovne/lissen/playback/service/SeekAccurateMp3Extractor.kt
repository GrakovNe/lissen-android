package org.grakovne.lissen.playback.service

import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp3.Mp3Extractor
import java.io.IOException

/**
 * Wraps [Mp3Extractor] and corrects the timestamps it reports after a seek.
 *
 * `Mp3Extractor` positions a seek through the Xing table of contents and then reports the
 * position as `seeker.getTimeUs(frame)`, which interpolates between TOC entries spaced 1% of
 * the file apart. On VBR files that interpolation is seconds off, so after a seek the reported
 * position runs ahead of (or behind) the real audio until the next seek, and playback advances
 * to the next chapter when the reported position reaches the duration (#595).
 *
 * The wrapper indexes every frame once, by peeking at the stream, and shifts the timestamps
 * of the samples after a seek by the difference between the frame's true time and the one
 * the delegate reported for it. When the index cannot be built, playback is left untouched.
 */
internal class SeekAccurateMp3Extractor(
  private val delegate: Mp3Extractor,
) : Extractor {
  private var frameOffsets: LongArray = LongArray(0)
  private var frameTimesUs: LongArray = LongArray(0)
  private var indexed = false
  private var indexFailed = false

  private var currentInput: ExtractorInput? = null
  private var correctionUs: Long = 0L
  private var correctionPending = true

  override fun sniff(input: ExtractorInput): Boolean {
    val isMp3 = delegate.sniff(input)
    if (isMp3) buildIndex(input)
    return isMp3
  }

  override fun init(output: ExtractorOutput) {
    delegate.init(CorrectingExtractorOutput(output, this))
  }

  override fun read(
    input: ExtractorInput,
    positionHolder: androidx.media3.extractor.PositionHolder,
  ): Int {
    currentInput = input
    return delegate.read(input, positionHolder)
  }

  override fun seek(
    position: Long,
    timeUs: Long,
  ) {
    correctionPending = true
    delegate.seek(position, timeUs)
  }

  override fun release() {
    delegate.release()
  }

  internal fun correctSampleTime(
    timeUs: Long,
    inputPosition: Long,
  ): Long {
    if (correctionPending && indexed) {
      val index = floorIndex(inputPosition - 1)
      if (index >= 0) {
        correctionUs = frameTimesUs[index] - timeUs
        correctionPending = false
      }
    }
    return timeUs + correctionUs
  }

  private fun floorIndex(position: Long): Int {
    var lo = 0
    var hi = frameOffsets.size - 1
    var result = -1
    while (lo <= hi) {
      val mid = (lo + hi) / 2
      if (frameOffsets[mid] <= position) {
        result = mid
        lo = mid + 1
      } else {
        hi = mid - 1
      }
    }
    return result
  }

  private fun buildIndex(input: ExtractorInput) {
    if (indexed || indexFailed) return
    indexed = true
    try {
      input.resetPeekPosition()
      val length = input.getLength()
      val offsets = ArrayList<Long>()
      val times = ArrayList<Long>()
      var position = 0L
      var samples = 0L
      var sampleRate = 0L
      var garbage = 0
      val header = ByteArray(4)

      // ID3v2 first: synchsafe size in the header, plus a footer when flagged.
      if (length >= 10) {
        val tagHeader = ByteArray(10)
        if (!input.peekFully(tagHeader, 0, 10, false)) return
        if (tagHeader[0] == 'I'.code.toByte() && tagHeader[1] == 'D'.code.toByte() && tagHeader[2] == '3'.code.toByte()) {
          val size =
            ((tagHeader[6].toInt() and 0x7F) shl 21) or
              ((tagHeader[7].toInt() and 0x7F) shl 14) or
              ((tagHeader[8].toInt() and 0x7F) shl 7) or
              (tagHeader[9].toInt() and 0x7F)
          position = 10L + size + if (tagHeader[5].toInt() and 0x10 != 0) 10L else 0L
        }
      }

      // Walk frame headers by peeking at the candidate offset only: the read
      // position stays put, so the delegate still starts at the beginning.
      while (position + 4 <= length) {
        input.resetPeekPosition()
        input.advancePeekPosition(position.toInt())
        if (!input.peekFully(header, 0, 4, false)) break
        val frame =
          parseFrameHeader(header) ?: run {
            if (++garbage > MAX_GARBAGE_BYTES) {
              indexFailed = true
              return
            }
            position++
            continue
          }
        garbage = 0
        if (sampleRate == 0L) sampleRate = frame.sampleRate.toLong()
        if (position + frame.frameLength > length) break
        offsets.add(position)
        times.add(samples * 1_000_000L / sampleRate)
        samples += frame.samplesPerFrame
        position += frame.frameLength
      }
      input.resetPeekPosition()
      if (offsets.isEmpty()) {
        indexFailed = true
        return
      }
      frameOffsets = offsets.toLongArray()
      frameTimesUs = times.toLongArray()
    } catch (e: IOException) {
      indexFailed = true
    }
  }

  private data class FrameHeader(
    val frameLength: Int,
    val sampleRate: Int,
    val samplesPerFrame: Int,
  )

  companion object {
    private const val MAX_GARBAGE_BYTES = 131_072

    private val BITRATES_MPEG1_LAYER_III = intArrayOf(-1, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, -1, -1)
    private val BITRATES_MPEG2_LAYER_III = intArrayOf(-1, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, -1)
    private val SAMPLE_RATES_MPEG1 = intArrayOf(44100, 48000, 32000, -1)
    private val SAMPLE_RATES_MPEG2 = intArrayOf(22050, 24000, 16000, -1)
    private val SAMPLE_RATES_MPEG2_5 = intArrayOf(11025, 12000, 8000, -1)

    private fun parseFrameHeader(header: ByteArray): FrameHeader? {
      if (header[0] != 0xFF.toByte() || (header[1].toInt() and 0xE0) != 0xE0) return null
      val versionBits = (header[1].toInt() shr 3) and 0x3
      if (versionBits == 1) return null
      if ((header[1].toInt() shr 1) and 0x3 != 1) return null
      val bitrate =
        when (versionBits) {
          3 -> BITRATES_MPEG1_LAYER_III
          2 -> BITRATES_MPEG2_LAYER_III
          else -> BITRATES_MPEG2_LAYER_III
        }[(header[2].toInt() shr 4) and 0xF]
      val sampleRate =
        when (versionBits) {
          3 -> SAMPLE_RATES_MPEG1
          2 -> SAMPLE_RATES_MPEG2
          else -> SAMPLE_RATES_MPEG2_5
        }[(header[2].toInt() shr 2) and 0x3]
      if (bitrate <= 0 || sampleRate <= 0) return null
      val coefficient = if (versionBits == 3) 144 else 72
      val frameLength = coefficient * bitrate * 1000 / sampleRate + ((header[2].toInt() shr 1) and 1)
      return FrameHeader(frameLength, sampleRate, if (versionBits == 3) 1152 else 576)
    }
  }

  private class CorrectingExtractorOutput(
    private val delegate: ExtractorOutput,
    private val extractor: SeekAccurateMp3Extractor,
  ) : ExtractorOutput {
    private val trackOutputs = HashMap<Int, TrackOutput>()

    override fun track(
      trackId: Int,
      type: Int,
    ): TrackOutput {
      val trackOutput = delegate.track(trackId, type)
      return trackOutputs.getOrPut(trackId) { CorrectingTrackOutput(trackOutput, extractor) }
    }

    override fun endTracks() {
      delegate.endTracks()
    }

    override fun seekMap(seekMap: SeekMap) {
      delegate.seekMap(seekMap)
    }
  }

  private class CorrectingTrackOutput(
    private val delegate: TrackOutput,
    private val extractor: SeekAccurateMp3Extractor,
  ) : TrackOutput {
    override fun format(format: androidx.media3.common.Format) {
      delegate.format(format)
    }

    override fun sampleData(
      input: androidx.media3.common.DataReader,
      length: Int,
      allowEndOfInput: Boolean,
      part: Int,
    ): Int = delegate.sampleData(input, length, allowEndOfInput, part)

    override fun sampleData(
      data: androidx.media3.common.util.ParsableByteArray,
      length: Int,
      part: Int,
    ) {
      delegate.sampleData(data, length, part)
    }

    override fun sampleMetadata(
      timeUs: Long,
      flags: Int,
      size: Int,
      offset: Int,
      cryptoData: TrackOutput.CryptoData?,
    ) {
      val input = extractor.currentInput
      val corrected =
        if (input == null) {
          timeUs
        } else {
          extractor.correctSampleTime(timeUs, input.position)
        }
      delegate.sampleMetadata(corrected, flags, size, offset, cryptoData)
    }
  }
}
