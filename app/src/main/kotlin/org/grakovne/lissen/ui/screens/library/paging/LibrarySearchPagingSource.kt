package org.grakovne.lissen.ui.screens.library.paging

import androidx.paging.PagingSource
import androidx.paging.PagingState
import org.grakovne.lissen.common.LibraryPagingException
import org.grakovne.lissen.common.LibraryPagingSource
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.persistence.preferences.LibraryPreferences

class LibrarySearchPagingSource(
  private val preferences: LibraryPreferences,
  private val mediaChannel: LissenMediaProvider,
  private val searchToken: String,
  private val limit: Int,
  onTotalCountChanged: (Int) -> Unit,
) : LibraryPagingSource<LibraryEntry>(onTotalCountChanged) {
  // Set by the first load, so the author page can drop books already shown.
  // Null means the first load has not run yet; an empty set is a loaded, empty page.
  private var primaryIds: Set<String>? = null

  override fun getRefreshKey(state: PagingState<Int, LibraryEntry>) = null

  override suspend fun load(params: PagingSource.LoadParams<Int>): PagingSource.LoadResult<Int, LibraryEntry> {
    val libraryId =
      preferences
        .getPreferredLibrary()
        ?.id
        ?: return PagingSource.LoadResult.Page(emptyList(), null, null)

    if (searchToken.length < MIN_SEARCH_LENGTH) {
      return PagingSource.LoadResult.Page(emptyList(), null, null)
    }

    return when (params.key ?: 0) {
      0 -> loadPrimary(libraryId)
      else -> loadByAuthors(libraryId, prevKey = 0)
    }
  }

  // An empty primary page leaves nothing on screen to scroll to, so the author page would
  // never be requested: load it right away instead.
  private suspend fun loadPrimary(libraryId: String): PagingSource.LoadResult<Int, LibraryEntry> =
    mediaChannel
      .searchBooks(libraryId, searchToken, limit)
      .foldAsync(
        onSuccess = { books ->
          primaryIds = books.map { it.id }.toSet()

          when (books.isEmpty()) {
            true -> {
              loadByAuthors(libraryId, prevKey = null)
            }

            false -> {
              onTotalCountChanged.invoke(books.size)

              PagingSource.LoadResult.Page(
                data = books.map { LibraryEntry.BookEntry(it) },
                prevKey = null,
                nextKey = 1,
              )
            }
          }
        },
        onFailure = { PagingSource.LoadResult.Error(LibraryPagingException(it.code, it.message)) },
      )

  private suspend fun loadByAuthors(
    libraryId: String,
    prevKey: Int?,
  ): PagingSource.LoadResult<Int, LibraryEntry> {
    val exclude =
      primaryIds ?: run {
        mediaChannel
          .searchBooks(libraryId, searchToken, limit)
          .fold(
            onSuccess = { books -> books.map { it.id }.toSet() },
            onFailure = { emptySet() },
          ).also { primaryIds = it }
      }

    return mediaChannel
      .searchBooksByAuthors(libraryId, searchToken, limit, exclude)
      .fold(
        onSuccess = { books ->
          onTotalCountChanged.invoke(exclude.size + books.size)

          PagingSource.LoadResult.Page(
            data = books.map { LibraryEntry.BookEntry(it) },
            prevKey = prevKey,
            nextKey = null,
          )
        },
        onFailure = { PagingSource.LoadResult.Error(LibraryPagingException(it.code, it.message)) },
      )
  }

  private companion object {
    private const val MIN_SEARCH_LENGTH = 2
  }
}
