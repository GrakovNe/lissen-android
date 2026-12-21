package org.grakovne.lissen.playback.service

import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.common.RunningComponent
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.PlaybackProgress
import org.grakovne.lissen.domain.PlaybackSession
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.PlaybackGeometry
import org.grakovne.lissen.playback.service.PlaybackService.Companion.CHAPTER_START_MS
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class PlaybackSynchronizationService
  @Inject
  constructor(
    private val exoPlayer: ExoPlayer,
    private val mediaProvider: LissenMediaProvider,
    private val sharedPreferences: SessionPreferences,
    private val syncState: SyncStateStore,
  ) : RunningComponent {
    private var listeningMark = ListeningMark(playingSince = null, unsyncedMs = 0)
    private val serviceScope = MainScope()

    @VisibleForTesting
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private var syncJob: Job? = null
    private var foregroundRefreshJob: Job? = null
    private val syncRunner = CoalescingRunner<SyncSnapshot>()

    init {
      exoPlayer.addListener(
        object : Player.Listener {
          override fun onEvents(
            player: Player,
            events: Player.Events,
          ) {
            if (syncEvents.any(events::contains)) {
              handleSyncEvent()
            }
          }

          override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
          ) {
            // a queue swap and the prepare seek's adjustment carry other reasons
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            syncState.update { it.engage() }
            // a seek while buffering raises no other event
            handleSyncEvent()
          }
        },
      )
    }

    override fun onCreate() {
      ProcessLifecycleOwner
        .get()
        .lifecycle
        .addObserver(
          LifecycleEventObserver { _, event ->
            when (event) {
              Lifecycle.Event.ON_START -> {
                onForeground()
              }

              Lifecycle.Event.ON_STOP -> {
                onBackground()
              }

              else -> {}
            }
          },
        )
    }

    @VisibleForTesting
    internal fun onForeground() {
      if (foregroundRefreshJob?.isActive == true) return
      foregroundRefreshJob = serviceScope.launch { refreshPausedProgress() }
    }

    @VisibleForTesting
    internal fun onBackground() {
      foregroundRefreshJob?.cancel()
    }

    // The loaded queue stays in place while the process lives, so a book listened to on
    // another device in the meantime would otherwise resume from this stale position and
    // sync it back. Only a paused queue is pulled forward; the fetch itself never blocks
    // playback, and a seek made while it runs leaves the position alone.
    private suspend fun refreshPausedProgress() {
      val item = syncState.value.item ?: return
      if (exoPlayer.isPlaying || exoPlayer.playWhenReady) return
      val snapshot = currentTotalPosition(item) ?: return

      val refreshed =
        withContext(ioDispatcher) { mediaProvider.fetchBook(item.id, item.libraryType) }.fold(
          onSuccess = { it },
          onFailure = { null },
        ) ?: return
      val position = refreshed.progress?.currentTime?.takeIf { refreshed.id == item.id } ?: return
      if (abs(position - snapshot) < PROGRESS_REFRESH_THRESHOLD_S) return

      if (syncState.value.item?.id != item.id || exoPlayer.isPlaying || exoPlayer.playWhenReady) return
      if (currentTotalPosition(item) != snapshot) return

      val target = PlaybackGeometry.resolveSeek(item, from = snapshot, to = position) ?: return

      Timber.d("Foreground refresh: seeking ${item.id} from ${snapshot.toInt()}s to ${position.toInt()}s")
      syncState.update { state -> state.copy(item = state.item?.copy(progress = refreshed.progress)) }
      exoPlayer.seekTo(target.chapterIndex, target.chapterPositionMs)
    }

    // From the queue itself, not the item metadata: a media source may drop the extras
    // the queue was built with, while the index and the file position always stay.
    private fun currentTotalPosition(item: DetailedItem): Double? =
      exoPlayer.currentMediaItem?.let {
        PlaybackGeometry.totalPosition(item, exoPlayer.currentMediaItemIndex, exoPlayer.currentPosition / 1000.0)
      }

    fun startPlaybackSynchronization(item: DetailedItem) {
      Timber.d("Starting playback synchronization for ${item.id}")
      serviceScope.coroutineContext.cancelChildren()
      syncJob = null
      syncState.update { it.start(item) }
      listeningMark = listeningMark.copy(playingSince = null)
    }

    fun cancelSynchronization() {
      Timber.d("Cancelling playback synchronization for ${syncState.value.item?.id}")
      serviceScope.coroutineContext.cancelChildren()
      syncJob = null
      listeningMark = listeningMark.copy(playingSince = null)
      syncState.update { it.cancel() }
    }

    private fun handleSyncEvent() {
      serviceScope.launch { runSync() }

      if (syncJob?.isActive == true) return

      syncJob =
        serviceScope
          .launch {
            while (isActive && exoPlayer.syncTicking) {
              delay(chooseSyncInterval(exoPlayer.duration, exoPlayer.currentPosition))

              runSync()
            }
          }.also { job ->
            job.invokeOnCompletion { syncJob = null }
          }
    }

    /**
     * Reports chapter [chapterIndex] as fully played, for a chapter left before its end. It is
     * queued on the caller's thread as mandatory, so the sync of the next chapter neither drops
     * it nor overtakes it. The listening time stays with the regular syncs.
     */
    fun reportChapterEnd(chapterIndex: Int) {
      val currentItem = syncState.value.item ?: return
      val chapter = currentItem.chapters.getOrNull(chapterIndex) ?: return

      val snapshot =
        SyncSnapshot(
          progress = PlaybackProgress(currentTotalTime = chapter.end, currentChapterTime = chapter.duration),
          timeListened = 0.0,
          paused = false,
          chapter = ReportedChapter(currentItem, chapterIndex),
        )

      Timber.d("Reporting the end of chapter $chapterIndex of ${currentItem.id}")

      syncRunner.enqueueMandatory(snapshot)
      serviceScope.launch { drainSyncs(currentItem) }
    }

    private suspend fun runSync() {
      val overallProgress = getProgress(exoPlayer) ?: return
      val currentItem = syncState.value.item ?: return

      Timber.d("Trying to sync $overallProgress for ${currentItem.id}")

      // before the return below: a pause that lands on the very start still ends the listening stretch
      listeningMark = accumulateListening(listeningMark, exoPlayer.isPlaying, SystemClock.elapsedRealtime())
      // before the return below: an early pause after play from the start must still report
      if (exoPlayer.playWhenReady) syncState.update { it.engage() }

      if (overallProgress.currentTotalTime == 0.0) {
        Timber.d("Skipping sync for ${currentItem.id} due to playing doesn't started ")
        return
      }

      // the stored position, sent back truncated to ms, makes the server drop the finished mark
      if (!syncState.value.engaged) {
        Timber.d("Skipping sync for ${currentItem.id}: the queue is still where it was prepared")
        return
      }

      val snapshot =
        SyncSnapshot(
          progress = overallProgress,
          timeListened = listeningMark.unsyncedMs / 1000.0,
          paused = exoPlayer.syncTicking.not(),
        )

      // before the thread switch, in order with the mandatory reports
      syncRunner.offer(snapshot)
      drainSyncs(currentItem)
    }

    private suspend fun drainSyncs(currentItem: DetailedItem) =
      withContext(ioDispatcher) {
        syncRunner.drain { snapshot ->
          val item = snapshot.itemOr(currentItem)

          when (item.id) {
            currentItem.id -> {
              try {
                performSync(item, snapshot)
              } catch (e: Exception) {
                Timber.e(e, "Error during sync")
              }
            }

            // the item was left before its report went out: a session opened for it would never close
            else -> {
              Timber.d("Dropping a report for ${item.id}: ${currentItem.id} is playing now")
            }
          }
        }
      }

    private suspend fun performSync(
      currentItem: DetailedItem,
      snapshot: SyncSnapshot,
    ) {
      val chapterIndex = snapshot.chapterIndexIn(currentItem)
      val current = syncState.value

      // a local session keeps retrying the server, to move back to a remote session
      if (current.sessionStale(currentItem.id, chapterIndex) || current.localSession != null) {
        openPlaybackSession(currentItem, snapshot.progress, chapterIndex)
      }

      syncState.value.session?.let { session ->
        syncSnapshot(session, currentItem, chapterIndex, snapshot)
      }

      // nothing retries while paused, so the offline row is passed to the uploader now
      if (snapshot.paused) {
        syncState.update { it.releaseLocal() }
      }
    }

    /** A dead session is replaced. While the server is unreachable, a local session starts where the connection was lost. */
    private suspend fun syncSnapshot(
      session: PlaybackSession,
      item: DetailedItem,
      chapterIndex: Int,
      snapshot: SyncSnapshot,
    ): Unit =
      mediaProvider
        .syncProgress(
          session = session,
          detailedItem = item,
          chapterIndex = chapterIndex,
          progress = snapshot.progress,
          timeListened = snapshot.timeListened,
        ).foldAsync(
          onSuccess = { markSynced(snapshot) },
          onFailure = { error ->
            when (error.code) {
              OperationError.NotFoundError,
              OperationError.NetworkError,
              -> {
                openPlaybackSession(item, snapshot.progress, chapterIndex)
                syncState.value.localSession?.let { local -> syncSnapshot(local, item, chapterIndex, snapshot) }
              }

              else -> {
                Unit
              }
            }
          },
        )

    private suspend fun markSynced(snapshot: SyncSnapshot) =
      withContext(serviceScope.coroutineContext) {
        val sentMs = (snapshot.timeListened * 1000).toLong()
        listeningMark = listeningMark.copy(unsyncedMs = listeningMark.unsyncedMs - sentMs)
      }

    private suspend fun openPlaybackSession(
      item: DetailedItem,
      overallProgress: PlaybackProgress,
      chapterIndex: Int,
    ) {
      Timber.d("Opening new playback session for ${item.id} at position=${overallProgress.currentTotalTime.toInt()}s")

      mediaProvider
        .startPlayback(
          itemId = item.id,
          deviceId = sharedPreferences.getDeviceId(),
          supportedMimeTypes = MimeTypeProvider.getSupportedMimeTypes(),
          chapterId = item.chapters[chapterIndex].id,
          libraryType = item.libraryType,
        ).fold(
          onSuccess = { opened -> syncState.update { it.adopt(opened, chapterIndex) } },
          onFailure = {},
        )
    }

    private fun getProgress(exoPlayer: ExoPlayer): PlaybackProgress? =
      exoPlayer.currentMediaItem
        ?.mediaMetadata
        ?.extras
        ?.getLong(CHAPTER_START_MS, -1)
        ?.takeIf { it >= 0 }
        ?.let { currentChapterOffsetMs ->
          PlaybackProgress(
            currentTotalTime = (currentChapterOffsetMs + exoPlayer.currentPosition) / 1000.0,
            currentChapterTime = exoPlayer.currentPosition / 1000.0,
          )
        }

    companion object {
      private val syncEvents =
        listOf(
          Player.EVENT_MEDIA_ITEM_TRANSITION,
          Player.EVENT_PLAYBACK_STATE_CHANGED,
          Player.EVENT_IS_PLAYING_CHANGED,
        )
    }
  }

