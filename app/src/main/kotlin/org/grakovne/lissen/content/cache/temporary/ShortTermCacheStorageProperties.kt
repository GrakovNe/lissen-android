package org.grakovne.lissen.content.cache.temporary

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.grakovne.lissen.content.cache.common.toFileKey
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ShortTermCacheStorageProperties
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    fun provideCoverCacheFolder(): File = coverCacheFolder()

    fun provideCoverPath(itemId: String): File = coverCacheFolder().resolve(itemId.toFileKey())

    fun provideGroupCoverCacheFolder(): File = groupCoverCacheFolder()

    fun provideGroupCoverPath(key: String): File = groupCoverCacheFolder().resolve(key.toFileKey())

    fun provideSrgbCoverCacheFolder(): File = srgbCoverCacheFolder()

    /** The sRGB copy of [cover]; a cover written again gets a new copy. */
    fun provideSrgbCoverPath(cover: File): File = srgbCoverCacheFolder().resolve("${cover.path}:${cover.lastModified()}".toFileKey())

    private fun coverCacheFolder(): File =
      baseFolder()
        .resolve(SHORT_TERM_CACHE_FOLDER)
        .resolve(COVER_CACHE_FOLDER_NAME)

    private fun groupCoverCacheFolder(): File =
      baseFolder()
        .resolve(SHORT_TERM_CACHE_FOLDER)
        .resolve(GROUP_COVER_CACHE_FOLDER_NAME)

    private fun srgbCoverCacheFolder(): File =
      baseFolder()
        .resolve(SHORT_TERM_CACHE_FOLDER)
        .resolve(SRGB_COVER_CACHE_FOLDER_NAME)

    private fun baseFolder(): File =
      context
        .externalCacheDir
        ?.takeIf { it.exists() && it.canWrite() }
        ?: context.cacheDir

    companion object {
      const val SHORT_TERM_CACHE_FOLDER = "short_term_cache"
      const val COVER_CACHE_FOLDER_NAME = "cover_cache"

      const val GROUP_COVER_CACHE_FOLDER_NAME = "series_cover_cache"

      // Partial group covers are composed into a fresh temporary file on every request.
      const val PARTIAL_GROUP_COVER_PREFIX = "group_cover_"

      const val SRGB_COVER_CACHE_FOLDER_NAME = "srgb_cover_cache"
    }
  }
