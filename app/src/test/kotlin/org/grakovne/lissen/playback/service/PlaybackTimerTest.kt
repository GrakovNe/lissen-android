package org.grakovne.lissen.playback.service

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.grakovne.lissen.playback.PlaybackEvent
import org.grakovne.lissen.playback.PlaybackEventBus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/** The countdown is a fake; the listeners the timer adds to the player are triggered by hand. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTimerTest {
  private val bus = spyk(PlaybackEventBus())
  private val player = mockk<ExoPlayer>(relaxed = true)

  // the timer adds a listener while the player is notifying, as media3 allows
  private val listeners = CopyOnWriteArrayList<Player.Listener>()
  private val countdowns = mutableListOf<FakeCountdown>()

  private val timer =
    PlaybackTimer(bus, player).apply {
      countdownFactory = CountdownFactory { total, _, _, onFinished -> FakeCountdown(total, onFinished).also { countdowns += it } }
    }

  init {
    every { player.addListener(capture(listeners)) } just Runs
    every { player.isPlaying } returns true
    every { player.playWhenReady } returns true
  }

  @Test
  fun `an episode timer that runs out pauses the player before anyone hears of the expiry`() =
    runTest {
      val events = record()
      timer.startTimer(35.0, ChaptersTimerOption(1))
      countdowns.single().finish()

      verifyOrder {
        player.pause()
        bus.emit(PlaybackEvent.TimerExpired)
      }
      assertEquals(listOf(PlaybackEvent.TimerTick(35), PlaybackEvent.TimerExpired), events)
      assertFalse(timer.isChaptersTimerRunning)
    }

  @Test
  fun `an episode timer is expiring from its pause until every listener has seen it`() {
    val expiringAtPause = mutableListOf<Boolean>()
    every { player.pause() } answers { expiringAtPause += timer.isChaptersTimerExpiring }

    timer.startTimer(35.0, ChaptersTimerOption(1))
    countdowns.single().finish()

    // a pause made inside a player callback is delivered after pause() has returned
    assertEquals(listOf(true), expiringAtPause)
    assertTrue(timer.isChaptersTimerExpiring)

    listeners.last().onEvents(player, events(Player.EVENT_PLAY_WHEN_READY_CHANGED))

    assertFalse(timer.isChaptersTimerExpiring)
    verify { player.removeListener(listeners.last()) }
  }

  @Test
  fun `an episode timer that runs out at the chapter boundary is expiring from its pause as well`() {
    val expiringAtPause = mutableListOf<Boolean>()
    every { player.pause() } answers { expiringAtPause += timer.isChaptersTimerExpiring }

    timer.startTimer(35.0, ChaptersTimerOption(1))
    listeners.first().onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)

    assertEquals(listOf(true), expiringAtPause)
    assertTrue(timer.isChaptersTimerExpiring)

    listeners.last().onEvents(player, events(Player.EVENT_PLAY_WHEN_READY_CHANGED))

    assertFalse(timer.isChaptersTimerExpiring)
  }

  @Test
  fun `an episode timer keeps expiring through events that are not its pause`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))
    countdowns.single().finish()

    listeners.last().onEvents(player, events(Player.EVENT_POSITION_DISCONTINUITY))

    assertTrue(timer.isChaptersTimerExpiring)
  }

  @Test
  fun `an episode timer with nothing left expires as one`() {
    timer.startTimer(0.0, ChaptersTimerOption(1))

    assertTrue(timer.isChaptersTimerExpiring)
  }

  @Test
  fun `an episode timer that expires on a paused player has no pause to wait for`() {
    every { player.playWhenReady } returns false

    timer.startTimer(0.0, ChaptersTimerOption(1))

    assertFalse(timer.isChaptersTimerExpiring)
  }

  @Test
  fun `a duration timer never expires as an episode timer`() {
    timer.startTimer(300.0, DurationTimerOption(5))
    countdowns.single().finish()

    assertFalse(timer.isChaptersTimerExpiring)
  }

  @Test
  fun `a duration timer does not own the end of the episode`() {
    timer.startTimer(300.0, DurationTimerOption(5))

    assertFalse(timer.isChaptersTimerRunning)
  }

  @Test
  fun `a cancelled episode timer is stopped and owns nothing`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))
    timer.stopTimer()

    assertTrue(countdowns.single().stopped)
    assertFalse(timer.isChaptersTimerRunning)
  }

  @Test
  fun `an episode timer pauses with the player and resumes with it`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))

    listeners.forEach { it.onIsPlayingChanged(false) }
    assertTrue(countdowns.single().paused)

    listeners.forEach { it.onIsPlayingChanged(true) }
    assertTrue(countdowns.single().resumed)
  }

  @Test
  fun `a duration timer runs through a pause`() {
    timer.startTimer(300.0, DurationTimerOption(5))

    listeners.forEach { it.onIsPlayingChanged(false) }

    assertFalse(countdowns.single().paused)
  }

  @Test
  fun `nothing left to wait for expires at once`() =
    runTest {
      val events = record()
      timer.startTimer(0.0, ChaptersTimerOption(1))

      assertEquals(listOf(PlaybackEvent.TimerExpired), events)
      assertTrue(countdowns.isEmpty())
    }

  @Test
  fun `playback running on into the next chapter expires an episode timer that was behind`() =
    runTest {
      val events = record()
      timer.startTimer(35.0, ChaptersTimerOption(1))

      listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

      verifyOrder {
        player.pause()
        bus.emit(PlaybackEvent.TimerExpired)
      }
      assertTrue(countdowns.single().stopped, "the countdown does not finish a second time")
      assertEquals(listOf(PlaybackEvent.TimerTick(35), PlaybackEvent.TimerExpired), events)
      assertFalse(timer.isChaptersTimerRunning)
    }

  @Test
  fun `a file boundary inside the chapter leaves an episode timer running`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))

    listeners.forEach { it.onPositionDiscontinuity(position(1), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }
  }

  @Test
  fun `a seek into another chapter leaves the episode timer to be re-armed`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))

    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_SEEK) }

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }
  }

  @Test
  fun `a duration timer runs on across chapters`() {
    timer.startTimer(300.0, DurationTimerOption(5))

    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertFalse(countdowns.single().stopped)
    verify(exactly = 0) { player.pause() }
  }

  @Test
  fun `a two-chapter timer survives the first boundary and expires on the second`() =
    runTest {
      val events = record()
      timer.startTimer(85.0, ChaptersTimerOption(2))

      listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

      assertTrue(timer.isChaptersTimerRunning)
      assertFalse(countdowns.single().stopped)
      verify(exactly = 0) { player.pause() }

      listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

      verifyOrder {
        player.pause()
        bus.emit(PlaybackEvent.TimerExpired)
      }
      assertEquals(listOf(PlaybackEvent.TimerTick(85), PlaybackEvent.TimerExpired), events)
      assertFalse(timer.isChaptersTimerRunning)
    }

  @Test
  fun `a three-chapter timer expires only on the third boundary`() {
    timer.startTimer(115.0, ChaptersTimerOption(3))

    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }

    listeners.forEach { it.onPositionDiscontinuity(position(2), position(3), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    verify(exactly = 1) { player.pause() }
    assertFalse(timer.isChaptersTimerRunning)
  }

  @Test
  fun `a seek between boundaries does not count as a boundary`() {
    timer.startTimer(85.0, ChaptersTimerOption(2))

    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_SEEK) }

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }

    listeners.forEach { it.onPositionDiscontinuity(position(2), position(3), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    verify(exactly = 1) { player.pause() }
  }

  @Test
  fun `a multi-chapter timer expires when the countdown runs out before the last boundary`() {
    timer.startTimer(85.0, ChaptersTimerOption(2))

    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    countdowns.single().finish()

    verify(exactly = 1) { player.pause() }
    assertFalse(timer.isChaptersTimerRunning)
  }

  @Test
  fun `a multi-chapter timer pauses with the player and resumes with it`() {
    timer.startTimer(85.0, ChaptersTimerOption(2))

    listeners.forEach { it.onIsPlayingChanged(false) }
    assertTrue(countdowns.single().paused)

    listeners.forEach { it.onIsPlayingChanged(true) }
    assertTrue(countdowns.single().resumed)
  }

  @Test
  fun `a multi-chapter timer is expiring from its pause until every listener has seen it`() {
    val expiringAtPause = mutableListOf<Boolean>()
    every { player.pause() } answers { expiringAtPause += timer.isChaptersTimerExpiring }

    timer.startTimer(85.0, ChaptersTimerOption(2))
    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertEquals(listOf(true), expiringAtPause)
    assertTrue(timer.isChaptersTimerExpiring)

    listeners.last().onEvents(player, events(Player.EVENT_PLAY_WHEN_READY_CHANGED))

    assertFalse(timer.isChaptersTimerExpiring)
    verify { player.removeListener(listeners.last()) }
  }

  @Test
  fun `a single-chapter timer is on its target chapter from the start`() {
    timer.startTimer(35.0, ChaptersTimerOption(1))

    assertTrue(timer.isChaptersTimerOnTargetChapter)
  }

  @Test
  fun `a multi-chapter timer reaches its target chapter only after the earlier boundaries`() {
    timer.startTimer(85.0, ChaptersTimerOption(2))

    assertFalse(timer.isChaptersTimerOnTargetChapter)

    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertTrue(timer.isChaptersTimerOnTargetChapter)
  }

  @Test
  fun `a count past the chapters left expires on the countdown, not on a boundary`() {
    timer.startTimer(85.0, ChaptersTimerOption(5))

    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }
    listeners.forEach { it.onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }

    countdowns.single().finish()

    verify(exactly = 1) { player.pause() }
    assertFalse(timer.isChaptersTimerRunning)
  }

  @Test
  fun `arming a new timer resets the boundary count`() {
    timer.startTimer(85.0, ChaptersTimerOption(2))
    listeners.forEach { it.onPositionDiscontinuity(position(0), position(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION) }

    timer.startTimer(85.0, ChaptersTimerOption(2))
    // startTimer re-adds the listener, so listeners now holds it twice
    listeners.last().onPositionDiscontinuity(position(1), position(2), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)

    assertTrue(timer.isChaptersTimerRunning)
    verify(exactly = 0) { player.pause() }
  }

  private fun events(event: Int) = mockk<Player.Events> { every { contains(any()) } answers { firstArg<Int>() == event } }

  private fun position(mediaItemIndex: Int) = Player.PositionInfo(null, mediaItemIndex, null, null, 0, 0L, 0L, C.INDEX_UNSET, C.INDEX_UNSET)

  private fun TestScope.record(): List<PlaybackEvent> {
    val events = mutableListOf<PlaybackEvent>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { bus.events.collect { events += it } }
    return events
  }

  private class FakeCountdown(
    private val remainingMillis: Long,
    private val onFinished: () -> Unit,
  ) : Countdown {
    var stopped = false
    var paused = false
    var resumed = false

    fun finish() = onFinished()

    override fun stop() {
      stopped = true
    }

    override fun pause(): Long {
      paused = true
      return remainingMillis
    }

    override fun resume(): Countdown {
      resumed = true
      return this
    }
  }
}
