package org.grakovne.lissen.ui.screens.library.paging

import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryPagingException
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.viewmodel.LibraryViewModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LibraryPagingSourceErrorTest {
  private val preferences =
    mockk<LibraryPreferences> {
      every { getPreferredLibrary() } returns Library("lib-1", "Library", LibraryType.LIBRARY)
      every { getHideCompleted() } returns false
    }

  private val mediaChannel = mockk<LissenMediaProvider>()

  private val refreshParams: LoadParams<Int> = LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)

  @Test
  fun `default source surfaces network failure as load error`() =
    runTest {
      coEvery { mediaChannel.fetchLibrary(any(), any(), any()) } returns
        OperationResult.Error(OperationError.NetworkError)

      val source = LibraryDefaultPagingSource(preferences, mediaChannel) {}

      val result = source.load(refreshParams)

      assertTrue(result is LoadResult.Error)
      val error = (result as LoadResult.Error).throwable as LibraryPagingException
      assertEquals(OperationError.NetworkError, error.code)
    }

  @Test
  fun `default source returns page on success`() =
    runTest {
      val book = Book(id = "b1", subtitle = null, series = null, title = "Book", author = null)
      coEvery { mediaChannel.fetchLibrary(any(), any(), any()) } returns
        OperationResult.Success(
          PagedItems(items = listOf(LibraryEntry.BookEntry(book)), currentPage = 0, totalItems = 1),
        )

      var totalCount = 0
      val source = LibraryDefaultPagingSource(preferences, mediaChannel) { totalCount = it }

      val result = source.load(refreshParams)

      assertTrue(result is LoadResult.Page)
      assertEquals(1, (result as LoadResult.Page).data.size)
      assertEquals(1, totalCount)
    }

  @Test
  fun `search source surfaces network failure as load error`() =
    runTest {
      coEvery { mediaChannel.searchBooks(any(), any(), any()) } returns
        OperationResult.Error(OperationError.NetworkError)

      val source =
        LibrarySearchPagingSource(
          preferences = preferences,
          mediaChannel = mediaChannel,
          searchToken = "query",
          limit = 50,
        ) {}

      val result = source.load(refreshParams)

      assertTrue(result is LoadResult.Error)
      val error = (result as LoadResult.Error).throwable as LibraryPagingException
      assertEquals(OperationError.NetworkError, error.code)
    }

  @Test
  fun `search source returns page on success`() =
    runTest {
      val book = Book(id = "b1", subtitle = null, series = null, title = "Book", author = null)
      coEvery { mediaChannel.searchBooks(any(), any(), any()) } returns
        OperationResult.Success(listOf(book))

      val source =
        LibrarySearchPagingSource(
          preferences = preferences,
          mediaChannel = mediaChannel,
          searchToken = "query",
          limit = 50,
        ) {}

      val result = source.load(refreshParams)

      assertTrue(result is LoadResult.Page)
      assertEquals(1, (result as LoadResult.Page).data.size)
      assertEquals(1, (result as LoadResult.Page).nextKey)
    }

  @Test
  fun `search source loads author page second and excludes primary ids`() =
    runTest {
      val primary = Book(id = "b1", subtitle = null, series = null, title = "Primary", author = null)
      val byAuthor = Book(id = "b2", subtitle = null, series = null, title = "By Author", author = null)
      coEvery { mediaChannel.searchBooks(any(), any(), any()) } returns
        OperationResult.Success(listOf(primary))
      coEvery { mediaChannel.searchBooksByAuthors(any(), any(), any(), any()) } returns
        OperationResult.Success(listOf(byAuthor))

      val source =
        LibrarySearchPagingSource(
          preferences = preferences,
          mediaChannel = mediaChannel,
          searchToken = "query",
          limit = 50,
        ) {}

      val first = source.load(refreshParams) as LoadResult.Page
      assertEquals(1, first.data.size)

      val second =
        source.load(LoadParams.Append(key = 1, loadSize = 20, placeholdersEnabled = false)) as LoadResult.Page

      assertEquals(1, second.data.size)
      assertEquals(null, second.nextKey)
      coVerify { mediaChannel.searchBooksByAuthors(any(), any(), any(), setOf("b1")) }
    }

  @Test
  fun `search source loads author matches at once when the primary page is empty`() =
    runTest {
      val byAuthor = Book(id = "b2", subtitle = null, series = null, title = "By Author", author = null)
      coEvery { mediaChannel.searchBooks(any(), any(), any()) } returns
        OperationResult.Success(emptyList())
      coEvery { mediaChannel.searchBooksByAuthors(any(), any(), any(), any()) } returns
        OperationResult.Success(listOf(byAuthor))

      var totalCount = -1
      val source =
        LibrarySearchPagingSource(
          preferences = preferences,
          mediaChannel = mediaChannel,
          searchToken = "herbert",
          limit = 50,
        ) { totalCount = it }

      val result = source.load(refreshParams) as LoadResult.Page

      assertEquals(listOf("b2"), result.data.map { (it as LibraryEntry.BookEntry).book.id })
      assertEquals(null, result.prevKey)
      assertEquals(null, result.nextKey)
      assertEquals(1, totalCount)
      coVerify(exactly = 1) { mediaChannel.searchBooks(any(), any(), any()) }
      coVerify { mediaChannel.searchBooksByAuthors(any(), any(), any(), emptySet()) }
    }

  @Test
  fun `search pager config lets the author page load once the last result is shown`() {
    assertTrue(LibraryViewModel.searchPagingConfig().prefetchDistance >= 1)
  }

  @Test
  fun `search source returns empty page for a single-character query`() =
    runTest {
      val source =
        LibrarySearchPagingSource(
          preferences = preferences,
          mediaChannel = mediaChannel,
          searchToken = "а",
          limit = 50,
        ) {}

      val result = source.load(refreshParams)

      assertTrue(result is LoadResult.Page)
      assertEquals(0, (result as LoadResult.Page).data.size)
      coVerify(exactly = 0) { mediaChannel.searchBooks(any(), any(), any()) }
    }
}
