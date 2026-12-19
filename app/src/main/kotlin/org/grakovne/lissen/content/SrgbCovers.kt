package org.grakovne.lissen.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import org.grakovne.lissen.content.cache.common.toFileKey
import timber.log.Timber
import java.io.File

/**
 * Cover art handed to the system is re-encoded in sRGB first. Android 17 System UI crashes, and keeps
 * restarting until the phone reboots, on media artwork whose colour profile it cannot map to a colour space
 * (seen with "Apple Wide Color Sharing Profile"). Covers already in sRGB are served as they are.
 */
internal object SrgbCovers {
  private val srgb by lazy { ColorSpace.get(ColorSpace.Named.SRGB) }

  fun normalize(
    cover: File,
    cacheFolder: File,
  ): File {
    // BitmapFactory reads a profile it does not know as sRGB; ImageDecoder, as System UI uses it, leaves it without one.
    val colorSpace = cover.decodedColorSpace()
    if (colorSpace == srgb) {
      return cover
    }

    val normalized = cacheFolder.resolve(cover.absolutePath.toFileKey())
    if (normalized.exists() && normalized.lastModified() >= cover.lastModified()) {
      return normalized
    }

    Timber.d("Converting cover ${cover.name} from ${colorSpace?.name ?: "an unknown colour space"} to sRGB")
    return runCatching { reencode(cover, normalized) }
      .onFailure { Timber.w(it, "Unable to convert cover ${cover.name} to sRGB, serving it as is") }
      .getOrDefault(cover)
  }

  private fun File.decodedColorSpace(): ColorSpace? =
    runCatching {
      val sample =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(this)) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.setTargetSampleSize(maxOf(info.size.width, info.size.height))
        }
      sample.colorSpace.also { sample.recycle() }
    }.getOrNull()

  private fun reencode(
    cover: File,
    target: File,
  ): File {
    val bitmap =
      BitmapFactory.decodeFile(cover.path, BitmapFactory.Options().apply { inPreferredColorSpace = srgb })
        ?: return cover

    target.parentFile?.mkdirs()
    val temp = File.createTempFile("srgb_cover_", null, target.parentFile)

    try {
      temp.outputStream().use { output ->
        when (bitmap.hasAlpha()) {
          true -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
          false -> bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
        }
      }
      if (!temp.renameTo(target)) return cover
    } finally {
      bitmap.recycle()
      temp.delete()
    }

    return target
  }

  private const val JPEG_QUALITY = 95
}
