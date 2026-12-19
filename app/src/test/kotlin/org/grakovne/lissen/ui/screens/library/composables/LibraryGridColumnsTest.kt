package org.grakovne.lissen.ui.screens.library.composables

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LibraryGridColumnsTest {
  @Test
  fun `phones get three columns and wider screens fit more`() {
    assertEquals(3, libraryGridColumns(328.dp))
    assertEquals(3, libraryGridColumns(379.dp))
    assertEquals(5, libraryGridColumns(568.dp))
    assertEquals(2, libraryGridColumns(120.dp))
  }
}
