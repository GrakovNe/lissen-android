package org.grakovne.lissen.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.grakovne.lissen.R
import org.grakovne.lissen.channel.common.LibraryFilters
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.LibraryOrderingDirection
import org.grakovne.lissen.common.LibraryOrderingOption
import org.grakovne.lissen.content.ExternalCoverProvider
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.persistence.preferences.PlaybackPreferences
import org.grakovne.lissen.util.listenableFuture
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

@DslMarker
annotation class MediaTreeDsl

class MediaTreeNode(
  val item: MediaItem,
  private val staticChildren: List<MediaTreeNode>,
  private val dynamicResolver: (suspend (String) -> MediaTreeNode?)?,
  private val childrenProvider: (suspend (Int, Int, MediaLibrarySession) -> List<MediaItem>)?,
) {
  suspend fun child(segment: String): MediaTreeNode? =
    staticChildren.find { it.item.mediaId.substringAfterLast('/') == segment }
      ?: dynamicResolver?.invoke(segment)

  suspend fun listChildren(
    page: Int,
    pageSize: Int,
    session: MediaLibrarySession,
  ): List<MediaItem> =
    childrenProvider?.invoke(page, pageSize, session)
      ?: staticChildren.map { it.item }
}

@MediaTreeDsl
class MediaTreeBuilder {
  private val children = mutableListOf<MediaTreeNode>()
  private var resolveChild: (suspend (String) -> MediaTreeNode?)? = null
  private var pagedChildren: (suspend (Int, Int, MediaLibrarySession) -> List<MediaItem>)? = null

  operator fun MediaTreeNode?.unaryPlus() {
    if (this != null) children += this
  }

  fun resolveChild(resolver: suspend (String) -> MediaTreeNode?) {
    resolveChild = resolver
  }

  fun pagedChildren(provider: suspend (Int, Int, MediaLibrarySession) -> List<MediaItem>) {
    pagedChildren = provider
  }

  fun build(item: MediaItem): MediaTreeNode = MediaTreeNode(item, children.toList(), resolveChild, pagedChildren)
}

fun mediaTreeNode(
  item: MediaItem,
  block: MediaTreeBuilder.() -> Unit = {},
): MediaTreeNode = MediaTreeBuilder().apply(block).build(item)

