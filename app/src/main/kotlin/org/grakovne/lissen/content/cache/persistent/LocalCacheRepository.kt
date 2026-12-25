package org.grakovne.lissen.content.cache.persistent

import android.net.Uri
import androidx.core.net.toFile
import androidx.room.withTransaction
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.effectiveIn
import org.grakovne.lissen.content.cache.persistent.api.CachedBookRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedBookmarkRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedFinishedMarkRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedLibraryRepository
import org.grakovne.lissen.content.cache.persistent.api.FINISHED_POSITION_EPSILON
import org.grakovne.lissen.content.cache.persistent.api.OfflineSessionRepository
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.Bookmark
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.FinishedMark
import org.grakovne.lissen.domain.FinishedMarkSyncState
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.domain.asLibraryEntries
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalCacheRepository
  @Inject
  constructor(
    private val storage: LocalCacheStorage,
    private val cachedBookRepository: CachedBookRepository,
    private val cachedLibraryRepository: CachedLibraryRepository,
    private val cachedBookmarkRepository: CachedBookmarkRepository,
    private val cachedFinishedMarkRepository: CachedFinishedMarkRepository,
    private val offlineSessionRepository: OfflineSessionRepository,
  ) {
    fun provideFileUri(
      libraryItemId: String,
      fileId: String,
    ): Uri? =
      cachedBookRepository
        .provideFileUri(libraryItemId, fileId)
        .takeIf { it.toFile().exists() }

    /** In one transaction, so that a tap on the mark never lands between reading it and storing the progress. */
    suspend fun syncProgress(
      detailedItem: DetailedItem,
      progress: PlaybackProgress,
    ): OperationResult<Unit> {
      storage.withTransaction {
        val mark = cachedFinishedMarkRepository.fetchMark(detailedItem.id)
        val dropped = mark?.takeIf { it.syncState == FinishedMarkSyncState.PENDING_DELETE }

        val finished = cachedBookRepository.syncProgress(detailedItem, progress, markedFinished = mark != null && dropped == null)

        if (dropped != null) followDroppedMark(dropped, progress.currentTotalTime, finished)
      }

      return OperationResult.Success(Unit)
    }

    /** A drop holds until the book is listened to the end again; a tap at the very end is not undone by staying there. */
    private suspend fun followDroppedMark(
      mark: FinishedMark,
      position: Double,
      finished: Boolean,
    ) {
      val droppedAtTheEnd = mark.currentTime >= mark.duration - FINISHED_POSITION_EPSILON

      when {
        finished && droppedAtTheEnd -> cachedBookRepository.clearFinished(mark.libraryItemId)
        finished -> cachedFinishedMarkRepository.deleteMark(mark.libraryItemId, mark.syncState)
        position < mark.currentTime -> cachedFinishedMarkRepository.upsertMark(mark.copy(currentTime = position))
      }
    }

    suspend fun recordOfflineSession(
      sessionId: String,
      detailedItem: DetailedItem,
      libraryType: LibraryType,
      chapterIndex: Int,
      progress: PlaybackProgress,
      timeListened: Double,
    ) = offlineSessionRepository.record(
      sessionId = sessionId,
      item = detailedItem,
      libraryType = libraryType,
      chapterIndex = chapterIndex,
      progress = progress,
      timeListened = timeListened,
    )

    suspend fun hasOfflineSessions(libraryItemId: String) = offlineSessionRepository.hasSessions(libraryItemId)

    suspend fun dropAllOfflineSessions() = offlineSessionRepository.dropAll()

    fun fetchBookCover(bookId: String): OperationResult<File> {
      val coverFile = cachedBookRepository.provideBookCover(bookId)

      return when (coverFile.exists()) {
        true -> OperationResult.Success(coverFile)
        false -> OperationResult.Error(OperationError.InternalError)
      }
    }

    fun fetchAuthorCover(authorName: String): OperationResult<File> {
      val coverFile = cachedBookRepository.provideAuthorCover(authorName)

      return when (coverFile.exists()) {
        true -> OperationResult.Success(coverFile)
        false -> OperationResult.Error(OperationError.InternalError)
      }
    }

    suspend fun searchBooks(
      libraryId: String,
      query: String,
      limit: Int,
    ): OperationResult<List<Book>> =
      cachedBookRepository
        .searchBooks(libraryId = libraryId, query = query, limit = limit)
        .let { OperationResult.Success(it) }

    suspend fun fetchDetailedItems(
      pageSize: Int,
      pageNumber: Int,
    ): OperationResult<PagedItems<DetailedItem>> {
      val items =
        cachedBookRepository
          .fetchCachedItems(pageNumber = pageNumber, pageSize = pageSize)

      return OperationResult
        .Success(
          PagedItems(
            items = items,
            currentPage = pageNumber,
            totalItems = cachedBookRepository.countCachedItems(),
          ),
        )
    }

    suspend fun fetchBooks(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      extraFilter: Pair<String, String>? = null,
    ): OperationResult<PagedItems<Book>> {
      val libraryType = cachedLibraryRepository.fetchLibraryType(libraryId)

      val books =
        cachedBookRepository
          .fetchBooks(
            pageNumber = pageNumber,
            pageSize = pageSize,
            libraryId = libraryId,
            libraryType = libraryType,
            extraFilter = extraFilter,
          )

      return OperationResult
        .Success(
          PagedItems(
            items = books,
            currentPage = pageNumber,
            totalItems = cachedBookRepository.countBooks(libraryId, libraryType, extraFilter),
          ),
        )
    }

    suspend fun fetchLibrary(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      libraryGrouping: LibraryGrouping,
    ): OperationResult<PagedItems<LibraryEntry>> {
      val libraryType = cachedLibraryRepository.fetchLibraryType(libraryId)

      return when (libraryGrouping.effectiveIn(libraryType)) {
        LibraryGrouping.NONE -> {
          fetchBooks(libraryId = libraryId, pageSize = pageSize, pageNumber = pageNumber)
            .map { it.asLibraryEntries() }
        }

        LibraryGrouping.SERIES -> {
          cachedBookRepository
            .fetchLibraryGrouped(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              libraryType = libraryType,
            ).let { OperationResult.Success(it) }
        }

        LibraryGrouping.AUTHOR -> {
          cachedBookRepository
            .fetchAuthorsGrouped(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              libraryType = libraryType,
            ).let { OperationResult.Success(it) }
        }

        LibraryGrouping.GENRE -> {
          cachedBookRepository
            .fetchGenresGrouped(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              libraryType = libraryType,
            ).let { OperationResult.Success(it) }
        }

        LibraryGrouping.NARRATOR -> {
          cachedBookRepository
            .fetchNarratorsGrouped(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              libraryType = libraryType,
            ).let { OperationResult.Success(it) }
        }

        LibraryGrouping.PLAYLIST -> {
          cachedBookRepository
            .fetchPlaylistsGrouped(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              libraryType = libraryType,
            ).let { OperationResult.Success(it) }
        }
      }
    }

    suspend fun fetchSeriesItems(
      libraryId: String,
      seriesId: String,
      includeFinished: Boolean = false,
    ): OperationResult<List<Book>> =
      cachedBookRepository
        .fetchSeriesItems(
          libraryId = libraryId,
          seriesId = seriesId,
          libraryType = cachedLibraryRepository.fetchLibraryType(libraryId),
          includeFinished = includeFinished,
        ).let { OperationResult.Success(it) }

    suspend fun fetchAuthorItems(
      libraryId: String,
      authorId: String,
    ): OperationResult<List<Book>> =
      cachedBookRepository
        .fetchAuthorItems(
          libraryId = libraryId,
          authorId = authorId,
          libraryType = cachedLibraryRepository.fetchLibraryType(libraryId),
        ).let { OperationResult.Success(it) }

    suspend fun fetchGenreItems(
      libraryId: String,
      genre: String,
    ): OperationResult<List<Book>> =
      cachedBookRepository
        .fetchGenreItems(
          libraryId = libraryId,
          genre = genre,
          libraryType = cachedLibraryRepository.fetchLibraryType(libraryId),
        ).let { OperationResult.Success(it) }

    suspend fun fetchNarratorItems(
      libraryId: String,
      narrator: String,
    ): OperationResult<List<Book>> =
      cachedBookRepository
        .fetchNarratorItems(
          libraryId = libraryId,
          narrator = narrator,
          libraryType = cachedLibraryRepository.fetchLibraryType(libraryId),
        ).let { OperationResult.Success(it) }

    suspend fun fetchLibraries(): OperationResult<List<Library>> =
      cachedLibraryRepository
        .fetchLibraries()
        .let { OperationResult.Success(it) }

    suspend fun updateLibraries(libraries: List<Library>) {
      cachedLibraryRepository.cacheLibraries(libraries)
    }

    suspend fun fetchPlayingItemProgress(itemId: String) =
      cachedBookRepository
        .fetchMediaProgress(itemId)

    suspend fun fetchFinishedBookIds(bookIds: List<String>): Set<String> =
      cachedBookRepository
        .fetchFinishedBookIds(bookIds)

    suspend fun fetchRecentListenedBooks(libraryId: String): OperationResult<List<RecentBook>> =
      cachedBookRepository
        .fetchRecentBooks(libraryId)
        .let { OperationResult.Success(it) }

    suspend fun fetchLatestUpdate(libraryId: String) = cachedBookRepository.fetchLatestUpdate(libraryId)

    suspend fun fetchBook(bookId: String): DetailedItem? = cachedBookRepository.fetchBook(bookId)

    suspend fun fetchBookmarks(libraryItemId: String) =
      cachedBookmarkRepository
        .fetchBookmarks(libraryItemId)

    suspend fun upsertBookmark(bookmark: Bookmark) {
      cachedBookmarkRepository.upsertBookmark(bookmark)
    }

    suspend fun deleteBookmark(
      libraryItemId: String,
      totalPosition: Double,
    ) {
      cachedBookmarkRepository.deleteBookmark(libraryItemId, totalPosition)
    }

    fun finishedFlow(libraryItemId: String) = cachedFinishedMarkRepository.finishedFlow(libraryItemId)

    suspend fun fetchFinishedMark(libraryItemId: String) = cachedFinishedMarkRepository.fetchMark(libraryItemId)

    suspend fun fetchPendingFinishedMarks() = cachedFinishedMarkRepository.fetchPendingIds()

    suspend fun fetchUnsentFinishedIds(): Set<String> = cachedFinishedMarkRepository.fetchUnsentIds()

    suspend fun setFinished(
      detailedItem: DetailedItem,
      finished: Boolean,
      totalPosition: Double,
    ) {
      val mark =
        FinishedMark(
          libraryItemId = detailedItem.id,
          currentTime = totalPosition,
          duration = detailedItem.chapters.sumOf { it.duration },
          markedAt = Instant.now().toEpochMilli(),
          syncState =
            when (finished) {
              true -> FinishedMarkSyncState.PENDING_CREATE
              false -> FinishedMarkSyncState.PENDING_DELETE
            },
        )

      storage.withTransaction {
        cachedFinishedMarkRepository.upsertMark(mark)
        cachedBookRepository.syncProgress(
          playingItem = detailedItem,
          progress = PlaybackProgress(currentTotalTime = totalPosition, currentChapterTime = 0.0),
          markedFinished = finished,
        )

        // the position at the very end would keep the book finished
        if (!finished) cachedBookRepository.clearFinished(detailedItem.id)
      }
    }

    suspend fun updateFinishedMark(
      libraryItemId: String,
      from: FinishedMarkSyncState,
      to: FinishedMarkSyncState,
      markedAt: Long? = null,
    ) = cachedFinishedMarkRepository.updateSyncState(libraryItemId = libraryItemId, from = from, to = to, markedAt = markedAt)

    /** A mark that has left [syncState] meanwhile is a newer decision, and it stays. Returns whether the mark is dropped. */
    suspend fun dropFinishedMark(
      libraryItemId: String,
      syncState: FinishedMarkSyncState,
    ): Boolean =
      storage.withTransaction {
        cachedFinishedMarkRepository
          .deleteMark(libraryItemId, syncState)
          .also { dropped -> if (dropped) cachedBookRepository.clearFinished(libraryItemId) }
      }

    suspend fun isFinishedMarkDropPending(libraryItemId: String): Boolean =
      fetchFinishedMark(libraryItemId)?.syncState == FinishedMarkSyncState.PENDING_DELETE

    suspend fun dropAllFinishedMarks() = cachedFinishedMarkRepository.dropAll()

    /**
     * [progress] is null when the server has none. A mark still to be uploaded was set while the
     * server was answering, so the answer is outdated.
     */
    suspend fun adoptProgress(
      libraryItemId: String,
      progress: MediaProgress?,
    ) = storage.withTransaction {
      val mark = cachedFinishedMarkRepository.fetchMark(libraryItemId)

      when {
        mark != null && mark.syncState != FinishedMarkSyncState.SYNCED -> Unit
        progress == null -> cachedBookRepository.clearFinished(libraryItemId)
        else -> cachedBookRepository.adoptProgress(libraryItemId, progress)
      }
    }
  }
