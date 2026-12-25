package org.grakovne.lissen.ui.screens.library.paging

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource.LoadParams
import androidx.paging.PagingSource.LoadResult
import androidx.paging.testing.asSnapshot
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.page
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class LibraryDefaultPagingSourceTest {
  private val preferences = mockk<LibraryPreferences>()
  private val mediaChannel = mockk<LissenMediaProvider>()
  private val books = (1..7).map { LibraryEntry.BookEntry(Book("b$it", null, null, "Title $it", null)) }

  @BeforeEach
  fun setUp() {
    show(hideCompleted = true)
    coEvery { mediaChannel.fetchLibrary(LIBRARY, any(), any()) } answers { OperationResult.Success(books.page(secondArg(), thirdArg())) }
    coEvery { mediaChannel.fetchUnsentFinishedIds() } returns setOf("b1", "b2", "b5")
  }

  @Test
  fun `marked books are left out of the filtered library`() =
    runTest {
      assertEquals(listOf("b3", "b4", "b6", "b7"), load(size = 10).ids())
    }

  @Test
  fun `a mark uploaded or dropped by a sync while the page is loading still hides the book`() =
    runTest {
      coEvery { mediaChannel.fetchUnsentFinishedIds() } returnsMany listOf(setOf("b1"), setOf("b2"))

      assertEquals(listOf("b3", "b4", "b5", "b6", "b7"), load(size = 10).ids())
    }

  @Test
  fun `the filter follows the settings of the library`() =
    runTest {
      val everything = books.map { it.book.id }

      show(hideCompleted = false)
      assertEquals(everything, load(size = 10).ids())

      show(hideCompleted = true, type = LibraryType.PODCAST)
      assertEquals(everything, load(size = 10).ids())

      show(hideCompleted = true, grouping = LibraryGrouping.SERIES)
      assertEquals(everything, load(size = 10).ids())
    }

  @Test
  fun `a page of marked books only does not stop the paging`() =
    runTest {
      val first = load(size = 2)
      assertEquals(emptyList<String>(), first.ids())
      assertEquals(1, first.nextKey)

      val shown =
        Pager(PagingConfig(pageSize = 2, initialLoadSize = 2, prefetchDistance = 2)) { source() }
          .flow
          .asSnapshot { appendScrollWhile { true } }

      assertEquals(listOf("b3", "b4", "b6", "b7"), shown.map { (it as LibraryEntry.BookEntry).book.id })
    }

  @Test
  fun `a refresh brings everything up to the page on screen`() =
    runTest {
      show(hideCompleted = false)

      val refreshed = load(size = 2, key = 2)

      assertEquals(listOf("b1", "b2", "b3", "b4", "b5", "b6"), refreshed.ids())
      assertEquals(null, refreshed.prevKey)
      assertEquals(3, refreshed.nextKey)
    }

  private fun show(
    hideCompleted: Boolean,
    type: LibraryType = LibraryType.LIBRARY,
    grouping: LibraryGrouping = LibraryGrouping.NONE,
  ) {
    every { preferences.getPreferredLibrary() } returns Library(LIBRARY, "Library", type)
    every { preferences.getHideCompleted() } returns hideCompleted
    every { preferences.getLibraryGrouping(LIBRARY) } returns grouping
  }

  private fun source() = LibraryDefaultPagingSource(preferences, mediaChannel) {}

  private suspend fun load(
    size: Int,
    key: Int? = null,
  ) = source().load(LoadParams.Refresh(key = key, loadSize = size, placeholdersEnabled = false)) as LoadResult.Page

  private fun LoadResult.Page<Int, LibraryEntry>.ids() = data.map { (it as LibraryEntry.BookEntry).book.id }

  private companion object {
    private const val LIBRARY = "lib-1"
  }
}
