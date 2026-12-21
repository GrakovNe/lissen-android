package org.grakovne.lissen.channel.audiobookshelf.library

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.common.AudiobookshelfChannel
import org.grakovne.lissen.channel.audiobookshelf.common.api.AudioBookshelfRepository
import org.grakovne.lissen.channel.audiobookshelf.common.api.encodeLibraryFilter
import org.grakovne.lissen.channel.audiobookshelf.common.api.library.AudioBookshelfLibrarySyncService
import org.grakovne.lissen.channel.audiobookshelf.common.converter.BookmarkItemResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.BookmarksResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryAuthorsResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryListResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryNarratorsResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryPageResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryPlaylistsResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LibraryStatsResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LocalSessionSyncResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.OfflineSessionRequestConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.PlaybackSessionResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.RecentListeningResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.library.converter.BookResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.library.converter.LibraryFilteringRequestConverter
import org.grakovne.lissen.channel.audiobookshelf.library.converter.LibraryOrderingRequestConverter
import org.grakovne.lissen.channel.audiobookshelf.library.converter.LibrarySearchItemsConverter
import org.grakovne.lissen.channel.common.LibraryFilters
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.channel.common.OperationResult.Success
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.supportsHideCompleted
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryAudiobookshelfChannel
  @Inject
  constructor(
    hostProvider: AudiobookshelfHostProvider,
    repository: AudioBookshelfRepository,
    recentListeningResponseConverter: RecentListeningResponseConverter,
    preferences: LibraryPreferences,
    syncService: AudioBookshelfLibrarySyncService,
    sessionResponseConverter: PlaybackSessionResponseConverter,
    libraryListResponseConverter: LibraryListResponseConverter,
    libraryResponseConverter: LibraryResponseConverter,
    bookmarksResponseConverter: BookmarksResponseConverter,
    bookmarkItemResponseConverter: BookmarkItemResponseConverter,
    offlineSessionRequestConverter: OfflineSessionRequestConverter,
    localSessionSyncResponseConverter: LocalSessionSyncResponseConverter,
    private val libraryOrderingRequestConverter: LibraryOrderingRequestConverter,
    private val libraryFilteringRequestConverter: LibraryFilteringRequestConverter,
    private val libraryPageResponseConverter: LibraryPageResponseConverter,
    private val libraryAuthorsResponseConverter: LibraryAuthorsResponseConverter,
    private val libraryStatsResponseConverter: LibraryStatsResponseConverter,
    private val libraryNarratorsResponseConverter: LibraryNarratorsResponseConverter,
    private val bookResponseConverter: BookResponseConverter,
    private val librarySearchItemsConverter: LibrarySearchItemsConverter,
    libraryPlaylistsResponseConverter: LibraryPlaylistsResponseConverter,
  ) : AudiobookshelfChannel(
      hostProvider = hostProvider,
      dataRepository = repository,
      recentBookResponseConverter = recentListeningResponseConverter,
      sessionResponseConverter = sessionResponseConverter,
      preferences = preferences,
      syncService = syncService,
      libraryListResponseConverter = libraryListResponseConverter,
      bookmarksResponseConverter = bookmarksResponseConverter,
      bookmarkItemResponseConverter = bookmarkItemResponseConverter,
      offlineSessionRequestConverter = offlineSessionRequestConverter,
      localSessionSyncResponseConverter = localSessionSyncResponseConverter,
      libraryResponseConverter = libraryResponseConverter,
      libraryPlaylistsResponseConverter = libraryPlaylistsResponseConverter,
    ) {
    private val concurrentFetchSemaphore = Semaphore(MAX_CONCURRENT_FETCH)

    override fun getLibraryType() = LibraryType.LIBRARY

    override suspend fun fetchBooks(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      extraFilter: Pair<String, String>?,
      ordering: LibraryOrderingConfiguration?,
    ): OperationResult<PagedItems<Book>> {
      val (option, direction) =
        if (extraFilter?.first == LibraryFilters.SERIES) {
          "sequence" to "0"
        } else {
          libraryOrderingRequestConverter.apply(ordering ?: preferences.getLibraryOrdering())
        }
      val filter =
        if (extraFilter != null) {
          encodeLibraryFilter(extraFilter.first, extraFilter.second)
        } else {
          libraryFilteringRequestConverter.apply(preferences)
        }

      return dataRepository
        .fetchLibraryItems(
          libraryId = libraryId,
          pageSize = pageSize,
          pageNumber = pageNumber,
          sort = option,
          direction = direction,
          filter = filter,
        ).map { libraryPageResponseConverter.apply(it) }
    }

    override suspend fun fetchLibrary(
      libraryId: String,
      pageSize: Int,
      pageNumber: Int,
      libraryGrouping: LibraryGrouping,
    ): OperationResult<PagedItems<LibraryEntry>> =
      when (libraryGrouping) {
        LibraryGrouping.AUTHOR -> {
          dataRepository
            .fetchLibraryAuthors(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
            ).map { libraryAuthorsResponseConverter.apply(it) }
        }

        LibraryGrouping.GENRE -> {
          dataRepository
            .fetchLibraryStats(libraryId)
            .map { libraryStatsResponseConverter.apply(it, pageSize, pageNumber) }
        }

        LibraryGrouping.NARRATOR -> {
          dataRepository
            .fetchLibraryNarrators(libraryId)
            .map { libraryNarratorsResponseConverter.apply(it, pageSize, pageNumber) }
        }

        LibraryGrouping.PLAYLIST -> {
          fetchPlaylists(libraryId = libraryId, pageSize = pageSize, pageNumber = pageNumber)
        }

        else -> {
          val (option, direction) = libraryOrderingRequestConverter.apply(preferences.getLibraryOrdering())
          val filter = libraryFilteringRequestConverter.apply(preferences).takeIf { libraryGrouping.supportsHideCompleted() }

          dataRepository
            .fetchLibraryItems(
              libraryId = libraryId,
              pageSize = pageSize,
              pageNumber = pageNumber,
              sort = option,
              direction = direction,
              filter = filter,
              collapseSeries = libraryGrouping == LibraryGrouping.SERIES,
            ).map { libraryPageResponseConverter.applyEntries(it) }
        }
      }

    override suspend fun fetchSeriesItems(
      libraryId: String,
      seriesId: String,
    ): OperationResult<List<Book>> =
      concurrentFetchSemaphore.withPermit {
        fetchAllSeriesItems(libraryId = libraryId, seriesId = seriesId)
      }

    private suspend fun fetchAllSeriesItems(
      libraryId: String,
      seriesId: String,
      page: Int = 0,
      acc: List<Book> = emptyList(),
    ): OperationResult<List<Book>> =
      dataRepository
        .fetchSeriesItems(
          libraryId = libraryId,
          seriesId = seriesId,
          pageSize = SERIES_PAGE_SIZE,
          pageNumber = page,
        ).flatMap { response ->
          val books = acc + librarySearchItemsConverter.apply(response.results)

          when {
            response.results.isEmpty() || books.size >= response.total -> Success(books)
            else -> fetchAllSeriesItems(libraryId, seriesId, page + 1, books)
          }
        }

    override suspend fun fetchGenreBooks(
      libraryId: String,
      genre: String,
    ): OperationResult<List<Book>> =
      concurrentFetchSemaphore.withPermit {
        fetchAllGroupBooks(libraryId = libraryId, groupFilter = encodeLibraryFilter(LibraryFilters.GENRES, genre))
      }

    override suspend fun fetchNarratorBooks(
      libraryId: String,
      narrator: String,
    ): OperationResult<List<Book>> =
      concurrentFetchSemaphore.withPermit {
        fetchAllGroupBooks(libraryId = libraryId, groupFilter = encodeLibraryFilter(LibraryFilters.NARRATORS, narrator))
      }

    private suspend fun fetchAllGroupBooks(
      libraryId: String,
      groupFilter: String,
      page: Int = 0,
      acc: List<Book> = emptyList(),
    ): OperationResult<List<Book>> {
      val (option, direction) = libraryOrderingRequestConverter.apply(preferences.getLibraryOrdering())

      return dataRepository
        .fetchLibraryItems(
          libraryId = libraryId,
          pageSize = GROUP_BOOKS_PAGE_SIZE,
          pageNumber = page,
          sort = option,
          direction = direction,
          filter = groupFilter,
        ).flatMap { response ->
          val books = acc + libraryPageResponseConverter.apply(response).items

          when {
            response.results.isEmpty() || books.size >= response.total -> Success(books)
            else -> fetchAllGroupBooks(libraryId, groupFilter, page + 1, books)
          }
        }
    }

    override suspend fun fetchAuthorBooks(
      libraryId: String,
      authorId: String,
    ): OperationResult<List<Book>> =
      dataRepository
        .fetchAuthorItems(authorId)
        .map { librarySearchItemsConverter.apply(it.libraryItems) }

    // The author list of the latest search, kept only so the author page of the same search
    // does not download the whole search response again. searchBooks always fetches fresh,
    // so this never serves stale primaries; only the small author id/name list is retained.
    private val searchCacheLock = Any()

    @Volatile
    private var cachedSearchAuthors: CachedSearchAuthors? = null

    private data class CachedSearchAuthors(
      val key: Triple<String, String, Int>,
      val authors: List<org.grakovne.lissen.channel.audiobookshelf.library.model.LibrarySearchAuthorResponse>,
    )

    // Only the book and series sections; author matches are a second, deferred page.
    // Series books in the ABS search response come without author/series metadata, so the ones
    // not already matched by title are refetched in one batch request.
    override suspend fun searchBooks(
      libraryId: String,
      query: String,
      limit: Int,
    ): OperationResult<List<Book>> =
      dataRepository
        .searchBooks(libraryId, query, limit)
        .flatMap { response ->
          synchronized(searchCacheLock) {
            cachedSearchAuthors = CachedSearchAuthors(Triple(libraryId, query, limit), response.authors)
          }

          val titleItems = response.book.map { it.libraryItem }
          val titleIds = titleItems.map { it.id }.toSet()
          val seriesItems =
            response.series
              .flatMap { it.books }
              .distinctBy { it.id }
              .filter { it.id !in titleIds }

          val fullSeriesItems =
            when (seriesItems.isEmpty()) {
              true -> {
                emptyList()
              }

              false -> {
                dataRepository
                  .fetchLibraryItemsBatch(seriesItems.map { it.id })
                  .fold(
                    onSuccess = { it.libraryItems },
                    onFailure = { seriesItems },
                  )
              }
            }

          Success(
            librarySearchItemsConverter
              .apply(titleItems + fullSeriesItems)
              .sortedSearchResults(),
          )
        }

    override suspend fun searchBooksByAuthors(
      libraryId: String,
      query: String,
      limit: Int,
      excludeIds: Set<String>,
    ): OperationResult<List<Book>> {
      val key = Triple(libraryId, query, limit)
      val cachedAuthors =
        synchronized(searchCacheLock) { cachedSearchAuthors?.takeIf { it.key == key }?.authors }

      val authors =
        cachedAuthors
          ?.let { OperationResult.Success(it) }
          ?: dataRepository
            .searchBooks(libraryId, query, limit)
            .map { it.authors }

      return authors.flatMap { authorList ->
        coroutineScope {
          val items =
            authorList
              .map { author ->
                async {
                  concurrentFetchSemaphore.withPermit {
                    dataRepository.fetchAuthorItems(author.id)
                  }
                }
              }.awaitAll()
              .flatMap { authorResponse ->
                authorResponse.fold(
                  onSuccess = { response -> response.libraryItems.filter { it.id !in excludeIds } },
                  onFailure = { emptyList() },
                )
              }

          OperationResult.Success(
            librarySearchItemsConverter
              .apply(items)
              .sortedSearchResults(),
          )
        }
      }
    }

    private fun List<Book>.sortedSearchResults(): List<Book> =
      distinctBy { it.id }
        .sortedWith(
          compareBy(
            { it.series?.substringBefore("#") },
            { it.series?.substringAfterLast("#")?.toIntOrNull() },
            { it.author },
            { it.title },
          ),
        )

    override suspend fun startPlayback(
      bookId: String,
      episodeId: String,
      supportedMimeTypes: List<String>,
      deviceId: String,
    ): OperationResult<PlaybackSession> =
      dataRepository
        .startPlayback(
          itemId = bookId,
          request = buildPlaybackStartRequest(supportedMimeTypes, deviceId),
        ).map { sessionResponseConverter.apply(it) }

    override suspend fun fetchBook(bookId: String): OperationResult<DetailedItem> =
      coroutineScope {
        val book = async { dataRepository.fetchBook(bookId) }
        val bookProgress = async { dataRepository.fetchLibraryItemProgress(bookId) }

        book.await().foldAsync(
          onSuccess = { item ->
            val progress = bookProgress.await().fold(onSuccess = { it }, onFailure = { null })

            Success(bookResponseConverter.apply(item, progress))
          },
          onFailure = { OperationResult.Error(it.code) },
        )
      }

    companion object {
      private const val SERIES_PAGE_SIZE = 20
      private const val GROUP_BOOKS_PAGE_SIZE = 20
      private const val MAX_CONCURRENT_FETCH = 3
    }
  }
