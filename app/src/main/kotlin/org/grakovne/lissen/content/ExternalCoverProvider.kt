package org.grakovne.lissen.content

import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.BuildConfig
import org.grakovne.lissen.R
import org.grakovne.lissen.content.cache.common.inSrgb
import org.grakovne.lissen.content.cache.temporary.GroupCoverProvider
import org.grakovne.lissen.content.cache.temporary.ShortTermCacheStorageProperties
import java.io.File

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LissenMediaProviderEntryPoint {
  fun getLissenMediaProvider(): LissenMediaProvider
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface GroupCoverProviderEntryPoint {
  fun getGroupCoverProvider(): GroupCoverProvider
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ShortTermCacheStorageEntryPoint {
  fun getShortTermCacheStorageProperties(): ShortTermCacheStorageProperties
}

class ExternalCoverProvider : FileProvider() {
  companion object {
    const val BOOK_PATH = "book"
    const val GROUP_PATH = "group"

    fun bookCoverUri(bookId: String) = "content://${BuildConfig.APPLICATION_ID}.cover/$BOOK_PATH/$bookId".toUri()

    fun groupCoverUri(
      groupId: String,
      coverItemIds: List<String>,
    ): Uri {
      val encodedIds = coverItemIds.take(3).joinToString(",")
      return "content://${BuildConfig.APPLICATION_ID}.cover/$GROUP_PATH/$groupId/$encodedIds".toUri()
    }
  }

  private val lissenMediaProvider: LissenMediaProvider
    get() {
      val appContext = requireNotNull(context).applicationContext
      return EntryPointAccessors
        .fromApplication(appContext, LissenMediaProviderEntryPoint::class.java)
        .getLissenMediaProvider()
    }

  private val groupCoverProvider: GroupCoverProvider
    get() {
      val appContext = requireNotNull(context).applicationContext
      return EntryPointAccessors
        .fromApplication(appContext, GroupCoverProviderEntryPoint::class.java)
        .getGroupCoverProvider()
    }

  private val cacheProperties: ShortTermCacheStorageProperties
    get() {
      val appContext = requireNotNull(context).applicationContext
      return EntryPointAccessors
        .fromApplication(appContext, ShortTermCacheStorageEntryPoint::class.java)
        .getShortTermCacheStorageProperties()
    }

  override fun openAssetFile(
    uri: Uri,
    mode: String,
  ): AssetFileDescriptor? {
    val segments = uri.pathSegments
    if (segments.isEmpty()) return super.openAssetFile(uri, mode)

    return when (segments[0]) {
      BOOK_PATH -> openBookCoverFile(uri)
      GROUP_PATH -> openGroupCoverFile(uri)
      else -> fallbackCover()
    }
  }

  override fun openTypedAssetFile(
    uri: Uri,
    mimeTypeFilter: String,
    opts: Bundle?,
  ) = openAssetFile(uri, "r")

  private fun openBookCoverFile(uri: Uri): AssetFileDescriptor? {
    val bookId = uri.lastPathSegment ?: return fallbackCover()

    return runBlocking(Dispatchers.IO) {
      lissenMediaProvider
        .fetchBookCover(bookId = bookId)
        .fold(
          onSuccess = { it.inSrgb().toAssetFileDescriptor() },
          onFailure = { fallbackCover() },
        )
    }
  }

  private fun openGroupCoverFile(uri: Uri): AssetFileDescriptor? {
    val segments = uri.pathSegments
    if (segments.size < 3) return fallbackCover()

    val groupId = segments[1]
    val coverItemIds = segments[2].split(",").filter { it.isNotBlank() }

    return runBlocking(Dispatchers.IO) {
      groupCoverProvider
        .provideGroupCover(groupId = groupId, coverItemIds = coverItemIds)
        .fold(
          // Composed on a fresh sRGB bitmap, so group covers need no conversion.
          onSuccess = { it.toAssetFileDescriptor() },
          onFailure = { fallbackCover() },
        )
    }
  }

  private fun File.inSrgb(): File = inSrgb(cacheProperties.provideSrgbCoverPath(this))

  private fun fallbackCover(): AssetFileDescriptor? = context?.resources?.openRawResourceFd(R.raw.cover_fallback_png)

  private fun File.toAssetFileDescriptor() =
    AssetFileDescriptor(
      ParcelFileDescriptor.open(this, ParcelFileDescriptor.MODE_READ_ONLY),
      0,
      AssetFileDescriptor.UNKNOWN_LENGTH,
    )
}
