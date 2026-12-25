package org.grakovne.lissen.content.cache.persistent

import androidx.room.Database
import androidx.room.RoomDatabase
import org.grakovne.lissen.content.cache.persistent.dao.CachedBookDao
import org.grakovne.lissen.content.cache.persistent.dao.CachedBookmarkDao
import org.grakovne.lissen.content.cache.persistent.dao.CachedFinishedMarkDao
import org.grakovne.lissen.content.cache.persistent.dao.CachedLibraryDao
import org.grakovne.lissen.content.cache.persistent.dao.OfflineSessionDao
import org.grakovne.lissen.content.cache.persistent.entity.BookChapterEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookFileEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookGenreEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookPlaylistEntity
import org.grakovne.lissen.content.cache.persistent.entity.CachedBookmarkEntity
import org.grakovne.lissen.content.cache.persistent.entity.CachedFinishedMarkEntity
import org.grakovne.lissen.content.cache.persistent.entity.CachedLibraryEntity
import org.grakovne.lissen.content.cache.persistent.entity.MediaProgressEntity
import org.grakovne.lissen.content.cache.persistent.entity.OfflineSessionEntity

@Database(
  entities = [
    BookEntity::class,
    BookFileEntity::class,
    BookChapterEntity::class,
    BookGenreEntity::class,
    BookPlaylistEntity::class,
    MediaProgressEntity::class,
    CachedLibraryEntity::class,
    CachedBookmarkEntity::class,
    OfflineSessionEntity::class,
    CachedFinishedMarkEntity::class,
  ],
  version = 27,
  exportSchema = true,
)
abstract class LocalCacheStorage : RoomDatabase() {
  abstract fun cachedBookDao(): CachedBookDao

  abstract fun cachedBookmarkDao(): CachedBookmarkDao

  abstract fun cachedFinishedMarkDao(): CachedFinishedMarkDao

  abstract fun cachedLibraryDao(): CachedLibraryDao

  abstract fun offlineSessionDao(): OfflineSessionDao
}
