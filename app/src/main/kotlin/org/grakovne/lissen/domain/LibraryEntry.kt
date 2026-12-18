package org.grakovne.lissen.domain

import androidx.annotation.Keep

@Keep
sealed interface LibraryEntry {
  @Keep
  data class BookEntry(
    val book: Book,
  ) : LibraryEntry

  @Keep
  sealed interface Group : LibraryEntry {
    val id: String
    val name: String
  }

  @Keep
  data class SeriesEntry(
    override val id: String,
    val title: String,
    val author: String?,
    val bookCount: Int,
    val coverItemIds: List<String>,
  ) : Group {
    override val name: String
      get() = title
  }

  @Keep
  data class AuthorEntry(
    override val id: String,
    override val name: String,
    val bookCount: Int,
  ) : Group

  @Keep
  data class GenreEntry(
    override val id: String,
    override val name: String,
    val bookCount: Int,
  ) : Group

  @Keep
  data class NarratorEntry(
    override val id: String,
    override val name: String,
    val bookCount: Int,
  ) : Group

  @Keep
  data class PlaylistEntry(
    override val id: String,
    override val name: String,
    val items: List<PlaylistItem>,
  ) : Group {
    val itemCount: Int
      get() = items.size

    val coverItemIds: List<String>
      get() = items.map { it.book.id }.distinct()
  }
}

fun List<LibraryEntry>.page(
  pageSize: Int,
  pageNumber: Int,
): PagedItems<LibraryEntry> =
  PagedItems(
    items = drop(pageSize * pageNumber).take(pageSize),
    currentPage = pageNumber,
    totalItems = size,
  )

fun PagedItems<Book>.asLibraryEntries(): PagedItems<LibraryEntry> =
  PagedItems(
    items = items.map { LibraryEntry.BookEntry(it) },
    currentPage = currentPage,
    totalItems = totalItems,
  )
