package org.grakovne.lissen.content

import android.net.Uri
import kotlinx.coroutines.CancellationException
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfChannelProvider
import org.grakovne.lissen.channel.audiobookshelf.common.api.ConditionalCache
import org.grakovne.lissen.channel.common.ChannelAuthService
import org.grakovne.lissen.channel.common.MediaChannel
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.content.cache.temporary.CachedBookmarkProvider
import org.grakovne.lissen.content.cache.temporary.CachedCoverProvider
import org.grakovne.lissen.content.ordering.ChapterOrdering
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.Bookmark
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
import org.grakovne.lissen.domain.PlaybackSessionSource
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.playback.service.calculateChapterIndex
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LissenMediaProvider
  @Inject
  constructor(
    private val preferences: LibraryPreferences,
    private val channelProvider: AudiobookshelfChannelProvider,
    private val localCacheRepository: LocalCacheRepository,
    private val cachedCoverProvider: CachedCoverProvider,
    private val cachedBookmarkProvider: CachedBookmarkProvider,
    private val conditionalCache: ConditionalCache,
  ) {
    suspend fun dropBookmark(bookmark: Bookmark) {
      Timber.d("Dropping bookmark for ${bookmark.libraryItemId} at position=${bookmark.totalPosition.toInt()}s")
      cachedBookmarkProvider.dropBookmark(bookmark = bookmark)
    }

    suspend fun createBookmark(
      title: String,
      libraryItemId: String,
      totalPosition: Double,
    ): Bookmark {
      Timber.d("Creating bookmark for $libraryItemId at position=${totalPosition.toInt()}s")
      return cachedBookmarkProvider
        .createBookmark(
          title = title,
          libraryItemId = libraryItemId,
          totalTime = totalPosition,
        )
    }

    suspend fun provideBookmarks(playingItemId: String): List<Bookmark> =
      cachedBookmarkProvider
        .provideBookmarks(playingItemId)
        .sortedDeduplicated()

    suspend fun updateAndProvideBookmarks(playingItemId: String): List<Bookmark> =
      cachedBookmarkProvider
        .fetchBookmarks(playingItemId)
        .sortedDeduplicated()

    private fun List<Bookmark>.sortedDeduplicated(): List<Bookmark> =
      sortedByDescending { it.createdAt }
        .distinctBy { it.libraryItemId to it.totalPosition }

    fun provideFileUri(
      libraryItemId: String,
      chapterId: String,
    ): OperationResult<Uri> {
      Timber.d("Resolving file URI: bookId=$libraryItemId, chapterId=$chapterId")

      val cached =
        localCacheRepository
          .provideFileUri(libraryItemId, chapterId)
          ?.let { OperationResult.Success(it) }

      return cached
        ?: cacheOrChannel(
          local = { OperationResult.Error(OperationError.InternalError) },
          remote = { OperationResult.Success(providePreferredChannel().provideFileUri(libraryItemId, chapterId)) },
        )
    }

    suspend fun syncProgress(
      session: PlaybackSession,
      detailedItem: DetailedItem,
      chapterIndex: Int,
      progress: PlaybackProgress,
      timeListened: Double,
    ): OperationResult<Unit> {
      Timber.d(
        "Syncing progress: bookId=${detailedItem.id}, session=${session.sessionSource}, totalTime=${progress.currentTotalTime.toInt()}s, listened=${timeListened.toInt()}s",
      )

      localCacheRepository.syncProgress(detailedItem, progress)

      return when (session.sessionSource) {
        PlaybackSessionSource.REMOTE -> {
          provideChannelFor(detailedItem.libraryType).syncProgress(session.sessionId, progress, timeListened)
        }

        PlaybackSessionSource.LOCAL -> {
          localCacheRepository.recordOfflineSession(
            sessionId = session.sessionId,
            detailedItem = detailedItem,
            libraryType = channelProvider.resolveLibraryType(detailedItem.libraryType),
            chapterIndex = chapterIndex,
            progress = progress,
            timeListened = timeListened,
          )
          OperationResult.Success(Unit)
        }
      }
    }

    suspend fun setFinished(
      book: DetailedItem,
      finished: Boolean,
      currentTime: Double? = null,
    ): OperationResult<Unit> {
      Timber.d("Setting finished=$finished for ${book.id}")
      localCacheRepository.setFinished(book, finished, currentTime)

      return exportFinished(book, finished).also {
        if (it is OperationResult.Success) localCacheRepository.clearPendingFinished(book.id, finished)
      }
    }

    private suspend fun exportFinished(
      book: DetailedItem,
      finished: Boolean,
    ): OperationResult<Unit> {
      val channel = provideChannelFor(book.libraryType)
      val first = channel.setFinished(book.id, finished)
      if (first is OperationResult.Error) return first
      if (finished) return first

      val position = localCacheRepository.fetchPlayingItemProgress(book.id)?.currentTime ?: return first
      val totalDuration = book.chapters.sumOf { it.duration }
      if (position == 0.0 || totalDuration - position < FINISHED_THRESHOLD_S) return first

      return channel.setCurrentTime(book.id, position)
    }

    suspend fun syncOfflineSessions(
      sessions: List<OfflineSession>,
      deviceId: String,
    ): OperationResult<List<OfflineSessionSyncResult>> {
      Timber.d("Uploading ${sessions.size} offline session(s)")

      return providePreferredChannel().syncOfflineSessions(sessions, deviceId)
    }

    suspend fun fetchBookCover(bookId: String): OperationResult<File> {
      Timber.d("Fetching book cover: bookId=$bookId")
      return cacheOrChannel(
        local = { localCacheRepository.fetchBookCover(bookId) },
        remote = { cachedCoverProvider.provideCover(channel = providePreferredChannel(), itemId = bookId) },
      )
    }

    suspend fun fetchAuthorCover(authorId: String): OperationResult<File> {
      Timber.d("Fetching author cover: authorId=$authorId")
      return cacheOrChannel(
        local = { localCacheRepository.fetchAuthorCover(authorId) },
        remote = { cachedCoverProvider.provideAuthorCover(channel = providePreferredChannel(), authorId = authorId) },
      )
    }

    suspend fun searchBooks(
      libraryId: String,
      query: String,
      limit: Int,
    ): OperationResult<List<Book>> {
      Timber.d("Searching books: libraryId=$libraryId, query='$query'")

      return cacheOrChannel(
        local = { localCacheRepository.searchBooks(libraryId = libraryId, query = query, limit = limit) },
        remote = { providePreferredChannel().searchBooks(libraryId = libraryId, query = query, limit = limit) },
      )
    }

    suspend fun searchBooksByAuthors(
      libraryId: String,
      query: String,
      limit: Int,
      excludeIds: Set<String> = emptySet(),
    ): OperationResult<List<Book>> =
      when (preferences.isForceCache()) {
        // The local search already covers authors; there is no second page to fetch.
        true -> {
          OperationResult.Success(emptyList())
        }

        false -> {
          providePreferredChannel()
            .searchBooksByAuthors(libraryId = libraryId, query = query, limit = limit, excludeIds = excludeIds)
        }
      }

    suspend fun fetchBooks(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      extraFilter: Pair<String, String>? = null,
      libraryType: LibraryType? = null,
      ordering: LibraryOrderingConfiguration? = null,
    ): OperationResult<PagedItems<Book>> {
      Timber.d("Fetching books: libraryId=$libraryId, libraryType=$libraryType, page=$pageNumber, pageSize=$pageSize")

      return cacheOrChannel(
        local = {
          localCacheRepository.fetchBooks(
            libraryId = libraryId,
            pageSize = pageSize,
            pageNumber = pageNumber,
            extraFilter = extraFilter,
          )
        },
        remote = {
          val channel = provideChannelFor(libraryType)
          channel.fetchBooks(
            libraryId = libraryId,
            pageSize = pageSize,
            pageNumber = pageNumber,
            extraFilter = extraFilter,
            ordering = ordering,
          )
        },
      )
    }

    suspend fun fetchLibrary(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
    ): OperationResult<PagedItems<LibraryEntry>> = fetchLibrary(libraryId, pageSize, pageNumber, preferences.getLibraryGrouping(libraryId))

    suspend fun fetchLibrary(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      grouping: LibraryGrouping,
      libraryType: LibraryType? = null,
    ): OperationResult<PagedItems<LibraryEntry>> {
      Timber.d("Fetching library: libraryId=$libraryId, page=$pageNumber, pageSize=$pageSize, grouping=$grouping")

      return cacheOrChannel(
        local = {
          localCacheRepository.fetchLibrary(
            libraryId = libraryId,
            pageSize = pageSize,
            pageNumber = pageNumber,
            libraryGrouping = grouping,
          )
        },
        remote = {
          provideChannelFor(libraryType).fetchLibrary(
            libraryId = libraryId,
            pageSize = pageSize,
            pageNumber = pageNumber,
            libraryGrouping = grouping,
          )
        },
      )
    }

    suspend fun fetchSeriesItems(
      libraryId: String,
      seriesId: String,
      libraryType: LibraryType? = null,
      includeFinished: Boolean = false,
    ): OperationResult<List<Book>> {
      Timber.d("Fetching series items: libraryId=$libraryId, seriesId=$seriesId, includeFinished=$includeFinished")

      return cacheOrChannel(
        local = {
          localCacheRepository.fetchSeriesItems(libraryId = libraryId, seriesId = seriesId, includeFinished = includeFinished)
        },
        remote = { provideChannelFor(libraryType).fetchSeriesItems(libraryId = libraryId, seriesId = seriesId) },
      )
    }

    suspend fun fetchAuthorBooks(
      libraryId: String,
      authorId: String,
    ): OperationResult<List<Book>> {
      Timber.d("Fetching author books: libraryId=$libraryId, authorId=$authorId")

      return cacheOrChannel(
        local = { localCacheRepository.fetchAuthorItems(libraryId = libraryId, authorId = authorId) },
        remote = { providePreferredChannel().fetchAuthorBooks(libraryId = libraryId, authorId = authorId) },
      )
    }

    suspend fun fetchGenreBooks(
      libraryId: String,
      genre: String,
    ): OperationResult<List<Book>> {
      Timber.d("Fetching genre books: libraryId=$libraryId, genre=$genre")

      return cacheOrChannel(
        local = { localCacheRepository.fetchGenreItems(libraryId = libraryId, genre = genre) },
        remote = { providePreferredChannel().fetchGenreBooks(libraryId = libraryId, genre = genre) },
      )
    }

    suspend fun fetchNarratorBooks(
      libraryId: String,
      narrator: String,
    ): OperationResult<List<Book>> {
      Timber.d("Fetching narrator books: libraryId=$libraryId, narrator=$narrator")

      return cacheOrChannel(
        local = { localCacheRepository.fetchNarratorItems(libraryId = libraryId, narrator = narrator) },
        remote = { providePreferredChannel().fetchNarratorBooks(libraryId = libraryId, narrator = narrator) },
      )
    }

    suspend fun fetchLibraries(): OperationResult<List<Library>> {
      Timber.d("Fetching libraries: source=${if (preferences.isForceCache()) "cache" else "network"}")

      return cacheOrChannel(
        local = { localCacheRepository.fetchLibraries() },
        remote = {
          providePreferredChannel()
            .fetchLibraries()
            .also {
              it.foldAsync(
                onSuccess = { libraries -> localCacheRepository.updateLibraries(libraries) },
                onFailure = {},
              )
            }
        },
      )
    }

    suspend fun fetchLibrary(libraryId: String): OperationResult<Library> =
      cacheOrChannel(
        local = { OperationResult.Error(OperationError.UnsupportedError) },
        remote = { providePreferredChannel().fetchLibrary(libraryId) },
      )

    suspend fun startPlayback(
      itemId: String,
      chapterId: String,
      supportedMimeTypes: List<String>,
      deviceId: String,
      libraryType: LibraryType? = null,
    ): OperationResult<PlaybackSession> {
      Timber.d("Starting playback: itemId=$itemId, chapterId=$chapterId, mimeTypes=$supportedMimeTypes, libraryType=$libraryType")

      return provideChannelFor(libraryType)
        .startPlayback(
          bookId = itemId,
          episodeId = chapterId,
          supportedMimeTypes = supportedMimeTypes,
          deviceId = deviceId,
        ).foldAsync(
          onSuccess = {
            OperationResult.Success(it)
          },
          onFailure = {
            OperationResult.Success(PlaybackSession.local(itemId))
          },
        )
    }

    suspend fun fetchRecentListenedBooks(libraryId: String): OperationResult<List<RecentBook>> {
      Timber.d("Fetching recent books: libraryId=$libraryId")

      return cacheOrChannel(
        local = { localCacheRepository.fetchRecentListenedBooks(libraryId) },
        remote = {
          providePreferredChannel()
            .fetchRecentListenedBooks(libraryId)
            .map { items -> mergeLocalRecentProgress(libraryId = libraryId, recentBooks = items) }
        },
      )
    }

    suspend fun fetchBook(
      bookId: String,
      libraryType: LibraryType? = null,
    ): OperationResult<DetailedItem> {
      Timber.d("Fetching book: bookId=$bookId, libraryType=$libraryType")

      val fetched: OperationResult<DetailedItem> =
        cacheOrChannel(
          local = { fetchCachedBook(bookId) ?: OperationResult.Error(OperationError.InternalError) },
          remote = {
            provideChannelFor(libraryType)
              .fetchBook(bookId)
              .map { ChapterOrdering.canonical(it) }
              .foldAsync(
                onSuccess = { serverItem ->
                  val merged = mergeLocalItemProgress(serverItem)
                  if (serverItem.libraryType == LibraryType.LIBRARY) retryPendingFinished(serverItem, merged)
                  OperationResult.Success(merged)
                },
                onFailure = { error -> fetchCachedBook(bookId) ?: OperationResult.Error(error.code, error.message) },
              )
          },
        )

      return fetched.flatMap { prepareForPlayback(it) }
    }

    /** Server-only fetch for the foreground refresh: no force-cache short-circuit, no cached fallback. */
    suspend fun fetchBookFromServer(
      bookId: String,
      libraryType: LibraryType? = null,
    ): OperationResult<DetailedItem> =
      provideChannelFor(libraryType)
        .fetchBook(bookId)
        .map { ChapterOrdering.canonical(it) }
        .map { mergeLocalItemProgress(it) }
        .flatMap { prepareForPlayback(it) }

    private suspend fun fetchCachedBook(bookId: String): OperationResult<DetailedItem>? =
      localCacheRepository.fetchBook(bookId)?.let { OperationResult.Success(it) }

    suspend fun withLatestProgress(item: DetailedItem): DetailedItem =
      ChapterOrdering
        .canonical(item)
        .let { mergeLocalItemProgress(it) }
        .let { prepareForPlayback(it) }
        .fold(onSuccess = { it }, onFailure = { item })

    private suspend fun prepareForPlayback(canonical: DetailedItem): OperationResult<DetailedItem> =
      moveToAvailableChapter(applyOrdering(canonical)).map { trimProgress(it) }

    private fun applyOrdering(detailedItem: DetailedItem): DetailedItem {
      val canonical = ChapterOrdering.canonical(detailedItem)
      if (detailedItem.libraryType == LibraryType.LIBRARY) return canonical

      val configuration = preferences.getEpisodeOrdering(detailedItem.id) ?: return canonical

      return ChapterOrdering.apply(canonical, configuration)
    }

    private fun moveToAvailableChapter(detailedItem: DetailedItem): OperationResult<DetailedItem> {
      if (detailedItem.chapters.isEmpty()) return OperationResult.Success(detailedItem)

      val position = detailedItem.progress?.currentTime ?: 0.0
      val currentChapter = calculateChapterIndex(detailedItem, position)

      if (detailedItem.chapters.getOrNull(currentChapter)?.available == true) {
        return OperationResult.Success(detailedItem)
      }

      val fallback =
        detailedItem.chapters.firstOrNull { it.available }
          ?: return OperationResult.Error(OperationError.InternalError)

      return OperationResult.Success(
        detailedItem.copy(
          progress =
            MediaProgress(
              currentTime = fallback.start,
              isFinished = false,
              lastUpdate = FALLBACK_PROGRESS_TIMESTAMP,
            ),
        ),
      )
    }

    suspend fun authorize(
      host: String,
      username: String,
      password: String,
    ): OperationResult<UserAccount> {
      Timber.d("Authorizing for $host")
      return provideAuthService().authorize(host, username, password) { onPostLogin(host, it) }
    }

    suspend fun startOAuth(
      host: String,
      onSuccess: () -> Unit,
      onFailure: (OperationError) -> Unit,
    ) {
      Timber.d("Starting OAuth for $host")

      return provideAuthService()
        .startOAuth(
          host = host,
          onSuccess = onSuccess,
          onFailure = { onFailure(it) },
        )
    }

    suspend fun onPostLogin(
      host: String,
      account: UserAccount,
    ) {
      Timber.d("Post-login setup for $host")

      localCacheRepository.dropAllOfflineSessions()

      provideAuthService()
        .persistCredentials(
          host = host,
          username = account.username,
          token = account.token,
          accessToken = account.accessToken,
          refreshToken = account.refreshToken,
        )

      conditionalCache.invalidateAll()

      fetchLibraries()
        .fold(
          onSuccess = {
            val preferredLibrary =
              it
                .find { item -> item.id == account.preferredLibraryId }
                ?: it.firstOrNull()

            preferredLibrary
              ?.let { library ->
                preferences.savePreferredLibrary(
                  Library(
                    id = library.id,
                    title = library.title,
                    type = library.type,
                  ),
                )
              }
          },
          onFailure = {
            account
              .preferredLibraryId
              ?.let { library ->
                Library(
                  id = library,
                  title = "Default Library",
                  type = LibraryType.LIBRARY,
                )
              }?.let { preferences.savePreferredLibrary(it) }
          },
        )
    }

    private suspend fun mergeLocalRecentProgress(
      libraryId: String,
      recentBooks: List<RecentBook>,
    ): List<RecentBook> {
      val localRecentBooks =
        localCacheRepository
          .fetchRecentListenedBooks(libraryId)
          .fold(
            onSuccess = { it },
            onFailure = { return@fold recentBooks },
          )

      val syncedRecentBooks =
        recentBooks
          .mapNotNull { item -> localRecentBooks.find { it.id == item.id }?.let { item to it } }
          .map { (remote, local) ->
            val localTimestamp = local.listenedLastUpdate ?: return@map remote
            val remoteTimestamp = remote.listenedLastUpdate ?: return@map remote

            when (remoteTimestamp > localTimestamp) {
              true -> remote
              false -> local
            }
          }

      return recentBooks
        .map { item ->
          syncedRecentBooks
            .find { item.id == it.id }
            ?.let { local -> item.copy(listenedPercentage = local.listenedPercentage) }
            ?: item
        }
    }

    private fun trimProgress(detailedItem: DetailedItem): DetailedItem {
      val totalDuration = detailedItem.chapters.sumOf { it.duration }
      val progress = detailedItem.progress ?: return detailedItem

      return when {
        progress.currentTime <= 0 -> {
          if (progress.isFinished) detailedItem else detailedItem.copy(progress = null)
        }

        progress.currentTime >= totalDuration -> {
          if (progress.isFinished) {
            detailedItem.copy(progress = progress.copy(currentTime = 0.0))
          } else {
            detailedItem.copy(progress = null)
          }
        }

        else -> {
          detailedItem
        }
      }
    }

    private suspend fun mergeLocalItemProgress(detailedItem: DetailedItem): DetailedItem {
      val cachedProgress = localCacheRepository.fetchPlayingItemProgress(detailedItem.id)
      val channelProgress = detailedItem.progress

      val updatedProgress =
        listOfNotNull(cachedProgress, channelProgress)
          .maxByOrNull { it.lastUpdate }
          ?: return detailedItem

      Timber.d(
        """
        Merging local playback progress into channel-fetched:
            Channel Progress: $channelProgress
            Cached Progress: $cachedProgress
            Final Progress: $updatedProgress
        """.trimIndent(),
      )

      return detailedItem.copy(progress = updatedProgress)
    }

    private suspend fun retryPendingFinished(
      serverItem: DetailedItem,
      merged: DetailedItem,
    ) {
      try {
        val pending = localCacheRepository.fetchPendingFinished(serverItem.id) ?: return
        val local = localCacheRepository.fetchPlayingItemProgress(serverItem.id)
        val serverProgress = serverItem.progress

        if (serverProgress != null && local != null && serverProgress.lastUpdate > local.lastUpdate) {
          localCacheRepository.clearPendingFinished(serverItem.id, pending)
          return
        }

        if (exportFinished(merged, pending) is OperationResult.Success) {
          localCacheRepository.clearPendingFinished(serverItem.id, pending)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Timber.e(e, "Failed to retry a pending finished mark for ${serverItem.id}")
      }
    }

    private inline fun <T> cacheOrChannel(
      local: () -> T,
      remote: () -> T,
    ): T =
      when (preferences.isForceCache()) {
        true -> local()
        false -> remote()
      }

    fun fetchConnectionHost() = providePreferredChannel().fetchConnectionHost()

    suspend fun fetchServerVersion() = providePreferredChannel().fetchServerVersion()

    fun provideAuthService(): ChannelAuthService = channelProvider.provideChannelAuth()

    fun providePreferredChannel(): MediaChannel = channelProvider.provideMediaChannel()

    fun provideChannelFor(libraryType: LibraryType?): MediaChannel = channelProvider.provideMediaChannel(libraryType)

    private companion object {
      private const val FALLBACK_PROGRESS_TIMESTAMP = 946728000000L
      private const val FINISHED_THRESHOLD_S = 10.0
    }
  }
