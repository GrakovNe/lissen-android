package org.grakovne.lissen.ui.screens.library.paging

import androidx.paging.PagingState
import org.grakovne.lissen.common.LibraryPagingException
import org.grakovne.lissen.common.LibraryPagingSource
import org.grakovne.lissen.common.supportsHideCompleted
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.cache.persistent.api.hideCompletedApplies
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.persistence.preferences.LibraryPreferences

class LibraryDefaultPagingSource(
  private val preferences: LibraryPreferences,
  private val mediaChannel: LissenMediaProvider,
  onTotalCountChanged: (Int) -> Unit,
) : LibraryPagingSource<LibraryEntry>(onTotalCountChanged) {
  override fun getRefreshKey(state: PagingState<Int, LibraryEntry>) =
    state
      .anchorPosition
      ?.let { anchorPosition ->
        state
          .closestPageToPosition(anchorPosition)
          ?.prevKey
          ?.plus(1)
          ?: state.closestPageToPosition(anchorPosition)?.nextKey?.minus(1)
      }

  override suspend fun load(params: LoadParams<Int>): LoadResult<Int, LibraryEntry> {
    val library =
      preferences
        .getPreferredLibrary()
        ?: return LoadResult.Page(emptyList(), null, null)

    val page = params.key ?: 0
    // everything up to the page on screen comes at once, so the scroll position survives a refresh
    val fromStart = params is LoadParams.Refresh

    return mediaChannel
      .fetchLibrary(
        libraryId = library.id,
        pageSize = if (fromStart) params.loadSize * (page + 1) else params.loadSize,
        pageNumber = if (fromStart) 0 else page,
      ).foldAsync(
        onSuccess = { result ->
          val nextPage = if (result.items.isEmpty()) null else page + 1
          val prevKey = if (fromStart || page == 0) null else page - 1

          onTotalCountChanged.invoke(result.totalItems)

          LoadResult.Page(
            data = withoutMarkedFinished(library, result.items),
            prevKey = prevKey,
            nextKey = nextPage,
          )
        },
        onFailure = {
          LoadResult.Error(LibraryPagingException(it.code, it.message))
        },
      )
  }

  /** The server learns about a mark later than the user sets it, and forgets it for a while on every sync. */
  private suspend fun withoutMarkedFinished(
    library: Library,
    items: List<LibraryEntry>,
  ): List<LibraryEntry> {
    val hidden =
      hideCompletedApplies(preferences.getHideCompleted(), library.type) &&
        preferences.getLibraryGrouping(library.id).supportsHideCompleted()
    if (!hidden) return items

    val marked = mediaChannel.fetchMarkedFinishedIds()
    return items.filterNot { it is LibraryEntry.BookEntry && it.book.id in marked }
  }
}