/** The sync ticker runs while the player intends to play. A pause or the end of the item stops it. */
private val Player.syncTicking: Boolean
  get() = playWhenReady && playbackState != Player.STATE_ENDED

private data class SyncSnapshot(
  val progress: PlaybackProgress,
  val timeListened: Double,
  val paused: Boolean,
  val chapter: ReportedChapter? = null,
) {
  fun itemOr(current: DetailedItem): DetailedItem = chapter?.item ?: current

  fun chapterIndexIn(item: DetailedItem): Int = chapter?.index ?: calculateChapterIndex(item, progress.currentTotalTime)
}

private data class ReportedChapter(
  val item: DetailedItem,
  val index: Int,
)

internal const val SYNC_INTERVAL_LONG = 45_000L
internal const val SYNC_INTERVAL_SHORT = 5_000L

private const val PROGRESS_REFRESH_THRESHOLD_S = 2.0

private const val SHORT_SYNC_WINDOW_MS = 90_000L

internal fun chooseSyncInterval(
  durationMs: Long,
  positionMs: Long,
): Long {
  val nearStart = positionMs < SHORT_SYNC_WINDOW_MS
  val nearEnd = durationMs != C.TIME_UNSET && durationMs - positionMs < SHORT_SYNC_WINDOW_MS

  return when (nearStart || nearEnd) {
    true -> SYNC_INTERVAL_SHORT
    false -> SYNC_INTERVAL_LONG
  }
}
