package org.grakovne.lissen.ui.screens.library.paging

import androidx.paging.PagingState
import org.grakovne.lissen.common.LibraryPagingException
import org.grakovne.lissen.common.LibraryPagingSource
import org.grakovne.lissen.common.supportsHideCompleted
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.cache.persistent.api.hideCompletedApplies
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

    val hideFinished =
      hideCompletedApplies(preferences.getHideCompleted(), library.type) &&
        preferences.getLibraryGrouping(library.id).supportsHideCompleted()
    val unsent = if (hideFinished) mediaChannel.fetchUnsentFinishedIds() else emptySet()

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
            data =
              when (hideFinished) {
                // a mark may reach the server, or be dropped there by a sync, while the page is loading
                true -> result.items.without(unsent + mediaChannel.fetchUnsentFinishedIds())

                false -> result.items
              },
            prevKey = prevKey,
            nextKey = nextPage,
          )
        },
        onFailure = {
          LoadResult.Error(LibraryPagingException(it.code, it.message))
        },
      )
  }

  /** The server itself hides the finished books it knows about. */
  private fun List<LibraryEntry>.without(ids: Set<String>) = filterNot { it is LibraryEntry.BookEntry && it.book.id in ids }
}