@Singleton
class MediaLibraryTree
  @Inject
  @OptIn(UnstableApi::class)
  constructor(
    @param:ApplicationContext private val context: Context,
    private val playbackPreferences: PlaybackPreferences,
    private val libraryPreferences: LibraryPreferences,
    private val localCacheRepository: LocalCacheRepository,
    private val lissenMediaProvider: LissenMediaProvider,
  ) {
    companion object {
      const val ROOT = "root"
      const val BOOK = "book"

      private const val RECENT = "recent"
      private const val NEW = "new"
      private const val LIBRARY = "library"
      private const val DOWNLOADS = "downloads"
      private const val SERIES_COLLAPSED = "series_collapsed"

      private val SERIES_SUFFIX = Regex("""\s*#\s*\d+(\.\d+)?\s*$""")

      fun bookPath(
        bookId: String,
        libraryType: LibraryType? = null,
      ) = libraryType?.let { "$BOOK/${it.name}/$bookId" } ?: "$BOOK/$bookId"

      fun parseBookPath(mediaId: String): Pair<String, LibraryType?> {
        val rest = mediaId.removePrefix("$BOOK/")
        val type = LibraryType.entries.firstOrNull { rest.startsWith("${it.name}/") } ?: return rest to null

        return rest.removePrefix("${type.name}/") to type
      }

      fun isBookPath(mediaId: String) = mediaId.startsWith("$BOOK/")

      private fun seriesNodePath(
        libraryId: String,
        seriesId: String,
      ) = "$ROOT/$LIBRARY/$libraryId/$SERIES_COLLAPSED/$seriesId"
    }

    private val recentItemsCache = AtomicReference<List<MediaItem>>(emptyList())
    private val recentCacheKey = AtomicReference<String?>(null)
    private val recentFetchInFlight = AtomicBoolean(false)

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private suspend fun libraries(): List<Library> =
      lissenMediaProvider
        .fetchLibraries()
        .fold(
          onSuccess = { it },
          onFailure = { emptyList() },
        )

    private val onlineRoot: MediaTreeNode by lazy { buildTree() }
    private val offlineRoot: MediaTreeNode by lazy { buildOfflineTree() }

    private fun buildOfflineTree(): MediaTreeNode =
      mediaTreeNode(folderItem(ROOT, context.getString(R.string.tree_node_root))) {
        +mediaTreeNode(
          folderItem(
            "$ROOT/$DOWNLOADS",
            context.getString(R.string.tree_node_downloads_offline),
            MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS,
          ),
        ) {
          pagedChildren { page, pageSize, _ -> downloadedBooksItems(page, pageSize) }
        }
      }

    private fun <T> libraryFilterNode(
      libraryId: String,
      libraryType: LibraryType,
      filterKey: String,
      label: String,
      items: List<T>?,
      toIdAndName: (T) -> Pair<String, String>,
    ): MediaTreeNode? =
      items?.let {
        mediaTreeNode(folderItem("$ROOT/$LIBRARY/$libraryId/$filterKey", label)) {
          for (item in items) {
            val (id, name) = toIdAndName(item)
            +mediaTreeNode(folderItem("$ROOT/$LIBRARY/$libraryId/$filterKey/${Uri.encode(id)}", name)) {
              pagedChildren { page, pageSize, _ ->
                booksFromLibrary(
                  libraryId = libraryId,
                  libraryType = libraryType,
                  page = page,
                  pageSize = pageSize,
                  extraFilter = filterKey to id,
                )
              }
            }
          }
        }
      }

    @OptIn(UnstableApi::class)
    private fun buildTree(): MediaTreeNode =
      mediaTreeNode(folderItem(ROOT, context.getString(R.string.tree_node_root))) {
        +mediaTreeNode(folderItem("$ROOT/$RECENT", context.getString(R.string.tree_node_recent))) {
          pagedChildren { _, _, session -> recentBooksItems(session) }
        }

        +mediaTreeNode(folderItem("$ROOT/$NEW", context.getString(R.string.tree_node_new))) {
          pagedChildren { page, pageSize, _ -> newBooksItems(page, pageSize) }
        }

        +mediaTreeNode(folderItem("$ROOT/$LIBRARY", context.getString(R.string.tree_node_library))) {
          pagedChildren { _, _, _ -> libraryItems() }
          resolveChild { libraryId ->
            resolveLibrary(libraryId)?.let { library ->
              mediaTreeNode(libraryFolderItem("$ROOT/$LIBRARY/$libraryId", library)) {
                +mediaTreeNode(folderItem("$ROOT/$LIBRARY/$libraryId/titles", context.getString(R.string.tree_node_all_titles))) {
                  pagedChildren { page, pageSize, _ ->
                    booksFromLibrary(libraryId = libraryId, libraryType = library.type, page = page, pageSize = pageSize)
                  }
                }
                +mediaTreeNode(
                  folderItem("$ROOT/$LIBRARY/$libraryId/$SERIES_COLLAPSED", context.getString(R.string.tree_node_series_collapsed)),
                ) {
                  pagedChildren { page, pageSize, _ ->
                    collapsedSeriesItems(libraryId = libraryId, libraryType = library.type, page = page, pageSize = pageSize)
                  }
                  resolveChild { seriesId -> collapsedSeriesNode(libraryId = libraryId, libraryType = library.type, seriesId = seriesId) }
                }
                +libraryFilterNode(
                  libraryId,
                  library.type,
                  LibraryFilters.SERIES,
                  context.getString(R.string.tree_node_series),
                  library.filters?.series,
                ) {
                  it.id to it.name
                }
                +libraryFilterNode(
                  libraryId,
                  library.type,
                  LibraryFilters.AUTHORS,
                  context.getString(R.string.tree_node_authors),
                  library.filters?.authors,
                ) {
                  it.id to it.name
                }
                +libraryFilterNode(
                  libraryId,
                  library.type,
                  LibraryFilters.GENRES,
                  context.getString(R.string.tree_node_genres),
                  library.filters?.genres,
                ) {
                  it to it
                }
                +libraryFilterNode(
                  libraryId,
                  library.type,
                  LibraryFilters.TAGS,
                  context.getString(R.string.tree_node_tags),
                  library.filters?.tags,
                ) {
                  it to it
                }
              }
            }
          }
        }

        +mediaTreeNode(folderItem("$ROOT/$DOWNLOADS", context.getString(R.string.tree_node_downloads))) {
          pagedChildren { page, pageSize, _ -> downloadedBooksItems(page, pageSize) }
        }
      }

    private fun root(): MediaTreeNode = if (libraryPreferences.isForceCache()) offlineRoot else onlineRoot

    fun getRootItem(): ListenableFuture<LibraryResult<MediaItem>> =
      root()
        .item
        .let { LibraryResult.ofItem(it, null) }
        .let { Futures.immediateFuture(it) }

    @OptIn(UnstableApi::class)
    fun getChildren(
      path: String,
      page: Int,
      pageSize: Int,
      session: MediaLibrarySession,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
      scope
        .listenableFuture {
          navigateTo(path)
            ?.listChildren(page, pageSize, session)
            ?.let { LibraryResult.ofItemList(it, null) }
            ?: LibraryResult.ofError(SessionError.INFO_CANCELLED)
        }

    @OptIn(UnstableApi::class)
    fun getItem(path: String): ListenableFuture<LibraryResult<MediaItem>> =
      scope
        .listenableFuture {
          when {
            path.startsWith(ROOT) -> {
              navigateTo(path)?.item?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.INFO_CANCELLED)
            }

            isBookPath(path) -> {
              val (bookId, libraryType) = parseBookPath(path)
              fetchBookItem(bookId, libraryType)?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.INFO_CANCELLED)
            }

            else -> {
              LibraryResult.ofError(SessionError.INFO_CANCELLED)
            }
          }
        }

    fun searchBooks(query: String): ListenableFuture<List<MediaItem>> =
      scope
        .listenableFuture {
          libraryPreferences.getPreferredLibrary()?.id?.let { libraryId ->
            lissenMediaProvider
              .searchBooks(libraryId, query, limit = 20)
              .foldAsync(
                onSuccess = { books ->
                  // Voice search has no second page, so author matches are merged here.
                  val byAuthors =
                    lissenMediaProvider
                      .searchBooksByAuthors(libraryId, query, limit = 20, excludeIds = books.map { it.id }.toSet())
                      .fold(onSuccess = { it }, onFailure = { emptyList() })

                  (books + byAuthors).map { bookItem(it, libraryPreferences.getPreferredLibraryType()) }
                },
                onFailure = { emptyList() },
              )
          } ?: emptyList()
        }

    private suspend fun navigateTo(path: String): MediaTreeNode? {
      val segments = path.split("/")
      if (segments.isEmpty() || segments[0] != ROOT) return null
      return segments.drop(1).fold(root() as MediaTreeNode?) { node, segment ->
        node?.child(segment)
      }
    }

    private fun folderItem(
      id: String,
      title: String,
      mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
    ): MediaItem = buildMediaItem(id, title, mediaType, isPlayable = false, isBrowsable = true)

    private fun libraryFolderItem(
      id: String,
      library: Library,
    ): MediaItem =
      buildMediaItem(
        id = id,
        title = library.title,
        mediaType =
          when (library.type) {
            LibraryType.LIBRARY -> MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS
            LibraryType.PODCAST -> MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS
          },
        isPlayable = false,
        isBrowsable = true,
      )

    private fun seriesFolderItem(
      libraryId: String,
      seriesId: String,
      title: String,
      author: String?,
      coverItemIds: List<String>,
    ): MediaItem =
      buildMediaItem(
        id = seriesNodePath(libraryId, seriesId),
        title = title,
        artist = author,
        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS,
        isPlayable = false,
        isBrowsable = true,
        imageUri = ExternalCoverProvider.groupCoverUri(seriesId, coverItemIds),
      )

    private suspend fun collapsedSeriesNode(
      libraryId: String,
      libraryType: LibraryType,
      seriesId: String,
    ): MediaTreeNode? {
      val books = fetchSeriesBooks(libraryId, libraryType, seriesId)
      if (books.isEmpty()) return null

      val item =
        seriesFolderItem(
          libraryId = libraryId,
          seriesId = seriesId,
          title =
            books
              .first()
              .series
              ?.replace(SERIES_SUFFIX, "")
              ?.trim() ?: seriesId,
          author = books.first().author,
          coverItemIds = books.map { it.id },
        )

      return mediaTreeNode(item) {
        pagedChildren { _, _, _ -> books.map { bookItem(it, libraryType) } }
      }
    }

    private fun bookItem(
      id: String,
      title: String,
      author: String?,
      libraryType: LibraryType?,
    ): MediaItem =
      buildMediaItem(
        id = bookPath(id, libraryType),
        title = title,
        artist = author,
        mediaType = MediaMetadata.MEDIA_TYPE_AUDIO_BOOK,
        isPlayable = true,
        isBrowsable = false,
        imageUri = ExternalCoverProvider.bookCoverUri(id),
      )

    private fun bookItem(
      book: Book,
      libraryType: LibraryType,
    ) = bookItem(book.id, book.title, book.author, libraryType)

    private fun bookItem(book: DetailedItem) = bookItem(book.id, book.title, book.author, book.libraryType)

    private fun bookItem(
      book: RecentBook,
      libraryType: LibraryType,
    ) = bookItem(book.id, book.title, book.author, libraryType)

    private fun recentBooksItems(session: MediaLibrarySession): List<MediaItem> {
      val playingItem = playbackPreferences.getPlayingItem()

      if (recentCacheKey.get() != playingItem?.id) {
        recentItemsCache.set(emptyList())
      }

      val cached = recentItemsCache.get()
      if (cached.isNotEmpty()) return cached

      val immediateItems = playingItem?.let { listOf(bookItem(it)) } ?: emptyList()

      if (recentFetchInFlight.compareAndSet(false, true)) {
        scope.launch {
          try {
            val networkItems =
              libraryPreferences.getPreferredLibrary()?.id?.let { libraryId ->
                lissenMediaProvider
                  .fetchRecentListenedBooks(libraryId)
                  .fold(
                    onSuccess = { books ->
                      books
                        .asSequence()
                        .filter { it.id != playingItem?.id }
                        .map { bookItem(it, libraryPreferences.getPreferredLibraryType()) }
                        .toList()
                    },
                    onFailure = { emptyList() },
                  )
              } ?: emptyList()

            val merged = immediateItems + networkItems
            recentCacheKey.set(playingItem?.id)
            recentItemsCache.set(merged)
            session.notifyChildrenChanged("$ROOT/$RECENT", merged.size, null)
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Timber.w("Unable to load recent books for the media tree due to: ${e.message}")
          } finally {
            recentFetchInFlight.set(false)
          }
        }
      }

      return immediateItems
    }

    private suspend fun libraryItems(): List<MediaItem> = libraries().map { libraryFolderItem("$ROOT/$LIBRARY/${it.id}", it) }

    private suspend fun resolveLibrary(libId: String): Library? =
      lissenMediaProvider
        .fetchLibrary(libId)
        .fold(
          onSuccess = { it },
          onFailure = { null },
        )

    private suspend fun booksFromLibrary(
      libraryId: String,
      libraryType: LibraryType,
      page: Int,
      pageSize: Int,
      extraFilter: Pair<String, String>? = null,
    ): List<MediaItem> =
      lissenMediaProvider
        .fetchBooks(libraryId = libraryId, pageSize = pageSize, pageNumber = page, extraFilter = extraFilter, libraryType = libraryType)
        .fold(
          onSuccess = { paged -> paged.items.map { bookItem(it, libraryType) } },
          onFailure = { emptyList() },
        )

    private suspend fun newBooksItems(
      page: Int,
      pageSize: Int,
    ): List<MediaItem> {
      val library = libraryPreferences.getPreferredLibrary() ?: return emptyList()

      return lissenMediaProvider
        .fetchBooks(
          libraryId = library.id,
          pageSize = pageSize,
          pageNumber = page,
          libraryType = library.type,
          ordering = LibraryOrderingConfiguration(LibraryOrderingOption.CREATED_AT, LibraryOrderingDirection.DESCENDING),
        ).fold(
          onSuccess = { paged -> paged.items.map { bookItem(it, library.type) } },
          onFailure = { emptyList() },
        )
    }

    private suspend fun collapsedSeriesItems(
      libraryId: String,
      libraryType: LibraryType,
      page: Int,
      pageSize: Int,
    ): List<MediaItem> =
      lissenMediaProvider
        .fetchLibrary(
          libraryId = libraryId,
          pageSize = pageSize,
          pageNumber = page,
          grouping = LibraryGrouping.SERIES,
          libraryType = libraryType,
        ).fold(
          onSuccess = {
            it.items.mapNotNull { entry ->
              when (entry) {
                is LibraryEntry.SeriesEntry -> {
                  seriesFolderItem(
                    libraryId = libraryId,
                    seriesId = entry.id,
                    title = entry.title,
                    author = entry.author,
                    coverItemIds = entry.coverItemIds,
                  )
                }

                is LibraryEntry.BookEntry -> {
                  bookItem(entry.book, libraryType)
                }

                else -> {
                  null
                }
              }
            }
          },
          onFailure = { emptyList() },
        )

    private suspend fun fetchSeriesBooks(
      libraryId: String,
      libraryType: LibraryType,
      seriesId: String,
    ): List<Book> =
      lissenMediaProvider
        .fetchSeriesItems(libraryId = libraryId, seriesId = seriesId, libraryType = libraryType)
        .fold(
          onSuccess = { it },
          onFailure = { emptyList() },
        )

    private fun <T, ID> List<T>.hoistToFront(
      id: ID?,
      selector: (T) -> ID,
    ): List<T> {
      val index = indexOfFirst { selector(it) == id }
      if (index <= 0) return this
      return listOf(this[index]) + this.subList(0, index) + this.subList(index + 1, this.size)
    }

    private suspend fun downloadedBooksItems(
      page: Int,
      pageSize: Int,
    ): List<MediaItem> {
      val playingItem = playbackPreferences.getPlayingItem()

      return localCacheRepository
        .fetchDetailedItems(pageSize = pageSize, pageNumber = page)
        .fold(
          onSuccess = { paged ->
            paged.items
              .hoistToFront(playingItem?.id) { it.id }
              .map { bookItem(it) }
          },
          onFailure = { emptyList() },
        )
    }

    private suspend fun fetchBookItem(
      bookId: String,
      libraryType: LibraryType?,
    ): MediaItem? =
      lissenMediaProvider
        .fetchBook(bookId, libraryType)
        .fold(
          onSuccess = { bookItem(it) },
          onFailure = { null },
        )

    private fun buildMediaItem(
      id: String,
      title: String,
      mediaType: Int,
      isPlayable: Boolean,
      isBrowsable: Boolean,
      artist: String? = null,
      imageUri: Uri? = null,
    ): MediaItem =
      MediaItem
        .Builder()
        .setMediaId(id)
        .setMediaMetadata(
          MediaMetadata
            .Builder()
            .setTitle(title)
            .setArtist(artist)
            .setIsBrowsable(isBrowsable)
            .setIsPlayable(isPlayable)
            .setArtworkUri(imageUri)
            .setMediaType(mediaType)
            .build(),
        ).build()
  }
