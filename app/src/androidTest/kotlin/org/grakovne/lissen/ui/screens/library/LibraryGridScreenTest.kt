package org.grakovne.lissen.ui.screens.library

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import coil3.ImageLoader
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.grakovne.lissen.R
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.LibraryViewSettings
import org.grakovne.lissen.domain.LibraryViewType
import org.grakovne.lissen.domain.page
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.persistence.preferences.SecurePreferenceStore
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.ui.navigation.ARG_BOOK_ID
import org.grakovne.lissen.ui.navigation.AppNavigationService
import org.grakovne.lissen.ui.navigation.ROUTE_LIBRARY
import org.grakovne.lissen.ui.navigation.ROUTE_PLAYER_PATTERN
import org.grakovne.lissen.ui.screens.common.localNetworkPermission
import org.grakovne.lissen.viewmodel.CachingModelView
import org.grakovne.lissen.viewmodel.LibrarySettingsViewModel
import org.grakovne.lissen.viewmodel.LibraryViewModel
import org.grakovne.lissen.viewmodel.PlayerViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalTestApi::class)
class LibraryGridScreenTest {
  @get:Rule(order = 0)
  val grantPermissionsRule =
    GrantPermissionRule.grant(
      *buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(android.Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) add(localNetworkPermission())
      }.toTypedArray(),
    )

  @get:Rule(order = 1)
  val composeRule = createComposeRule()

  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val storage = context.getSharedPreferences("library_grid_test", Context.MODE_PRIVATE)
  private val store = SecurePreferenceStore(mockk<Context> { every { getSharedPreferences(any(), any()) } returns storage })
  private val preferences = LibraryPreferences(store)

  private val finishedChanges = MutableStateFlow(0L)

  @Volatile
  private var markedFinished = emptySet<String>()
  private val libraryLoads = AtomicInteger()

  @After
  fun clearPreferences() {
    storage.edit().clear().commit()
  }

  private fun showLibrary(
    type: LibraryViewType,
    grouping: LibraryGrouping,
  ) {
    val library = Library("lib", "Books", LibraryType.LIBRARY)
    preferences.savePreferredLibrary(library)
    preferences.saveLibraryGrouping(library.id, grouping)
    preferences.saveLibraryViewSettings(LibraryViewSettings(type))
    val series = LibraryEntry.SeriesEntry("s", "Series", "Author", 50, listOf("1"))
    val entries =
      (1..80).map {
        if (it == 20) series else LibraryEntry.BookEntry(Book("b$it", null, null, "Title $it", "Author"))
      }
    val volumes = (1..50).map { Book("v$it", null, "Series #$it", "Volume $it", "Author") }
    val media = mockk<LissenMediaProvider>()
    coEvery { media.fetchLibraries() } returns OperationResult.Success(listOf(library))
    coEvery { media.fetchRecentListenedBooks("lib") } returns OperationResult.Success(emptyList())
    every { media.finishedChanges } returns finishedChanges
    coEvery { media.fetchUnsentFinishedIds() } answers { markedFinished }
    // the server has not heard of the marks: it keeps returning every book
    coEvery { media.fetchLibrary("lib", any(), any()) } coAnswers {
      libraryLoads.incrementAndGet()
      OperationResult.Success(entries.page(secondArg(), thirdArg()))
    }
    coEvery { media.fetchSeriesItems("lib", "s") } returns OperationResult.Success(volumes)
    coEvery { media.searchBooks("lib", any(), any()) } returns
      OperationResult.Success(listOf(Book("result", null, null, "Match", "Writer")))
    coEvery { media.searchBooksByAuthors("lib", any(), any(), any()) } returns
      OperationResult.Success(emptyList())

    val session = mockk<SessionPreferences> { every { hasCredentials() } returns true }
    val viewModel = LibraryViewModel(media, preferences, session)
    val settingsViewModel = LibrarySettingsViewModel(media, preferences)
    val player =
      mockk<PlayerViewModel>(relaxed = true) {
        every { book } returns MutableStateFlow(null)
        every { preparingError } returns MutableStateFlow(false)
      }
    val cache =
      mockk<CachingModelView> {
        every { forceCache } returns preferences.forceCacheFlow
        every { localCacheUsing() } returns false
        coEvery { fetchLatestUpdate(any()) } returns null
      }
    val network = mockk<NetworkService> { every { isNetworkAvailable() } returns true }
    val loader = ImageLoader.Builder(context).build()
    composeRule.setContent {
      val controller = rememberNavController()
      NavHost(controller, startDestination = ROUTE_LIBRARY) {
        composable(ROUTE_LIBRARY) {
          LibraryScreen(AppNavigationService(controller), viewModel, player, settingsViewModel, cache, loader, network)
        }
        composable(ROUTE_PLAYER_PATTERN) { Text("Playing " + it.arguments?.getString(ARG_BOOK_ID)) }
      }
    }
    waitFor("bookItem_b1")
  }

  private fun mark(vararg ids: String) {
    markedFinished = ids.toSet()
    finishedChanges.value++
  }

  private fun waitUntilGone(tag: String) = composeRule.waitUntilDoesNotExist(hasTestTag(tag), 5_000)

  private fun openPlayer(id: String) {
    composeRule.onNodeWithTag("bookItem_$id").performClick()
    composeRule.waitUntilAtLeastOneExists(hasText("Playing $id"), 5_000)
  }

  @Test
  fun aBookMarkedInThePlayerLeavesTheFilteredLibraryWithoutMovingIt() {
    preferences.saveHideCompleted(true)
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)
    composeRule.onNodeWithTag("libraryGrid").performScrollToNode(hasTestTag("bookItem_b46"))
    composeRule.onNodeWithTag("bookItem_b45").assertIsDisplayed()

    openPlayer("b45")
    mark("b45")
    back()

    waitFor("bookItem_b46")
    waitUntilGone("bookItem_b45")
    composeRule.onNodeWithTag("bookItem_b46").assertIsDisplayed()
  }

  @Test
  fun marksChangedOnTheLibraryScreenAreShownAtOnce() {
    preferences.saveHideCompleted(true)
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)

    mark("b3")
    waitUntilGone("bookItem_b3")
    mark()
    waitFor("bookItem_b3")
  }

  @Test
  fun aFirstPageOfMarkedBooksIsSkipped() {
    preferences.saveHideCompleted(true)
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)

    mark(*(1..20).map { "b$it" }.toTypedArray())
    waitUntilGone("bookItem_b1")
    waitFor("bookItem_b21")
  }

  @Test
  fun aMarkedBookStaysWithoutTheFilter() {
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)
    val loads = libraryLoads.get()

    openPlayer("b3")
    mark("b3")
    back()

    waitFor("bookItem_b3")
    composeRule.waitUntil(5_000) { libraryLoads.get() > loads }
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("bookItem_b3").assertIsDisplayed()
  }

  @Test
  fun returningFromThePlayerWithoutAChangeLoadsNothing() {
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)
    composeRule.waitForIdle()
    val loads = libraryLoads.get()

    openPlayer("b3")
    back()
    waitFor("bookItem_b3")
    composeRule.waitForIdle()

    assertEquals(loads, libraryLoads.get())
  }

  @Test
  fun aMarkSetFromTheSearchIsSeenAfterItIsClosed() {
    preferences.saveHideCompleted(true)
    showLibrary(LibraryViewType.LIST, LibraryGrouping.NONE)
    composeRule.onNodeWithContentDescription(context.getString(R.string.a11y_search)).performClick()
    composeRule.onNodeWithTag("librarySearchField").performTextInput("mat")
    waitFor("bookItem_result")

    mark("b3")
    composeRule.onNodeWithContentDescription(context.getString(R.string.a11y_back)).performClick()

    waitFor("bookItem_b4")
    waitUntilGone("bookItem_b3")
  }

  private fun waitFor(tag: String) = composeRule.waitUntilAtLeastOneExists(hasTestTag(tag), 5_000)

  private fun back() = InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)

  @Test
  fun pagedSeriesSurvivesPlayerReturnAndBackRestoresItsStack() {
    showLibrary(LibraryViewType.GRID, LibraryGrouping.SERIES)
    val grid = composeRule.onNodeWithTag("libraryGrid")
    grid.performScrollToIndex(20)
    waitFor("bookItem_b21")
    composeRule.onNodeWithTag("seriesItem_s").performClick()
    waitFor("bookItem_v1")
    grid.performScrollToNode(hasTestTag("bookItem_v28"))
    composeRule.onNodeWithTag("bookItem_v28").performClick()
    composeRule.waitUntilAtLeastOneExists(hasText("Playing v28"), 5_000)
    back()
    waitFor("bookItem_v28")
    composeRule.onNodeWithTag("collapseGroup_s").assertIsDisplayed()
    back()
    waitFor("seriesItem_s")
    composeRule.onNodeWithTag("collapseGroup_s").assertDoesNotExist()
    composeRule.onNodeWithTag("bookItem_b21").assertIsDisplayed()
  }

  private fun chooseViewType(type: LibraryViewType) {
    val option = if (type == LibraryViewType.GRID) R.string.library_view_grid else R.string.library_view_list
    composeRule.onNodeWithContentDescription(context.getString(R.string.a11y_menu)).performClick()
    composeRule.onNodeWithText(context.getString(R.string.hide_completed_items)).assertIsDisplayed()
    composeRule.onNodeWithText(context.getString(R.string.library_view_title)).performClick()
    composeRule.onNodeWithText(context.getString(option)).performClick()
    composeRule.waitUntil(5_000) { preferences.getLibraryViewSettings().type == type }
    back()
    composeRule.waitUntilDoesNotExist(hasTestTag("librarySettingsSheet"), 5_000)
  }

  private fun enableGrid() = chooseViewType(LibraryViewType.GRID)

  @Test
  fun switchingBackToTheListClosesTheOpenStack() {
    showLibrary(LibraryViewType.GRID, LibraryGrouping.SERIES)
    composeRule.onNodeWithTag("libraryGrid").performScrollToIndex(20)
    composeRule.onNodeWithTag("seriesItem_s").performClick()
    waitFor("bookItem_v1")

    chooseViewType(LibraryViewType.LIST)
    composeRule.onNodeWithTag("collapseGroup_s").assertDoesNotExist()
    composeRule.onNodeWithTag("bookItem_v1").assertDoesNotExist()
    composeRule.onNodeWithTag("seriesItem_s").assertIsDisplayed()
  }

  @Test
  fun enablingGridInsideAnExpandedListRowKeepsTheSeriesVisible() {
    showLibrary(LibraryViewType.LIST, LibraryGrouping.SERIES)
    val grid = composeRule.onNodeWithTag("libraryGrid")
    grid.performScrollToIndex(21)
    composeRule.onNodeWithTag("seriesItem_s").performClick()
    waitFor("bookItem_v1")
    grid.performTouchInput { swipeUp() }
    composeRule.onNodeWithTag("seriesItem_s").assertIsNotDisplayed()
    enableGrid()
    composeRule.onNodeWithTag("seriesItem_s").assertIsDisplayed()
    composeRule.onNodeWithTag("collapseGroup_s").assertDoesNotExist()
  }

  @Test
  fun searchShowsResultsInListAndGrid() {
    showLibrary(LibraryViewType.LIST, LibraryGrouping.AUTHOR)

    fun search() {
      composeRule.onNodeWithContentDescription(context.getString(R.string.a11y_search)).performClick()
      composeRule.onNodeWithTag("librarySearchField").performTextInput("mat")
      waitFor("bookItem_result")
      composeRule.onNodeWithText("Match").assertIsDisplayed()
    }

    search()
    composeRule.onNodeWithContentDescription(context.getString(R.string.a11y_back)).performClick()
    waitFor("bookItem_b1")
    enableGrid()
    composeRule.onNodeWithText("Title 1").assertIsDisplayed()
    search()
    assertTrue(preferences.getLibraryViewSettings().type == LibraryViewType.GRID)
  }
}
