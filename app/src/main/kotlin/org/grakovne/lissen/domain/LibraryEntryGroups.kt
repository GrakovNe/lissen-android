package org.grakovne.lissen.domain

fun LibraryEntry.groupId(): String? =
  when (this) {
    is LibraryEntry.SeriesEntry -> id
    is LibraryEntry.AuthorEntry -> id
    is LibraryEntry.GenreEntry -> id
    is LibraryEntry.NarratorEntry -> id
    is LibraryEntry.PlaylistEntry -> id
    is LibraryEntry.BookEntry -> null
  }
