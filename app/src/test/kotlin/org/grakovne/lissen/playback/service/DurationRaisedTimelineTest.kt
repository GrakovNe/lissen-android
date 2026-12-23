package org.grakovne.lissen.playback.service

import androidx.media3.common.C
import androidx.media3.common.Timeline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DurationRaisedTimelineTest {
  @Test
  fun `raises window and period durations to the floor`() {
    val raised =
      DurationRaisedTimeline(FakeTimeline(windowDurationUs = 10_030_000L, periodDurationUs = 10_030_000L), minDurationUs = 11_000_000L)

    val window = Timeline.Window()
    raised.getWindow(0, window, C.TIME_UNSET)
    assertEquals(11_000_000L, window.durationUs)

    val period = Timeline.Period()
    raised.getPeriod(0, period, true)
    assertEquals(11_000_000L, period.durationUs)
  }

  @Test
  fun `keeps a duration already above the floor`() {
    val raised =
      DurationRaisedTimeline(FakeTimeline(windowDurationUs = 12_000_000L, periodDurationUs = 12_000_000L), minDurationUs = 11_000_000L)

    val window = Timeline.Window()
    raised.getWindow(0, window, C.TIME_UNSET)
    assertEquals(12_000_000L, window.durationUs)

    val period = Timeline.Period()
    raised.getPeriod(0, period, true)
    assertEquals(12_000_000L, period.durationUs)
  }

  @Test
  fun `raises a clipped period to the server end, not the segment length`() {
    // a clip starting 6 s into a file whose estimate is 10.03 s: the period reports an
    // absolute end of 10.03 s at positionInWindowUs -6 s, so the segment ends at 4.03 s
    val raised =
      DurationRaisedTimeline(
        FakeTimeline(windowDurationUs = 4_030_000L, periodDurationUs = 10_030_000L, periodPositionInWindowUs = -6_000_000L),
        minDurationUs = 5_000_000L,
      )

    val window = Timeline.Window()
    raised.getWindow(0, window, C.TIME_UNSET)
    assertEquals(5_000_000L, window.durationUs)

    val period = Timeline.Period()
    raised.getPeriod(0, period, true)
    assertEquals(11_000_000L, period.durationUs)
    assertEquals(5_000_000L, period.positionInWindowUs + period.durationUs)
  }

  @Test
  fun `leaves an unknown duration unknown`() {
    val raised =
      DurationRaisedTimeline(FakeTimeline(windowDurationUs = C.TIME_UNSET, periodDurationUs = C.TIME_UNSET), minDurationUs = 11_000_000L)

    val window = Timeline.Window()
    raised.getWindow(0, window, C.TIME_UNSET)
    assertEquals(C.TIME_UNSET, window.durationUs)

    val period = Timeline.Period()
    raised.getPeriod(0, period, true)
    assertEquals(C.TIME_UNSET, period.durationUs)
  }

  private class FakeTimeline(
    private val windowDurationUs: Long,
    private val periodDurationUs: Long,
    private val periodPositionInWindowUs: Long = 0L,
  ) : Timeline() {
    override fun getWindowCount(): Int = 1

    override fun getWindow(
      index: Int,
      window: Window,
      positionUs: Long,
    ): Window {
      window.durationUs = windowDurationUs
      window.firstPeriodIndex = 0
      window.lastPeriodIndex = 0
      return window
    }

    override fun getPeriodCount(): Int = 1

    override fun getPeriod(
      index: Int,
      period: Period,
      setIds: Boolean,
    ): Period {
      period.durationUs = periodDurationUs
      period.positionInWindowUs = periodPositionInWindowUs
      period.uid = "period-0"
      return period
    }

    override fun getIndexOfPeriod(uid: Any): Int = if (uid == "period-0") 0 else -1

    override fun getUidOfPeriod(index: Int): Any = "period-0"
  }
}
