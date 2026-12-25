package org.grakovne.lissen.channel.common

import android.net.Uri
import okhttp3.OkHttpClient
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.BookPlaylist
import org.grakovne.lissen.domain.Bookmark
import org.grakovne.lissen.domain.CreateBookmarkRequest
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.OfflineSession
import org.grakovne.lissen.domain.OfflineSessionSyncResult
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.domain.asLibraryEntries
import java.io.File

interface MediaChannel {
  fun getLibraryType(): LibraryType

  fun provideFileUri(
    libraryItemId: String,
    fileId: String,
  ): Uri

  suspend fun provideDownloadClient(): OkHttpClient?

  suspend fun syncProgress(
    sessionId: String,
    progress: PlaybackProgress,
    timeListened: Double,
  ): OperationResult<Unit>

  suspend fun syncOfflineSessions(
    sessions: List<OfflineSession>,
    deviceId: String,
  ): OperationResult<List<OfflineSessionSyncResult>>

  suspend fun fetchBookCover(
    bookId: String,
    width: Int? = null,
  ): OperationResult<File>

  suspend fun fetchAuthorCover(
    authorId: String,
    width: Int? = null,
  ): OperationResult<File> = OperationResult.Error(OperationError.InternalError)

  suspend fun fetchBooks(
    libraryId: String,
    pageSize: Int,
    pageNumber: Int,
    extraFilter: Pair<String, String>? = null,
    ordering: LibraryOrderingConfiguration? = null,
  ): OperationResult<PagedItems<Book>>

  suspend fun fetchLibrary(
    libraryId: String,
    pageSize: Int,
    pageNumber: Int,
    libraryGrouping: LibraryGrouping,
  ): OperationResult<PagedItems<LibraryEntry>> =
    fetchBooks(libraryId, pageSize, pageNumber)
      .map { paged ->
        PagedItems(
          items = paged.items.map { LibraryEntry.BookEntry(it) },
          currentPage = paged.currentPage,
          totalItems = paged.totalItems,
        )
      }

  suspend fun fetchSeriesItems(
    libraryId: String,
    seriesId: String,
  ): OperationResult<List<Book>> = OperationResult.Success(emptyList())

  suspend fun fetchAuthorBooks(
    libraryId: String,
    authorId: String,
  ): OperationResult<List<Book>> = OperationResult.Success(emptyList())

  suspend fun fetchGenreBooks(
    libraryId: String,
    genre: String,
  ): OperationResult<List<Book>> = OperationResult.Success(emptyList())

  suspend fun fetchNarratorBooks(
    libraryId: String,
    narrator: String,
  ): OperationResult<List<Book>> = OperationResult.Success(emptyList())

  suspend fun searchBooks(
    libraryId: String,
    query: String,
    limit: Int,
  ): OperationResult<List<Book>>

  /** Books matched through authors, minus [excludeIds] already returned by [searchBooks]. */
  suspend fun searchBooksByAuthors(
    libraryId: String,
    query: String,
    limit: Int,
    excludeIds: Set<String> = emptySet(),
  ): OperationResult<List<Book>> = OperationResult.Success(emptyList())

  suspend fun fetchLibraries(): OperationResult<List<Library>>

  suspend fun fetchLibrary(libraryId: String): OperationResult<Library>

  suspend fun startPlayback(
    bookId: String,
    episodeId: String,
    supportedMimeTypes: List<String>,
    deviceId: String,
  ): OperationResult<PlaybackSession>

  fun fetchConnectionHost(): OperationResult<Host>

  suspend fun fetchServerVersion(): OperationResult<String?>

  suspend fun fetchRecentListenedBooks(libraryId: String): OperationResult<List<RecentBook>>

  suspend fun fetchBook(bookId: String): OperationResult<DetailedItem>

  suspend fun fetchItemPlaylists(
    libraryId: String,
    itemId: String,
  ): List<BookPlaylist>? = null

  suspend fun fetchBookmarks(libraryItemId: String): OperationResult<List<Bookmark>>

  suspend fun dropBookmark(bookmark: Bookmark): OperationResult<Unit>

  suspend fun createBookmark(request: CreateBookmarkRequest): OperationResult<Bookmark>

  /** Null when the server has no progress for the item. */
  suspend fun fetchProgress(libraryItemId: String): OperationResult<MediaProgress?>

  /** [markedAt] becomes the finish date, in epoch milliseconds. */
  suspend fun createFinishedMark(
    libraryItemId: String,
    markedAt: Long,
  ): OperationResult<Unit>

  /** [currentTime] is the position the item keeps without the mark. */
  suspend fun dropFinishedMark(
    libraryItemId: String,
    currentTime: Double,
    duration: Double,
  ): OperationResult<Unit>
}
