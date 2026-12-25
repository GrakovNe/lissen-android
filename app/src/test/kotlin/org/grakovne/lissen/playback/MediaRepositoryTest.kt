package org.grakovne.lissen.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DetailedItem
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.domain.SeekTime
import org.grakovne.lissen.persistence.preferences.PlaybackPreferences
import org.grakovne.lissen.playback.PlaybackFixtures.bookmark
import org.grakovne.lissen.playback.PlaybackFixtures.chapter
import org.grakovne.lissen.playback.PlaybackFixtures.descending
import org.grakovne.lissen.playback.PlaybackFixtures.podcast
import org.grakovne.lissen.playback.PlaybackFixtures.progress
import org.grakovne.lissen.playback.autoskip.AutoSkipConfiguration
import org.grakovne.lissen.playback.autoskip.AutoSkipPreferences
import org.grakovne.lissen.playback.autoskip.PlaybackSteps
import org.grakovne.lissen.playback.service.DefaultTimerActivator
import org.grakovne.lissen.playback.service.SyncStateStore
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaRepositoryTest {
  private class FakePlayer : PlayerConnection {
    val calls = mutableListOf<String>()
    lateinit var listener: PlayerConnection.Listener

    override var isConnected = true
    override var isPlaying = false
    override var currentMediaItemIndex = 0
    override var currentPositionMs = 0L

    override fun connect(
      listener: PlayerConnection.Listener,
      onConnected: () -> Unit,
    ) {
      this.listener = listener
      onConnected()
    }

    override fun whenConnected(action: () -> Unit) = action()

    override fun play(speed: Float) {
      calls.add("play")
    }

    override fun pause() {
      calls.add("pause")
    }

    override fun seekTo(
      mediaItemIndex: Int,
      positionMs: Long,
    ) {
      calls.add("seekTo($mediaItemIndex, $positionMs)")

      if (mediaItemIndex == currentMediaItemIndex && positionMs == currentPositionMs) return
      currentMediaItemIndex = mediaItemIndex
      currentPositionMs = positionMs
      listener.onPositionDiscontinuity(byPlayback = false)
    }

    override fun setPlaybackSpeed(speed: Float) {
      calls.add("speed($speed)")
    }

    override fun clear() {
      calls.add("clear")
    }

    override fun release() {
      calls.add("release")
    }
  }

  private class InlineMainThread : MainThread {
    val scheduled = mutableListOf<Runnable>()

    override fun run(action: () -> Unit) = action()

    override fun postDelayed(
      runnable: Runnable,
      delayMs: Long,
    ) {
      scheduled.add(runnable)
    }

    override fun cancel(runnable: Runnable) {
      scheduled.remove(runnable)
    }

    val polling: Boolean get() = scheduled.isNotEmpty()
  }

  private val player = FakePlayer()
  private val mainThread = InlineMainThread()
  private val eventBus = PlaybackEventBus()
  private val preferences = mockk<PlaybackPreferences>(relaxed = true)
  private val autoSkipPreferences = mockk<AutoSkipPreferences>(relaxed = true)
  private val mediaChannel = mockk<LissenMediaProvider>(relaxed = true)
  private val syncService = mockk<org.grakovne.lissen.playback.service.PlaybackSynchronizationService>(relaxed = true)
  private val syncState =
    org.grakovne.lissen.playback.service
      .SyncStateStore()
  private val steps = PlaybackSteps()

  private lateinit var repository: MediaRepository

  @BeforeEach
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())

    every { preferences.getPlaybackSpeed() } returns 1f
    every { preferences.getSeekTime() } returns SeekTime.Default
    every { preferences.getDefaultTimerOption() } returns null
    every { preferences.getPlayingItem() } returns null
    every { autoSkipPreferences.get(any()) } returns AutoSkipConfiguration.disabled

    repository =
      MediaRepository(
        preferences,
        autoSkipPreferences,
        mediaChannel,
        eventBus,
        DefaultTimerActivator(preferences),
        player,
        mainThread,
        steps,
        syncState,
        syncService,
      ).apply { ioDispatcher = UnconfinedTestDispatcher() }
  }

  @AfterEach
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun position(
    mediaItemIndex: Int,
    positionMs: Long,
  ) = Player.PositionInfo(null, mediaItemIndex, null, null, mediaItemIndex, positionMs, positionMs, -1, -1)

  private fun fourChapterBook(at: Double?) =
    podcast(
      progress = at?.let { progress(it) },
      chapters =
        listOf(
          chapter(id = "c0", index = 0, duration = 30.0, publishedAt = 1L),
          chapter(id = "c1", index = 1, duration = 40.0, publishedAt = 2L),
          chapter(id = "c2", index = 2, duration = 50.0, publishedAt = 3L),
          chapter(id = "c3", index = 3, duration = 60.0, publishedAt = 4L),
        ),
    )

  private fun playing(
    book: DetailedItem,
    playing: Boolean = false,
  ) {
    every { preferences.getPlayingItem() } returns book
    repository.registerPlayingBook(book)

    val progress = PlaybackGeometry.chapterProgress(book, book.progress?.currentTime ?: 0.0)
    player.currentMediaItemIndex = progress.index
    player.currentPositionMs = (progress.position * 1000).toLong()
    player.isPlaying = playing
    player.listener.onIsPlayingChanged(playing)
    player.calls.clear()
  }

  @Nested
  inner class ReorderPlayingItem {
    @Test
    fun `reorder keeps the listener on the same chapter and offset and rebuilds the queue`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        assertTrue(repository.reorderPlayingItem("podcast", descending()))

        val rebuilt = repository.playingBook.value!!
        assertEquals(listOf("c2", "c1", "c0"), rebuilt.chapters.map { it.id })
        assertEquals(listOf("file-c2", "file-c1", "file-c0"), rebuilt.files.map { it.id })
        assertEquals(55.0, rebuilt.progress?.currentTime)
        assertEquals(55.0, repository.totalPosition.value)
        assertEquals(1, repository.currentChapterIndex.value)
        assertEquals(5.0, repository.currentChapterPosition.value)
        assertEquals(listOf("pause"), player.calls)
        assertFalse(repository.isPlaybackReady.value)
        verify { preferences.savePlayingItem(rebuilt) }
        assertEquals(PlaybackCommand.PreparePlayback(rebuilt), eventBus.commands.first())
      }

    @Test
    fun `restored position never lands in the restart guard window`() =
      runTest {
        playing(podcast(progress = progress(28.0)))

        repository.reorderPlayingItem("podcast", descending())

        assertEquals(
          115.0,
          repository.playingBook.value
            ?.progress
            ?.currentTime,
        )
        assertEquals(115.0, repository.totalPosition.value)
      }

    @Test
    fun `a second tap while the queue is rebuilding is ignored`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.reorderPlayingItem("podcast", descending())
        player.calls.clear()

        assertFalse(repository.reorderPlayingItem("podcast", null))

        assertTrue(player.calls.isEmpty())
        assertEquals(55.0, repository.totalPosition.value)
      }

    @Test
    fun `the default ordering over the canonical item does not touch playback`() =
      runTest {
        playing(podcast(progress = progress(35.0)), playing = true)

        assertTrue(repository.reorderPlayingItem("podcast", null))

        assertTrue(player.calls.isEmpty())
        assertEquals(35.0, repository.totalPosition.value)
        assertTrue(repository.isPlaybackReady.value)
        assertTrue(repository.isPlaying.value)
      }

    @Test
    fun `reorder of another item than the one playing does nothing`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        assertFalse(repository.reorderPlayingItem("other", descending()))

        assertTrue(player.calls.isEmpty())
      }

    @Test
    fun `reorder does not depend on the item stored for the preferred library`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        every { preferences.getPlayingItem() } returns podcast(id = "preferred-library-item")

        assertTrue(repository.canReorderPlayingItem("podcast"))
        assertTrue(repository.reorderPlayingItem("podcast", descending()))
      }

    @Test
    fun `reorder resumes playback once the rebuilt queue is ready when it was playing`() =
      runTest {
        playing(podcast(progress = progress(35.0)), playing = true)
        repository.reorderPlayingItem("podcast", descending())
        every { preferences.getPlayingItem() } returns repository.playingBook.value

        eventBus.emit(PlaybackEvent.PlaybackReady("podcast"))

        assertTrue(repository.isPlaybackReady.value)
        assertEquals(listOf("pause", "play"), player.calls)

        assertEquals(55.0, repository.totalPosition.value)
      }

    @Test
    fun `reorder stays paused once the rebuilt queue is ready when it was paused`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.reorderPlayingItem("podcast", descending())
        every { preferences.getPlayingItem() } returns repository.playingBook.value

        eventBus.emit(PlaybackEvent.PlaybackReady("podcast"))

        assertTrue(repository.isPlaybackReady.value)
        assertEquals(listOf("pause"), player.calls)
      }

    @Test
    fun `seeks are ignored while the queue is rebuilding`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.reorderPlayingItem("podcast", descending())
        player.calls.clear()

        repository.forward()

        assertTrue(player.calls.isEmpty())
        assertEquals(55.0, repository.totalPosition.value)
      }

    @Test
    fun `bookmarks move with the chapters they point at`() =
      runTest {
        coEvery { mediaChannel.updateAndProvideBookmarks("podcast") } returns listOf(bookmark(position = 28.0))
        coEvery { mediaChannel.provideBookmarks("podcast") } returns listOf(bookmark(position = 28.0))
        playing(podcast(progress = progress(35.0)))
        assertEquals(listOf(28.0), repository.bookmarks.first { it.isNotEmpty() }.map { it.totalPosition })

        repository.reorderPlayingItem("podcast", descending())

        assertEquals(listOf(118.0), repository.bookmarks.value.map { it.totalPosition })
        assertEquals(listOf(118.0), repository.bookmarks.first { it.isNotEmpty() }.map { it.totalPosition })
      }
  }

  @Nested
  inner class PlaybackReadiness {
    @Test
    fun `failed fetch reports that preparation did not start`() =
      runTest {
        coEvery { mediaChannel.fetchBook("missing", null) } returns OperationResult.Error(OperationError.NetworkError)

        assertFalse(repository.preparePlayback("missing"))
        assertTrue(repository.mediaPreparingError.value)
      }

    private fun openedPosition() =
      repository.playingBook.value
        ?.progress
        ?.currentTime

    @Test
    fun `a requested chapter opens the item at that chapter's start`() =
      runTest {
        coEvery { mediaChannel.fetchBook("podcast", null) } returns OperationResult.Success(podcast(progress = progress(100.0)))

        assertTrue(repository.preparePlayback("podcast", chapterId = "c1"))

        assertEquals(
          30.0,
          repository.playingBook.value
            ?.progress
            ?.currentTime,
        )
      }

    @Test
    fun `an unknown chapter leaves the saved position alone`() =
      runTest {
        coEvery { mediaChannel.fetchBook("podcast", null) } returns OperationResult.Success(podcast(progress = progress(100.0)))

        assertTrue(repository.preparePlayback("podcast", chapterId = "gone"))

        assertEquals(
          100.0,
          repository.playingBook.value
            ?.progress
            ?.currentTime,
        )
      }

    @Test
    fun `ready event applies to the book named by the service`() =
      runTest {
        playing(podcast())
        repository.clearPreparedItem()

        eventBus.emit(PlaybackEvent.PlaybackReady("another-book"))
        assertFalse(repository.isPlaybackReady.value)

        eventBus.emit(PlaybackEvent.PlaybackReady("podcast"))
        assertTrue(repository.isPlaybackReady.value)
      }

    @Test
    fun `a book whose queue is still being built waits for the service`() =
      runTest {
        playing(podcast())
        repository.clearPreparedItem()
        repository.prepareAndPlay(podcast(id = "next"))

        repository.prepareAndPlay(repository.playingBook.value!!)

        assertFalse(repository.isPlaybackReady.value)
        assertTrue(player.calls.isEmpty())

        eventBus.emit(PlaybackEvent.PlaybackReady("next"))

        assertTrue(repository.isPlaybackReady.value)
        assertEquals(listOf("play"), player.calls)
      }

    @Test
    fun `a book whose queue is already built is ready at once`() =
      runTest {
        playing(podcast())
        repository.clearPreparedItem()

        repository.prepareAndPlay(repository.playingBook.value!!)

        assertTrue(repository.isPlaybackReady.value)
        assertEquals(listOf("play"), player.calls)

        eventBus.emit(PlaybackEvent.PlaybackReady("podcast"))

        assertEquals(listOf("play"), player.calls)
      }
  }

  @Nested
  inner class PlayerErrors {
    @Test
    fun `a player error flags the preparation and stops everything in flight`() =
      runTest {
        playing(podcast(progress = progress(35.0)), playing = true)
        repository.clearPreparedItem()
        repository.prepareAndPlay(podcast(id = "next"))
        assertTrue(player.calls.isEmpty())

        player.listener.onError(mockk<PlaybackException>(relaxed = true))

        assertTrue(repository.mediaPreparingError.value)
        assertFalse(repository.isPlaying.value)
        assertFalse(mainThread.polling)

        every { preferences.getPlayingItem() } returns repository.playingBook.value
        eventBus.emit(PlaybackEvent.PlaybackReady("next"))
        assertFalse(player.calls.contains("play"))
      }

    @Test
    fun `clearing the prepared item drops the deferred autoplay and the error`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.clearPreparedItem()
        repository.prepareAndPlay(podcast(id = "next"))
        player.listener.onError(mockk<PlaybackException>(relaxed = true))

        repository.clearPreparedItem()

        assertFalse(repository.mediaPreparingError.value)
        assertFalse(repository.isPlaybackReady.value)
      }
  }

  @Nested
  inner class PlayingBookCleanup {
    @Test
    fun `clearing the playing book clears preparation and timer state`() =
      runTest {
        val book = podcast(progress = progress(35.0))
        val next = podcast(id = "next")
        playing(book, playing = true)
        repository.clearPreparedItem()
        repository.prepareAndPlay(next)
        assertEquals(PlaybackCommand.PreparePlayback(next), eventBus.commands.first())
        player.listener.onError(mockk<PlaybackException>(relaxed = true))

        val timer = DurationTimerOption(5)
        repository.updateTimer(timer)
        assertEquals(PlaybackCommand.SetTimer(300.0, timer), eventBus.commands.first())

        repository.clearPlayingBook()

        assertEquals(null, repository.playingBook.value)
        assertEquals(null, repository.timerOption.value)
        assertFalse(repository.mediaPreparingError.value)
        assertFalse(repository.isPlaybackReady.value)
        assertFalse(repository.isPlaying.value)
        assertEquals(listOf("clear"), player.calls)
        assertEquals(PlaybackCommand.CancelTimer, eventBus.commands.first())
        verify { preferences.clearPlayingItem(next.id) }
      }
  }

  @Nested
  inner class ProgressPolling {
    @Test
    fun `progress is polled only while playing`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        assertFalse(mainThread.polling)

        player.listener.onIsPlayingChanged(true)
        assertTrue(mainThread.polling)

        player.listener.onIsPlayingChanged(false)
        assertFalse(mainThread.polling)
      }

    @Test
    fun `repeated play events keep a single poll`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repeat(3) { player.listener.onIsPlayingChanged(true) }

        assertEquals(1, mainThread.scheduled.size)
      }

    @Test
    fun `a poll reads the position back from the player`() =
      runTest {
        playing(podcast(progress = progress(0.0)))
        player.currentMediaItemIndex = 2
        player.currentPositionMs = 5_000L

        player.listener.onPositionDiscontinuity(byPlayback = false)

        assertEquals(75.0, repository.totalPosition.value)
        assertEquals(2, repository.currentChapterIndex.value)
        assertEquals(5.0, repository.currentChapterPosition.value)
        assertEquals(50.0, repository.currentChapterDuration.value)
      }

    @Test
    fun `an ended item is rewound and paused`() =
      runTest {
        playing(podcast(progress = progress(35.0)), playing = true)

        player.listener.onEnded()

        assertEquals(listOf("seekTo(0, 0)", "pause"), player.calls)
      }
  }

  @Nested
  inner class Seeking {
    @Test
    fun `forward seeks by the preferred step inside the chapter`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.forward()

        assertEquals(listOf("seekTo(1, 35000)"), player.calls)
      }

    @Test
    fun `a chapter is entered at its start`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.setChapter(2)

        assertEquals(listOf("seekTo(2, 0)"), player.calls)
      }

    @Test
    fun `a chapter that does not exist is not entered`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.setChapter(7)

        assertTrue(player.calls.isEmpty())
      }

    @Test
    fun `an episode timer follows the seek`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(1))
        assertEquals(PlaybackCommand.SetTimer(35.0, ChaptersTimerOption(1)), eventBus.commands.first())

        repository.setTotalPosition(60.0)

        assertEquals(PlaybackCommand.SetTimer(10.0, ChaptersTimerOption(1)), eventBus.commands.first())
      }

    @Test
    fun `an episode timer ends where the auto-skipped outro begins`() =
      runTest {
        every { autoSkipPreferences.get("podcast") } returns AutoSkipConfiguration(introSeconds = 0, outroSeconds = 10)
        playing(podcast(progress = progress(35.0)))

        repository.updateTimer(ChaptersTimerOption(1))

        assertEquals(PlaybackCommand.SetTimer(25.0, ChaptersTimerOption(1)), eventBus.commands.first())
      }

    @Test
    fun `the forward step marks its seek as the player's own, a scrub does not`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.forward()
        assertTrue(steps.take(position(1, 35_000L)))

        repository.setChapterPosition(20.0)
        assertFalse(steps.take(position(1, 20_000L)))

        repository.rewind()
        assertFalse(steps.take(position(0, 0L)))
      }

    @Test
    fun `a seek discontinuity re-arms an episode timer from the new position`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(1))
        assertEquals(PlaybackCommand.SetTimer(35.0, ChaptersTimerOption(1)), eventBus.commands.first())

        player.currentMediaItemIndex = 2
        player.currentPositionMs = 5_000L
        player.listener.onPositionDiscontinuity(byPlayback = false)

        assertEquals(PlaybackCommand.SetTimer(45.0, ChaptersTimerOption(1)), eventBus.commands.first())
      }

    @Test
    fun `playback running on into the next chapter leaves the episode timer to expire there`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(1))
        assertEquals(PlaybackCommand.SetTimer(35.0, ChaptersTimerOption(1)), eventBus.commands.first())

        player.currentMediaItemIndex = 2
        player.currentPositionMs = 0L
        player.listener.onPositionDiscontinuity(byPlayback = true)

        assertEquals(2, repository.currentChapterIndex.value)
        val minutes = DurationTimerOption(5)
        repository.updateTimer(minutes)
        assertEquals(PlaybackCommand.SetTimer(300.0, minutes), eventBus.commands.first(), "no count over all of c2 was sent")
      }

    @Test
    fun `a refresh without an episode timer sends nothing`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        val minutes = DurationTimerOption(5)
        repository.refreshTimer()
        repository.updateTimer(minutes)

        assertEquals(PlaybackCommand.SetTimer(300.0, minutes), eventBus.commands.first())
      }

    @Test
    fun `changing the outro re-arms an episode timer`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(1))
        assertEquals(PlaybackCommand.SetTimer(35.0, ChaptersTimerOption(1)), eventBus.commands.first())

        every { autoSkipPreferences.get("podcast") } returns AutoSkipConfiguration(introSeconds = 0, outroSeconds = 15)
        repository.refreshTimer()

        assertEquals(PlaybackCommand.SetTimer(20.0, ChaptersTimerOption(1)), eventBus.commands.first())
      }

    @Test
    fun `a two-chapter timer waits through the rest of the current chapter and the next one`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.updateTimer(ChaptersTimerOption(2))

        assertEquals(PlaybackCommand.SetTimer(85.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }

    @Test
    fun `a chapter count past the chapters left waits until the end of the book`() =
      runTest {
        playing(podcast(progress = progress(35.0)))

        repository.updateTimer(ChaptersTimerOption(5))

        assertEquals(PlaybackCommand.SetTimer(85.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }

    @Test
    fun `a two-chapter timer follows the seek`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(2))
        assertEquals(PlaybackCommand.SetTimer(85.0, ChaptersTimerOption(2)), eventBus.commands.first())

        repository.setTotalPosition(60.0)

        assertEquals(PlaybackCommand.SetTimer(60.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }

    @Test
    fun `a three-chapter timer keeps its target when the speed changes`() =
      runTest {
        playing(fourChapterBook(at = 35.0))
        repository.updateTimer(ChaptersTimerOption(3))
        assertEquals(PlaybackCommand.SetTimer(145.0, ChaptersTimerOption(3)), eventBus.commands.first())

        every { preferences.getPlaybackSpeed() } returns 2f
        repository.setPlaybackSpeed(2f)

        assertEquals(PlaybackCommand.SetTimer(72.5, ChaptersTimerOption(3)), eventBus.commands.first())
      }

    @Test
    fun `a chapter timer re-armed from a later chapter waits only for the chapters left to its target`() =
      runTest {
        playing(fourChapterBook(at = 35.0))
        repository.updateTimer(ChaptersTimerOption(3))
        assertEquals(PlaybackCommand.SetTimer(145.0, ChaptersTimerOption(3)), eventBus.commands.first())

        // playback crosses into chapter c2 (index 2), 5 s in
        player.currentMediaItemIndex = 2
        player.currentPositionMs = 5_000L
        player.listener.onPositionDiscontinuity(byPlayback = false)

        // 45 s left of c2 plus all of c3, one boundary to go
        assertEquals(PlaybackCommand.SetTimer(105.0, ChaptersTimerOption(2)), eventBus.commands.first())
        assertEquals(ChaptersTimerOption(2), repository.timerOption.value, "the visible option shrinks to the chapters left")
      }

    @Test
    fun `picking the last chapter clamps a chapter timer to one`() =
      runTest {
        playing(fourChapterBook(at = 35.0))
        repository.updateTimer(ChaptersTimerOption(3))
        assertEquals(PlaybackCommand.SetTimer(145.0, ChaptersTimerOption(3)), eventBus.commands.first())

        repository.setChapter(3)

        assertEquals(PlaybackCommand.SetTimer(60.0, ChaptersTimerOption(1)), eventBus.commands.first())
        assertEquals(ChaptersTimerOption(1), repository.timerOption.value)
      }

    @Test
    fun `reordering the book counts a chapter timer again from the current position`() =
      runTest {
        playing(podcast(progress = progress(35.0)))
        repository.updateTimer(ChaptersTimerOption(2))
        assertEquals(PlaybackCommand.SetTimer(85.0, ChaptersTimerOption(2)), eventBus.commands.first())

        assertTrue(repository.reorderPlayingItem("podcast", descending()))

        // the rebuilt queue is prepared first, then the timer is counted from the new position
        assertEquals(PlaybackCommand.PreparePlayback(repository.playingBook.value!!), eventBus.commands.first())
        assertEquals(PlaybackCommand.SetTimer(65.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }

    @Test
    fun `a chapter that plays through shrinks the visible option without re-arming`() =
      runTest {
        playing(fourChapterBook(at = 35.0))
        repository.updateTimer(ChaptersTimerOption(3))
        assertEquals(PlaybackCommand.SetTimer(145.0, ChaptersTimerOption(3)), eventBus.commands.first())

        // playback crosses into chapter c2 on its own
        player.currentMediaItemIndex = 2
        player.currentPositionMs = 5_000L
        player.listener.onPositionDiscontinuity(byPlayback = true)

        assertEquals(ChaptersTimerOption(2), repository.timerOption.value)
        assertEquals(null, withTimeoutOrNull(100L) { eventBus.commands.first() }, "the countdown is not restarted")
      }

    @Test
    fun `arming a count past the chapters left clamps it to the chapters left`() =
      runTest {
        playing(podcast(progress = progress(90.0)))

        repository.updateTimer(ChaptersTimerOption(3))

        assertEquals(PlaybackCommand.SetTimer(30.0, ChaptersTimerOption(1)), eventBus.commands.first())
        assertEquals(ChaptersTimerOption(1), repository.timerOption.value)
      }

    @Test
    fun `picking a chapter retargets a chapter timer from the picked chapter`() =
      runTest {
        playing(fourChapterBook(at = 35.0))
        repository.updateTimer(ChaptersTimerOption(2))
        assertEquals(PlaybackCommand.SetTimer(85.0, ChaptersTimerOption(2)), eventBus.commands.first())

        repository.setChapter(0)

        // two chapters from the start of c0, not the old target c2
        assertEquals(PlaybackCommand.SetTimer(70.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }

    @Test
    fun `changing the outro re-arms a two-chapter timer`() =
      runTest {
        every { autoSkipPreferences.get("podcast") } returns AutoSkipConfiguration(introSeconds = 0, outroSeconds = 10)
        playing(podcast(progress = progress(35.0)))

        repository.updateTimer(ChaptersTimerOption(2))

        assertEquals(PlaybackCommand.SetTimer(65.0, ChaptersTimerOption(2)), eventBus.commands.first())
      }
  }

  @Nested
  inner class MarkFinished {
    private fun libraryBook() =
      podcast(id = "book-1", progress = progress(30.0)).copy(libraryType = org.grakovne.lissen.domain.LibraryType.LIBRARY)

    @Test
    fun `pauses when playing and updates the playing book`() =
      runTest {
        playing(libraryBook(), playing = true)
        coEvery { mediaChannel.setFinished(libraryBook(), true, null) } returns OperationResult.Success(Unit)

        val result = repository.markFinished(true)

        assertInstanceOf(OperationResult.Success::class.java, result)
        assertTrue(player.calls.contains("pause"))
        assertEquals(
          true,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
        assertEquals(
          30.0,
          repository.playingBook.value
            ?.progress
            ?.currentTime,
        )
      }

    @Test
    fun `parks the player position so the next sync cannot undo the mark`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } returns OperationResult.Success(Unit)

        repository.markFinished(true)

        assertEquals(30.0, syncState.value.parkedPosition)
      }

    @Test
    fun `waits for in-flight syncs before writing the mark`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } returns OperationResult.Success(Unit)

        repository.markFinished(true)

        coVerifyOrder {
          syncService.awaitSyncIdle()
          mediaChannel.setFinished(any(), true, any())
        }
      }

    @Test
    fun `updates the playing book even when the export fails`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } returns OperationResult.Error(OperationError.NetworkError)

        val result = repository.markFinished(true)

        assertInstanceOf(OperationResult.Error::class.java, result)
        assertEquals(
          true,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
      }

    @Test
    fun `rejects a podcast without calling the provider`() =
      runTest {
        playing(podcast(progress = progress(30.0)))

        val result = repository.markFinished(true)

        assertInstanceOf(OperationResult.Error::class.java, result)
        coVerify(exactly = 0) { mediaChannel.setFinished(any(), any(), any()) }
      }

    @Test
    fun `rejects a concurrent call`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } coAnswers {
          delay(1_000)
          OperationResult.Success(Unit)
        }

        val first = async { repository.markFinished(true) }
        runCurrent()
        val second = repository.markFinished(true)

        assertInstanceOf(OperationResult.Error::class.java, second)
        assertInstanceOf(OperationResult.Success::class.java, first.await())
      }

    @Test
    fun `does not park the position when unmarking`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } returns OperationResult.Success(Unit)

        repository.markFinished(false)

        assertEquals(null, syncState.value.parkedPosition)
        assertEquals(
          30.0,
          repository.playingBook.value
            ?.progress
            ?.currentTime,
        )
        assertEquals(
          false,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
      }

    @Test
    fun `a book switched during the mark keeps its own state`() =
      runTest {
        playing(libraryBook())
        coEvery { mediaChannel.setFinished(any(), any(), any()) } coAnswers {
          delay(1_000)
          OperationResult.Success(Unit)
        }

        val first = async { repository.markFinished(true) }
        runCurrent()
        val other = podcast(id = "book-2", progress = progress(10.0)).copy(libraryType = org.grakovne.lissen.domain.LibraryType.LIBRARY)
        repository.registerPlayingBook(other)
        first.await()

        assertEquals("book-2", repository.playingBook.value?.id)
        assertEquals(
          false,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
        assertEquals(null, syncState.value.parkedPosition)
      }

    @Test
    fun `cancelling the caller does not cancel the mark`() =
      runTest {
        playing(libraryBook())
        var completed = false
        coEvery { mediaChannel.setFinished(any(), any(), any()) } coAnswers {
          delay(1_000)
          completed = true
          OperationResult.Success(Unit)
        }

        val job = async { repository.markFinished(true) }
        runCurrent()
        job.cancel()
        advanceUntilIdle()

        assertTrue(completed)
        assertEquals(
          true,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
      }

    @Test
    fun `progress updates flip isFinished like the local sync does`() =
      runTest {
        val book = podcast(id = "book-1", progress = progress(30.0)).copy(libraryType = org.grakovne.lissen.domain.LibraryType.LIBRARY)
        playing(book)
        player.currentMediaItemIndex = 0
        player.currentPositionMs = 119_500L
        player.listener.onPositionDiscontinuity(byPlayback = false)

        assertEquals(
          true,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )

        player.currentPositionMs = 30_000L
        player.listener.onPositionDiscontinuity(byPlayback = false)

        assertEquals(
          false,
          repository.playingBook.value
            ?.progress
            ?.isFinished,
        )
      }
  }
}
