package org.grakovne.lissen.playback

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.LibraryOrderingConfiguration
import org.grakovne.lissen.common.LibraryOrderingDirection
import org.grakovne.lissen.common.LibraryOrderingOption
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.cache.persistent.LocalCacheRepository
import org.grakovne.lissen.domain.Book
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.PagedItems
import org.grakovne.lissen.domain.PlayingChapter
import org.grakovne.lissen.domain.RecentBook
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.persistence.preferences.PlaybackPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@UnstableApi
@RunWith(AndroidJUnit4::class)
class MediaLibraryTreeTest {
  private lateinit var context: Context
  private lateinit var playbackPreferences: PlaybackPreferences
  private lateinit var libraryPreferences: LibraryPreferences
  private lateinit var localCacheRepository: LocalCacheRepository
  private lateinit var lissenMediaProvider: LissenMediaProvider
  private lateinit var tree: MediaLibraryTree
  private lateinit var session: MediaLibraryService.MediaLibrarySession

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    playbackPreferences = mockk(relaxed = true)
    libraryPreferences = mockk(relaxed = true)
    localCacheRepository = mockk(relaxed = true)
    lissenMediaProvider = mockk(relaxed = true)
    session = mockk(relaxed = true)

    every { playbackPreferences.getPlayingItem() } returns null
    every { libraryPreferences.getPreferredLibrary() } returns null
    every { libraryPreferences.getPreferredLibraryType() } returns LibraryType.LIBRARY

