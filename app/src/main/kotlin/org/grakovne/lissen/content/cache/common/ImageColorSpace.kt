package org.grakovne.lissen.content.cache.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import timber.log.Timber
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Re-encodes the image in sRGB, in place, unless it already decodes in sRGB. Returns the file itself.
 *
 * Android 17 System UI crashes, and keeps restarting until the phone reboots, on media artwork whose colour profile
 * ImageDecoder cannot map to a colour space (seen with "Apple Wide Color Sharing Profile"). BitmapFactory reads such
 * a profile as sRGB, so the check decodes with ImageDecoder, the way System UI does.
 */
fun File.ensureSrgb(): File {
  if (srgbKey() in knownSrgb) {
    return this
  }

  val colorSpace = decodedColorSpace()
  // equals() compares ids and names, so an ICC-parsed sRGB would never match the canonical instance.
  if (colorSpace?.isSrgb() != true) {
    Timber.d("Converting $name from ${colorSpace?.name ?: "an unknown colour space"} to sRGB")
    runCatching { reencodeInSrgb() }
      .onFailure { Timber.w(it, "Unable to convert $name to sRGB") }
      .getOrElse { return this }
  }

  if (knownSrgb.size >= MAX_KNOWN_SRGB) knownSrgb.clear()
  knownSrgb += srgbKey()
  return this
}

// Images known to decode as sRGB, keyed by path and mtime.
private val knownSrgb = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

private const val MAX_KNOWN_SRGB = 512

private fun File.srgbKey() = "$path:${lastModified()}"

private fun File.decodedColorSpace(): ColorSpace? =
  runCatching {
    val sample =
      ImageDecoder.decodeBitmap(ImageDecoder.createSource(this)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(maxOf(info.size.width, info.size.height))
      }
    sample.colorSpace.also { sample.recycle() }
  }.getOrNull()

private fun File.reencodeInSrgb() {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(path, bounds)

  val options =
    BitmapFactory.Options().apply {
      inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
      inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
    }
  val bitmap = BitmapFactory.decodeFile(path, options) ?: error("Unable to decode $name")

  // Written aside and renamed over the original, so a reader never sees a half-written image.
  val temp = File.createTempFile("srgb_", null, parentFile)
  try {
    temp.outputStream().use { output ->
      when (bitmap.hasAlpha()) {
        true -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        false -> bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
      }
    }
    check(temp.renameTo(this)) { "Unable to replace $name" }
  } finally {
    bitmap.recycle()
    temp.delete()
  }
}

// Bounds the decode: the app shows the same file, so it stays well above any cover size on screen.
private fun sampleSizeFor(
  width: Int,
  height: Int,
): Int {
  var sample = 1
  while (maxOf(width, height) / sample > MAX_DECODE_SIZE) sample *= 2
  return sample
}

private const val MAX_DECODE_SIZE = 2048

private const val JPEG_QUALITY = 95
