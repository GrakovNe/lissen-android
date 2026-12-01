package org.grakovne.lissen.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DownloadableSeriesTest {
  @Test
  fun `no series gives nothing`() {
    assertNull(item(emptyList()).downloadableSeries())
  }

  @Test
  fun `series without a server id is skipped`() {
    assertNull(item(listOf(BookSeries("1", "Saga", null), BookSeries("1", "Saga", ""))).downloadableSeries())
  }

  @Test
  fun `blank-named series is skipped in favour of the next one`() {
    val series = BookSeries("2", "Saga", "series-2")

    assertEquals(series, item(listOf(BookSeries("1", " ", "series-1"), series)).downloadableSeries())
  }

  private fun item(series: List<BookSeries>) =
    DetailedItem(
      id = "book-1",
      title = "Book",
      subtitle = null,
      author = null,
      narrator = null,
      publisher = null,
      series = series,
      year = null,
      abstract = null,
      files = emptyList(),
      chapters = emptyList(),
      progress = null,
      libraryId = "lib-1",
      localProvided = false,
      createdAt = 0L,
      updatedAt = 0L,
    )
}
