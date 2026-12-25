package org.grakovne.lissen.playback

import androidx.annotation.VisibleForTesting
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.common.EpisodeOrderingConfiguration
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.content.ordering.ReorderPlanner
import org.grakovne.lissen.domain.Bookmark
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.DetailedItem.Companion.same
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.LibraryType
import org.grakovne.lissen.domain.MediaProgress
import org.grakovne.lissen.domain.TimerOption
import org.grakovne.lissen.persistence.preferences.PlaybackPreferences
import org.grakovne.lissen.playback.autoskip.AutoSkipPreferences
import org.grakovne.lissen.playback.autoskip.PlaybackSteps
import org.grakovne.lissen.playback.service.DefaultTimerActivator
import org.grakovne.lissen.playback.service.PlaybackSynchronizationService
import org.grakovne.lissen.playback.service.SyncStateStore
import org.grakovne.lissen.playback.service.calculateChapterIndex
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@UnstableApi
@Singleton
class MediaRepository
  @Inject
  constructor(
    private val preferences: PlaybackPreferences,
    private val autoSkipPreferences: AutoSkipPreferences,
    private val mediaChannel: LissenMediaProvider,
    private val eventBus: PlaybackEventBus,
    private val defaultTimerActivator: DefaultTimerActivator,
    private val player: PlayerConnection,
    private val mainThread: MainThread,
    private val steps: PlaybackSteps,
    private val syncState: SyncStateStore,
    private val syncService: PlaybackSynchronizationService,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _timerOption = MutableStateFlow<TimerOption?>(null)
    val timerOption: StateFlow<TimerOption?> = _timerOption.asStateFlow()

    // the chapter a chapters timer must reach, by id so reordering the book does not move it;
    // re-arms keep it, only a fresh choice or an explicit chapter pick moves it
    private var timerTargetChapterId: String? = null
    private var retargetChaptersTimer = false

    private val _timerRemaining = MutableStateFlow<Long?>(null)
    val timerRemaining: StateFlow<Long?> = _timerRemaining.asStateFlow()

    private var playWhenReady = false
    private val _isPlaybackReady = MutableStateFlow(false)
    val isPlaybackReady: StateFlow<Boolean> = _isPlaybackReady.asStateFlow()

    private val _totalPosition = MutableStateFlow(0.0)
    val totalPosition: StateFlow<Double> = _totalPosition.asStateFlow()

    private val _playingBook = MutableStateFlow<DetailedItem?>(null)
    val playingBook: StateFlow<DetailedItem?> = _playingBook.asStateFlow()

    private val _finishedBook = MutableStateFlow<DetailedItem?>(null)
    val finishedBook: StateFlow<DetailedItem?> = _finishedBook.asStateFlow()

    private val _playbackResumptions = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    /**
     * One value per finished session playback resumption: true when it produced a queue to play,
     * false when it failed. A failed resumption plays nothing and raises no player error.
     */
    val playbackResumptions: SharedFlow<Boolean> = _playbackResumptions.asSharedFlow()

    private val _mediaPreparingError = MutableStateFlow(false)
    val mediaPreparingError: StateFlow<Boolean> = _mediaPreparingError.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(preferences.getPlaybackSpeed())
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _currentChapterIndex = MutableStateFlow(0)
    val currentChapterIndex: StateFlow<Int> = _currentChapterIndex.asStateFlow()

    private val _currentChapterPosition = MutableStateFlow(0.0)
    val currentChapterPosition: StateFlow<Double> = _currentChapterPosition.asStateFlow()

    private val _currentChapterDuration = MutableStateFlow(0.0)
    val currentChapterDuration: StateFlow<Double> = _currentChapterDuration.asStateFlow()

    @VisibleForTesting
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val playingBookmarks by lazy { PlayingBookmarks(mediaChannel, playingBook, scope, ioDispatcher) }
    val bookmarks: StateFlow<List<Bookmark>> get() = playingBookmarks.bookmarks

    private val markingFinishedGuard = AtomicBoolean(false)

    @Volatile
    private var queueRebuildInFlight = false

    @Volatile
    private var queueBuildingItemId: String? = null

    private val progressPoller =
      ProgressPoller(
        intervalMs = PROGRESS_UPDATE_INTERVAL_MS,
        schedule = mainThread::postDelayed,
        cancel = mainThread::cancel,
        onTick = { updateProgressWhenReady() },
      )

    private val playerListener =
      object : PlayerConnection.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          _isPlaying.value = isPlaying

          when (isPlaying) {
            true -> {
              progressPoller.start()
              defaultTimerActivator.onPlaybackStarted { updateTimer(it) }
            }

            false -> {
              progressPoller.stop()
              updateProgressWhenReady()
            }
          }
        }

        override fun onPositionDiscontinuity(byPlayback: Boolean) {
          if (queueRebuildInFlight) return

          updateProgressWhenReady()

          when (byPlayback) {
            true -> shrinkChaptersOption(totalPosition.value)
            false -> adjustTimer(totalPosition.value, retarget = retargetChaptersTimer)
          }
          retargetChaptersTimer = false
        }

        override fun onEnded() {
          _finishedBook.value = _playingBook.value
          player.seekTo(0, 0)
          player.pause()
        }

        override fun onError(error: PlaybackException) {
          Timber.e(error, "Playback error: ${error.errorCodeName}")
          queueRebuildInFlight = false
          progressPoller.stop()
          _isPlaying.value = false
          playWhenReady = false
          queueBuildingItemId = null
          _mediaPreparingError.value = true
        }
      }

    init {
      player.connect(playerListener) {
        scope.launch { eventBus.events.collect(::onPlaybackEvent) }
      }
    }

    private fun onPlaybackEvent(event: PlaybackEvent) {
      when (event) {
        is PlaybackEvent.PlaybackReady -> {
          onPlaybackReady(event.bookId)
        }

        is PlaybackEvent.TimerExpired -> {
          defaultTimerActivator.onTimerExpired()
          _timerOption.value = null
          pause()
        }

        is PlaybackEvent.TimerCancelled -> {}

        is PlaybackEvent.TimerTick -> {
          _timerRemaining.value = event.remainingSeconds
        }
      }
    }

    private fun onPlaybackReady(bookId: String) {
      if (queueBuildingItemId == bookId) queueBuildingItemId = null
      val book = _playingBook.value?.takeIf { it.id == bookId } ?: return

      val rebuilt = queueRebuildInFlight
      queueRebuildInFlight = false

      if (rebuilt.not()) updateProgress(book)
      completePlaybackPreparation()
    }

    private fun completePlaybackPreparation() {
      if (player.isPlaying) progressPoller.start()

      _isPlaybackReady.value = true

      val shouldPlay = playWhenReady
      playWhenReady = false
      if (shouldPlay) play()
    }

    fun updateTimer(
      timerOption: TimerOption?,
      position: Double? = null,
    ) {
      defaultTimerActivator.onTimerManuallySet()
      _timerOption.value = timerOption

      when (timerOption) {
        is DurationTimerOption -> {
          timerTargetChapterId = null
          scheduleServiceTimer(timerOption.duration * 60.0, timerOption)
        }

        is ChaptersTimerOption -> {
          val book = playingBook.value ?: return
          val position = position ?: totalPosition.value
          val effective = effectiveChapters(book, position, timerOption.chapters)
          if (effective != timerOption.chapters) _timerOption.value = ChaptersTimerOption(effective)

          timerTargetChapterId = targetChapterId(book, position, effective)
          scheduleChaptersTimer(book, position, effective)
        }

        null -> {
          timerTargetChapterId = null
          cancelServiceTimer()
        }
      }
    }

    fun rewind() {
      seekTo(totalPosition.value - getSeekTime(preferences.getSeekTime().rewind))
    }

    fun forward() {
      seekTo(totalPosition.value + getSeekTime(preferences.getSeekTime().forward), step = true)
    }

    fun setChapter(index: Int) {
      val book = playingBook.value ?: return
      val chapter = book.chapters.getOrNull(index)

      when (chapter) {
        null -> Timber.w("Unable to set chapter index=$index for ${book.id}: no such chapter")
        else -> seekTo(chapter.start, retarget = true)
      }
    }

    fun clearPlayingBook() {
      val bookId = _playingBook.value?.id
      Timber.d("Clearing playing book: $bookId")

      clearPreparedItem()
      progressPoller.stop()
      player.clear()

      _isPlaying.value = false
      _playingBook.value = null
      _finishedBook.value = null
      preferences.clearPlayingItem(bookId)
    }

    fun clearFinishedBook() {
      _finishedBook.value = null
    }

    fun setTotalPosition(totalPosition: Double) {
      seekTo(totalPosition)
    }

    fun setChapterPosition(chapterPosition: Double) {
      val book = playingBook.value ?: return

      PlaybackGeometry
        .absolutePosition(book, totalPosition.value, chapterPosition)
        ?.let { seekTo(it) }
        ?: Timber.w("Unable to set chapter position=${chapterPosition.toInt()}s for ${book.id}: no current chapter")
    }

    fun prepareAndPlay(book: DetailedItem) {
      Timber.d("prepareAndPlay: bookId=${book.id}, alreadyReady=${isPlaybackReady.value}")

      when (isPlaybackReady.value) {
        true -> {
          play()
        }

        false -> {
          playWhenReady = true
          startPreparingPlayback(book)
        }
      }
    }

    fun togglePlayPause() {
      if (currentChapterIndex.value == -1) {
        Timber.w("Tried to toggle play/pause in the empty book. Skipping")
        return
      }

      when (isPlaying.value) {
        true -> pause()
        false -> play()
      }
    }

    /**
     * Sends a play request to the session even when no book is loaded here. On an empty player the
     * session resumes the last played book itself (MediaLibrarySessionCallback.onPlaybackResumption),
     * the same way it does for a headset or Bluetooth play button.
     */
    fun requestSessionPlayback() = play()

    /** Called by the session when a playback resumption has produced a queue or failed. */
    fun onPlaybackResumptionFinished(succeeded: Boolean) {
      _playbackResumptions.tryEmit(succeeded)
    }

    fun setPlaybackSpeed(factor: Float) {
      Timber.d("Setting playback speed to $factor")
      val speed = PlaybackGeometry.clampPlaybackSpeed(factor)

      player.setPlaybackSpeed(speed)
      _playbackSpeed.value = speed
      preferences.savePlaybackSpeed(speed)

      adjustTimer(totalPosition.value)
    }

    suspend fun preparePlayback(
      bookId: String,
      libraryType: LibraryType? = null,
      chapterId: String? = null,
    ): Boolean {
      val result = withContext(ioDispatcher) { mediaChannel.fetchBook(bookId, libraryType) }

      return withContext(Dispatchers.Main.immediate) {
        result.fold(
          onSuccess = {
            startPreparingPlayback(chapterId?.let { id -> it.openedAt(id) } ?: it)
            playingBookmarks.refreshFromServerAsync()
            true
          },
          onFailure = {
            _mediaPreparingError.value = true
            false
          },
        )
      }
    }

    private fun DetailedItem.openedAt(chapterId: String): DetailedItem {
      val chapter = chapters.firstOrNull { it.id == chapterId } ?: return this

      return copy(
        progress =
          MediaProgress(
            currentTime = chapter.start,
            isFinished = false,
            lastUpdate = progress?.lastUpdate ?: 0L,
          ),
      )
    }

    fun canReorderPlayingItem(itemId: String): Boolean =
      ReorderPlanner.canReorder(
        book = playingBook.value,
        itemId = itemId,
        playbackReady = isPlaybackReady.value,
      )

    fun reorderPlayingItem(
      itemId: String,
      configuration: EpisodeOrderingConfiguration?,
    ): Boolean {
      val book = playingBook.value ?: return false

      if (canReorderPlayingItem(itemId).not()) {
        Timber.w("Ignoring reorder of ${book.id}: not reorderable right now (ready=${isPlaybackReady.value})")
        return false
      }

      val wasPlaying = isPlaying.value
      val plan =
        ReorderPlanner.plan(
          book = book,
          configuration = configuration,
          totalPosition = totalPosition.value,
          now = System.currentTimeMillis(),
        ) ?: return true

      Timber.d("Reordering playing item ${book.id} to $configuration at ${plan.item.progress?.currentTime} (wasPlaying=$wasPlaying)")

      pause()
      _mediaPreparingError.value = false
      _isPlaybackReady.value = false

      playWhenReady = wasPlaying
      startPreparingPlayback(plan.item)
      playingBookmarks.followReorder(from = book, to = plan.item)

      queueRebuildInFlight = true

      plan.item.progress?.let { _totalPosition.value = it.currentTime }
      updateCurrentTrackData()

      // the chapters are in a new order now, so a chapters timer is counted again from here
      if (_timerOption.value is ChaptersTimerOption) {
        adjustTimer(totalPosition.value, retarget = true)
      }

      return true
    }

    fun nextTrack() {
      val book = playingBook.value ?: return
      val next = PlaybackGeometry.nextChapter(book, totalPosition.value)
      Timber.d("Next track: bookId=${book.id}, currentChapter=${next - 1} -> $next")

      setChapter(next)
    }

    fun previousTrack(rewindRequired: Boolean = true) {
      val book = playingBook.value ?: return
      val position = totalPosition.value
      Timber.d("Previous track: bookId=${book.id}, position=${position.toInt()}s, rewind=$rewindRequired")

      PlaybackGeometry.previousChapter(book, position, rewindRequired)?.let { setChapter(it) }
    }

    fun clearPreparedItem() {
      if (timerOption.value != null) {
        _timerOption.value = null
        cancelServiceTimer()
      }

      defaultTimerActivator.onNewBookPrepared()
      _mediaPreparingError.value = false
      playWhenReady = false
      _isPlaybackReady.value = false
      queueRebuildInFlight = false
    }

    fun registerPlayingBook(book: DetailedItem) {
      val current = _playingBook.value
      val sameBook = current?.same(book) ?: false

      if (sameBook.not() && queueRebuildInFlight && current?.id == book.id) {
        Timber.w("Ignoring registration of ${book.id} in another order: a rebuild is in flight")
        return
      }

      if (sameBook.not()) {
        Timber.d("Registering playing book prepared via media session: ${book.id}")

        _totalPosition.value = book.progress?.currentTime ?: 0.0
        _playingBook.value = book

        queueRebuildInFlight = false
        queueBuildingItemId = null
        _isPlaybackReady.value = true
        playingBookmarks.refreshFromServerAsync()

        // a re-registration of the same book in a new order invalidates the timer's target
        if (current?.id == book.id && _timerOption.value is ChaptersTimerOption) {
          adjustTimer(totalPosition.value, retarget = true)
        }
      }
    }

    suspend fun createBookmark(title: String? = null): Bookmark? =
      withContext(Dispatchers.Main.immediate) {
        val book = _playingBook.value ?: return@withContext null
        playingBookmarks.create(book, _totalPosition.value, title)
      }

    suspend fun dropBookmark(bookmark: Bookmark) = playingBookmarks.drop(bookmark)

    suspend fun updateBookmarks() = playingBookmarks.refreshFromServer()

    suspend fun markFinished(finished: Boolean): OperationResult<Unit> =
      scope.async<OperationResult<Unit>> { doMarkFinished(finished) }.await()

    private suspend fun doMarkFinished(finished: Boolean): OperationResult<Unit> {
      val book =
        _playingBook.value?.takeIf { it.libraryType == LibraryType.LIBRARY }
          ?: return OperationResult.Error(OperationError.InternalError)

      if (markingFinishedGuard.compareAndSet(false, true).not()) {
        return OperationResult.Error(OperationError.InternalError)
      }

      syncState.update { it.beginMarkingFinished() }
      try {
        if (isPlaying.value) pause()
        syncService.awaitSyncIdle()

        val playerPosition = PlaybackGeometry.totalPosition(book, player.currentMediaItemIndex, player.currentPositionMs / 1000.0)
        val result = withContext(ioDispatcher) { mediaChannel.setFinished(book, finished, if (finished.not()) playerPosition else null) }

        if (finished && _playingBook.value?.id == book.id) syncState.update { it.park(playerPosition) }

        _playingBook.value =
          _playingBook.value
            ?.takeIf { it.id == book.id }
            ?.copy(
              progress =
                MediaProgress(
                  currentTime = if (finished) book.progress?.currentTime ?: totalPosition.value else playerPosition,
                  isFinished = finished,
                  lastUpdate = System.currentTimeMillis(),
                ),
            )
            ?: _playingBook.value

        return result
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Timber.e(e, "Failed to mark ${book.id} as finished=$finished")
        return OperationResult.Error(OperationError.InternalError)
      } finally {
        syncState.update { it.endMarkingFinished() }
        markingFinishedGuard.set(false)
      }
    }

    @VisibleForTesting
    fun release() {
      progressPoller.stop()
      player.release()
    }

    private fun scheduleServiceTimer(
      delay: Double,
      option: TimerOption,
    ) {
      eventBus.send(PlaybackCommand.SetTimer(delay, option))
    }

    private fun cancelServiceTimer() {
      eventBus.send(PlaybackCommand.CancelTimer)
    }

    private fun startPreparingPlayback(book: DetailedItem) {
      _finishedBook.value = null

      val sameBook = _playingBook.value?.same(book) ?: false
      queueRebuildInFlight = false

      when (sameBook) {
        true -> {
          if (queueBuildingItemId != book.id) completePlaybackPreparation()
        }

        false -> {
          _totalPosition.value = 0.0
          _isPlaying.value = false

          _playingBook.value = book
          preferences.savePlayingItem(book)

          queueBuildingItemId = book.id
          eventBus.send(PlaybackCommand.PreparePlayback(book))
        }
      }
    }

    private fun updateProgressWhenReady() {
      if (queueRebuildInFlight) return
      _playingBook.value?.let { updateProgress(it) }
    }

    private fun updateProgress(book: DetailedItem) {
      if (player.isConnected.not()) return

      val totalPosition =
        PlaybackGeometry.totalPosition(
          book = book,
          mediaItemIndex = player.currentMediaItemIndex,
          filePosition = player.currentPositionMs / 1000.0,
        )
      _totalPosition.value = totalPosition

      _playingBook.value?.takeIf { it.id == book.id }?.progress?.let { progress ->
        val finished = totalPosition >= book.chapters.sumOf { it.duration } - FINISHED_POSITION_EPSILON
        if ((player.isPlaying || totalPosition > 0.0) && progress.isFinished != finished) {
          _playingBook.value = _playingBook.value?.copy(progress = progress.copy(isFinished = finished))
        }
      }

      updateCurrentTrackData()
    }

    private fun updateCurrentTrackData() {
      val book = playingBook.value ?: return
      val progress = PlaybackGeometry.chapterProgress(book, totalPosition.value)

      _currentChapterIndex.value = progress.index
      _currentChapterPosition.value = progress.position
      _currentChapterDuration.value = progress.duration
    }

    private fun play() {
      mainThread.run { player.whenConnected { player.play(preferences.getPlaybackSpeed()) } }
    }

    private fun pause() {
      mainThread.run { player.pause() }
    }

    private fun seekTo(
      position: Double,
      step: Boolean = false,
      retarget: Boolean = false,
    ) {
      val book = playingBook.value ?: return

      if (queueRebuildInFlight) {
        Timber.d("Ignoring seek to ${position.toInt()}s: the queue is being rebuilt")
        return
      }

      val target = PlaybackGeometry.resolveSeek(book, from = totalPosition.value, to = position)
      if (target == null) {
        Timber.d("Tried to seek on the empty book")
        return
      }

      // set only once the seek is accepted, so a refused seek cannot poison the next one
      if (retarget) retargetChaptersTimer = true
      mainThread.run {
        if (step) steps.expect(target.chapterIndex, target.chapterPositionMs)
        player.seekTo(target.chapterIndex, target.chapterPositionMs)
        updateProgressWhenReady()
      }
    }

    fun refreshTimer() = adjustTimer(totalPosition.value)

    // a chapter that simply played through: the countdown keeps running, only the
    // visible count shrinks to the chapters left to the target
    private fun shrinkChaptersOption(position: Double) {
      val option = _timerOption.value as? ChaptersTimerOption ?: return
      val remaining = remainingToTarget(position) ?: return
      if (remaining != option.chapters) _timerOption.value = ChaptersTimerOption(remaining)
    }

    private fun adjustTimer(
      position: Double,
      retarget: Boolean = false,
    ) {
      val option = _timerOption.value as? ChaptersTimerOption ?: return
      val book = playingBook.value ?: return

      val remaining =
        if (retarget) {
          null
        } else {
          remainingToTarget(position)
        }

      if (remaining == null) {
        val effective = effectiveChapters(book, position, option.chapters)
        if (effective != option.chapters) _timerOption.value = ChaptersTimerOption(effective)

        timerTargetChapterId = targetChapterId(book, position, effective)
        scheduleChaptersTimer(book, position, effective)
        return
      }

      if (remaining != option.chapters) _timerOption.value = ChaptersTimerOption(remaining)

      scheduleChaptersTimer(book, position, remaining)
    }

    private fun remainingToTarget(position: Double): Int? {
      val book = playingBook.value ?: return null
      val targetIndex = book.chapters.indexOfFirst { it.id == timerTargetChapterId }.takeIf { it >= 0 } ?: return null

      return (targetIndex - calculateChapterIndex(book, position) + 1).coerceAtLeast(1)
    }

    // a count past the chapters left would leave the timer believing the target chapter
    // is still ahead, so the outro of the last chapter would not be held
    private fun effectiveChapters(
      book: DetailedItem,
      position: Double,
      chapters: Int,
    ): Int = chapters.coerceIn(1, book.chapters.size - calculateChapterIndex(book, position))

    private fun targetChapterId(
      book: DetailedItem,
      position: Double,
      chapters: Int,
    ): String =
      book
        .chapters
        .getOrNull((calculateChapterIndex(book, position) + chapters - 1).coerceAtMost(book.chapters.lastIndex))
        ?.id
        .orEmpty()

    private fun scheduleChaptersTimer(
      book: DetailedItem,
      position: Double,
      chapters: Int,
    ) {
      val delay =
        PlaybackGeometry.remainingInChapters(
          book = book,
          totalPosition = position,
          chapters = chapters,
          speed = preferences.getPlaybackSpeed(),
          autoSkip = autoSkipPreferences.get(book.id),
        ) ?: return

      scheduleServiceTimer(delay, ChaptersTimerOption(chapters))
    }

    private companion object {
      private const val FINISHED_POSITION_EPSILON = 1.0
      private const val PROGRESS_UPDATE_INTERVAL_MS = 500L

      private fun getSeekTime(seconds: Int?): Long = seconds?.toLong() ?: 30L
    }
  }
