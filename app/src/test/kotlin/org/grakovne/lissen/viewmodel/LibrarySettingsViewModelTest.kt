package org.grakovne.lissen.viewmodel

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryGrouping
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.LibraryOrderingDirection
import org.grakovne.lissen.common.LibraryOrderingOption
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryGridSettings
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySettingsViewModelTest {
  private val libraryPreferences = mockk<LibraryPreferences>(relaxed = true)
  private val mediaChannel = mockk<LissenMediaProvider>(relaxed = true)
  private lateinit var viewModel: LibrarySettingsViewModel

  private val books = Library(id = "l1", title = "Books", type = LibraryType.LIBRARY)
  private val podcasts = Library(id = "l2", title = "Podcasts", type = LibraryType.PODCAST)

  private fun buildViewModel() = LibrarySettingsViewModel(mediaChannel, libraryPreferences)

  @BeforeEach
  fun setup() {
    Dispatchers.setMain(UnconfinedTestDispatcher())

    every { libraryPreferences.getPreferredLibrary() } returns null
    every { libraryPreferences.getLibraryOrdering() } returns LibraryOrderingConfiguration.default
    every { libraryPreferences.getLibraryGridSettings() } returns LibraryGridSettings.Default
    every { libraryPreferences.libraryGridSettingsFlow } returns flowOf(LibraryGridSettings.Default)
    every { libraryPreferences.hideCompletedFlow } returns flowOf(false)
    every { libraryPreferences.getPreferredLibraryType() } returns LibraryType.LIBRARY
    every { libraryPreferences.preferredLibraryTypeFlow } returns flowOf(LibraryType.LIBRARY)

    viewModel = buildViewModel()
  }

  @AfterEach
  fun teardown() {
    Dispatchers.resetMain()
  }

  @Test
  fun `grid settings follow preferences and changes are saved`() {
    val settings = LibraryGridSettings(enabled = true, columns = 2)
    every { libraryPreferences.libraryGridSettingsFlow } returns flowOf(settings)

    val model = buildViewModel()
    assertEquals(settings, model.libraryGridSettings.value)
    model.preferLibraryGridSettings(settings.copy(showTitles = false))
    verify { libraryPreferences.saveLibraryGridSettings(settings.copy(showTitles = false)) }
  }

  @Nested
  inner class LibraryPreference {
    @Test
    fun `preferLibrary updates preferredLibrary StateFlow`() {
      viewModel.preferLibrary(books)
      assertEquals(books, viewModel.preferredLibrary.value)
    }

    @Test
    fun `preferLibrary saves library to preferences`() {
      viewModel.preferLibrary(podcasts)
      verify { libraryPreferences.savePreferredLibrary(podcasts) }
    }

    @Test
    fun `fetchPreferredLibraryId returns the preferred library id`() {
      every { libraryPreferences.getPreferredLibrary() } returns books

      assertEquals("l1", viewModel.fetchPreferredLibraryId())
    }

    @Test
    fun `fetchPreferredLibraryId returns empty string when no preferred library`() {
      assertEquals("", viewModel.fetchPreferredLibraryId())
    }
  }

  @Nested
  inner class FetchLibraries {
    @Test
    fun `fetchLibraries populates libraries on success`() =
      runTest {
        coEvery { mediaChannel.fetchLibraries() } returns OperationResult.Success(listOf(books, podcasts))

        viewModel.fetchLibraries()

        assertEquals(listOf(books, podcasts), viewModel.libraries.value)
      }

    @Test
    fun `fetchLibraries selects matching preferred library`() =
      runTest {
        every { libraryPreferences.getPreferredLibrary() } returns podcasts
        coEvery { mediaChannel.fetchLibraries() } returns OperationResult.Success(listOf(books, podcasts))
        viewModel = buildViewModel()

        viewModel.fetchLibraries()

        assertEquals(podcasts, viewModel.preferredLibrary.value)
      }

    @Test
    fun `fetchLibraries selects first library when no preferred set`() =
      runTest {
        coEvery { mediaChannel.fetchLibraries() } returns OperationResult.Success(listOf(books))

        viewModel.fetchLibraries()

        assertEquals(books, viewModel.preferredLibrary.value)
      }

    @Test
    fun `fetchLibraries falls back to cached preferred library on error`() =
      runTest {
        every { libraryPreferences.getPreferredLibrary() } returns books
        coEvery { mediaChannel.fetchLibraries() } returns OperationResult.Error(OperationError.NetworkError)
        viewModel = buildViewModel()

        viewModel.fetchLibraries()

        assertEquals(listOf(books), viewModel.libraries.value)
      }

    @Test
    fun `fetchLibraries completes only after the media request completes`() =
      runTest {
        val response = CompletableDeferred<OperationResult<List<Library>>>()
        coEvery { mediaChannel.fetchLibraries() } coAnswers { response.await() }

        val request = async { viewModel.fetchLibraries() }
        runCurrent()

        assertFalse(request.isCompleted)

        response.complete(OperationResult.Success(listOf(books)))
        request.await()

        assertEquals(listOf(books), viewModel.libraries.value)
      }
  }

  @Nested
  inner class LibraryOrdering {
    private val byAuthor = LibraryOrderingConfiguration(LibraryOrderingOption.AUTHOR, LibraryOrderingDirection.DESCENDING)

    @Test
    fun `preferLibraryOrdering updates StateFlow`() {
      viewModel.preferLibraryOrdering(byAuthor)
      assertEquals(byAuthor, viewModel.preferredLibraryOrdering.value)
    }

    @Test
    fun `preferLibraryOrdering saves to preferences`() {
      viewModel.preferLibraryOrdering(LibraryOrderingConfiguration.default)
      verify { libraryPreferences.saveLibraryOrdering(LibraryOrderingConfiguration.default) }
    }

    @Test
    fun `fetchLibraryOrdering delegates to preferences`() {
      every { libraryPreferences.getLibraryOrdering() } returns byAuthor

      assertEquals(byAuthor, viewModel.fetchLibraryOrdering())
    }
  }

  @Nested
  inner class HideCompletedToggle {
    @Test
    fun `toggleHideCompleted saves true when currently false`() {
      every { libraryPreferences.getHideCompleted() } returns false

      viewModel.toggleHideCompleted()

      verify { libraryPreferences.saveHideCompleted(true) }
    }

    @Test
    fun `toggleHideCompleted saves false when currently true`() {
      every { libraryPreferences.getHideCompleted() } returns true

      viewModel.toggleHideCompleted()

      verify { libraryPreferences.saveHideCompleted(false) }
    }
  }

  @Test
  fun `preferLibraryGrouping saves the grouping for the active library`() {
    every { libraryPreferences.activeLibraryId() } returns "l1"

    viewModel.preferLibraryGrouping(LibraryGrouping.SERIES)

    verify { libraryPreferences.saveLibraryGrouping("l1", LibraryGrouping.SERIES) }
  }

  @Test
  fun `preferLibraryGrouping saves nothing without an active library`() {
    every { libraryPreferences.activeLibraryId() } returns null

    viewModel.preferLibraryGrouping(LibraryGrouping.SERIES)

    verify(exactly = 0) { libraryPreferences.saveLibraryGrouping(any(), any()) }
  }
}
