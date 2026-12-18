package org.grakovne.lissen.persistence.preferences

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.domain.LibraryGridSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryGridPreferencesTest {
  private val shared = FakeSharedPreferences()
  private val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns shared }
  private val store = SecurePreferenceStore(context)
  private val preferences = LibraryPreferences(store)

  @Test
  fun `starts in list mode and falls back to it for damaged preferences`() {
    val defaults = LibraryGridSettings(enabled = false, columns = 3, showTitles = true)
    assertEquals(defaults, preferences.getLibraryGridSettings())

    store.putString("library_grid_settings", "{")
    assertEquals(defaults, preferences.getLibraryGridSettings())
  }

  @Test
  fun `grid choices survive switching to the list and recreating preferences`() =
    runTest {
      val changes = mutableListOf<LibraryGridSettings>()
      val job =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          preferences.libraryGridSettingsFlow.collect { changes += it }
        }

      val grid = LibraryGridSettings(enabled = true, columns = 4, showTitles = false)
      val list = grid.copy(enabled = false)
      preferences.saveLibraryGridSettings(grid)
      preferences.saveLibraryGridSettings(list)

      assertEquals(listOf(LibraryGridSettings.Default, grid, list), changes)
      assertEquals(list, LibraryPreferences(store).getLibraryGridSettings())
      job.cancel()
    }

  @Test
  fun `columns stay in the supported range on both read and write`() {
    store.putString("library_grid_settings", """{"columns":0}""")
    assertEquals(2, preferences.getLibraryGridSettings().columns)

    preferences.saveLibraryGridSettings(LibraryGridSettings(columns = 7))
    assertEquals(4, preferences.getLibraryGridSettings().columns)
  }
}
