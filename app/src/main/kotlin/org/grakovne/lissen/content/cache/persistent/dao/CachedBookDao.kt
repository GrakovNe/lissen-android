package org.grakovne.lissen.content.cache.persistent.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery
import com.squareup.moshi.Types
import kotlinx.coroutines.flow.Flow
import org.grakovne.lissen.common.moshi
import org.grakovne.lissen.content.cache.persistent.entity.BookAuthorDto
import org.grakovne.lissen.content.cache.persistent.entity.BookChapterEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookFileEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookGenreEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookPlaylistEntity
import org.grakovne.lissen.content.cache.persistent.entity.BookSeriesDto
import org.grakovne.lissen.content.cache.persistent.entity.CachedBookEntity
import org.grakovne.lissen.content.cache.persistent.entity.GroupedEntry
import org.grakovne.lissen.content.cache.persistent.entity.MediaProgressEntity
import org.grakovne.lissen.content.cache.persistent.entity.NameGroupEntry
import org.grakovne.lissen.content.cache.persistent.entity.PlaylistGroupEntry
import org.grakovne.lissen.content.cache.persistent.entity.PlaylistMemberEntry
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.PlayingChapter

@Dao
interface CachedBookDao {
  @Transaction
  suspend fun upsertCachedBook(
    book: DetailedItem,
    fetchedChapters: List<PlayingChapter>,
    droppedChapters: List<PlayingChapter>,
  ) {
    val bookEntity =
      BookEntity(
        id = book.id,
        title = book.title,
        subtitle = book.subtitle,
        author = book.author,
        narrator = book.narrator,
        duration = book.chapters.sumOf { it.duration }.toInt(),
        libraryId = book.libraryId,
        year = book.year,
        abstract = book.abstract,
        publisher = book.publisher,
        createdAt = book.createdAt,
        updatedAt = book.updatedAt,
        seriesNames =
          book
            .series
            .joinToString(" ") { it.name },
        seriesId =
          book
            .series
            .firstOrNull()
            ?.id,
        seriesJson =
          book
            .series
            .map { BookSeriesDto(title = it.name, sequence = it.serialNumber, id = it.id) }
            .let {
              adapter.toJson(it)
            },
        authorsJson =
          book
            .authors
            .map { BookAuthorDto(id = it.id, name = it.name) }
            .let {
              authorsAdapter.toJson(it)
            },
      )

    val bookFiles =
      book
        .files
        .mapIndexed { index, file ->
          BookFileEntity(
            bookFileId = file.id,
            name = file.name,
            duration = file.duration,
            mimeType = file.mimeType,
            bookId = book.id,
            size = file.size ?: 0,
            fileIndex = index,
          )
        }

    val cachedBook = fetchCachedBook(book.id)

    val cachedBookChapters =
      cachedBook
        ?.chapters
        ?: emptyList()

    val bookChapters =
      book
        .chapters
        .mapIndexed { index, chapter ->
          val fetched = fetchedChapters.any { it.id == chapter.id }
          val exists = cachedBookChapters.any { it.bookChapterId == chapter.id && it.isCached }
          val dropped = droppedChapters.any { it.id == chapter.id }

          val cached =
            when (dropped) {
              true -> false
              false -> fetched || exists
            }

          BookChapterEntity(
            bookChapterId = chapter.id,
            duration = chapter.duration,
            start = chapter.start,
            end = chapter.end,
            title = chapter.title,
            bookId = book.id,
            isCached = cached,
            chapterIndex = index,
            publishedAt = chapter.publishedAt,
            season = chapter.season,
            episode = chapter.episode,
            fileName = chapter.fileName,
          )
        }

    val bookGenres =
      book
        .genres
        .distinct()
        .map { BookGenreEntity(bookId = book.id, genre = it) }

    val bookPlaylists =
      book
        .playlists
        ?.map {
          BookPlaylistEntity(
            bookId = book.id,
            playlistId = it.id,
            playlistName = it.name,
            episodeId = it.episodeId,
            position = it.position,
          )
        }
        ?: cachedBook?.playlists.orEmpty()

    val mediaProgress =
      book
        .progress
        ?.let { progress ->
          MediaProgressEntity(
            bookId = book.id,
            currentTime = progress.currentTime,
            isFinished = progress.isFinished,
            lastUpdate = progress.lastUpdate,
          )
        }

    upsertBook(bookEntity)
    deleteBookFiles(book.id)
    upsertBookFiles(bookFiles)
    deleteBookChapters(book.id)
    upsertBookChapters(bookChapters)
    deleteBookGenres(book.id)
    upsertBookGenres(bookGenres)
    deleteBookPlaylists(book.id)
    upsertBookPlaylists(bookPlaylists)
    mediaProgress?.let { upsertMediaProgress(it) }
  }

  @Transaction
  @RawQuery
  suspend fun fetchCachedBooks(query: SupportSQLiteQuery): List<BookEntity>

  @RawQuery
  suspend fun fetchGroupedEntries(query: SupportSQLiteQuery): List<GroupedEntry>

  @RawQuery
  suspend fun fetchNameGroupEntries(query: SupportSQLiteQuery): List<NameGroupEntry>

  @RawQuery
  suspend fun fetchPlaylistGroupEntries(query: SupportSQLiteQuery): List<PlaylistGroupEntry>

  @RawQuery
  suspend fun fetchPlaylistMemberEntries(query: SupportSQLiteQuery): List<PlaylistMemberEntry>

  @RawQuery
  suspend fun countRaw(query: SupportSQLiteQuery): Int

  @Query("SELECT * FROM detailed_books WHERE id IN (:ids)")
  suspend fun fetchBooksByIds(ids: List<String>): List<BookEntity>

