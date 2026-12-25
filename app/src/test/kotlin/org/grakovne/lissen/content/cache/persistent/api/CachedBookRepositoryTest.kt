package org.grakovne.lissen.content.cache.persistent.api

import androidx.sqlite.db.SupportSQLiteQuery
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.content.cache.persistent.OfflineBookStorageProperties
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityConverter
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityDetailedConverter
import org.grakovne.lissen.content.cache.persistent.converter.CachedBookEntityRecentConverter
import org.grakovne.lissen.content.cache.persistent.converter.MediaProgressEntityConverter
import org.grakovne.lissen.content.cache.persistent.dao.CachedBookDao
import org.grakovne.lissen.content.cache.persistent.entity.BookEntity
import org.grakovne.lissen.content.cache.persistent.entity.CachedBookEntity
import org.grakovne.lissen.content.cache.persistent.entity.GroupedEntry
import org.grakovne.lissen.content.cache.persistent.entity.MediaProgressEntity
import org.grakovne.lissen.content.cache.persistent.entity.NameGroupEntry
import org.grakovne.lissen.content.cache.persistent.entity.PlaylistGroupEntry
import org.grakovne.lissen.content.cache.persistent.entity.PlaylistMemberEntry
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryEntry
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlayingChapter
import org.grakovne.lissen.domain.PlaylistItem
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class CachedBookRepositoryTest {
  private val bookDao = mockk<CachedBookDao>(relaxed = true)
  private val properties = mockk<OfflineBookStorageProperties>(relaxed = true)
  private val cachedBookEntityDetailedConverter = mockk<CachedBookEntityDetailedConverter>(relaxed = true)
  private val cachedBookEntityRecentConverter = mockk<CachedBookEntityRecentConverter>(relaxed = true)
  private val mediaProgressEntityConverter = mockk<MediaProgressEntityConverter>(relaxed = true)
  private val cachedLibraryRepository = mockk<CachedLibraryRepository>(relaxed = true)
  private val preferences = mockk<LibraryPreferences>(relaxed = true)

  private lateinit var repository: CachedBookRepository

  @BeforeEach
  fun setup() {
    every { preferences.getLibraryOrdering() } returns LibraryOrderingConfiguration.default
    every { preferences.getHideCompleted() } returns false

    repository =
      CachedBookRepository(
        bookDao = bookDao,
        properties = properties,
        cachedBookEntityConverter = CachedBookEntityConverter(),
        cachedBookEntityDetailedConverter = cachedBookEntityDetailedConverter,
        cachedBookEntityRecentConverter = cachedBookEntityRecentConverter,
        mediaProgressEntityConverter = mediaProgressEntityConverter,
        cachedLibraryRepository = cachedLibraryRepository,
        preferences = preferences,
      )
  }

  private fun seriesJson(
    title: String,
    sequence: String,
    id: String,
  ) = """[{"title":"$title","sequence":"$sequence","id":"$id"}]"""

  private fun entity(
    id: String,
    author: String? = null,
    seriesId: String? = null,
    seriesJson: String? = null,
  ) = BookEntity(
    id = id,
    title = "Title $id",
    subtitle = null,
    author = author,
    narrator = null,
    year = null,
    abstract = null,
    publisher = null,
    duration = 0,
    libraryId = LIBRARY_ID,
    seriesJson = seriesJson,
    seriesNames = null,
    seriesId = seriesId,
    createdAt = 0L,
    updatedAt = 0L,
  )

  private fun stubGrouped(
    headers: List<GroupedEntry>,
    books: List<BookEntity>,
  ) {
    val byId = books.associateBy { it.id }
    val bySeries = books.filter { it.seriesId != null }.groupBy { it.seriesId }

    coEvery { bookDao.countRaw(any()) } returns headers.size
    coEvery { bookDao.fetchGroupedEntries(any()) } returns headers
    coEvery { bookDao.fetchBooksByIds(any()) } answers { firstArg<List<String>>().mapNotNull { byId[it] } }
    coEvery { bookDao.fetchBooksBySeriesIds(any()) } answers { firstArg<List<String>>().flatMap { bySeries[it].orEmpty() } }
  }

  @Test
  fun `empty library produces no entries`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 0

      assertTrue(repository.fetchLibraryGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null).items.isEmpty())
    }

  @Test
  fun `books of the same series collapse into a single series entry`() =
    runBlocking {
      stubGrouped(
        headers =
          listOf(
            GroupedEntry(groupKey = "ser-dune", seriesId = "ser-dune", bookCount = 4),
            GroupedEntry(groupKey = "s1", seriesId = null, bookCount = 1),
          ),
        books =
          listOf(
            entity("b1", author = "Frank Herbert", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "1", "ser-dune")),
            entity("b2", author = "Frank Herbert, Brian Herbert", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "2", "ser-dune")),
            entity("b3", author = "Frank Herbert", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "3", "ser-dune")),
            entity("b4", author = "Kevin Anderson", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "4", "ser-dune")),
            entity("s1", author = "Andy Weir"),
          ),
      )

      val entries = repository.fetchLibraryGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null).items

      assertEquals(2, entries.size)

      val series = entries[0] as LibraryEntry.SeriesEntry
      assertEquals("ser-dune", series.id)
      assertEquals("Dune", series.title)
      assertEquals("Frank Herbert, Brian Herbert, Kevin Anderson", series.author)
      assertEquals(4, series.bookCount)
      assertEquals(listOf("b1", "b2", "b3", "b4"), series.coverItemIds)

      val standalone = entries[1] as LibraryEntry.BookEntry
      assertEquals("s1", standalone.book.id)
    }

  @Test
  fun `series title falls back to series id when series json is missing`() =
    runBlocking {
      stubGrouped(
        headers = listOf(GroupedEntry(groupKey = "ser-x", seriesId = "ser-x", bookCount = 1)),
        books = listOf(entity("b1", seriesId = "ser-x", seriesJson = null)),
      )

      val series =
        repository
          .fetchLibraryGrouped(
            LIBRARY_ID,
            pageSize = 20,
            pageNumber = 0,
            libraryType = null,
          ).items
          .single() as LibraryEntry.SeriesEntry
      assertEquals("ser-x", series.title)
    }

  @Test
  fun `standalone books keep the page order`() =
    runBlocking {
      stubGrouped(
        headers =
          listOf(
            GroupedEntry(groupKey = "a", seriesId = null, bookCount = 1),
            GroupedEntry(groupKey = "b", seriesId = null, bookCount = 1),
            GroupedEntry(groupKey = "c", seriesId = null, bookCount = 1),
          ),
        books = listOf(entity("a"), entity("b"), entity("c")),
      )

      val entries = repository.fetchLibraryGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null).items
      assertEquals(
        listOf("a", "b", "c"),
        entries.map { (it as LibraryEntry.BookEntry).book.id },
      )
    }

  @Test
  fun `total reflects the number of groups, not books`() =
    runBlocking {
      stubGrouped(
        headers = listOf(GroupedEntry(groupKey = "ser", seriesId = "ser", bookCount = 5)),
        books = (1..5).map { entity("b$it", seriesId = "ser", seriesJson = seriesJson("Series", "$it", "ser")) },
      )

      val page = repository.fetchLibraryGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      assertEquals(1, page.totalItems)
      assertEquals(1, page.items.size)
    }

  @Test
  fun `fetchSeriesItems returns only books of the requested series`() =
    runBlocking {
      coEvery { bookDao.fetchCachedBooks(any()) } returns
        listOf(
          entity("b1", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "1", "ser-dune")),
          entity("b2", seriesId = "ser-dune", seriesJson = seriesJson("Dune", "2", "ser-dune")),
        )

      val books = repository.fetchSeriesItems(LIBRARY_ID, "ser-dune", libraryType = null)
      assertEquals(listOf("b1", "b2"), books.map { it.id })
    }

  @Test
  fun `series carries all cover ids and leaves capping to the view`() =
    runBlocking {
      stubGrouped(
        headers = listOf(GroupedEntry(groupKey = "ser", seriesId = "ser", bookCount = 5)),
        books = (1..5).map { entity("b$it", seriesId = "ser", seriesJson = seriesJson("Series", "$it", "ser")) },
      )

      val series = repository.fetchLibraryGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null).items.single()
      assertInstanceOf(LibraryEntry.SeriesEntry::class.java, series)
      assertEquals(listOf("b1", "b2", "b3", "b4", "b5"), (series as LibraryEntry.SeriesEntry).coverItemIds)
      assertEquals(5, series.bookCount)
    }

  @Test
  fun `maps author rows into paged author entries`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 2
      coEvery { bookDao.fetchNameGroupEntries(any()) } returns
        listOf(
          NameGroupEntry(name = "Andy Weir", bookCount = 1),
          NameGroupEntry(name = "Frank Herbert", bookCount = 2),
        )

      val page = repository.fetchAuthorsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      assertEquals(2, page.totalItems)
      assertEquals(2, page.items.size)

      val first = page.items[0] as LibraryEntry.AuthorEntry
      assertEquals("Andy Weir", first.id)
      assertEquals(1, first.bookCount)

      val second = page.items[1] as LibraryEntry.AuthorEntry
      assertEquals("Frank Herbert", second.id)
      assertEquals(2, second.bookCount)
    }

  @Test
  fun `maps genre and narrator rows into entries identified by name`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 1
      coEvery { bookDao.fetchNameGroupEntries(any()) } returns listOf(NameGroupEntry(name = "Fantasy", bookCount = 3))

      val genres = repository.fetchGenresGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      assertEquals(listOf(LibraryEntry.GenreEntry(id = "Fantasy", name = "Fantasy", bookCount = 3)), genres.items)

      val narrators = repository.fetchNarratorsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      assertEquals(listOf(LibraryEntry.NarratorEntry(id = "Fantasy", name = "Fantasy", bookCount = 3)), narrators.items)
    }

  @Test
  fun `author grouping hides completed books only for library type`() =
    runBlocking {
      every { preferences.getHideCompleted() } returns true
      val queries = mutableListOf<SupportSQLiteQuery>()
      coEvery { bookDao.countRaw(capture(queries)) } returns 0

      repository.fetchAuthorsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = LibraryType.LIBRARY)
      repository.fetchAuthorsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = LibraryType.PODCAST)

      assertTrue(queries[0].sql.contains("isFinished"))
      assertFalse(queries[1].sql.contains("isFinished"))
    }

  @Test
  fun `empty author grouping skips the page query`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 0

      val page = repository.fetchAuthorsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      assertEquals(0, page.totalItems)
      assertTrue(page.items.isEmpty())
      coVerify(exactly = 0) { bookDao.fetchNameGroupEntries(any()) }
    }

  @Test
  fun `fetchAuthorItems filters by author key in sql`() =
    runBlocking {
      val query = slot<SupportSQLiteQuery>()
      coEvery { bookDao.fetchCachedBooks(capture(query)) } returns
        listOf(
          entity("b1", author = "Frank Herbert"),
          entity("b3", author = "Frank Herbert, Brian Herbert"),
        )

      val books = repository.fetchAuthorItems(LIBRARY_ID, "Frank Herbert", libraryType = null)
      assertEquals(listOf("b1", "b3"), books.map { it.id })
      assertTrue(query.captured.sql.contains("WHERE libraryId = ?"))
      assertTrue(query.captured.sql.contains("instr(author, ',')"))
    }

  @Test
  fun `series items including finished skip the hide completed filter`() =
    runBlocking {
      every { preferences.getHideCompleted() } returns true
      val queries = mutableListOf<SupportSQLiteQuery>()
      coEvery { bookDao.fetchCachedBooks(capture(queries)) } returns emptyList()

      repository.fetchSeriesItems(LIBRARY_ID, "ser", libraryType = LibraryType.LIBRARY, includeFinished = true)
      repository.fetchSeriesItems(LIBRARY_ID, "ser", libraryType = LibraryType.LIBRARY)

      assertFalse(queries[0].sql.contains("isFinished"))
      assertTrue(queries[1].sql.contains("isFinished"))
    }

  @Test
  fun `series and author drill-down hide completed only for library type`() =
    runBlocking {
      every { preferences.getHideCompleted() } returns true
      val queries = mutableListOf<SupportSQLiteQuery>()
      coEvery { bookDao.fetchCachedBooks(capture(queries)) } returns emptyList()

      repository.fetchSeriesItems(LIBRARY_ID, "ser", libraryType = LibraryType.LIBRARY)
      repository.fetchSeriesItems(LIBRARY_ID, "ser", libraryType = LibraryType.PODCAST)
      repository.fetchAuthorItems(LIBRARY_ID, "author", libraryType = LibraryType.LIBRARY)
      repository.fetchAuthorItems(LIBRARY_ID, "author", libraryType = LibraryType.PODCAST)

      assertTrue(queries[0].sql.contains("isFinished"))
      assertFalse(queries[1].sql.contains("isFinished"))
      assertTrue(queries[2].sql.contains("isFinished"))
      assertFalse(queries[3].sql.contains("isFinished"))
    }

  @Test
  fun `provideBookCover delegates to properties`() {
    val file = java.io.File("cover.img")
    every { properties.provideBookCoverPath("book-1") } returns file

    assertEquals(file, repository.provideBookCover("book-1"))
  }

  @Test
  fun `provideAuthorCover delegates to properties`() {
    val file = java.io.File("author.img")
    every { properties.provideAuthorImagePath("Author") } returns file

    assertEquals(file, repository.provideAuthorCover("Author"))
  }

  @Test
  fun `removeBook deletes progress and the book when it exists`() =
    runBlocking {
      val book = entity("b1")
      coEvery { bookDao.fetchBook("b1") } returns book

      repository.removeBook("b1")

      coVerify { bookDao.deleteMediaProgress("b1") }
      coVerify { bookDao.deleteBook(book) }
    }

  @Test
  fun `removeBook does nothing when the book does not exist`() =
    runBlocking {
      coEvery { bookDao.fetchBook("missing") } returns null

      repository.removeBook("missing")

      coVerify(exactly = 0) { bookDao.deleteBook(any()) }
    }

  @Test
  fun `cacheBook delegates to the dao`() =
    runBlocking {
      val item =
        DetailedItem(
          id = "b1",
          title = "Title",
          subtitle = null,
          author = null,
          narrator = null,
          publisher = null,
          series = emptyList(),
          year = null,
          abstract = null,
          files = emptyList(),
          chapters = emptyList(),
          progress = null,
          libraryId = LIBRARY_ID,
          localProvided = false,
          createdAt = 0L,
          updatedAt = 0L,
        )

      repository.cacheBook(item, emptyList(), emptyList())

      coVerify { bookDao.upsertCachedBook(item, emptyList(), emptyList()) }
    }

  @Test
  fun `cacheBook stores the item in the canonical order with the progress translated`() =
    runBlocking {
      val playing =
        orderedItem(
          listOf(
            orderedChapter("c1", index = 1, publishedAt = 2L),
            orderedChapter("c0", index = 0, publishedAt = 1L),
          ),
          currentTime = 15.0,
        )
      val bookSlot = slot<DetailedItem>()
      coEvery { bookDao.upsertCachedBook(capture(bookSlot), any(), any()) } returns Unit

      repository.cacheBook(playing, emptyList(), emptyList())

      assertEquals(listOf("c0", "c1"), bookSlot.captured.chapters.map { it.id })
      assertEquals(listOf("f-c0", "f-c1"), bookSlot.captured.files.map { it.id })
      assertEquals(listOf(0.0, 10.0), bookSlot.captured.chapters.map { it.start })

      assertEquals(5.0, bookSlot.captured.progress?.currentTime)
    }

  @Test
  fun `syncProgress writes the canonical position and pins an overshoot to the end`() =
    runBlocking {
      val playing =
        orderedItem(
          listOf(
            orderedChapter("c1", index = 1, publishedAt = 2L),
            orderedChapter("c0", index = 0, publishedAt = 1L),
          ),
          currentTime = null,
        )
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.syncProgress(playing, PlaybackProgress(currentChapterTime = 5.0, currentTotalTime = 5.0))
      assertEquals(15.0, progressSlot.captured.currentTime)
      assertFalse(progressSlot.captured.isFinished)

      repository.syncProgress(playing, PlaybackProgress(currentChapterTime = 10.3, currentTotalTime = 20.3))
      assertEquals(20.0, progressSlot.captured.currentTime)
      assertTrue(progressSlot.captured.isFinished)

      repository.syncProgress(playing, PlaybackProgress(currentChapterTime = 9.9, currentTotalTime = 9.9))
      assertEquals(19.9, progressSlot.captured.currentTime, 1e-9)
      assertFalse(progressSlot.captured.isFinished)
    }

  private fun orderedChapter(
    id: String,
    index: Int,
    publishedAt: Long?,
  ) = PlayingChapter(
    id = id,
    title = id,
    start = 0.0,
    end = 10.0,
    duration = 10.0,
    available = true,
    podcastEpisodeState = null,
    index = index,
    publishedAt = publishedAt,
  )

  private fun orderedItem(
    chapters: List<PlayingChapter>,
    currentTime: Double?,
  ): DetailedItem {
    var accumulated = 0.0
    val bounded =
      chapters.map {
        val start = accumulated
        accumulated += it.duration
        it.copy(start = start, end = accumulated)
      }

    return DetailedItem(
      id = "b1",
      title = "Title",
      subtitle = null,
      author = null,
      narrator = null,
      publisher = null,
      series = emptyList(),
      year = null,
      abstract = null,
      files = bounded.map { BookFile(id = "f-${it.id}", name = it.id, duration = it.duration, size = 0, mimeType = "audio/mpeg") },
      chapters = bounded,
      progress = currentTime?.let { MediaProgress(currentTime = it, isFinished = false, lastUpdate = 1L) },
      libraryId = LIBRARY_ID,
      localProvided = false,
      createdAt = 0L,
      updatedAt = 0L,
      libraryType = LibraryType.PODCAST,
    )
  }

  @Test
  fun `provideCacheState by book id delegates to the dao`() {
    val flow = kotlinx.coroutines.flow.flowOf(true)
    every { bookDao.isBookCached("b1") } returns flow

    assertEquals(flow, repository.provideCacheState("b1"))
  }

  @Test
  fun `provideCacheState by book and chapter id delegates to the dao`() {
    val flow = kotlinx.coroutines.flow.flowOf(false)
    every { bookDao.isBookChapterCached("b1", "ch-1") } returns flow

    assertEquals(flow, repository.provideCacheState("b1", "ch-1"))
  }

  @Test
  fun `fetchCachedItems maps cached entries through the detailed converter`() =
    runBlocking {
      val cached = mockk<CachedBookEntity>(relaxed = true)
      val detailed = mockk<DetailedItem>()
      coEvery { bookDao.fetchCachedItems() } returns listOf(cached)
      every { cached.detailedBook.libraryId } returns LIBRARY_ID
      coEvery { cachedLibraryRepository.fetchLibraryTypes() } returns mapOf(LIBRARY_ID to LibraryType.LIBRARY)
      every {
        cachedBookEntityDetailedConverter.apply(
          entity = cached,
          libraryType = LibraryType.LIBRARY,
        )
      } returns detailed

      assertEquals(listOf(detailed), repository.fetchCachedItems())
    }

  @Test
  fun `fetchCachedItems with paging maps cached entries through the detailed converter`() =
    runBlocking {
      val cached = mockk<CachedBookEntity>(relaxed = true)
      val detailed = mockk<DetailedItem>()
      coEvery { bookDao.fetchCachedItems(pageSize = 20, pageNumber = 0) } returns listOf(cached)
      every { cached.detailedBook.libraryId } returns LIBRARY_ID
      coEvery { cachedLibraryRepository.fetchLibraryTypes() } returns mapOf(LIBRARY_ID to LibraryType.PODCAST)
      every {
        cachedBookEntityDetailedConverter.apply(
          entity = cached,
          libraryType = LibraryType.PODCAST,
        )
      } returns detailed

      assertEquals(listOf(detailed), repository.fetchCachedItems(pageSize = 20, pageNumber = 0))
    }

  @Test
  fun `fetchCachedItems falls back to the active library type when the library table misses the library`() =
    runBlocking {
      val cached = mockk<CachedBookEntity>(relaxed = true)
      val detailed = mockk<DetailedItem>()
      coEvery { bookDao.fetchCachedItems() } returns listOf(cached)
      every { cached.detailedBook.libraryId } returns LIBRARY_ID
      coEvery { cachedLibraryRepository.fetchLibraryTypes() } returns emptyMap()
      every { preferences.getPreferredLibrary() } returns Library(LIBRARY_ID, "Library", LibraryType.PODCAST)
      every {
        cachedBookEntityDetailedConverter.apply(
          entity = cached,
          libraryType = LibraryType.PODCAST,
        )
      } returns detailed

      assertEquals(listOf(detailed), repository.fetchCachedItems())
    }

  @Test
  fun `countCachedItems delegates to the dao`() =
    runBlocking {
      coEvery { bookDao.fetchCachedItemsCount() } returns 7

      assertEquals(7, repository.countCachedItems())
    }

  @Test
  fun `fetchLatestUpdate delegates to the dao`() =
    runBlocking {
      coEvery { bookDao.fetchLatestUpdate(LIBRARY_ID) } returns 12345L

      assertEquals(12345L, repository.fetchLatestUpdate(LIBRARY_ID))
    }

  @Test
  fun `countBooks delegates to the dao`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 3

      assertEquals(3, repository.countBooks(LIBRARY_ID, libraryType = null))
    }

  @Test
  fun `fetchBooks maps results through the converter respecting hideCompleted`() =
    runBlocking {
      every { preferences.getHideCompleted() } returns true
      coEvery { bookDao.fetchCachedBooks(any()) } returns listOf(entity("b1"), entity("b2"))

      val books = repository.fetchBooks(LIBRARY_ID, pageNumber = 0, pageSize = 20, libraryType = null)

      assertEquals(listOf("b1", "b2"), books.map { it.id })
    }

  @Test
  fun `searchBooks maps results through the converter`() =
    runBlocking {
      coEvery { bookDao.searchBooks(any()) } returns listOf(entity("b1"))

      val books = repository.searchBooks(LIBRARY_ID, "query", limit = 20)

      assertEquals(listOf("b1"), books.map { it.id })
    }

  @Test
  fun `fetchRecentBooks pairs each book with its own progress`() =
    runBlocking {
      val book1 = entity("b1")
      val book2 = entity("b2")
      coEvery { bookDao.fetchRecentlyListenedCachedBooks(libraryId = LIBRARY_ID) } returns listOf(book1, book2)
      coEvery { bookDao.fetchMediaProgress(listOf("b1", "b2")) } returns
        listOf(
          MediaProgressEntity(
            bookId = "b1",
            currentTime = 10.0,
            isFinished = false,
            lastUpdate = 100L,
          ),
        )
      val recent1 = mockk<RecentBook>()
      val recent2 = mockk<RecentBook>()
      every { cachedBookEntityRecentConverter.apply(book1, 100L to 10.0) } returns recent1
      every { cachedBookEntityRecentConverter.apply(book2, null) } returns recent2

      val result = repository.fetchRecentBooks(LIBRARY_ID)

      assertEquals(listOf(recent1, recent2), result)
    }

  @Test
  fun `fetchBook maps the cached entity through the detailed converter`() =
    runBlocking {
      val cached = mockk<CachedBookEntity>(relaxed = true)
      val detailed = mockk<DetailedItem>()
      coEvery { bookDao.fetchCachedBook("b1") } returns cached
      every { cached.detailedBook.libraryId } returns LIBRARY_ID
      coEvery { cachedLibraryRepository.fetchLibraryType(LIBRARY_ID) } returns LibraryType.LIBRARY
      every {
        cachedBookEntityDetailedConverter.apply(
          entity = cached,
          libraryType = LibraryType.LIBRARY,
        )
      } returns detailed

      assertEquals(detailed, repository.fetchBook("b1"))
    }

  @Test
  fun `fetchBook falls back to the active library type when the library table misses the library`() =
    runBlocking {
      val cached = mockk<CachedBookEntity>(relaxed = true)
      val detailed = mockk<DetailedItem>()
      coEvery { bookDao.fetchCachedBook("b1") } returns cached
      every { cached.detailedBook.libraryId } returns LIBRARY_ID
      coEvery { cachedLibraryRepository.fetchLibraryType(LIBRARY_ID) } returns null
      every { preferences.getPreferredLibrary() } returns Library(LIBRARY_ID, "Library", LibraryType.PODCAST)
      every {
        cachedBookEntityDetailedConverter.apply(
          entity = cached,
          libraryType = LibraryType.PODCAST,
        )
      } returns detailed

      assertEquals(detailed, repository.fetchBook("b1"))
    }

  @Test
  fun `fetchBook returns null when there is no cached entity`() =
    runBlocking {
      coEvery { bookDao.fetchCachedBook("missing") } returns null

      assertEquals(null, repository.fetchBook("missing"))
    }

  @Test
  fun `fetchMediaProgress maps the entity through the converter when present`() =
    runBlocking {
      val entity =
        MediaProgressEntity(
          bookId = "b1",
          currentTime = 5.0,
          isFinished = false,
          lastUpdate = 1L,
        )
      val progress = mockk<MediaProgress>()
      coEvery { bookDao.fetchMediaProgress("b1") } returns entity
      every { mediaProgressEntityConverter.apply(entity) } returns progress

      assertEquals(progress, repository.fetchMediaProgress("b1"))
    }

  @Test
  fun `fetchMediaProgress returns null when there is no stored progress`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns null

      assertEquals(null, repository.fetchMediaProgress("b1"))
    }

  @Test
  fun `syncProgress marks the item finished when total time matches the sum of chapter durations`() =
    runBlocking {
      val item =
        DetailedItem(
          id = "b1",
          title = "Title",
          subtitle = null,
          author = null,
          narrator = null,
          publisher = null,
          series = emptyList(),
          year = null,
          abstract = null,
          files = emptyList(),
          chapters =
            listOf(
              PlayingChapter(
                id = "c1",
                title = "Chapter 1",
                start = 0.0,
                end = 60.0,
                duration = 60.0,
                available = true,
                podcastEpisodeState = null,
              ),
            ),
          progress = null,
          libraryId = LIBRARY_ID,
          localProvided = false,
          createdAt = 0L,
          updatedAt = 0L,
        )
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.syncProgress(
        item,
        PlaybackProgress(currentChapterTime = 60.0, currentTotalTime = 60.0),
      )

      assertTrue(progressSlot.captured.isFinished)
      assertEquals("b1", progressSlot.captured.bookId)
      assertEquals(60.0, progressSlot.captured.currentTime)
    }

  @Test
  fun `syncProgress marks the item unfinished when total time is below the chapter sum`() =
    runBlocking {
      val item =
        DetailedItem(
          id = "b1",
          title = "Title",
          subtitle = null,
          author = null,
          narrator = null,
          publisher = null,
          series = emptyList(),
          year = null,
          abstract = null,
          files = emptyList(),
          chapters =
            listOf(
              PlayingChapter(
                id = "c1",
                title = "Chapter 1",
                start = 0.0,
                end = 60.0,
                duration = 60.0,
                available = true,
                podcastEpisodeState = null,
              ),
            ),
          progress = null,
          libraryId = LIBRARY_ID,
          localProvided = false,
          createdAt = 0L,
          updatedAt = 0L,
        )
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.syncProgress(
        item,
        PlaybackProgress(currentChapterTime = 30.0, currentTotalTime = 30.0),
      )

      assertFalse(progressSlot.captured.isFinished)
    }

  @Test
  fun `syncProgress clears a pending finished mark but keeps a pending unmark`() =
    runBlocking {
      val item = detailedItem("b1")
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 10.0, isFinished = true, lastUpdate = 1L, pendingFinished = true)
      repository.syncProgress(item, PlaybackProgress(currentChapterTime = 12.0, currentTotalTime = 12.0))
      assertEquals(null, progressSlot.captured.pendingFinished)

      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 10.0, isFinished = true, lastUpdate = 1L, pendingFinished = false)
      repository.syncProgress(item, PlaybackProgress(currentChapterTime = 12.0, currentTotalTime = 12.0))
      assertEquals(false, progressSlot.captured.pendingFinished)
    }

  @Test
  fun `setFinished true preserves the stored position`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 42.0, isFinished = false, lastUpdate = 1L)
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.setFinished(detailedItem("b1"), finished = true)

      assertTrue(progressSlot.captured.isFinished)
      assertEquals("b1", progressSlot.captured.bookId)
      assertEquals(42.0, progressSlot.captured.currentTime)
      assertTrue(progressSlot.captured.lastUpdate > 1L)
    }

  @Test
  fun `setFinished false keeps the player position and marks the export pending`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 42.0, isFinished = true, lastUpdate = 1L)
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.setFinished(detailedItem("b1"), finished = false, currentTime = 55.0)

      assertFalse(progressSlot.captured.isFinished)
      assertEquals(55.0, progressSlot.captured.currentTime)
      assertEquals(false, progressSlot.captured.pendingFinished)
      assertTrue(progressSlot.captured.lastUpdate > 1L)
    }

  @Test
  fun `setFinished false falls back to the stored position without a player position`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 42.0, isFinished = true, lastUpdate = 1L)
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.setFinished(detailedItem("b1"), finished = false)

      assertFalse(progressSlot.captured.isFinished)
      assertEquals(42.0, progressSlot.captured.currentTime)
    }

  @Test
  fun `setFinished true takes the fresher of the stored row and the item progress`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns
        MediaProgressEntity(bookId = "b1", currentTime = 100.0, isFinished = false, lastUpdate = 1L)
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository.setFinished(
        detailedItem("b1", progress = MediaProgress(currentTime = 300.0, isFinished = false, lastUpdate = 2L)),
        finished = true,
      )

      assertTrue(progressSlot.captured.isFinished)
      assertEquals(300.0, progressSlot.captured.currentTime)
      assertEquals(true, progressSlot.captured.pendingFinished)
    }

  @Test
  fun `setFinished true falls back to the item progress when no row is stored`() =
    runBlocking {
      coEvery { bookDao.fetchMediaProgress("b1") } returns null
      val progressSlot = slot<MediaProgressEntity>()
      coEvery { bookDao.upsertMediaProgress(capture(progressSlot)) } returns Unit

      repository
        .setFinished(detailedItem("b1", progress = MediaProgress(currentTime = 17.0, isFinished = false, lastUpdate = 1L)), finished = true)

      assertTrue(progressSlot.captured.isFinished)
      assertEquals(17.0, progressSlot.captured.currentTime)
    }

  private fun detailedItem(
    id: String,
    progress: MediaProgress? = null,
  ) = DetailedItem(
    id = id,
    title = "Title",
    subtitle = null,
    author = null,
    narrator = null,
    publisher = null,
    series = emptyList(),
    year = null,
    abstract = null,
    files = emptyList(),
    chapters = emptyList(),
    progress = progress,
    libraryId = LIBRARY_ID,
    localProvided = false,
    createdAt = 0L,
    updatedAt = 0L,
  )

  private fun member(
    playlistId: String,
    bookId: String,
    episodeId: String? = null,
    episodeTitle: String? = null,
    position: Int,
  ) = PlaylistMemberEntry(playlistId = playlistId, bookId = bookId, episodeId = episodeId, episodeTitle = episodeTitle, position = position)

  @Test
  fun `playlist grouping maps the cached rows into playlist entries`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 1
      coEvery { bookDao.fetchPlaylistGroupEntries(any()) } returns listOf(PlaylistGroupEntry(id = "pl-1", name = "Commute"))
      coEvery { bookDao.fetchPlaylistMemberEntries(any()) } returns
        listOf(
          member("pl-1", "p1", episodeId = "e1", episodeTitle = "Monday", position = 0),
          member("pl-1", "b2", position = 1),
          member("pl-1", "p1", episodeId = "e2", episodeTitle = "Tuesday", position = 2),
        )
      coEvery { bookDao.fetchBooksByIds(listOf("p1", "b2")) } returns listOf(entity("b2", author = "Andy Weir"), entity("p1"))

      val playlists = repository.fetchPlaylistsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)
      val commute = playlists.items.single() as LibraryEntry.PlaylistEntry

      assertEquals("Commute", commute.name)
      assertEquals(3, commute.itemCount)
      assertEquals(listOf("p1", "b2"), commute.coverItemIds)
      assertEquals(
        listOf(
          PlaylistItem.EpisodeItem(book = commute.items[0].book, episodeId = "e1", title = "Monday"),
          PlaylistItem.BookItem(commute.items[1].book),
          PlaylistItem.EpisodeItem(book = commute.items[2].book, episodeId = "e2", title = "Tuesday"),
        ),
        commute.items,
      )
      assertEquals(listOf("p1", "b2", "p1"), commute.items.map { it.book.id })
      assertEquals("Andy Weir", commute.items[1].book.author)
      assertEquals(1, playlists.totalItems)
    }

  @Test
  fun `empty playlist grouping skips the page query`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 0

      val playlists = repository.fetchPlaylistsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null)

      assertTrue(playlists.items.isEmpty())
      coVerify(exactly = 0) { bookDao.fetchPlaylistGroupEntries(any()) }
    }

  @Test
  fun `playlist grouping hides completed books only for library type`() =
    runBlocking {
      every { preferences.getHideCompleted() } returns true
      val queries = mutableListOf<SupportSQLiteQuery>()
      coEvery { bookDao.countRaw(capture(queries)) } returns 0

      repository.fetchPlaylistsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = LibraryType.LIBRARY)
      repository.fetchPlaylistsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = LibraryType.PODCAST)

      assertTrue(queries[0].sql.contains("isFinished"))
      assertFalse(queries[1].sql.contains("isFinished"))
    }

  @Test
  fun `playlist grouping without cached members yields a playlist without rows`() =
    runBlocking {
      coEvery { bookDao.countRaw(any()) } returns 1
      coEvery { bookDao.fetchPlaylistGroupEntries(any()) } returns listOf(PlaylistGroupEntry(id = "pl-1", name = "Commute"))
      coEvery { bookDao.fetchPlaylistMemberEntries(any()) } returns emptyList()

      val commute = repository.fetchPlaylistsGrouped(LIBRARY_ID, pageSize = 20, pageNumber = 0, libraryType = null).items.single()

      assertTrue((commute as LibraryEntry.PlaylistEntry).items.isEmpty())
    }

  companion object {
    private const val LIBRARY_ID = "lib-1"
  }
}
