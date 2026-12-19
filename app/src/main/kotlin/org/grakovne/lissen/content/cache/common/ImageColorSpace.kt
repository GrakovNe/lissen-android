package org.grakovne.lissen.content.cache.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import org.grakovne.lissen.content.cache.temporary.ShortTermCacheStorageProperties
import timber.log.Timber
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Returns the file itself when it decodes in sRGB. Otherwise returns [target], an sRGB copy written on first use.
 *
 * Android 17 System UI crashes, and keeps restarting until the phone reboots, on media artwork whose colour profile
 * ImageDecoder cannot map to a colour space (seen with "Apple Wide Color Sharing Profile"). BitmapFactory reads such
 * a profile as sRGB, so the check decodes with ImageDecoder, the way System UI does.
 */
fun File.inSrgb(target: File): File {
  if (target.exists()) {
    return target
  }

  val key = "$path:${lastModified()}"
  if (key in knownSrgb) {
    return this
  }

  val colorSpace = decodedColorSpace()
  // equals() compares ids and names, so an ICC-parsed sRGB would never match the canonical instance.
  if (colorSpace?.isSrgb() == true) {
    // A partial group cover is a fresh file per request: its key would never repeat and only push out the rest.
    if (!name.startsWith(ShortTermCacheStorageProperties.PARTIAL_GROUP_COVER_PREFIX)) {
      if (knownSrgb.size >= MAX_KNOWN_SRGB) knownSrgb.clear()
      knownSrgb += key
    }
    return this
  }

  Timber.d("Converting $name from ${colorSpace?.name ?: "an unknown colour space"} to sRGB")
  return runCatching { srgbCopy(this, target) }
    .onFailure { Timber.w(it, "Unable to convert $name to sRGB") }
    .getOrDefault(this)
}

// Covers known to decode as sRGB, keyed by path and mtime.
private val knownSrgb = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

private const val MAX_KNOWN_SRGB = 512

private fun File.decodedColorSpace(): ColorSpace? =
  runCatching {
    val sample =
      ImageDecoder.decodeBitmap(ImageDecoder.createSource(this)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(maxOf(info.size.width, info.size.height))
      }
    sample.colorSpace.also { sample.recycle() }
  }.getOrNull()

private fun srgbCopy(
  source: File,
  target: File,
): File {
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  BitmapFactory.decodeFile(source.path, bounds)

  val options =
    BitmapFactory.Options().apply {
      inPreferredColorSpace = srgb()
      inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
    }
  val bitmap = BitmapFactory.decodeFile(source.path, options) ?: return source

  target.parentFile?.mkdirs()
  val temp = File.createTempFile("srgb_", null, target.parentFile)

  try {
    temp.outputStream().use { output ->
      when (bitmap.hasAlpha()) {
        true -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        false -> bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
      }
    }
    if (!temp.renameTo(target)) return source
  } finally {
    bitmap.recycle()
    temp.delete()
  }

  return target
}

// System UI scales artwork anyway, so the copy only needs to stay within MAX_COVER_SIZE on the long side.
private fun sampleSizeFor(
  width: Int,
  height: Int,
): Int {
  var sample = 1
  while (maxOf(width, height) / sample > MAX_COVER_SIZE) sample *= 2
  return sample
}

private const val MAX_COVER_SIZE = 1024

private fun srgb() = ColorSpace.get(ColorSpace.Named.SRGB)

private const val JPEG_QUALITY = 95