  @Query("SELECT * FROM detailed_books WHERE seriesId IN (:seriesIds)")
  suspend fun fetchBooksBySeriesIds(seriesIds: List<String>): List<BookEntity>

  @Transaction
  @RawQuery
  suspend fun searchBooks(query: SupportSQLiteQuery): List<BookEntity>

  @Transaction
  @RewriteQueriesToDropUnusedColumns
  @Query(
    """
        SELECT * FROM detailed_books
        INNER JOIN media_progress ON detailed_books.id = media_progress.bookId WHERE (libraryId IS NULL OR libraryId = :libraryId)
        ORDER BY media_progress.lastUpdate DESC
        LIMIT 10
    """,
  )
  suspend fun fetchRecentlyListenedCachedBooks(libraryId: String?): List<BookEntity>

  @Transaction
  @Query("SELECT * FROM detailed_books WHERE id = :bookId")
  suspend fun fetchCachedBook(bookId: String): CachedBookEntity?

  @Query("SELECT COUNT(*) > 0 FROM detailed_books WHERE id = :bookId")
  fun isBookCached(bookId: String): Flow<Boolean>

  @Transaction
  @Query(
    """
    SELECT * FROM detailed_books
    ORDER BY title ASC, libraryId ASC
    LIMIT :pageSize
    OFFSET (:pageNumber * :pageSize)
    """,
  )
  suspend fun fetchCachedItems(
    pageSize: Int,
    pageNumber: Int,
  ): List<CachedBookEntity>

  @Transaction
  @Query(
    """
    SELECT * FROM detailed_books
    ORDER BY title ASC, libraryId ASC
    """,
  )
  suspend fun fetchCachedItems(): List<CachedBookEntity>

  @Query("SELECT COUNT(*) FROM detailed_books")
  suspend fun fetchCachedItemsCount(): Int

  @Query(
    """
    SELECT COUNT(*) > 0
    FROM book_chapters
    WHERE bookId       = :bookId
      AND bookChapterId = :chapterId
      AND isCached      = 1
    """,
  )
  fun isBookChapterCached(
    bookId: String,
    chapterId: String,
  ): Flow<Boolean>

  @Query(
    """
    SELECT bookChapterId
    FROM book_chapters
    WHERE bookId  = :bookId
      AND isCached = 1
    """,
  )
  fun cachedChapterIds(bookId: String): Flow<List<String>>

  @Query(
    """
        SELECT MAX(mp.lastUpdate)
        FROM detailed_books AS d
        INNER JOIN media_progress AS mp ON d.id = mp.bookId
        WHERE (d.libraryId = :libraryId)
        """,
  )
  suspend fun fetchLatestUpdate(libraryId: String): Long?

  @Transaction
  @Query("SELECT * FROM detailed_books WHERE id = :bookId")
  suspend fun fetchBook(bookId: String): BookEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBook(book: BookEntity)

  @Query("DELETE FROM book_files WHERE bookId = :bookId")
  suspend fun deleteBookFiles(bookId: String)

  @Query("DELETE FROM book_chapters WHERE bookId = :bookId")
  suspend fun deleteBookChapters(bookId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBookFiles(files: List<BookFileEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBookChapters(chapters: List<BookChapterEntity>)

  @Query("DELETE FROM book_genres WHERE bookId = :bookId")
  suspend fun deleteBookGenres(bookId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBookGenres(genres: List<BookGenreEntity>)

  @Query("DELETE FROM book_playlists WHERE bookId = :bookId")
  suspend fun deleteBookPlaylists(bookId: String)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertBookPlaylists(playlists: List<BookPlaylistEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertMediaProgress(progress: MediaProgressEntity)

  @Transaction
  @Query("SELECT * FROM media_progress WHERE bookId = :bookId")
  suspend fun fetchMediaProgress(bookId: String): MediaProgressEntity?

  @Transaction
  @Query("SELECT * FROM media_progress WHERE bookId IN (:bookIds)")
  suspend fun fetchMediaProgress(bookIds: List<String>): List<MediaProgressEntity>

  /** The server decides whether the book is finished, whatever the clocks say. A book never played here gets a row only for that. */
  @Transaction
  suspend fun adoptMediaProgress(progress: MediaProgressEntity) {
    val stored = fetchMediaProgress(progress.bookId)
    val outdated = stored?.let { it.lastUpdate < progress.lastUpdate } ?: progress.isFinished

    when (outdated) {
      true -> upsertMediaProgress(progress)
      false -> updateFinished(progress.bookId, progress.isFinished)
    }
  }

  @Query("UPDATE media_progress SET isFinished = :finished WHERE bookId = :bookId")
  suspend fun updateFinished(
    bookId: String,
    finished: Boolean,
  )

  @Delete
  suspend fun deleteBook(book: BookEntity)

  @Transaction
  @Query("DELETE FROM media_progress WHERE bookId = :bookId")
  suspend fun deleteMediaProgress(bookId: String)

  @Transaction
  suspend fun dropCache() {
    dropMediaProgress()
    dropDetailedBooks()
  }

  @Query("DELETE FROM media_progress")
  suspend fun dropMediaProgress()

  @Query("DELETE FROM detailed_books")
  suspend fun dropDetailedBooks()

  companion object {
    val type = Types.newParameterizedType(List::class.java, BookSeriesDto::class.java)
    val adapter = moshi.adapter<List<BookSeriesDto>>(type)
    val authorsType = Types.newParameterizedType(List::class.java, BookAuthorDto::class.java)
    val authorsAdapter = moshi.adapter<List<BookAuthorDto>>(authorsType)
  }
}
