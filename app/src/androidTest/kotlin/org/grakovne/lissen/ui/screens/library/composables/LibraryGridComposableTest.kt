package org.grakovne.lissen.ui.screens.library.composables

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import org.grakovne.lissen.R
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryGridSettings
import org.grakovne.lissen.domain.PlaylistItem
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.viewmodel.LibraryGroupsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryGridComposableTest {
  @get:Rule
  val composeRule = createComposeRule()

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val imageLoader = ImageLoader.Builder(context).build()
  private val navController = mockk<AppNavigationService>(relaxed = true)
  private val series = LibraryEntry.SeriesEntry("dune", "Dune", "Frank Herbert", 2, listOf("1", "2"))
  private val before = LibraryEntry.BookEntry(book("before"))
  private val after = LibraryEntry.BookEntry(book("after"))

  private fun book(id: String) = Book(id, null, "Dune #$id", "Book $id", "Frank Herbert")

  private fun showGrid(
    entries: List<LibraryEntry>,
    books: List<Book> = listOf(book("1"), book("2")),
    settings: LibraryGridSettings = LibraryGridSettings(enabled = true),
  ) {
    val pager = flowOf(PagingData.from(entries))
    var groups by mutableStateOf(LibraryGroupsState(books = mapOf(series.id to books)))

    composeRule.setContent {
      val library = pager.collectAsLazyPagingItems()
      val state = rememberLazyGridState()
      LazyVerticalGrid(
        columns = GridCells.Fixed(settings.columns),
        state = state,
        modifier = Modifier.testTag("libraryGrid").width(360.dp).height(540.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(LibraryGridSpacing),
      ) {
        items(2, span = { GridItemSpan(maxLineSpan) }) {}
        libraryItems(
          library = library,
          grouping = LibraryGrouping.SERIES,
          settings = settings,
          groups = groups,
          state = state,
          imageLoader = imageLoader,
          navController = navController,
          onToggle = { group ->
            groups = groups.copy(expanded = if (group.id in groups.expanded) emptySet() else setOf(group.id))
          },
          onPrefetch = {},
        )
      }
    }
  }

  @Test
  fun expandsBelowTheWholeRowAndKeepsTheNextRowSeparate() {
    val next = LibraryEntry.BookEntry(book("next"))
    showGrid(listOf(before, series, after, next))

    val neighbor = composeRule.onNodeWithTag("bookItem_after")
    val original = neighbor.getUnclippedBoundsInRoot()
    composeRule.onNodeWithTag("seriesItem_dune").performClick()
    val first = composeRule.onNodeWithTag("bookItem_1").getUnclippedBoundsInRoot()
    val second = composeRule.onNodeWithTag("bookItem_2").getUnclippedBoundsInRoot()

    assertEquals(original, neighbor.getUnclippedBoundsInRoot())
    assertTrue(first.top > original.bottom)
    assertEquals(first.top, second.top)
    assertEquals(first.left, composeRule.onNodeWithTag("bookItem_before").getUnclippedBoundsInRoot().left)
    assertTrue(composeRule.onNodeWithTag("bookItem_next").getUnclippedBoundsInRoot().top > first.bottom)
    composeRule.onAllNodesWithText("Dune").assertCountEquals(1)
    composeRule.onAllNodesWithText("Frank Herbert").assertCountEquals(4)
    composeRule.onNodeWithText("1. Book 1").performClick()
    verify { navController.showPlayer("1", "Book 1", null) }

    composeRule.onNodeWithTag("collapseGroup_dune").performClick()
    composeRule.onNodeWithTag("bookItem_1").assertDoesNotExist()
    neighbor.assertIsDisplayed()
  }

  @Test
  fun incompleteRowWithSeveralAuthorsShowsTheirNamesAndSeriesPositions() {
    showGrid(listOf(series), books = listOf(book("1.5"), book("4").copy(author = "Other author")))
    composeRule.onNodeWithTag("seriesItem_dune").performClick()
    composeRule.onNodeWithText("1.5. Book 1.5").assertIsDisplayed()
    composeRule.onNodeWithText("Other author").assertIsDisplayed()
    composeRule.onNodeWithTag("seriesItem_dune").performClick()
    composeRule.onNodeWithText("Other author").assertDoesNotExist()
  }

  @Test
  fun longSeriesCanBeCollapsedFromThePinnedHeader() {
    showGrid(listOf(before, series, after), books = (1..50).map { book(it.toString()) })
    composeRule.onNodeWithTag("seriesItem_dune").performClick()
    composeRule.onNodeWithTag("libraryGrid").performScrollToIndex(28)
    composeRule.onNodeWithTag("seriesItem_dune").assertDoesNotExist()
    composeRule.onNodeWithText("Dune").assertIsDisplayed()
    composeRule.onNodeWithTag("collapseGroup_dune").performClick()
    composeRule.onNodeWithTag("seriesItem_dune").assertIsDisplayed()
  }

  @Test
  fun switchingFromTheLastRowOfALongSeriesKeepsTheNewStackVisible() {
    val next = series.copy(id = "other", title = "Other series", coverItemIds = listOf("3"))
    val tail = (1..60).map { LibraryEntry.BookEntry(book("tail$it")) }
    showGrid(listOf(before, series, after, next) + tail, books = (1..30).map { book(it.toString()) })

    composeRule.onNodeWithTag("seriesItem_dune").performClick()
    composeRule.onNodeWithTag("libraryGrid").performScrollToIndex(33)
    composeRule.onNodeWithTag("seriesItem_other").performClick()

    composeRule.onNodeWithTag("seriesItem_other").assertIsDisplayed()
    composeRule.onNodeWithTag("collapseGroup_other").assertIsDisplayed()
    composeRule.onNodeWithTag("collapseGroup_dune").assertDoesNotExist()
  }

  @Test
  fun coversOnlyKeepAccessibleNamesAndPlaylistEpisodeNavigation() {
    val episode = PlaylistItem.EpisodeItem(book("podcast"), "episode", "A story")
    val playlist = LibraryEntry.PlaylistEntry("playlist", "Stories", listOf(episode))
    showGrid(
      entries = listOf(before, playlist),
      settings = LibraryGridSettings(enabled = true, columns = 4, showTitles = false),
    )
    composeRule.onNodeWithText("Stories").assertDoesNotExist()
    composeRule.onNodeWithText("Book before").assertDoesNotExist()
    composeRule.onNodeWithContentDescription("Stories").performClick()
    composeRule.onNodeWithContentDescription("A story").performClick()
    verify { navController.showPlayer("podcast", "Book podcast", null, chapterId = "episode") }
  }

  @Test
  fun gridOptionsAreOnlyShownInGridMode() {
    var settings by mutableStateOf(LibraryGridSettings.Default)
    composeRule.setContent {
      Column {
        LibraryGridSettingsComposable(settings = settings, onChanged = { settings = it })
      }
    }

    val toggle = composeRule.onNodeWithText(context.getString(R.string.library_grid_view))
    val columns = composeRule.onNodeWithText(context.getString(R.string.library_grid_columns))
    columns.assertDoesNotExist()
    toggle.performClick()
    columns.performClick()
    composeRule.onNodeWithText("4").performClick()
    composeRule.onNodeWithText(context.getString(R.string.library_grid_show_titles)).performClick()
    toggle.performClick()
    columns.assertDoesNotExist()
    composeRule.runOnIdle { assertEquals(LibraryGridSettings(enabled = false, columns = 4, showTitles = false), settings) }
  }
}
