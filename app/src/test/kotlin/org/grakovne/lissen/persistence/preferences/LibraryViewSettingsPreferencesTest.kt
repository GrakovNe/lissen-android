package org.grakovne.lissen.persistence.preferences

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.domain.LibraryViewSettings
import org.grakovne.lissen.domain.LibraryViewType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewSettingsPreferencesTest {
  private val shared = FakeSharedPreferences()
  private val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns shared }
  private val store = SecurePreferenceStore(context)
  private val preferences = LibraryPreferences(store)

  @Test
  fun `starts as a list and falls back to it for damaged preferences`() {
    assertEquals(LibraryViewSettings(LibraryViewType.LIST), preferences.getLibraryViewSettings())

    store.putString("library_view_settings", "{")
    assertEquals(LibraryViewSettings(LibraryViewType.LIST), preferences.getLibraryViewSettings())

    store.putString("library_view_settings", """{"type":"MOSAIC"}""")
    assertEquals(LibraryViewSettings(LibraryViewType.LIST), preferences.getLibraryViewSettings())
  }

  @Test
  fun `changes are emitted and survive recreating preferences`() =
    runTest {
      val changes = mutableListOf<LibraryViewSettings>()
      val job =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          preferences.libraryViewSettingsFlow.collect { changes += it }
        }

      val grid = LibraryViewSettings(LibraryViewType.GRID)
      preferences.saveLibraryViewSettings(grid)
      preferences.saveLibraryViewSettings(LibraryViewSettings())
      preferences.saveLibraryViewSettings(grid)

      assertEquals(listOf(LibraryViewSettings(), grid, LibraryViewSettings(), grid), changes)
      assertEquals(grid, LibraryPreferences(store).getLibraryViewSettings())
      job.cancel()
    }
}
