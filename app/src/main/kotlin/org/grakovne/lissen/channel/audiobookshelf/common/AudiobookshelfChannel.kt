package org.grakovne.lissen.channel.audiobookshelf.common

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import org.grakovne.lissen.BuildConfig
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.channel.audiobookshelf.common.api.AudioBookshelfRepository
import org.grakovne.lissen.channel.audiobookshelf.common.api.AudioBookshelfSyncService
import org.grakovne.lissen.channel.audiobookshelf.common.converter.BookmarkItemResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.BookmarksResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryListResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryPlaylistsResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LocalSessionSyncResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.OfflineSessionRequestConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.PlaybackSessionResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.RecentListeningResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.model.MediaProgressUpdateRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.DeviceInfo
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.LocalSessionSyncRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.playback.PlaybackStartRequest
import org.grakovne.lissen.channel.common.MediaChannel
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.domain.BookPlaylist
import org.grakovne.lissen.domain.Bookmark
import org.grakovne.lissen.domain.BookmarkSyncState
import org.grakovne.lissen.domain.CreateBookmarkRequest
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.OfflineSession
import org.grakovne.lissen.domain.OfflineSessionSyncResult
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import java.io.File

abstract class AudiobookshelfChannel(
  protected val dataRepository: AudioBookshelfRepository,
  protected val sessionResponseConverter: PlaybackSessionResponseConverter,
  protected val preferences: LibraryPreferences,
  private val hostProvider: AudiobookshelfHostProvider,
  private val syncService: AudioBookshelfSyncService,
  private val libraryListResponseConverter: LibraryListResponseConverter,
  private val libraryResponseConverter: LibraryResponseConverter,
  private val recentBookResponseConverter: RecentListeningResponseConverter,
  private val bookmarksResponseConverter: BookmarksResponseConverter,
  private val bookmarkItemResponseConverter: BookmarkItemResponseConverter,
  private val offlineSessionRequestConverter: OfflineSessionRequestConverter,
  private val localSessionSyncResponseConverter: LocalSessionSyncResponseConverter,
  private val libraryPlaylistsResponseConverter: LibraryPlaylistsResponseConverter,
) : MediaChannel {
  override suspend fun provideDownloadClient(): OkHttpClient? = dataRepository.provideHttpClient()

  override fun provideFileUri(
    libraryItemId: String,
    fileId: String,
  ): Uri {
    val host = hostProvider.provideHost() ?: error("Host is null")

    return host
      .url
      .toUri()
      .buildUpon()
      .appendPath("api")
      .appendPath("items")
      .appendPath(libraryItemId)
      .appendPath("file")
      .appendPath(fileId)
      .build()
  }

  override suspend fun syncProgress(
    sessionId: String,
    progress: PlaybackProgress,
    timeListened: Double,
  ): OperationResult<Unit> = syncService.syncProgress(sessionId, progress, timeListened)

  override suspend fun syncOfflineSessions(
    sessions: List<OfflineSession>,
    deviceId: String,
  ): OperationResult<List<OfflineSessionSyncResult>> {
    val deviceInfo = buildDeviceInfo(deviceId)

    return dataRepository
      .syncLocalSessions(
        LocalSessionSyncRequest(
          deviceInfo = deviceInfo,
          sessions = sessions.map { offlineSessionRequestConverter.apply(it, deviceInfo, getClientName()) },
        ),
      ).map { localSessionSyncResponseConverter.apply(it) }
  }

  override suspend fun fetchBookCover(
    bookId: String,
    width: Int?,
  ): OperationResult<File> = dataRepository.fetchBookCover(bookId, width)

  override suspend fun fetchAuthorCover(
    authorId: String,
    width: Int?,
  ): OperationResult<File> = dataRepository.fetchAuthorImage(authorId, width)

  override suspend fun fetchLibraries(): OperationResult<List<Library>> =
    dataRepository
      .fetchLibraries()
      .map { it.libraries.sortedBy { library -> library.displayOrder } }
      .map { libraryListResponseConverter.apply(it) }

  override suspend fun fetchLibrary(libraryId: String): OperationResult<Library> =
    dataRepository
      .fetchLibrary(libraryId)
      .map { libraryResponseConverter.apply(it) }

  protected suspend fun fetchPlaylists(
    libraryId: String,
    pageSize: Int,
    pageNumber: Int,
  ): OperationResult<PagedItems<LibraryEntry>> =
    dataRepository
      .fetchLibraryPlaylists(libraryId)
      .map { libraryPlaylistsResponseConverter.apply(it, pageSize, pageNumber) }

  override suspend fun fetchItemPlaylists(
    libraryId: String,
    itemId: String,
  ): List<BookPlaylist>? =
    dataRepository
      .fetchLibraryPlaylists(libraryId)
      .fold(
        onSuccess = { libraryPlaylistsResponseConverter.playlistsOf(it, itemId) },
        onFailure = { null },
      )

  override fun fetchConnectionHost(): OperationResult<Host> =
    hostProvider
      .provideHost()
      ?.let { OperationResult.Success(it) }
      ?: OperationResult.Error(OperationError.InternalError)

  override suspend fun fetchRecentListenedBooks(libraryId: String): OperationResult<List<RecentBook>> =
    coroutineScope {
      val progress =
        async {
          dataRepository
            .fetchUserInfoResponse()
            .fold(
              onSuccess = {
                it
                  .mediaProgress
                  ?.groupBy { item -> item.libraryItemId }
                  ?.map { (item, value) -> item to value.maxBy { progress -> progress.lastUpdate } }
                  ?.associate { (item, progress) -> item to (progress.lastUpdate to progress.progress) }
                  ?: emptyMap()
              },
              onFailure = { emptyMap<String, Pair<Long, Double>>() },
            )
        }

      dataRepository
        .fetchPersonalizedFeed(libraryId)
        .map { recentBookResponseConverter.apply(it, progress.await()) }
    }

  override suspend fun fetchBookmarks(libraryItemId: String): OperationResult<List<Bookmark>> =
    dataRepository
      .fetchBookmarks(libraryItemId)
      .map { bookmarksResponseConverter.apply(response = it, syncState = BookmarkSyncState.SYNCED) }

  override suspend fun dropBookmark(bookmark: Bookmark): OperationResult<Unit> = dataRepository.dropBookmark(bookmark)

  override suspend fun createBookmark(request: CreateBookmarkRequest): OperationResult<Bookmark> =
    dataRepository
      .createBookmarks(request = request)
      .map { bookmarkItemResponseConverter.apply(item = it, syncState = BookmarkSyncState.SYNCED) }

  override suspend fun fetchProgress(libraryItemId: String): OperationResult<MediaProgress?> =
    dataRepository
      .fetchLibraryItemProgress(libraryItemId)
      .fold(
        onSuccess = {
          OperationResult.Success(
            MediaProgress(currentTime = it.currentTime, isFinished = it.isFinished, lastUpdate = it.lastUpdate),
          )
        },
        onFailure = {
          // the server answers 404 for a book without progress
          when (it.code) {
            OperationError.NotFoundError -> OperationResult.Success(null)
            else -> OperationResult.Error(it.code, it.message)
          }
        },
      )

  override suspend fun createFinishedMark(
    libraryItemId: String,
    markedAt: Long,
  ): OperationResult<Unit> =
    dataRepository.updateLibraryItemProgress(libraryItemId, MediaProgressUpdateRequest(isFinished = true, finishedAt = markedAt))

  /**
   * The server resets the position together with the mark and ignores a position sent in the same
   * request. A position restored near the end would finish the book again.
   */
  override suspend fun dropFinishedMark(
    libraryItemId: String,
    currentTime: Double,
    duration: Double,
  ): OperationResult<Unit> {
    val dropped = dataRepository.updateLibraryItemProgress(libraryItemId, MediaProgressUpdateRequest(isFinished = false))
    if (currentTime <= 0 || duration - currentTime < FINISHED_TIME_REMAINING_SECONDS) return dropped

    return dropped.flatMap {
      dataRepository.updateLibraryItemProgress(
        itemId = libraryItemId,
        request = MediaProgressUpdateRequest(currentTime = currentTime, progress = currentTime / duration),
      )
    }
  }

  override suspend fun fetchServerVersion(): OperationResult<String?> =
    dataRepository
      .fetchServerStatus()
      .map { it.serverVersion }

  protected fun getClientName() = "Lissen App ${BuildConfig.VERSION_NAME}"

  protected fun buildPlaybackStartRequest(
    supportedMimeTypes: List<String>,
    deviceId: String,
  ): PlaybackStartRequest =
    PlaybackStartRequest(
      supportedMimeTypes = supportedMimeTypes,
      deviceInfo = buildDeviceInfo(deviceId),
      forceTranscode = false,
      forceDirectPlay = false,
      mediaPlayer = getClientName(),
    )

  private fun buildDeviceInfo(deviceId: String): DeviceInfo =
    DeviceInfo(
      clientName = getClientName(),
      deviceId = deviceId,
      deviceName = getClientName(),
    )

  private companion object {
    private const val FINISHED_TIME_REMAINING_SECONDS = 10.0
  }
}