    coEvery { lissenMediaProvider.fetchLibraries() } returns
      OperationResult.Error(OperationError.InternalError)
    coEvery { lissenMediaProvider.fetchLibrary(any()) } returns
      OperationResult.Error(OperationError.InternalError)
    coEvery { lissenMediaProvider.fetchRecentListenedBooks(any()) } returns
      OperationResult.Error(OperationError.InternalError)
    coEvery { lissenMediaProvider.fetchBooks(any(), any(), any(), any(), any()) } returns
      OperationResult.Error(OperationError.InternalError)
    coEvery { localCacheRepository.fetchDetailedItems(any(), any()) } returns
      OperationResult.Error(OperationError.InternalError)
    tree = MediaLibraryTree(context, playbackPreferences, libraryPreferences, localCacheRepository, lissenMediaProvider)
  }

  @Test
  fun getRootItem_hasRootMediaId() {
    val result = tree.getRootItem().get()
    assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
    assertEquals("root", result.value!!.mediaId)
  }

  @Test
  fun getRootItem_isBrowsableAndNotPlayable() {
    val item = tree.getRootItem().get().value!!
    assertTrue(item.mediaMetadata.isBrowsable == true)
    assertTrue(item.mediaMetadata.isPlayable == false)
  }

  @Test
  fun getChildren_root_returnsFourChildren() =
    runBlocking {
      val result = tree.getChildren("root", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(4, result.value!!.size)
    }

  @Test
  fun getChildren_offlineRoot_returnsOneChild() {
    every { libraryPreferences.isForceCache() } returns true
    runBlocking {
      val result = tree.getChildren("root", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(1, result.value!!.size)
      assertEquals("root/downloads", result.value!![0].mediaId)
    }
  }

  @Test
  fun getChildren_recent_fetchThrows_keepsTreeUsable() =
    runBlocking {
      val realTree =
        MediaLibraryTree(context, playbackPreferences, libraryPreferences, localCacheRepository, lissenMediaProvider)
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-1", "My Book")
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } throws RuntimeException("boom")

      realTree.getChildren("root/recent", 0, 100, session).get()
      Thread.sleep(1000)

      val result = realTree.getChildren("root", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(4, result.value!!.size)
    }

  @Test
  fun getChildren_recent_fetchThrows_laterFetchStillRuns() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-1", "My Book")
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } throws RuntimeException("boom") andThen
        OperationResult.Success(listOf(makeRecentBook("r-1", "Recent One")))

      tree.getChildren("root/recent", 0, 100, session).get()

      assertEquals(
        listOf("book-1", "r-1").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) },
        awaitRecentIds("book-1", "r-1"),
      )
    }

  @Test
  fun getChildren_recent_playingItemChanged_dropsStaleCache() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-1", "My Book")
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } returns
        OperationResult.Success(listOf(makeRecentBook("r-1", "Recent One")))

      assertEquals(
        listOf("book-1", "r-1").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) },
        awaitRecentIds("book-1", "r-1"),
      )

      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-2", "Other Book")

      assertEquals(
        listOf("book-2", "r-1").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) },
        awaitRecentIds("book-2", "r-1"),
      )
    }

  @Test
  fun getChildren_root_hasExpectedChildIds() =
    runBlocking {
      val ids =
        tree
          .getChildren("root", 0, 100, session)
          .get()
          .value!!
          .map { it.mediaId }
          .toSet()
      assertEquals(
        setOf("root/recent", "root/new", "root/library", "root/downloads"),
        ids,
      )
    }

  @Test
  fun getChildren_root_allChildrenAreBrowsable() =
    runBlocking {
      val children = tree.getChildren("root", 0, 100, session).get().value!!
      assertTrue(children.all { it.mediaMetadata.isBrowsable == true })
      assertTrue(children.all { it.mediaMetadata.isPlayable == false })
    }

  @Test
  fun getChildren_recent_returnsEmptyWhenNoPlayingBook() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns null
      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_recent_returnsOneItemWhenPlayingBookSet() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-1", "My Book")
      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      val item = result.value!!.first()
      assertEquals(MediaLibraryTree.bookPath("book-1", LibraryType.LIBRARY), item.mediaId)
      assertEquals("My Book", item.mediaMetadata.title)
    }

  @Test
  fun getChildren_recent_returnsEmptyWhenNoLibraryConfigured() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns null
      every { libraryPreferences.getPreferredLibrary() } returns null
      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_recent_returnsEmptyWhenProviderFails() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns null
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } returns
        OperationResult.Error(OperationError.NetworkError)
      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_recent_returnsBookItems() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("book-1", "My Book")
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchLibrary("lib-1") } returns
        OperationResult.Success(makeLibrary("lib-1"))
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } returns
        OperationResult.Success(
          listOf(
            makeRecentBook("r-1", "Recent One"),
            makeRecentBook("r-2", "Recent Two"),
          ),
        )

      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(1, result.value!!.size)
      val expectedIds = listOf("book-1").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids = result.value!!.map { it.mediaId }
      assertEquals(expectedIds, ids)

      val expectedIds2 = listOf("book-1", "r-1", "r-2").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids2 = awaitRecentIds("book-1", "r-1", "r-2")
      assertEquals(expectedIds2, ids2)
    }

  @Test
  fun getChildren_recent_mergesBookItems() =
    runBlocking {
      every { playbackPreferences.getPlayingItem() } returns makeDetailedItem("r-1", "Recent One")
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchLibrary("lib-1") } returns
        OperationResult.Success(makeLibrary("lib-1"))
      coEvery { lissenMediaProvider.fetchRecentListenedBooks("lib-1") } returns
        OperationResult.Success(
          listOf(
            makeRecentBook("r-1", "Recent One"),
            makeRecentBook("r-2", "Recent Two"),
          ),
        )
      val result = tree.getChildren("root/recent", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(1, result.value!!.size)
      val expectedIds = listOf("r-1").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids = result.value!!.map { it.mediaId }
      assertEquals(expectedIds, ids)

      val expectedIds2 = listOf("r-1", "r-2").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids2 = awaitRecentIds("r-1", "r-2")
      assertEquals(expectedIds2, ids2)
    }

  @Test
  fun getChildren_new_returnsEmptyWhenNoLibraryConfigured() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns null
      val result = tree.getChildren("root/new", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_new_returnsEmptyWhenProviderFails() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchBooks("lib-1", any(), any(), null, LibraryType.LIBRARY, any()) } returns
        OperationResult.Error(OperationError.NetworkError)
      val result = tree.getChildren("root/new", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_new_returnsBooksOrderedByRecentlyAdded() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchBooks("lib-1", any(), any(), null, LibraryType.LIBRARY, any()) } returns
        OperationResult.Success(
          PagedItems(
            items =
              listOf(
                makeBook("n-1", "Newest Book"),
                makeBook("n-2", "Newer Book"),
              ),
            currentPage = 0,
            totalItems = 2,
          ),
        )
      val result = tree.getChildren("root/new", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      val expectedIds = listOf("n-1", "n-2").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      assertEquals(expectedIds, result.value!!.map { it.mediaId })
      coVerify {
        lissenMediaProvider.fetchBooks(
          "lib-1",
          any(),
          any(),
          null,
          LibraryType.LIBRARY,
          LibraryOrderingConfiguration(LibraryOrderingOption.CREATED_AT, LibraryOrderingDirection.DESCENDING),
        )
      }
    }

  @Test
  fun getChildren_new_usesPreferredLibraryType() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns
        Library(id = "pod-1", title = "Podcasts", type = LibraryType.PODCAST)
      coEvery { lissenMediaProvider.fetchBooks("pod-1", any(), any(), null, LibraryType.PODCAST, any()) } returns
        OperationResult.Success(
          PagedItems(
            items = listOf(makeBook("e-1", "Fresh Episode")),
            currentPage = 0,
            totalItems = 1,
          ),
        )
      val result = tree.getChildren("root/new", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(
        listOf(MediaLibraryTree.bookPath("e-1", LibraryType.PODCAST)),
        result.value!!.map { it.mediaId },
      )
    }

  @Test
  fun getChildren_new_passesPaginationToProvider() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.fetchBooks("lib-1", any(), any(), null, LibraryType.LIBRARY, any()) } returns
        OperationResult.Success(
          PagedItems(
            items = listOf(makeBook("n-1", "Newest Book")),
            currentPage = 2,
            totalItems = 250,
          ),
        )
      tree.getChildren("root/new", 2, 50, session).get()
      coVerify(exactly = 1) {
        lissenMediaProvider.fetchBooks("lib-1", 50, 2, null, LibraryType.LIBRARY, any())
      }
    }

  @Test
  fun getChildren_new_offlineRoot_returnsError() =
    runBlocking {
      every { libraryPreferences.isForceCache() } returns true
      val result = tree.getChildren("root/new", 0, 100, session).get()
      assertTrue(result.resultCode != SessionResult.RESULT_SUCCESS)
    }

  @Test
  fun getChildren_library_returnsEmptyWhenProviderFails() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchLibraries() } returns
        OperationResult.Error(OperationError.NetworkError)
      val result = tree.getChildren("root/library", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_library_returnsLibraryFolders() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchLibraries() } returns
        OperationResult.Success(
          listOf(
            makeLibrary("lib-1"),
            makeLibrary("lib-2"),
          ),
        )
      val result = tree.getChildren("root/library", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(2, result.value!!.size)
    }

  @Test
  fun getChildren_nestedLibrary_returnsBooksFromLibrary() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchLibraries() } returns
        OperationResult.Success(listOf(makeLibrary("lib-1")))
      coEvery { lissenMediaProvider.fetchLibrary("lib-1") } returns
        OperationResult.Success(makeLibrary("lib-1"))
      coEvery { lissenMediaProvider.fetchBooks("lib-1", any(), any(), any(), LibraryType.LIBRARY) } returns
        OperationResult.Success(
          PagedItems(
            items =
              listOf(
                makeBook("book-1", "Book One"),
                makeBook("book-2", "Book Two"),
              ),
            currentPage = 0,
            totalItems = 2,
          ),
        )
      val result = tree.getChildren("root/library/lib-1/titles", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(2, result.value!!.size)
      val expectedIds = listOf("book-1", "book-2").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids = result.value!!.map { it.mediaId }
      assertEquals(expectedIds, ids)
    }

  @Test
  fun getChildren_unknownLibrary_returnsError() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchLibraries() } returns
        OperationResult.Success(emptyList())
      val result = tree.getChildren("root/library/unknown-lib", 0, 100, session).get()
      assertTrue(result.resultCode != SessionResult.RESULT_SUCCESS)
    }

  @Test
  fun getChildren_downloads_returnsEmptyWhenRepositoryFails() =
    runBlocking {
      coEvery { localCacheRepository.fetchDetailedItems(any(), any()) } returns
        OperationResult.Error(OperationError.InternalError)
      val result = tree.getChildren("root/downloads", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertTrue(result.value!!.isEmpty())
    }

  @Test
  fun getChildren_downloads_returnsDownloadedBooks() =
    runBlocking {
      coEvery { localCacheRepository.fetchDetailedItems(any(), any()) } returns
        OperationResult.Success(
          PagedItems(
            items =
              listOf(
                makeDetailedItem("d-1", "Downloaded Book"),
                makeDetailedItem("d-2", "Another Download"),
              ),
            currentPage = 0,
            totalItems = 2,
          ),
        )
      val result = tree.getChildren("root/downloads", 0, 100, session).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertEquals(2, result.value!!.size)
      val expectedIds = listOf("d-1", "d-2").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids = result.value!!.map { it.mediaId }
      assertEquals(expectedIds, ids)
    }

  @Test
  fun getChildren_invalidPaths_returnError() =
    runBlocking {
      val result1 = tree.getChildren("invalid/path", 0, 100, session).get()
      assertTrue(result1.resultCode != SessionResult.RESULT_SUCCESS)
      val result2 = tree.getChildren("root/nonexistent", 0, 100, session).get()
      assertTrue(result2.resultCode != SessionResult.RESULT_SUCCESS)
      val result3 = tree.getChildren("root/library/invalid-id", 0, 100, session).get()
      assertTrue(result3.resultCode != SessionResult.RESULT_SUCCESS)
    }

  @Test
  fun getItem_root_returnsRootItem() =
    runBlocking {
      listOf("root", "root/recent", "root/new", "root/library", "root/downloads").forEach { path ->
        val item = tree.getItem(path).get()
        assertEquals(SessionResult.RESULT_SUCCESS, item.resultCode)
        assertEquals(path, item.value!!.mediaId)
        assertTrue(item.value!!.mediaMetadata.isPlayable == false)
        assertTrue(item.value!!.mediaMetadata.isBrowsable == true)
      }
    }

  @Test
  fun getItem_bookPath_returnsBookItem() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchBook("book-1") } returns
        OperationResult.Success(makeDetailedItem("book-1", "The Book"))
      val result = tree.getItem(MediaLibraryTree.bookPath("book-1")).get()
      assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
      assertNotNull(result.value)
      assertEquals(MediaLibraryTree.bookPath("book-1", LibraryType.LIBRARY), result.value!!.mediaId)
      assertTrue(result.value!!.mediaMetadata.isPlayable == true)
      assertTrue(result.value!!.mediaMetadata.isBrowsable == false)
    }

  @Test
  fun getItem_bookPath_returnsErrorWhenBookNotFound() =
    runBlocking {
      coEvery { lissenMediaProvider.fetchBook("missing-id") } returns
        OperationResult.Error(OperationError.NotFoundError)
      val result = tree.getItem(MediaLibraryTree.bookPath("missing-id")).get()
      assertTrue(result.resultCode != SessionResult.RESULT_SUCCESS)
    }

  @Test
  fun searchBooks_returnsEmptyWhenNoLibraryConfigured() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns null
      val results = tree.searchBooks("audiobook").get()
      assertTrue(results.isEmpty())
    }

  @Test
  fun searchBooks_returnsEmptyWhenProviderFails() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.searchBooks("lib-1", "audiobook", any()) } returns
        OperationResult.Error(OperationError.NetworkError)
      val results = tree.searchBooks("audiobook").get()
      assertTrue(results.isEmpty())
    }

  @Test
  fun searchBooks_returnsMatchingBooks() =
    runBlocking {
      every { libraryPreferences.getPreferredLibrary() } returns makeLibrary("lib-1")
      coEvery { lissenMediaProvider.searchBooks("lib-1", "dune", any()) } returns
        OperationResult.Success(
          listOf(
            makeBook("book-1", "Dune"),
            makeBook("book-2", "Dune Messiah"),
          ),
        )
      coEvery {
        lissenMediaProvider.searchBooksByAuthors("lib-1", "dune", any(), setOf("book-1", "book-2"))
      } returns OperationResult.Success(listOf(makeBook("book-3", "Children of Dune")))
      val result = tree.searchBooks("dune").get()
      assertEquals(3, result.size)
      val expectedIds = listOf("book-1", "book-2", "book-3").map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
      val ids = result.map { it.mediaId }
      assertEquals(expectedIds, ids)
    }

  private fun makeLibrary(id: String) = Library(id = id, title = "Library $id", type = LibraryType.LIBRARY)

  private suspend fun awaitRecentIds(vararg bookIds: String): List<String> {
    val expectedIds = bookIds.map { MediaLibraryTree.bookPath(it, LibraryType.LIBRARY) }
    return withTimeout(5_000) {
      while (true) {
        val result = tree.getChildren("root/recent", 0, 100, session).get()
        val actualIds = result.value!!.map { it.mediaId }
        if (actualIds == expectedIds) return@withTimeout actualIds
        delay(10)
      }
      error("Unreachable")
    }
  }

  private fun makeRecentBook(
    id: String,
    title: String,
  ) = RecentBook(
    id = id,
    title = title,
    subtitle = null,
    author = "Author",
    listenedPercentage = 0,
    listenedLastUpdate = null,
  )

  private fun makeBook(
    id: String,
    title: String,
  ) = Book(
    id = id,
    title = title,
    subtitle = null,
    series = null,
    author = "Author",
  )

  private fun makeDetailedItem(
    id: String,
    title: String,
  ) = DetailedItem(
    id = id,
    title = title,
    subtitle = null,
    author = "Author",
    narrator = null,
    publisher = null,
    series = emptyList(),
    year = null,
    abstract = null,
    files =
      listOf(
        BookFile(id = "f-1", name = "chapter.mp3", duration = 100.0, size = null, mimeType = "audio/mpeg"),
      ),
    chapters =
      listOf(
        PlayingChapter(
          available = true,
          podcastEpisodeState = null,
          duration = 100.0,
          start = 0.0,
          end = 100.0,
          title = "Chapter 1",
          id = "c-1",
        ),
      ),
    progress = null,
    libraryId = "lib-1",
    localProvided = false,
    createdAt = 0L,
    updatedAt = 0L,
    libraryType = LibraryType.LIBRARY,
  )
}
