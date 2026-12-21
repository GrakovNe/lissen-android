package org.grakovne.lissen.content.cache.persistent

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.grakovne.lissen.channel.common.MediaChannel
import org.grakovne.lissen.common.copyTo
import org.grakovne.lissen.content.cache.common.ensureSrgb
import org.grakovne.lissen.content.cache.common.findRelatedFiles
import org.grakovne.lissen.content.cache.common.withBlur
import org.grakovne.lissen.content.cache.persistent.api.CachedBookRepository
import org.grakovne.lissen.content.cache.persistent.api.CachedLibraryRepository
import org.grakovne.lissen.domain.BookFile
import org.grakovne.lissen.domain.BookPlaylist
import org.grakovne.lissen.domain.CacheStatus
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.DownloadOption
import org.grakovne.lissen.domain.PlayingChapter
import timber.log.Timber
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class ContentCachingManager
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val bookRepository: CachedBookRepository,
    private val libraryRepository: CachedLibraryRepository,
    private val properties: OfflineBookStorageProperties,
    private val registry: CachingSessionRegistry,
    private val progress: ContentCachingProgress,
  ) {
    fun cacheMediaItem(
      mediaItem: DetailedItem,
      option: DownloadOption,
      channel: MediaChannel,
      currentTotalPosition: Double,
    ) = flow {
      Timber.d("Caching media item ${mediaItem.id}: option=$option, position=${currentTotalPosition.toInt()}s")
      val context = coroutineContext

      val requestedChapters =
        calculateRequestedChapters(
          book = mediaItem,
          option = option,
          currentTotalPosition = currentTotalPosition,
        )

      // compare by id: the cached item is canonical, while the playing one may be reordered with different bounds
      val existingChapterIds =
        bookRepository
          .fetchBook(bookId = mediaItem.id)
          ?.chapters
          ?.filter { it.available }
          ?.map { it.id }
          ?.toSet()
          ?: emptySet()

      val cachingChapters = requestedChapters.filterNot { it.id in existingChapterIds }

      val requestedFiles = findRequestedFiles(mediaItem, cachingChapters)

      if (requestedFiles.isEmpty()) {
        emit(CacheState(CacheStatus.Completed))
        return@flow
      }

      emit(CacheState(CacheStatus.Caching))

      val mediaCachingResult =
        cacheBookMedia(
          mediaItem.id,
          requestedFiles,
          channel,
        ) { withContext(context) { emit(CacheState(CacheStatus.Caching, it)) } }

      // cover, author images and libraries are incidental: their failure must not wipe downloaded audio
      cacheBookCover(mediaItem, channel)
      cacheAuthorImages(mediaItem, channel)
      cacheLibraries(channel)

      if (mediaCachingResult.status == CacheStatus.Completed) {
        cacheBookInfo(mediaItem, channel, requestedChapters)
        emit(CacheState(CacheStatus.Completed))
      } else {
        // keep files a cached chapter still needs; never write a zero-chapter book row
        val protectedFileIds =
          findRequestedFiles(
            mediaItem,
            mediaItem.chapters.filter { it.id in existingChapterIds },
          ).mapTo(mutableSetOf()) { it.id }

        deleteChapterFiles(mediaItem, cachingChapters, protectedFileIds)
        emit(CacheState(CacheStatus.Error))
      }
    }

    suspend fun dropCache(
      item: DetailedItem,
      chapter: PlayingChapter,
    ) {
      Timber.d("Dropping cache for ${item.id}, chapter=${chapter.id}")

      val cachedBook = bookRepository.fetchBook(item.id)

      // a file shared with a remaining cached chapter must survive the drop
      val remainingCachedChapters =
        cachedBook
          ?.chapters
          ?.filter { it.available && it.id != chapter.id }
          .orEmpty()

      val protectedFileIds =
        findRequestedFiles(cachedBook ?: item, remainingCachedChapters).mapTo(mutableSetOf()) { it.id }

      bookRepository
        .cacheBook(
          book = item,
          fetchedChapters = emptyList(),
          droppedChapters = listOf(chapter),
        )

      deleteChapterFiles(item, listOf(chapter), protectedFileIds)
    }

    private suspend fun deleteChapterFiles(
      item: DetailedItem,
      chapters: List<PlayingChapter>,
      skipFileIds: Set<String> = emptySet(),
    ) {
      findRequestedFiles(item, chapters)
        .filterNot { it.id in skipFileIds }
        .forEach { file ->
          val binaryContent = properties.provideMediaCachePatch(item.id, file.id)

          if (binaryContent.exists()) {
            binaryContent.delete()
          }
        }
    }

    suspend fun dropCache(itemId: String) {
      Timber.d("Dropping full cache for $itemId")
      bookRepository.removeBook(itemId)

      val cachedContent: File = properties.provideBookCache(itemId)

      if (cachedContent.exists()) {
        cachedContent.deleteRecursively()
      }
    }

    suspend fun dropAllCache() {
      Timber.d("Dropping all cache")

      registry
        .cancelAll()
        .forEach { progress.emit(it, CacheState(CacheStatus.Idle)) }

      bookRepository.dropCache()

      withContext(Dispatchers.IO) {
        val storage = properties.provideActiveStorage()

        if (storage.exists() && storage.deleteRecursively().not()) {
          Timber.e("Unable to fully remove media cache at $storage")
        }
      }
    }

    fun hasMetadataCached(mediaItemId: String) = bookRepository.provideCacheState(mediaItemId)

    fun hasMetadataCached(
      mediaItemId: String,
      chapterId: String,
    ) = bookRepository.provideCacheState(mediaItemId, chapterId)

    fun provideCachedChapterIds(mediaItemId: String) = bookRepository.provideCachedChapterIds(mediaItemId)

    private suspend fun cacheBookMedia(
      bookId: String,
      files: List<BookFile>,
      channel: MediaChannel,
      onProgress: suspend (Double) -> Unit,
    ): CacheState =
      withContext(Dispatchers.IO) {
        val client =
          channel.provideDownloadClient()
            ?: run {
              Timber.e("Unable to cache media content for $bookId: no download client available")
              return@withContext CacheState(CacheStatus.Error)
            }

        val totalFileSize = files.mapNotNull { it.size }.sum()
        val reportingSizeThreshold = totalFileSize / 100.0
        var fetchedFileSize = 0.0

        files.forEach { file ->
          val uri = channel.provideFileUri(bookId, file.id)
          val request = Request.Builder().url(uri.toString()).build()
          val response =
            try {
              client.newCall(request).execute()
            } catch (ex: IOException) {
              Timber.e("Unable to cache media content for $bookId due to: ${ex.message}")
              return@withContext CacheState(CacheStatus.Error)
            }

          if (!response.isSuccessful) {
            Timber.e("Unable to cache media content: $response")
            response.close()
            return@withContext CacheState(CacheStatus.Error)
          }

          val body = response.body
          val dest = properties.provideMediaCachePatch(bookId, file.id)
          val tempDest = File(dest.parent, "${dest.name}.tmp")
          dest.parentFile?.mkdirs()

          try {
            tempDest.outputStream().use { output ->
              body.byteStream().use { input ->
                var lastReportedSize = 0.0
                input.copyTo(output) {
                  fetchedFileSize += it

                  if (totalFileSize > 0 && fetchedFileSize - lastReportedSize >= reportingSizeThreshold) {
                    lastReportedSize = fetchedFileSize
                    onProgress(fetchedFileSize / totalFileSize.toDouble())
                  }
                }
              }
            }
            if (!tempDest.renameTo(dest)) {
              return@withContext CacheState(CacheStatus.Error)
            }
          } catch (ex: Exception) {
            Timber.e("Unable to cache media file ${file.id} for $bookId due to: ${ex.message}")
            return@withContext CacheState(CacheStatus.Error)
          } finally {
            tempDest.delete()
          }
        }

        CacheState(CacheStatus.Completed)
      }

    private suspend fun cacheBookCover(
      book: DetailedItem,
      channel: MediaChannel,
    ): CacheState {
      val file = properties.provideBookCoverPath(book.id)

      return withContext(Dispatchers.IO) {
        channel
          .fetchBookCover(book.id)
          .fold(
            onSuccess = { cover ->
              try {
                val blurred = cover.withBlur(context)
                blurred.copyTo(file, overwrite = true).ensureSrgb()
                if (blurred != cover) blurred.delete()
                cover.delete()
              } catch (ex: Exception) {
                Timber.e("Unable to cache cover for ${book.id} due to: ${ex.message}")
              }
              CacheState(CacheStatus.Completed)
            },
            onFailure = {
              CacheState(CacheStatus.Completed)
            },
          )
      }
    }

    private suspend fun cacheAuthorImages(
      book: DetailedItem,
      channel: MediaChannel,
    ): CacheState =
      withContext(Dispatchers.IO) {
        book.authors.forEach { author ->
          channel
            .fetchAuthorCover(author.id)
            .fold(
              onSuccess = { image ->
                try {
                  val dest = properties.provideAuthorImagePath(author.name)
                  dest.parentFile?.mkdirs()
                  val blurred = image.withBlur(context)
                  blurred.copyTo(dest, overwrite = true).ensureSrgb()
                  if (blurred != image) blurred.delete()
                  image.delete()
                } catch (ex: Exception) {
                  Timber.e("Unable to cache author image for ${author.name} due to: ${ex.message}")
                }
              },
              onFailure = {
              },
            )
        }

        CacheState(CacheStatus.Completed)
      }

    private suspend fun cacheBookInfo(
      book: DetailedItem,
      channel: MediaChannel,
      fetchedChapters: List<PlayingChapter>,
    ): CacheState {
      // Playlists are only needed by the local cache (grouping); fetchBook deliberately
      // skips them, so resolve them here, only for books actually being cached.
      // Incidental like the cover: a failure here must not lose the downloaded audio.
      val withPlaylists =
        book.libraryId
          ?.let { fetchItemPlaylists(channel, it, book.id) }
          ?.let { book.copy(playlists = it) }
          ?: book

      return bookRepository
        .cacheBook(withPlaylists, fetchedChapters, emptyList())
        .let { CacheState(CacheStatus.Completed) }
    }

    private suspend fun fetchItemPlaylists(
      channel: MediaChannel,
      libraryId: String,
      itemId: String,
    ): List<BookPlaylist>? =
      try {
        channel.fetchItemPlaylists(libraryId, itemId)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Timber.w("Unable to fetch playlists for $itemId: ${e.message}")
        null
      }

    private suspend fun cacheLibraries(channel: MediaChannel): CacheState =
      channel
        .fetchLibraries()
        .foldAsync(
          onSuccess = {
            libraryRepository.cacheLibraries(it)
            CacheState(CacheStatus.Completed)
          },
          onFailure = {
            Timber.w("Unable to refresh libraries during caching: ${it.code}")
            CacheState(CacheStatus.Error)
          },
        )

    private fun findRequestedFiles(
      book: DetailedItem,
      requestedChapters: List<PlayingChapter>,
    ): List<BookFile> =
      requestedChapters
        .flatMap { findRelatedFiles(it, book.files) }
        .distinctBy { it.id }
  }
