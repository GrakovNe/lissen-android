package org.grakovne.lissen.ui.components.slider

import org.grakovne.lissen.domain.ChaptersTimerOption
import org.grakovne.lissen.domain.DurationTimerOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SleepTimerSliderMappingTest {
  @Test
  fun `range is bounded by the chapters left and the maximum minutes`() {
    assertEquals(-18..120, SleepTimerSliderMapping.range(18))
    assertEquals(-1..120, SleepTimerSliderMapping.range(1))
    assertEquals(-1..120, SleepTimerSliderMapping.range(0))
  }

  @Test
  fun `options map to internal values and back`() {
    assertEquals(0, SleepTimerSliderMapping.toInternalValue(null, 18))
    assertEquals(-1, SleepTimerSliderMapping.toInternalValue(ChaptersTimerOption(1), 18))
    assertEquals(-3, SleepTimerSliderMapping.toInternalValue(ChaptersTimerOption(3), 18))
    assertEquals(15, SleepTimerSliderMapping.toInternalValue(DurationTimerOption(15), 18))

    assertNull(SleepTimerSliderMapping.toTimerOption(0.4f, 18))
    assertEquals(ChaptersTimerOption(1), SleepTimerSliderMapping.toTimerOption(-0.6f, 18))
    assertEquals(ChaptersTimerOption(3), SleepTimerSliderMapping.toTimerOption(-2.6f, 18))
    assertEquals(15, (SleepTimerSliderMapping.toTimerOption(14.6f, 18) as DurationTimerOption).duration)
  }

  @Test
  fun `chapter counts past the chapters left are clamped, not lost`() {
    assertEquals(-2, SleepTimerSliderMapping.toInternalValue(ChaptersTimerOption(5), 2))
    assertEquals(ChaptersTimerOption(2), SleepTimerSliderMapping.toTimerOption(-9f, 2))
  }

  @Test
  fun `minutes are clamped to the slider range`() {
    assertEquals(120, SleepTimerSliderMapping.toInternalValue(DurationTimerOption(999), 18))
    assertEquals(120, (SleepTimerSliderMapping.toTimerOption(999f, 18) as DurationTimerOption).duration)
  }

  @Test
  fun `chapterSelected is true only left of zero`() {
    assertTrue(SleepTimerSliderMapping.chapterSelected(-0.6f))
    assertFalse(SleepTimerSliderMapping.chapterSelected(0.4f))
    assertFalse(SleepTimerSliderMapping.chapterSelected(5f))
  }

  @Test
  fun `labeled indexes in the chapter half list every fifth chapter and the first minute tick`() {
    assertEquals(
      listOf(-15, -10, -5, 0, 1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120),
      SleepTimerSliderMapping.labeledIndexes(18, chapterSelected = true),
    )
    // fewer than five chapters left: no chapter number is labeled at all
    assertEquals(
      listOf(0, 1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120),
      SleepTimerSliderMapping.labeledIndexes(3, chapterSelected = true),
    )
  }

  @Test
  fun `labeled indexes at zero include the first minute tick for the clock icon`() {
    assertEquals(
      listOf(-1, 0, 1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120),
      SleepTimerSliderMapping.labeledIndexes(18, chapterSelected = false, atZero = true),
    )
  }

  @Test
  fun `labeled indexes in the duration half keep only the chapter icon at minus one`() {
    assertEquals(
      listOf(-1, 0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85, 90, 95, 100, 105, 110, 115, 120),
      SleepTimerSliderMapping.labeledIndexes(18, chapterSelected = false),
    )
  }

  @Test
  fun `labels in the chapter half number every fifth chapter and clock the first minute tick`() {
    assertEquals(SleepTimerSliderMapping.Label.Number(5), SleepTimerSliderMapping.labelFor(-5, chapterSelected = true))
    assertEquals(SleepTimerSliderMapping.Label.Number(10), SleepTimerSliderMapping.labelFor(-10, chapterSelected = true))
    assertEquals(SleepTimerSliderMapping.Label.Clock, SleepTimerSliderMapping.labelFor(1, chapterSelected = true))
    assertEquals(SleepTimerSliderMapping.Label.Number(5), SleepTimerSliderMapping.labelFor(5, chapterSelected = true))
    assertEquals(SleepTimerSliderMapping.Label.Close, SleepTimerSliderMapping.labelFor(0, chapterSelected = true))
  }

  @Test
  fun `labels at zero show both the note icon and the clock icon on the first ticks`() {
    assertEquals(SleepTimerSliderMapping.Label.MusicNote, SleepTimerSliderMapping.labelFor(-1, chapterSelected = false, atZero = true))
    assertEquals(SleepTimerSliderMapping.Label.Clock, SleepTimerSliderMapping.labelFor(1, chapterSelected = false, atZero = true))
    assertEquals(SleepTimerSliderMapping.Label.Number(5), SleepTimerSliderMapping.labelFor(5, chapterSelected = false, atZero = true))
  }

  @Test
  fun `labels in the duration half keep the note icon and minute numbers`() {
    assertEquals(SleepTimerSliderMapping.Label.MusicNote, SleepTimerSliderMapping.labelFor(-1, chapterSelected = false))
    assertEquals(SleepTimerSliderMapping.Label.MusicNote, SleepTimerSliderMapping.labelFor(-4, chapterSelected = false))
    assertEquals(SleepTimerSliderMapping.Label.Number(5), SleepTimerSliderMapping.labelFor(5, chapterSelected = false))
    assertEquals(SleepTimerSliderMapping.Label.Close, SleepTimerSliderMapping.labelFor(0, chapterSelected = false))
  }
}
